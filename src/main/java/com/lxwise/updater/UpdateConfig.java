package com.lxwise.updater;

import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;

/** 不可变的宿主配置。支持 UTF-8 属性文件和 Builder，构建时验证版本、缓存位置及数据保留路径。 */
public final class UpdateConfig {
  /** 应用身份、当前版本及清单来源，三项必填。 */
  public final String appId, version, source;

  /** 可选 CSS URL 与 Base64 RSA 公钥；null 表示未配置。 */
  public final String css, publicKey;

  /** 默认窗口的语言。 */
  public final Locale locale;

  /** 安装根目录、可执行入口及独立缓存目录；IDE 中前两项可能为 null。 */
  public final Path root, executable, cache;

  /** 显式安装来源；null 时执行自动识别。 */
  public final PackageType type;

  /** 不可变的原生安装器参数与镜像数据保留路径列表。 */
  public final List<String> installerArgs, preservePaths;

  /** 明文 HTTP 许可与启动自动检查开关。 */
  public final boolean allowHttp, automatic;

  /** 新版启动确认超时秒数，5–600。 */
  public final int startupTimeoutSeconds;

  /** 安装启动前的宿主状态保存回调，在 FX 线程执行。 */
  public final Runnable beforeExit;

  /** 集中执行配置校验，并自动推断标准 jpackage 启动器及应用根目录；缓存与应用目录必须互不包含。 */
  private UpdateConfig(Builder b) {
    appId = Objects.requireNonNull(b.id, "app.id");
    if (!appId.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))
      throw new IllegalArgumentException("Invalid app.id");
    version = Objects.requireNonNull(b.version, "app.version");
    new Version(version);
    source = Objects.requireNonNull(b.source, "update.source");
    css = b.css;
    publicKey = b.key;
    locale = Objects.requireNonNull(b.locale, "locale");
    type = b.type;
    installerArgs = List.copyOf(b.args);
    preservePaths =
        b.preserve.stream()
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .collect(java.util.stream.Collectors.toUnmodifiableList());
    for (String path : preservePaths) {
      Path rel = Paths.get(path).normalize();
      if (rel.isAbsolute()
          || rel.toString().isBlank()
          || rel.toString().equals(".")
          || rel.startsWith("..")) throw new IllegalArgumentException("Invalid preserved path");
    }
    allowHttp = b.http;
    automatic = b.automatic;
    startupTimeoutSeconds = b.startupTimeoutSeconds;
    if (startupTimeoutSeconds < 5 || startupTimeoutSeconds > 600)
      throw new IllegalArgumentException("Startup timeout must be between 5 and 600 seconds");
    beforeExit = b.beforeExit;
    executable = b.exe == null ? detectExecutable() : b.exe.toAbsolutePath().normalize();
    root = b.root == null ? detectRoot(executable) : b.root.toAbsolutePath().normalize();
    cache =
        (b.cache == null
                ? Paths.get(System.getProperty("user.home"), ".fx-updater", appId)
                : b.cache)
            .toAbsolutePath()
            .normalize();
    if (root != null && (cache.startsWith(root) || root.startsWith(cache)))
      throw new IllegalArgumentException("Cache must be outside application directory");
  }

  /** 读取 jpackage 设置的启动器绝对路径；IDE/java -jar 运行时可能为空，允许检查但安装前必须手动配置。 */
  private static Path detectExecutable() {
    String p = System.getProperty("jpackage.app-path");
    return p == null ? null : Paths.get(p).toAbsolutePath().normalize();
  }

  /** 按 Windows 根目录、Linux bin 和 macOS .app 约定定位镜像，非标准布局应由宿主显式指定。 */
  private static Path detectRoot(Path exe) {
    if (exe == null) return null;
    String os = PlatformInfo.current().os;
    if (os.equals("windows")) return exe.getParent();
    if (os.equals("linux")) return exe.getParent().getParent();
    for (Path p = exe; p != null; p = p.getParent()) if (p.toString().endsWith(".app")) return p;
    return null;
  }

  /**
   * 将 github:owner/repo 转为最新稳定 Release 的清单地址；普通服务器使用配置中的完整 URI。
   *
   * @return 服务器或 GitHub 最新稳定发布的清单 URI
   */
  public URI manifestUri() {
    if (source.startsWith("github:")) {
      String repo = source.substring(7);
      if (!repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))
        throw new IllegalArgumentException("Invalid GitHub repository");
      return URI.create(
          "https://github.com/" + repo + "/releases/latest/download/update.properties");
    }
    return URI.create(source);
  }

  /**
   * 创建配置构建器，默认自动检查、系统语言和 120 秒启动确认超时。
   *
   * @return 使用默认值的新构建器
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * 从宿主 classpath 根目录读取 UTF-8 配置；使用 Reader 保留中文，找不到配置时明确抛出异常。
   *
   * @param app 宿主类，用于定位 classpath 配置
   * @return 经过校验的配置
   * @throws IOException 配置不存在或读取失败
   */
  public static UpdateConfig load(Class<?> app) throws IOException {
    Properties p = new Properties();
    try (InputStream in = app.getResourceAsStream("/fx-updater.properties")) {
      if (in == null) throw new FileNotFoundException("fx-updater.properties");
      p.load(new InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
    }
    return load(p);
  }

  /**
   * 从已读取的属性构建配置；适用于 Spring、外部配置文件等宿主自行管理配置的场景。
   *
   * @param p 已由宿主读取的属性，不修改传入对象
   * @return 经过校验的不可变配置
   */
  public static UpdateConfig load(Properties p) {
    Builder b =
        builder()
            .appId(p.getProperty("app.id"))
            .version(p.getProperty("app.version"))
            .source(p.getProperty("update.source"));
    if (p.containsKey("app.root")) b.root(Paths.get(p.getProperty("app.root")));
    if (p.containsKey("app.executable")) b.executable(Paths.get(p.getProperty("app.executable")));
    if (p.containsKey("app.package")) b.packageType(PackageType.of(p.getProperty("app.package")));
    if (p.containsKey("update.css")) b.stylesheet(p.getProperty("update.css"));
    if (p.containsKey("update.locale"))
      b.locale(Locale.forLanguageTag(p.getProperty("update.locale")));
    if (p.containsKey("update.publicKey")) b.publicKey(p.getProperty("update.publicKey"));
    if (p.containsKey("update.preserve")) b.preserve(p.getProperty("update.preserve").split(","));
    if (p.containsKey("update.cache")) b.cache(Paths.get(p.getProperty("update.cache")));
    b.allowHttp(booleanProperty(p, "update.allowHttp", false));
    b.automatic(booleanProperty(p, "update.automatic", true));
    if (p.containsKey("update.startupTimeoutSeconds"))
      b.startupTimeoutSeconds(Integer.parseInt(p.getProperty("update.startupTimeoutSeconds")));
    int count = Integer.parseInt(p.getProperty("installer.args.count", "0"));
    if (count < 0 || count > 100)
      throw new IllegalArgumentException("Invalid installer.args.count");
    String[] args = new String[count];
    for (int i = 0; i < count; i++)
      args[i] = Objects.requireNonNull(p.getProperty("installer.args." + i), "installer.args." + i);
    b.installerArguments(args);
    return b.build();
  }

  /** 拒绝拼写错误的布尔配置，防止将 tru 等错误输入悄悄解释为关闭。 */
  private static boolean booleanProperty(Properties p, String name, boolean fallback) {
    String value = p.getProperty(name, Boolean.toString(fallback)).trim();
    if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false"))
      throw new IllegalArgumentException("Invalid boolean: " + name);
    return Boolean.parseBoolean(value);
  }

  /** 链式构建器；所有集合在 build 时复制，后续修改构建器不会改变已经创建的配置。 */
  public static final class Builder {
    private String id, version, source, css, key;
    private Locale locale = Locale.getDefault();
    private Path root, exe, cache;
    private PackageType type;
    private List<String> args = new ArrayList<>(),
        preserve = new ArrayList<>(List.of("data", "config", "logs"));
    private boolean http, automatic = true;
    private int startupTimeoutSeconds = 120;
    private Runnable beforeExit = () -> {};

    /**
     * 稳定的应用唯一标识，例如 io.github.lxwise.network-port-tools；升级前后不可改变。
     *
     * @param v 稳定应用身份
     * @return 当前构建器，可继续链式配置
     */
    public Builder appId(String v) {
      id = v;
      return this;
    }

    /**
     * 当前运行版本，必须为三段 SemVer；务必与本次打包的应用真实版本一致。
     *
     * @param v 当前应用真实版本
     * @return 当前构建器，可继续链式配置
     */
    public Builder version(String v) {
      version = v;
      return this;
    }

    /**
     * 清单来源：HTTPS URL 或 github:owner/repo；HTTP 仅在显式允许后可用。
     *
     * @param v 清单 HTTPS 地址或 GitHub 仓库
     * @return 当前构建器，可继续链式配置
     */
    public Builder source(String v) {
      source = v;
      return this;
    }

    /**
     * 应用安装根目录；非 jpackage 宿主需要手动提供，不能配置成磁盘根目录或链接目录。
     *
     * @param v 安装根目录，null 自动识别
     * @return 当前构建器，可继续链式配置
     */
    public Builder root(Path v) {
      root = v;
      return this;
    }

    /**
     * 重启时使用的可执行文件，必须位于应用根目录内，新旧版本相对位置必须一致。
     *
     * @param v 重启入口，null 自动识别
     * @return 当前构建器，可继续链式配置
     */
    public Builder executable(Path v) {
      exe = v;
      return this;
    }

    /**
     * 下载与事务日志目录，默认位于用户主目录的 .fx-updater/appId，必须独立于应用安装目录。
     *
     * @param v 与安装目录互不包含的缓存目录
     * @return 当前构建器，可继续链式配置
     */
    public Builder cache(Path v) {
      cache = v;
      return this;
    }

    /**
     * 指定当前安装来源；多种包同时发布时只选择同一类型，防止破坏系统包管理器记录。
     *
     * @param v 明确的安装来源
     * @return 当前构建器，可继续链式配置
     */
    public Builder packageType(PackageType v) {
      type = v;
      return this;
    }

    /**
     * 默认窗口语言；中文显示中文，其他语言显示英文。自定义 UI 可自行处理其他语言。
     *
     * @param v 默认窗口语言
     * @return 当前构建器，可继续链式配置
     */
    public Builder locale(Locale v) {
      locale = v;
      return this;
    }

    /**
     * 额外 JavaFX CSS URL，叠加在内置样式之后；classpath 资源请先转为 toExternalForm。
     *
     * @param v 额外 CSS URL
     * @return 当前构建器，可继续链式配置
     */
    public Builder stylesheet(String v) {
      css = v;
      return this;
    }

    /**
     * 发布者的 Base64 X.509 RSA 公钥；设置后强制验证清单旁的 .sig，私钥只能留在发布端。
     *
     * @param v Base64 X.509 RSA 公钥内容
     * @return 当前构建器，可继续链式配置
     */
    public Builder publicKey(String v) {
      key = v;
      return this;
    }

    /**
     * 是否允许明文 HTTP，默认 false；本地 Nginx 调试时才开启。仍禁止 HTTPS 降级跳转。
     *
     * @param v 是否显式允许本地 HTTP
     * @return 当前构建器，可继续链式配置
     */
    public Builder allowHttp(boolean v) {
      http = v;
      return this;
    }

    /**
     * 控制初始化后的自动检查；关闭后仍执行启动回执与安全清理，可由宿主手动检查。
     *
     * @param v 是否在初始化后后台检查
     * @return 当前构建器，可继续链式配置
     */
    public Builder automatic(boolean v) {
      automatic = v;
      return this;
    }

    /**
     * 原生安装器附加参数，每个字符串为一个完整参数；EXE 的静默参数由实际安装器决定。
     *
     * @param v 每项为一个完整的安装器参数
     * @return 当前构建器，可继续链式配置
     */
    public Builder installerArguments(String... v) {
      args = List.of(v);
      return this;
    }

    /**
     * app-image 升级时保留的相对文件/目录，默认 data、config、logs；传空数组表示不复制。
     *
     * @param v 需要从旧镜像复制的相对路径
     * @return 当前构建器，可继续链式配置
     */
    public Builder preserve(String... v) {
      preserve = List.of(v);
      return this;
    }

    /**
     * 新版启动确认等待时间，范围 5–600 秒；超过后可回滚的镜像安装恢复旧版。
     *
     * @param seconds 等待目标版本健康回执的秒数
     * @return 当前构建器，可继续链式配置
     */
    public Builder startupTimeoutSeconds(int seconds) {
      startupTimeoutSeconds = seconds;
      return this;
    }

    /**
     * 安装助手启动前在 FX 线程保存业务状态；抛异常会阻止此次安装，正常退出还需宿主 stop 释放业务线程。
     *
     * @param v FX 线程的宿主保存动作
     * @return 当前构建器，可继续链式配置
     */
    public Builder beforeExit(Runnable v) {
      beforeExit = Objects.requireNonNull(v);
      return this;
    }

    /**
     * 验证配置并生成不可变对象；配置错误在接入时立即暴露。
     *
     * @return 不受后续 Builder 修改影响的新配置
     * @throws IllegalArgumentException 配置不合法
     */
    public UpdateConfig build() {
      return new UpdateConfig(this);
    }
  }
}
