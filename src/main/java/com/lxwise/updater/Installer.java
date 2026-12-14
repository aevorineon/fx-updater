package com.lxwise.updater;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** 更新事务准备与平台助手入口。先验证并解包，再启动独立助手，宿主退出后才允许替换安装目录。 */
final class Installer {
  private Installer() {}

  /**
   * 验证宿主目录、下载包摘要与镜像身份，在同一磁盘暂存新版并生成事务；失败只清理由本次调用创建的目录。
   *
   * @param release 已选中的目标发布资源
   * @param archive 下载完成且待再次校验的安装包
   * @param c 宿主配置
   * @return 本次事务目录，后续传给 launch
   * @throws Exception 校验、解压或事务准备失败
   */
  static Path prepare(Release release, Path archive, UpdateConfig c) throws Exception {
    if (c.root == null || c.executable == null)
      throw new IOException("Set app.root and app.executable for non-jpackage applications");
    Path target = c.root.toRealPath();
    if (target.getParent() == null
        || Files.isSymbolicLink(c.root)
        || !target.equals(c.root)
        || !c.executable.toRealPath().startsWith(target)
        || !c.executable.startsWith(c.root)) throw new IOException("Invalid application layout");
    String token = UUID.randomUUID().toString();
    Files.createDirectories(c.cache);
    Path job = Files.createDirectory(c.cache.resolve("install-" + token));
    Path staging = null;
    try {
      if (Files.size(archive) != release.size || !UpdateClient.hash(archive).equals(release.sha256))
        throw new IOException("Installation package verification failed");
      Properties p = new Properties();
      p.setProperty("timeout", Integer.toString(c.startupTimeoutSeconds));
      p.setProperty("id", c.appId);
      p.setProperty("version", release.version);
      p.setProperty("target", target.toString());
      p.setProperty("executable", c.executable.toString());
      p.setProperty("pid", Long.toString(ProcessHandle.current().pid()));
      p.setProperty("token", token);
      p.setProperty("type", release.type.id);
      p.setProperty("archive", archive.toAbsolutePath().toString());
      p.setProperty("job", job.toString());
      if (release.type == PackageType.APP_IMAGE) {
        if (!Files.isWritable(target.getParent()))
          throw new IOException(
              "Application parent is not writable; use a native installation package");
        staging = Files.createTempDirectory(target.getParent(), ".fx-update-");
        Path expanded = staging.resolve("expanded");
        Archives.extract(archive, expanded);
        Path image =
            release.archiveRoot.isBlank()
                ? expanded
                : Archives.contained(expanded, release.archiveRoot);
        Path entry =
            release.entry.isBlank()
                ? image.resolve(c.root.relativize(c.executable))
                : Archives.contained(image, release.entry);
        if (!Files.isRegularFile(entry)) throw new IOException("Archive missing executable");
        Properties metadata = new Properties();
        try (Reader in = Files.newBufferedReader(image.resolve("fx-release.properties"))) {
          metadata.load(in);
        }
        if (!c.appId.equals(metadata.getProperty("app.id"))
            || !release.version.equals(metadata.getProperty("version")))
          throw new IOException("Archive identity/version mismatch");
        if (!PlatformInfo.current().os.equals("windows")) entry.toFile().setExecutable(true, false);
        // Keep the configured launch path stable so existing shortcuts continue to work.
        if (!image.relativize(entry).equals(c.root.relativize(c.executable)))
          throw new IOException("Update changes executable layout");
        p.setProperty("preserve.count", Integer.toString(c.preservePaths.size()));
        for (int i = 0; i < c.preservePaths.size(); i++)
          p.setProperty("preserve." + i, c.preservePaths.get(i));
        p.setProperty("staged", image.toString());
        p.setProperty("staging", staging.toString());
      } else if (release.type != PackageType.DMG) {
        List<String> cmd = InstallPlan.command(release, archive, c);
        p.setProperty("argc", Integer.toString(cmd.size()));
        for (int i = 0; i < cmd.size(); i++) p.setProperty("arg." + i, cmd.get(i));
      }
      Path data = job.resolve("job.properties");
      try (Writer out = Files.newBufferedWriter(data)) {
        p.store(out, "FX Updater transaction");
      }
      return job;
    } catch (Exception failure) {
      // 只清理由本次 prepare 创建的目录；已下载的包保留，允许网络/文件错误后重试。
      for (Path owned : new Path[] {staging, job}) {
        if (owned == null) continue;
        try {
          Maintenance.delete(owned);
        } catch (IOException cleanup) {
          failure.addSuppressed(cleanup);
        }
      }
      throw failure;
    }
  }

  /**
   * 复制当前平台脚本并编码参数，在缓存目录启动独立助手；最长等待十秒就绪，调用方应在后台线程执行。
   *
   * @param job prepare 返回的事务目录
   * @return 已确认就绪的独立安装助手进程
   * @throws IOException 脚本缺失、启动失败、取消或握手超时
   */
  static Process launch(Path job) throws IOException {
    String os = PlatformInfo.current().os;
    String resource = os.equals("windows") ? "install.ps1" : "install.sh";
    Path script = job.resolve(resource);
    try (InputStream in = Installer.class.getResourceAsStream("/com/lxwise/updater/" + resource)) {
      if (in == null) throw new IOException("Missing installation helper");
      Files.copy(in, script, StandardCopyOption.REPLACE_EXISTING);
    }
    // Helpers read a UTF-8 argument file (one base64 field per line), not Java properties escaping.
    Properties p = new Properties();
    try (Reader in = Files.newBufferedReader(job.resolve("job.properties"))) {
      p.load(in);
    }
    List<String> lines = new ArrayList<>();
    for (String key : new TreeSet<>(p.stringPropertyNames()))
      lines.add(
          key
              + "="
              + Base64.getEncoder()
                  .encodeToString(p.getProperty(key).getBytes(StandardCharsets.UTF_8)));
    Files.write(job.resolve("args.txt"), lines, StandardCharsets.UTF_8);
    List<String> command =
        os.equals("windows")
            ? List.of(
                "powershell.exe",
                "-NoProfile",
                "-ExecutionPolicy",
                "Bypass",
                "-WindowStyle",
                "Hidden",
                "-File",
                script.toString(),
                job.toString())
            : List.of("/bin/sh", script.toString(), job.toString());
    for (String marker : List.of("helper-ready", "ready", "failed"))
      Files.deleteIfExists(job.resolve(marker));
    Process helper =
        new ProcessBuilder(command)
            .directory(job.toFile())
            .redirectErrorStream(true)
            .redirectOutput(job.resolve("install.log").toFile())
            .start();
    Path ready = job.resolve("helper-ready");
    for (int i = 0; i < 100; i++) {
      if (Files.exists(ready)) return helper;
      if (!helper.isAlive())
        throw new IOException("Installation helper failed; see " + job.resolve("install.log"));
      try {
        Thread.sleep(100);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        helper.destroy();
        throw new InterruptedIOException("Installation cancelled");
      }
    }
    helper.destroy();
    throw new IOException("Installation helper did not become ready");
  }

  /**
   * 由新版 init 调用：核对环境变量指定的缓存事务、应用身份、版本和安装位置后写启动回执。
   *
   * @param c 新版实际运行时的宿主配置
   * @throws IOException 事务路径、应用身份、版本、位置不匹配或回执写入失败
   */
  static void acknowledge(UpdateConfig c) throws IOException {
    String jobValue = System.getenv("FX_UPDATER_JOB");
    if (jobValue == null) return;
    Path job = Paths.get(jobValue).toAbsolutePath().normalize();
    if (!c.cache.equals(job.getParent())
        || Files.isSymbolicLink(job)
        || !job.getFileName().toString().matches("install-[a-f0-9-]{36}"))
      throw new IOException("Invalid startup receipt path");
    Properties p = new Properties();
    try (Reader in = Files.newBufferedReader(job.resolve("job.properties"))) {
      p.load(in);
    }
    if (!c.appId.equals(p.getProperty("id"))
        || !c.version.equals(p.getProperty("version"))
        || c.root == null
        || !c.root.toString().equals(p.getProperty("target"))
        || c.executable == null
        || !c.executable.toString().equals(p.getProperty("executable")))
      throw new IOException("Unexpected updated application version");
    Files.writeString(job.resolve("ready"), c.version, StandardCharsets.UTF_8);
  }
}
