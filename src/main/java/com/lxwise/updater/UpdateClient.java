package com.lxwise.updater;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.DoubleConsumer;

/** 基于 JDK HttpClient 的清单与流式下载引擎。所有方法阻塞，宿主应在后台线程调用；FXUpdater 已负责调度。 */
public final class UpdateClient {
  private final UpdateConfig config;
  private final Duration idleTimeout;

  /** 一个共享守护线程监测响应体停滞；已关闭流的任务立即从队列移除。 */
  private static final ScheduledThreadPoolExecutor TIMEOUTS = timeouts();

  private final HttpClient client =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(20))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  /**
   * 绑定宿主配置；连接超时 20 秒，跳转由本类逐级验证，不自动允许协议降级。
   *
   * @param config 宿主配置，定义来源、协议及签名信任
   */
  public UpdateClient(UpdateConfig config) {
    this(config, Duration.ofSeconds(60));
  }

  /** 测试可以缩短空闲超时；公开入口固定为 60 秒，不限制正常大文件的总下载时长。 */
  UpdateClient(UpdateConfig config, Duration idleTimeout) {
    this.config = config;
    this.idleTimeout = idleTimeout;
  }

  /** 构造按需启动的超时监测器，不为每次下载创建额外线程。 */
  private static ScheduledThreadPoolExecutor timeouts() {
    ScheduledThreadPoolExecutor executor =
        new ScheduledThreadPoolExecutor(
            1,
            r -> {
              Thread t = new Thread(r, "fx-updater-http-timeout");
              t.setDaemon(true);
              return t;
            });
    executor.setRemoveOnCancelPolicy(true);
    return executor;
  }

  /** ofInputStream 的请求超时不覆盖后续 read；空闲超时主动关闭流以解除阻塞。 */
  private InputStream body(HttpResponse<InputStream> response) {
    return new FilterInputStream(response.body()) {
      private volatile long lastRead = System.nanoTime();
      private volatile boolean expired;
      private final ScheduledFuture<?> timer =
          TIMEOUTS.scheduleWithFixedDelay(
              () -> {
                if (System.nanoTime() - lastRead >= idleTimeout.toNanos()) {
                  expired = true;
                  try {
                    in.close();
                  } catch (IOException ignored) {
                  }
                }
              },
              idleTimeout.toMillis(),
              idleTimeout.toMillis(),
              TimeUnit.MILLISECONDS);

      /** 每次读到字节后刷新时钟；只限制没有任何新数据的时间。 */
      @Override
      public int read(byte[] b, int offset, int length) throws IOException {
        try {
          int n = in.read(b, offset, length);
          lastRead = System.nanoTime();
          return n;
        } catch (IOException e) {
          throw failure(e);
        }
      }

      /** 同样覆盖单字节读取，避免调用方式改变后绕过超时。 */
      @Override
      public int read() throws IOException {
        try {
          int n = in.read();
          lastRead = System.nanoTime();
          return n;
        } catch (IOException e) {
          throw failure(e);
        }
      }

      /** 将主动超时与普通网络错误区分，供日志和默认错误窗口诊断。 */
      private IOException failure(IOException cause) {
        if (!expired) return cause;
        SocketTimeoutException timeout = new SocketTimeoutException("Response body idle timeout");
        timeout.initCause(cause);
        return timeout;
      }

      /** 请求完成或取消均取消监测任务，不在静态调度器保留响应流。 */
      @Override
      public void close() throws IOException {
        timer.cancel(false);
        super.close();
      }
    };
  }

  /** 每次请求和跳转都检查协议、主机和用户信息，拒绝 file: 等本地资源以及 URL 内嵌凭据。 */
  private void validate(URI u) throws IOException {
    if (u.getHost() == null
        || u.getUserInfo() != null
        || !("https".equals(u.getScheme()) || (config.allowHttp && "http".equals(u.getScheme()))))
      throw new IOException("HTTPS required (HTTP is opt-in for local testing)");
  }

  /** 手动跟随最多八次跳转；返回的响应体必须由调用方关闭，避免占用连接。 */
  private HttpResponse<InputStream> get(URI uri, Map<String, String> headers)
      throws IOException, InterruptedException {
    for (int i = 0; i < 8; i++) {
      validate(uri);
      HttpRequest.Builder b =
          HttpRequest.newBuilder(uri)
              .timeout(Duration.ofMinutes(10))
              .header("User-Agent", "FXUpdater/3")
              .GET();
      headers.forEach(b::header);
      HttpResponse<InputStream> r =
          client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
      if (r.statusCode() < 300 || r.statusCode() > 399) return r;
      try (InputStream ignored = r.body()) {
        URI next =
            uri.resolve(
                r.headers()
                    .firstValue("Location")
                    .orElseThrow(() -> new IOException("Redirect without Location")));
        if ("https".equals(uri.getScheme()) && !"https".equals(next.getScheme()))
          throw new IOException("HTTPS downgrade refused");
        uri = next;
      }
    }
    throw new IOException("Too many redirects");
  }

  /** 读取有限长度的小响应，例如清单签名；即使服务器没有 Content-Length 也有大小上限。 */
  private byte[] bytes(URI u, int limit) throws Exception {
    HttpResponse<InputStream> r = get(u, Map.of());
    try (InputStream in = body(r)) {
      if (r.statusCode() != 200) throw new IOException("HTTP " + r.statusCode());
      byte[] data = in.readNBytes(limit + 1);
      if (data.length > limit) throw new IOException("Response exceeds limit");
      return data;
    }
  }

  /**
   * 获取并可选验签清单，比较版本后选包；无新版返回 empty，网络/协议/验签错误抛异常。
   *
   * @return 新版本的匹配资源，已是最新版本时为空
   * @throws Exception 网络、格式、签名、版本或平台匹配错误
   */
  public Optional<Release> check() throws Exception {
    URI uri = config.manifestUri();
    HttpResponse<InputStream> manifestResponse = get(uri, Map.of());
    byte[] data;
    try (InputStream in = body(manifestResponse)) {
      if (manifestResponse.statusCode() == 404 && config.source.startsWith("github:"))
        return Optional.empty();
      if (manifestResponse.statusCode() != 200)
        throw new IOException("HTTP " + manifestResponse.statusCode());
      data = in.readNBytes(262145);
      if (data.length > 262144) throw new IOException("Manifest exceeds size limit");
    }
    if (config.publicKey != null) {
      // GitHub 的 latest 可能在两次请求间切换；按清单的具体 tag 获取签名，避免串版。
      URI signatureUri =
          config.source.startsWith("github:")
              ? githubBase(properties(data, config), config).resolve("update.properties.sig")
              : new URI(
                  uri.getScheme(),
                  uri.getAuthority(),
                  uri.getPath() + ".sig",
                  uri.getQuery(),
                  null);
      byte[] signature = Base64.getMimeDecoder().decode(bytes(signatureUri, 8192));
      Signature verifier = Signature.getInstance("SHA256withRSA");
      verifier.initVerify(
          KeyFactory.getInstance("RSA")
              .generatePublic(
                  new X509EncodedKeySpec(Base64.getMimeDecoder().decode(config.publicKey))));
      verifier.update(data);
      if (!verifier.verify(signature)) throw new IOException("Manifest signature invalid");
    }
    Properties p = properties(data, config);
    // 同版/旧版清单不需要包含当前平台的包；例如新平台刚加入而尚未发布第一个更新。
    if (new Version(required(p, "version")).compareTo(new Version(config.version)) <= 0)
      return Optional.empty();
    return Optional.of(parse(p, uri, config, PlatformInfo.current()));
  }

  /** 解析指定平台资源的测试/内部入口，所有资源必须携带正数大小和 64 位 SHA-256。 */
  static Release parse(byte[] data, URI source, UpdateConfig c, PlatformInfo platform)
      throws IOException {
    return parse(properties(data, c), source, c, platform);
  }

  /** 统一按 UTF-8 解析清单并检查应用身份与版本，防止跨应用或非法版本安装。 */
  private static Properties properties(byte[] data, UpdateConfig c) throws IOException {
    Properties p = new Properties();
    p.load(new StringReader(new String(data, StandardCharsets.UTF_8)));
    if (!c.appId.equals(p.getProperty("app.id")))
      throw new IOException("Application identity mismatch");
    new Version(required(p, "version"));
    return p;
  }

  /** 按当前安装类型和平台挑选资源，构造固定版本的 GitHub 下载地址及强制升级策略。 */
  private static Release parse(Properties p, URI source, UpdateConfig c, PlatformInfo platform)
      throws IOException {
    String version = required(p, "version");
    new Version(version);
    // 安装来源决定包类型，不能把已有 MSI/DEB 安装盲目切换成覆盖目录的 ZIP。
    PackageType selected = InstallOrigin.detect(c, platform);
    String prefix = platform.key() + "." + selected.id + ".";
    if (!selected.supports(platform.os) || !p.containsKey(prefix + "file"))
      throw new IOException(
          "No matching package for "
              + platform.key()
              + "; configure app.package for native installations");
    String hash = required(p, prefix + "sha256");
    if (!hash.matches("[a-fA-F0-9]{64}")) throw new IOException("Invalid SHA-256");
    long size;
    try {
      size = Long.parseLong(required(p, prefix + "size"));
    } catch (NumberFormatException e) {
      throw new IOException("Invalid package size", e);
    }
    if (size <= 0 || size > 16L * 1024 * 1024 * 1024)
      throw new IOException("Package size out of range");
    URI download = source.resolve(required(p, prefix + "file"));
    if (c.source.startsWith("github:") && !download.isAbsolute())
      throw new IOException("Invalid GitHub download");
    // Resolve GitHub assets to this exact release, never to another 'latest' during download.
    if (c.source.startsWith("github:") && !URI.create(required(p, prefix + "file")).isAbsolute())
      download = githubBase(p, c).resolve(required(p, prefix + "file"));
    String min = p.getProperty("minimumVersion");
    boolean mandatory =
        Boolean.parseBoolean(p.getProperty("mandatory", "false"))
            || (min != null && new Version(c.version).compareTo(new Version(min)) < 0);
    return new Release(
        version,
        p.getProperty("notes", ""),
        hash.toLowerCase(Locale.ROOT),
        download,
        size,
        selected,
        mandatory,
        p.getProperty(prefix + "entry", ""),
        p.getProperty(prefix + "root", ""));
  }

  /** 将 GitHub tag 作为单个 URL 路径段编码，支持标签中的斜线、空格与加号。 */
  private static URI githubBase(Properties p, UpdateConfig c) throws IOException {
    String tag = p.getProperty("tag", "v" + required(p, "version"));
    if (tag.isBlank() || tag.equals(".") || tag.equals(".."))
      throw new IOException("Invalid GitHub tag");
    return URI.create(
        "https://github.com/"
            + c.source.substring(7)
            + "/releases/download/"
            + URLEncoder.encode(tag, StandardCharsets.UTF_8).replace("+", "%20")
            + "/");
  }

  /** 读取必填清单字段，给缺失字段生成可定位的错误信息。 */
  static String required(Properties p, String key) throws IOException {
    String v = p.getProperty(key);
    if (v == null || v.isBlank()) throw new IOException("Missing " + key);
    return v;
  }

  /**
   * 流式下载到摘要命名的分片，支持 Range、最多三次尝试及缓存复用；只有长度和摘要均通过才返回文件。
   *
   * @param r 已校验的目标资源
   * @param progress 后台线程接收的 0–1 进度，接入 UI 时需切换到 FX 线程
   * @return 长度和 SHA-256 均通过的缓存包路径
   * @throws Exception 下载、取消、完整性校验或缓存写入失败
   */
  public Path download(Release r, DoubleConsumer progress) throws Exception {
    Files.createDirectories(config.cache);
    Path part = config.cache.resolve(r.sha256 + ".part"),
        done =
            config.cache.resolve(
                r.sha256 + "." + (r.type == PackageType.APP_IMAGE ? "zip" : r.type.id));
    if (Files.isRegularFile(done) && Files.size(done) == r.size && hash(done).equals(r.sha256)) {
      progress.accept(1);
      return done;
    }
    Exception last = null;
    for (int attempt = 0; attempt < 3; attempt++) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
      try {
        long offset = Files.exists(part) ? Files.size(part) : 0;
        // 上次可能恰好在下载完、重命名前退出，完整分片无需再向服务器请求 Range。
        if (offset == r.size) {
          if (hash(part).equals(r.sha256)) {
            Files.move(part, done, StandardCopyOption.REPLACE_EXISTING);
            progress.accept(1);
            return done;
          }
          Files.delete(part);
          offset = 0;
        }
        if (offset > r.size) {
          Files.delete(part);
          offset = 0;
        }
        HttpResponse<InputStream> response =
            get(r.url, offset > 0 ? Map.of("Range", "bytes=" + offset + "-") : Map.of());
        try (InputStream in = body(response)) {
          if (response.statusCode() == 416) {
            Files.deleteIfExists(part);
            throw new IOException("Range rejected; restarting");
          }
          if (response.statusCode() != 200 && response.statusCode() != 206)
            throw new IOException("HTTP " + response.statusCode());
          if (response.statusCode() == 206) {
            String expected = "bytes " + offset + "-" + (r.size - 1) + "/" + r.size;
            if (!response.headers().firstValue("Content-Range").orElse("").equals(expected))
              throw new IOException("Invalid Content-Range");
          }
          if (response.statusCode() == 200) offset = 0;
          long count = offset, lastNotify = 0;
          try (OutputStream out =
              Files.newOutputStream(
                  part,
                  StandardOpenOption.CREATE,
                  offset == 0 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) != -1; ) {
              if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
              count += n;
              if (count > r.size) throw new IOException("Download exceeds declared size");
              out.write(buf, 0, n);
              long now = System.nanoTime();
              if (now - lastNotify > 150_000_000) {
                progress.accept((double) count / r.size);
                lastNotify = now;
              }
            }
          }
          if (count != r.size) throw new IOException("Incomplete download");
        }
        if (!hash(part).equals(r.sha256)) {
          Files.deleteIfExists(part);
          throw new IOException("SHA-256 mismatch");
        }
        Files.move(part, done, StandardCopyOption.REPLACE_EXISTING);
        progress.accept(1);
        return done;
      } catch (InterruptedException e) {
        throw e;
      } catch (Exception e) {
        last = e;
        if (attempt < 2) Thread.sleep(500L * (attempt + 1));
      }
    }
    throw last;
  }

  /**
   * 以固定 64 KiB 缓冲计算 SHA-256，不随安装包大小增长内存；响应线程中断以便取消校验。
   *
   * @param file 要读取的本地文件
   * @return 64 字符小写 SHA-256 摘要
   * @throws IOException 文件读取失败或校验被中断
   */
  public static String hash(Path file) throws IOException {
    try {
      MessageDigest d = MessageDigest.getInstance("SHA-256");
      try (InputStream in = Files.newInputStream(file)) {
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) != -1; ) {
          if (Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("Hashing cancelled");
          d.update(b, 0, n);
        }
      }
      StringBuilder s = new StringBuilder();
      for (byte b : d.digest()) s.append(String.format("%02x", b & 255));
      return s.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
