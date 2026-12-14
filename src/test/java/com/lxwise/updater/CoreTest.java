package com.lxwise.updater;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** 核心契约回归：版本、平台匹配、安全路径、事务清理与可复制的配置示例。测试不启动业务服务器。 */
class CoreTest {
  /** 每项测试独立的文件系统沙箱。 */
  @TempDir Path temp;

  /** 仅清理宿主已退出且从未启动助手的准备任务，保留下载缓存和仍可能安装的镜像。 */
  @Test
  void abandonedPreparationIsReclaimedOnlyAfterItsHostExits() throws Exception {
    Path root = Files.createDirectory(temp.resolve("app"));
    Path cache = Files.createDirectory(temp.resolve("cache"));
    Path job = Files.createDirectory(cache.resolve("install-" + UUID.randomUUID()));
    Path stage = Files.createDirectory(temp.resolve(".fx-update-owned"));
    Path archive = Files.writeString(cache.resolve("resource.zip"), "cached package");
    Properties p = new Properties();
    p.setProperty("id", "test.app");
    p.setProperty("target", root.toString());
    p.setProperty("staging", stage.toString());
    p.setProperty("archive", archive.toString());
    p.setProperty("pid", Long.toString(ProcessHandle.current().pid()));
    try (Writer out = Files.newBufferedWriter(job.resolve("job.properties"))) {
      p.store(out, "");
    }
    UpdateConfig c =
        UpdateConfig.builder()
            .appId("test.app")
            .version("1.0.0")
            .source("https://example.com")
            .root(root)
            .cache(cache)
            .build();
    Maintenance.run(c);
    assertTrue(Files.exists(stage), "A live host may still install this prepared image");
    p.setProperty("pid", "2147483647");
    try (Writer out = Files.newBufferedWriter(job.resolve("job.properties"))) {
      p.store(out, "");
    }
    Maintenance.run(c);
    assertFalse(Files.exists(job));
    assertFalse(Files.exists(stage));
    assertTrue(Files.exists(archive), "Verified downloads remain reusable");
    assertTrue(Files.exists(root));
  }

  /** 逐个加载随仓库发布的客户端模板，防止文档中的配置键与代码脱节。 */
  @Test
  void shippedClientTemplatesUseRecognizedConfiguration() throws Exception {
    int count = 0;
    try (java.util.stream.Stream<Path> paths = Files.walk(Path.of("examples"))) {
      for (Path file :
          (Iterable<Path>)
              paths
                      .filter(Files::isRegularFile)
                      .filter(p -> !p.toString().replace('\\', '/').contains("/target/"))
                      .filter(
                          p ->
                              p.getFileName().toString().equals("fx-updater.properties")
                                  || p.getParent().getFileName().toString().equals("native"))
                  ::iterator) {
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file)) {
          p.load(in);
        }
        if ("${project.version}".equals(p.getProperty("app.version")))
          p.setProperty("app.version", "2.0.0");
        UpdateConfig config = UpdateConfig.load(p);
        assertEquals("desk-notes", config.appId, file.toString());
        assertTrue(config.manifestUri().isAbsolute(), file.toString());
        count++;
      }
    }
    assertEquals(10, count);
  }

  /** 用独立字节夹具生成整份多平台清单，再按每个平台/格式解析并复核真实大小与摘要。 */
  @Test
  void multiPlatformDraftGeneratesVerifiablePackages() throws Exception {
    Path draft = Path.of("examples/release-draft.properties");
    Properties p = new Properties();
    try (Reader in = Files.newBufferedReader(draft)) {
      p.load(in);
    }
    Path assets = Files.createDirectory(temp.resolve("assets"));
    int count = 0;
    for (String key : p.stringPropertyNames())
      if (key.endsWith(".file")) {
        // 这是清单生成单元测试的字节夹具，不冒充可以安装的系统包。
        Files.writeString(assets.resolve(p.getProperty(key)), "manifest-test-fixture:" + key);
        count++;
      }
    Path output = temp.resolve("update.properties");
    ReleaseTool.manifest(draft, assets, output);
    byte[] bytes = Files.readAllBytes(output);
    for (String key : p.stringPropertyNames())
      if (key.endsWith(".file")) {
        String[] parts = key.split("\\.");
        int dash = parts[0].indexOf('-');
        UpdateConfig c =
            UpdateConfig.builder()
                .appId("desk-notes")
                .version("2.0.0")
                .source("https://example.com/update.properties")
                .packageType(PackageType.of(parts[1]))
                .build();
        Release r =
            UpdateClient.parse(
                bytes,
                c.manifestUri(),
                c,
                new PlatformInfo(parts[0].substring(0, dash), parts[0].substring(dash + 1)));
        Path asset = assets.resolve(p.getProperty(key));
        assertEquals(Files.size(asset), r.size);
        assertEquals(UpdateClient.hash(asset), r.sha256);
        assertEquals("1.1.0", r.version);
        assertTrue(r.notes.contains("\n"));
      }
    assertEquals(16, count);
  }

  /** 发布错误应提前暴露，而非生成空清单或以数组越界结束。 */
  @Test
  void publisherRejectsEmptyDraftAndInvalidCommandArguments() throws Exception {
    Path draft =
        Files.writeString(temp.resolve("empty.properties"), "app.id=test.app\nversion=1.1.0\n");
    assertThrows(
        IOException.class,
        () -> ReleaseTool.manifest(draft, temp, temp.resolve("output.properties")));
    assertThrows(IllegalArgumentException.class, () -> ReleaseTool.main(new String[] {"image"}));
  }

  /** 验证配置文件与 Builder 的功能一致，并拒绝布尔值拼写错误。 */
  @Test
  void propertiesIncludeAllOperationalOptions() {
    Properties p = new Properties();
    p.setProperty("app.id", "test.app");
    p.setProperty("app.version", "1.0.0");
    p.setProperty("update.source", "https://example.com/update.properties");
    p.setProperty("update.automatic", "false");
    p.setProperty("update.startupTimeoutSeconds", "45");
    p.setProperty("update.cache", temp.resolve("downloads").toString());
    p.setProperty("update.preserve", " data , config/settings.json ");
    p.setProperty("installer.args.count", "2");
    p.setProperty("installer.args.0", "/S");
    p.setProperty("installer.args.1", "/D=C:\\Program Files\\Network Port Tools");
    UpdateConfig c = UpdateConfig.load(p);
    assertFalse(c.automatic);
    assertEquals(45, c.startupTimeoutSeconds);
    assertEquals(temp.resolve("downloads"), c.cache);
    assertEquals(List.of("data", "config/settings.json"), c.preservePaths);
    assertEquals(List.of("/S", "/D=C:\\Program Files\\Network Port Tools"), c.installerArgs);
    p.setProperty("update.allowHttp", "tru");
    assertThrows(IllegalArgumentException.class, () -> UpdateConfig.load(p));
  }

  /** 缺少镜像身份时拒绝安装，只清理本次临时目录，不能删除同级其他任务。 */
  @Test
  void unsuccessfulPreparationRemovesOnlyItsOwnTemporaryFiles() throws Exception {
    Path root = Files.createDirectory(temp.resolve("installed"));
    Path exe = Files.writeString(root.resolve("App.exe"), "old executable");
    Path unrelated = Files.createDirectory(temp.resolve(".fx-update-unrelated"));
    Path zip = temp.resolve("invalid.zip");
    try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
      out.putNextEntry(new ZipEntry("App.exe"));
      out.write("new executable".getBytes());
      out.closeEntry();
    }
    UpdateConfig c =
        UpdateConfig.builder()
            .appId("test.app")
            .version("1.0.0")
            .source("https://example.com/update.properties")
            .root(root)
            .executable(exe)
            .cache(temp.resolve("cache"))
            .build();
    Release r =
        new Release(
            "1.1.0",
            "",
            UpdateClient.hash(zip),
            URI.create("https://example.com/a.zip"),
            Files.size(zip),
            PackageType.APP_IMAGE,
            false,
            "App.exe",
            "");
    assertThrows(IOException.class, () -> Installer.prepare(r, zip, c));
    try (java.util.stream.Stream<Path> paths = Files.list(temp)) {
      assertEquals(
          List.of(unrelated),
          paths
              .filter(p -> p.getFileName().toString().startsWith(".fx-update-"))
              .collect(java.util.stream.Collectors.toList()));
    }
    try (java.util.stream.Stream<Path> paths = Files.list(c.cache)) {
      assertEquals(0, paths.count());
    }
    assertEquals("old executable", Files.readString(exe));
  }

  /** 损坏的 Properties 事务不能阻止其他成功任务清理；应用根目录始终保留。 */
  @Test
  void malformedCleanupJobDoesNotBlockOtherJobs() throws Exception {
    Path root = Files.createDirectory(temp.resolve("app"));
    Path cache = Files.createDirectory(temp.resolve("cache"));
    Path broken = Files.createDirectory(cache.resolve("install-" + UUID.randomUUID()));
    Files.writeString(broken.resolve("installed"), "1.1.0");
    Files.writeString(broken.resolve("job.properties"), "id=\\uZZZZ");
    String token = UUID.randomUUID().toString();
    Path job = Files.createDirectory(cache.resolve("install-" + token));
    Path backup = Files.createDirectory(root.resolveSibling("app.previous-" + token));
    Files.writeString(backup.resolve("old.txt"), "old version");
    Path archive = Files.writeString(cache.resolve("app.zip"), "download");
    Properties p = new Properties();
    p.setProperty("id", "test.app");
    p.setProperty("target", root.toString());
    p.setProperty("version", "1.1.0");
    p.setProperty("archive", archive.toString());
    try (Writer out = Files.newBufferedWriter(job.resolve("job.properties"))) {
      p.store(out, "");
    }
    Files.writeString(job.resolve("installed"), "1.1.0");
    UpdateConfig c =
        UpdateConfig.builder()
            .appId("test.app")
            .version("1.1.0")
            .source("https://example.com")
            .root(root)
            .cache(cache)
            .build();
    assertDoesNotThrow(() -> Maintenance.run(c));
    assertFalse(Files.exists(backup));
    assertFalse(Files.exists(archive));
    assertTrue(Files.isDirectory(root));
    assertTrue(Files.isDirectory(broken));
  }

  /** 覆盖数字段、预发布、构建元信息和前导零等 SemVer 边界。 */
  @Test
  void semanticVersions() {
    assertTrue(new Version("2.10.0").compareTo(new Version("2.9.9")) > 0);
    assertTrue(new Version("1.0.0-rc.10").compareTo(new Version("1.0.0-rc.2")) > 0);
    assertTrue(new Version("1.0.0").compareTo(new Version("1.0.0-rc")) > 0);
    assertEquals(0, new Version("1.0.0+build.1").compareTo(new Version("1.0.0+build.2")));
    assertThrows(IllegalArgumentException.class, () -> new Version("1.0.0-01"));
  }

  /** 验证平台别名归一化及未知架构不误选 x64。 */
  @Test
  void architectureAliases() {
    assertEquals("macos-arm64", PlatformInfo.detect("Darwin", "aarch64").key());
    assertEquals("windows-x64", PlatformInfo.detect("Windows 11", "amd64").key());
    assertEquals("linux-riscv64", PlatformInfo.detect("Linux", "riscv64").key());
  }

  /** 为当前用例生成独立缓存配置，禁止测试间共享下载/事务。 */
  UpdateConfig config(PackageType t) {
    return UpdateConfig.builder()
        .appId("test.app")
        .version("1.0.0")
        .source("https://example.com/update.properties")
        .packageType(t)
        .cache(temp.resolve("cache"))
        .build();
  }

  /** 七种格式逐一匹配平台，未知系统必须拒绝。 */
  @Test
  void allSevenFormatsSelectOnlyCompatiblePlatform() throws Exception {
    for (PackageType t : PackageType.values()) {
      String os =
          t == PackageType.RPM || t == PackageType.DEB
              ? "linux"
              : t == PackageType.PKG || t == PackageType.DMG ? "macos" : "windows";
      String data =
          "app.id=test.app\nversion=1.1.0\n"
              + os
              + "-x64."
              + t.id
              + ".file=app."
              + t.id
              + "\n"
              + os
              + "-x64."
              + t.id
              + ".size=123\n"
              + os
              + "-x64."
              + t.id
              + ".sha256="
              + "a".repeat(64)
              + "\n";
      Release r =
          UpdateClient.parse(
              data.getBytes(),
              URI.create("https://example.com/update.properties"),
              config(t),
              new PlatformInfo(os, "x64"));
      assertEquals(t, r.type);
      assertEquals("https://example.com/app." + t.id, r.url.toString());
      assertThrows(
          IOException.class,
          () ->
              UpdateClient.parse(
                  data.getBytes(),
                  URI.create("https://example.com/update.properties"),
                  config(t),
                  new PlatformInfo("unknown", "x64")));
    }
  }

  /** GitHub 相对附件固定到清单版本，避免下载期间 latest 改变。 */
  @Test
  void githubPinsAssetVersion() throws Exception {
    UpdateConfig c =
        UpdateConfig.builder()
            .appId("test.app")
            .version("1.0.0")
            .source("github:owner/repo")
            .build();
    String data =
        "app.id=test.app\nversion=1.1.0\nwindows-x64.app-image.file=app.zip\nwindows-x64.app-image.size=1\nwindows-x64.app-image.sha256="
            + "a".repeat(64);
    Release r =
        UpdateClient.parse(data.getBytes(), c.manifestUri(), c, new PlatformInfo("windows", "x64"));
    assertEquals(
        "https://github.com/owner/repo/releases/download/v1.1.0/app.zip", r.url.toString());
  }

  /** 即使清单来自可访问地址，应用 ID 不匹配仍拒绝。 */
  @Test
  void identityMismatchRejected() {
    String data = "app.id=other\nversion=1.1.0";
    assertThrows(
        IOException.class,
        () ->
            UpdateClient.parse(
                data.getBytes(),
                URI.create("https://example.com/update.properties"),
                config(null),
                new PlatformInfo("windows", "x64")));
  }

  /** 验证 ZIP 的父目录越界、驱动器路径和反斜线路径均拒绝。 */
  @Test
  void unsafeZipRejected() throws Exception {
    for (String name : List.of("../escape", "C:/escape", "dir\\escape")) {
      Path zip = temp.resolve(UUID.randomUUID() + ".zip");
      try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
        out.putNextEntry(new ZipEntry(name));
        out.write(1);
        out.closeEntry();
      }
      assertThrows(
          IOException.class,
          () -> Archives.extract(zip, temp.resolve(UUID.randomUUID().toString())));
    }
  }

  /** 发布工具与解压器回环，确认完整镜像内容和身份文件保留。 */
  @Test
  void imageRoundTripAndCleanupOwnership() throws Exception {
    Path image = Files.createDirectories(temp.resolve("image"));
    Files.writeString(image.resolve("app.exe"), "test");
    Path zip = temp.resolve("app.zip");
    ReleaseTool.image(image, "test.app", "1.1.0", zip);
    Path expanded = temp.resolve("expanded");
    Archives.extract(zip, expanded);
    assertEquals("test", Files.readString(expanded.resolve("image/app.exe")));
    assertTrue(Files.exists(expanded.resolve("image/fx-release.properties")));
  }

  /** 缓存不能随安装目录一同替换或删除。 */
  @Test
  void cacheCannotBeInsideApplication() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            UpdateConfig.builder()
                .appId("test.app")
                .version("1.0.0")
                .source("https://example.com")
                .root(temp)
                .cache(temp.resolve("cache"))
                .build());
  }

  /** 带空格路径必须保持为单个参数，PKG 使用可返回真实状态的系统命令。 */
  @Test
  void nativeArgumentsRemainSeparate() {
    Release r =
        new Release(
            "1.1.0", "", "", URI.create("https://example.com"), 1, PackageType.MSI, false, "", "");
    List<String> cmd =
        InstallPlan.command(r, Path.of("C:/app files/test.msi"), config(PackageType.MSI));
    assertEquals("C:/app files/test.msi", cmd.get(2).replace('\\', '/'));
    Release pkg =
        new Release(
            "1.1.0", "", "", URI.create("https://example.com"), 1, PackageType.PKG, false, "", "");
    List<String> pkgCmd =
        InstallPlan.command(pkg, Path.of("/tmp/app installer.pkg"), config(PackageType.PKG));
    assertEquals("/usr/bin/osascript", pkgCmd.get(0));
    assertTrue(pkgCmd.get(2).contains("with administrator privileges"));
    assertEquals("/tmp/app installer.pkg", pkgCmd.get(3).replace('\\', '/'));
  }

  /** 需要系统重启的任务只能由实际新版本确认和清理。 */
  @Test
  void rebootCleanupRequiresMatchingApplicationVersion() throws Exception {
    Path root = Files.createDirectories(temp.resolve("app")),
        cache = Files.createDirectory(temp.resolve("cache"));
    String token = UUID.randomUUID().toString();
    Path job = Files.createDirectory(cache.resolve("install-" + token));
    Path resource = cache.resolve("resource.msi");
    Files.writeString(resource, "installer");
    Properties p = new Properties();
    p.setProperty("id", "test.app");
    p.setProperty("target", root.toString());
    p.setProperty("version", "1.1.0");
    p.setProperty("archive", resource.toString());
    try (Writer w = Files.newBufferedWriter(job.resolve("job.properties"))) {
      p.store(w, "");
    }
    Files.writeString(job.resolve("reboot-required"), "3010");
    UpdateConfig old =
        UpdateConfig.builder()
            .appId("test.app")
            .version("1.0.0")
            .source("https://example.com")
            .root(root)
            .cache(cache)
            .build();
    Maintenance.run(old);
    assertTrue(Files.exists(resource));
    UpdateConfig next =
        UpdateConfig.builder()
            .appId("test.app")
            .version("1.1.0")
            .source("https://example.com")
            .root(root)
            .cache(cache)
            .build();
    Maintenance.run(next);
    assertFalse(Files.exists(resource));
    assertEquals("1.1.0", Files.readString(job.resolve("installed")));
  }

  /** 非法超时配置不能进入安装阶段。 */
  @Test
  void startupTimeoutIsBounded() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            UpdateConfig.builder()
                .appId("test.app")
                .version("1.0.0")
                .source("https://example.com")
                .startupTimeoutSeconds(0)
                .build());
  }
}
