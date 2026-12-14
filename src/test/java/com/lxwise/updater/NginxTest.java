package com.lxwise.updater;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** 真实 HTTP 与 Windows 进程安装回归；HTTP 服务只使用本地 Nginx。 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NginxTest {
  @TempDir static Path temp;
  private Process nginx;
  private Path web, prefix;
  private String url;
  private Path nginxExe;

  /** 只启动本测试专用的随机端口 Nginx，不修改或复用用户现有服务器配置。 */
  @BeforeAll
  void start() throws Exception {
    String home = System.getProperty("nginx.home");
    Assumptions.assumeTrue(home != null, "Set -Dnginx.home to run local Nginx integration tests");
    nginxExe = Path.of(home, PlatformInfo.current().os.equals("windows") ? "nginx.exe" : "nginx");
    assertTrue(Files.isRegularFile(nginxExe));
    prefix = Files.createDirectories(temp.resolve("nginx"));
    web = Files.createDirectories(prefix.resolve("html"));
    Files.createDirectories(prefix.resolve("logs"));
    Files.createDirectories(prefix.resolve("temp"));
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort();
    }
    url = "http://127.0.0.1:" + port + "/";
    Files.writeString(
        prefix.resolve("nginx.conf"),
        "daemon off;\nworker_processes 1;\nerror_log logs/error.log;\npid logs/nginx.pid;\nevents { worker_connections 64; }\nhttp { access_log off; server { listen 127.0.0.1:"
            + port
            + "; location / { root \""
            + web.toString().replace('\\', '/')
            + "\"; } location = /slow.zip { root \""
            + web.toString().replace('\\', '/')
            + "\"; limit_rate 1; } } }");
    nginx =
        new ProcessBuilder(
                nginxExe.toString(),
                "-p",
                prefix.toString().replace('\\', '/') + "/",
                "-c",
                "nginx.conf")
            .redirectErrorStream(true)
            .redirectOutput(prefix.resolve("console.log").toFile())
            .start();
    for (int i = 0; i < 100; i++) {
      try (Socket s = new Socket("127.0.0.1", port)) {
        return;
      } catch (IOException e) {
        Thread.sleep(100);
      }
    }
    throw new IOException(
        "Nginx did not start: " + Files.readString(prefix.resolve("console.log")));
  }

  /** 仅关闭本测试启动的前缀实例，测试失败也回收进程。 */
  @AfterAll
  void stop() throws Exception {
    if (nginx != null) {
      Process quit =
          new ProcessBuilder(
                  nginxExe.toString(),
                  "-p",
                  prefix.toString().replace('\\', '/') + "/",
                  "-c",
                  "nginx.conf",
                  "-s",
                  "quit")
              .start();
      quit.waitFor(5, TimeUnit.SECONDS);
      nginx.waitFor(5, TimeUnit.SECONDS);
      nginx.destroyForcibly();
    }
  }

  /** 为安装夹具创建独立根目录/缓存与显式允许本地 HTTP 的配置。 */
  UpdateConfig config(Path root, Path cache, String version) {
    return UpdateConfig.builder()
        .appId("test.app")
        .version(version)
        .source(url + "update.properties")
        .root(root)
        .executable(root.resolve("App.exe"))
        .cache(cache)
        .allowHttp(true)
        .build();
  }

  /** 发布真实文件的字节数和摘要，客户端通过 Nginx 读取清单与包。 */
  void publish(Path zip, String root) throws Exception {
    String key = PlatformInfo.current().key() + ".app-image.";
    Files.writeString(
        web.resolve("update.properties"),
        "app.id=test.app\nversion=1.1.0\nnotes=Test release\n"
            + key
            + "file="
            + zip.getFileName()
            + "\n"
            + key
            + "size="
            + Files.size(zip)
            + "\n"
            + key
            + "sha256="
            + UpdateClient.hash(zip)
            + "\n"
            + key
            + "root="
            + root
            + "\n"
            + key
            + "entry=App.exe\n");
  }

  /** Nginx 每秒只发送一个字节，验证响应头返回后停滞的响应体也会超时，不永久卡住更新。 */
  @Test
  void stalledResponseBodyTimesOutInsteadOfHanging() throws Exception {
    Path zip = web.resolve("slow.zip");
    Files.writeString(zip, "an intentionally throttled test fixture");
    publish(zip, "image");
    UpdateConfig c = config(temp.resolve("slow-app"), temp.resolve("slow-cache"), "1.0.0");
    Release r = new UpdateClient(c).check().orElseThrow();
    UpdateClient client = new UpdateClient(c, java.time.Duration.ofMillis(250));
    assertTimeoutPreemptively(
        java.time.Duration.ofSeconds(12),
        () -> {
          IOException failure = assertThrows(IOException.class, () -> client.download(r, n -> {}));
          assertTrue(failure.getMessage().contains("idle timeout"), failure.toString());
        });
  }

  /** 服务器附件已移除时，仍能从完整且摘要正确的分片恢复。 */
  @Test
  void completePartCanBeRecoveredWithoutRedownload() throws Exception {
    Path zip = web.resolve("completed.zip");
    Files.writeString(zip, "already downloaded in the previous session");
    publish(zip, "image");
    UpdateConfig c = config(temp.resolve("app-complete"), temp.resolve("cache-complete"), "1.0.0");
    UpdateClient client = new UpdateClient(c);
    Release r = client.check().orElseThrow();
    Files.createDirectories(c.cache);
    Files.copy(zip, c.cache.resolve(r.sha256 + ".part"));
    Files.delete(zip);
    assertEquals(r.sha256, UpdateClient.hash(client.download(r, n -> {})));
  }

  /** 同版清单即使没有该平台包也应视为无需更新，而非匹配错误。 */
  @Test
  void currentReleaseDoesNotRequirePlatformAssets() throws Exception {
    Files.writeString(web.resolve("update.properties"), "app.id=test.app\nversion=1.0.0\n");
    assertTrue(
        new UpdateClient(
                config(temp.resolve("current-app"), temp.resolve("current-cache"), "1.0.0"))
            .check()
            .isEmpty());
  }

  /** 先从真实 Nginx Range 续传，再篡改服务器资源，确认完整性失败拒绝返回文件。 */
  @Test
  void realDownloadResumeAndCorruption() throws Exception {
    Path zip = web.resolve("resume.zip");
    byte[] data = new byte[1024 * 1024];
    new Random(7).nextBytes(data);
    Files.write(zip, data);
    publish(zip, "image");
    UpdateConfig c = config(temp.resolve("app-resume"), temp.resolve("cache-resume"), "1.0.0");
    UpdateClient client = new UpdateClient(c);
    Release r = client.check().orElseThrow();
    Files.createDirectories(c.cache);
    Files.write(c.cache.resolve(r.sha256 + ".part"), Arrays.copyOf(data, 12345));
    Path downloaded = client.download(r, n -> {});
    assertArrayEquals(data, Files.readAllBytes(downloaded));
    Files.delete(downloaded);
    Files.write(zip, new byte[data.length]);
    assertThrows(IOException.class, () -> client.download(r, n -> {}));
  }

  /** 验证正确 RSA 签名可读取、签名后的清单被修改则拒绝。 */
  @Test
  void signedManifestRejectsTampering() throws Exception {
    Path keys = Files.createDirectory(temp.resolve("keys"));
    ReleaseTool.main(new String[] {"keys", keys.toString()});
    Path zip = web.resolve("signed.zip");
    Files.writeString(zip, "signed resource");
    publish(zip, "image");
    ReleaseTool.main(
        new String[] {
          "sign",
          web.resolve("update.properties").toString(),
          keys.resolve("private.key").toString()
        });
    UpdateConfig c =
        UpdateConfig.builder()
            .appId("test.app")
            .version("1.0.0")
            .source(url + "update.properties")
            .allowHttp(true)
            .publicKey(Files.readString(keys.resolve("public.key")))
            .build();
    assertTrue(new UpdateClient(c).check().isPresent());
    Files.writeString(
        web.resolve("update.properties"), "\nnotes=tampered", StandardOpenOption.APPEND);
    assertThrows(IOException.class, () -> new UpdateClient(c).check());
  }

  /** 用 Windows 自带 C# 编译器创建轻量进程夹具，测试真实进程退出/重启而非 mock 安装。 */
  Path compile(String code, Path output) throws Exception {
    Path source = output.resolveSibling(output.getFileName() + ".cs");
    Files.writeString(source, code);
    Path csc =
        Path.of(System.getenv("WINDIR"), "Microsoft.NET", "Framework64", "v4.0.30319", "csc.exe");
    Process p =
        new ProcessBuilder(
                csc.toString(), "/nologo", "/target:winexe", "/out:" + output, source.toString())
            .redirectErrorStream(true)
            .redirectOutput(output.resolveSibling("compile.log").toFile())
            .start();
    assertTrue(p.waitFor(20, TimeUnit.SECONDS));
    assertEquals(
        0,
        p.exitValue(),
        () -> {
          try {
            return Files.readString(output.resolveSibling("compile.log"));
          } catch (IOException e) {
            return e.toString();
          }
        });
    return output;
  }

  /** 覆盖成功升级：旧进程退出、目录切换、新版回执、用户数据保留和旧备份删除。 */
  @Test
  void windowsReplaceRestartReceiptAndCleanup() throws Exception {
    installation(false);
  }

  /** 新版立即退出且无回执时，恢复旧 EXE 并重新启动。 */
  @Test
  void windowsFailedStartupRestoresOldApplication() throws Exception {
    installation(true);
  }

  /** 模拟 jpackage 外层进程与子 JVM，超时回滚必须同时终止本次启动的镜像内子进程。 */
  @Test
  void windowsStartupTimeoutTerminatesOwnedProcessTree() throws Exception {
    installation(true, true);
  }

  /** 真实执行 EXE 夹具，确认等待安装完成并保留空格、引号和尾部反斜线参数。 */
  @Test
  void nativeExeWaitsAndPreservesArgumentBoundaries() throws Exception {
    nativeInstallation(true);
  }

  /** 原生安装成功但新版未确认启动时，结束该进程，不再无条件启动第二个实例。 */
  @Test
  void nativeStartupTimeoutDoesNotStartDuplicateApplication() throws Exception {
    nativeInstallation(false);
  }

  /** 用真实独立安装器覆盖成功回执和启动超时两条路径。 */
  private void nativeInstallation(boolean acknowledge) throws Exception {
    Assumptions.assumeTrue(PlatformInfo.current().os.equals("windows"));
    Path fixture =
        Files.createDirectory(temp.resolve(acknowledge ? "native-exe" : "native-timeout"));
    Path root = Files.createDirectory(fixture.resolve("app"));
    Path cache = fixture.resolve("cache");
    Path marker = fixture.resolve("argument result.txt");
    compile(
        "using System;using System.IO;using System.Threading;class App{static void Main(){string j=Environment.GetEnvironmentVariable(\"FX_UPDATER_JOB\");if(j==null){Thread.Sleep(60000);return;}"
            + (acknowledge ? "File.WriteAllText(Path.Combine(j,\"ready\"),\"1.1.0\");" : "")
            + "while(!File.Exists(Path.Combine(j,\"stop\")))Thread.Sleep(100);}}",
        root.resolve("App.exe"));
    Path exe =
        compile(
            "using System.IO;using System.Threading;class Setup{static void Main(string[] args){Thread.Sleep(300);File.WriteAllText(args[0],args[1]);}}",
            web.resolve("setup.exe"));
    String expected = "spaces and \"quotes\" with trailing slash\\";
    UpdateConfig c =
        UpdateConfig.builder()
            .appId("test.app")
            .version("1.0.0")
            .source(url + "update.properties")
            .root(root)
            .executable(root.resolve("App.exe"))
            .cache(cache)
            .allowHttp(true)
            .packageType(PackageType.EXE)
            .installerArguments(marker.toString(), expected)
            .build();
    String key = PlatformInfo.current().key() + ".exe.";
    Files.writeString(
        web.resolve("update.properties"),
        "app.id=test.app\nversion=1.1.0\n"
            + key
            + "file=setup.exe\n"
            + key
            + "size="
            + Files.size(exe)
            + "\n"
            + key
            + "sha256="
            + UpdateClient.hash(exe));
    UpdateClient client = new UpdateClient(c);
    Release r = client.check().orElseThrow();
    Path file = client.download(r, n -> {});
    Process old = new ProcessBuilder(root.resolve("App.exe").toString()).start();
    Path job = null;
    Process helper = null;
    try {
      job = Installer.prepare(r, file, c);
      Properties props = new Properties();
      try (Reader in = Files.newBufferedReader(job.resolve("job.properties"))) {
        props.load(in);
      }
      props.setProperty("pid", Long.toString(old.pid()));
      props.setProperty("timeout", acknowledge ? "10" : "5");
      try (Writer out = Files.newBufferedWriter(job.resolve("job.properties"))) {
        props.store(out, "");
      }
      helper = Installer.launch(job);
      old.destroyForcibly();
      old.waitFor();
      assertTrue(helper.waitFor(25, TimeUnit.SECONDS));
      assertTrue(
          Files.exists(job.resolve(acknowledge ? "installed" : "failed")),
          new String(
              Files.readAllBytes(job.resolve("install.log")),
              java.nio.charset.StandardCharsets.UTF_8));
      assertEquals(expected, Files.readString(marker));
      if (!acknowledge) {
        assertFalse(
            Files.exists(job.resolve("rollback.pid")),
            "Native startup timeout must not start another copy");
        long child = Long.parseLong(Files.readString(job.resolve("child.pid")));
        assertFalse(
            ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false),
            "Unacknowledged native app must stop");
      }
    } finally {
      old.destroyForcibly();
      if (job != null) {
        Files.writeString(job.resolve("stop"), "");
        Path pid = job.resolve("child.pid");
        if (Files.exists(pid)) {
          ProcessHandle.of(Long.parseLong(Files.readString(pid)))
              .ifPresent(
                  h -> {
                    h.destroyForcibly();
                    try {
                      h.onExit().get(5, TimeUnit.SECONDS);
                    } catch (Exception ignored) {
                    }
                  });
        }
      }
      if (helper != null) helper.destroyForcibly();
      Thread.sleep(300);
    }
  }

  /** 常规成功/失败用例入口，复用包含子进程挂起场景的安装验证流程。 */
  void installation(boolean fail) throws Exception {
    installation(fail, false);
  }

  /** 每例只操作自己的临时安装目录，并在 finally 回收记录的进程，避免污染后续测试。 */
  void installation(boolean fail, boolean hang) throws Exception {
    Assumptions.assumeTrue(PlatformInfo.current().os.equals("windows"));
    Path fixture =
        Files.createDirectory(temp.resolve(fail ? (hang ? "hung-child" : "failure") : "success"));
    Path root = Files.createDirectory(fixture.resolve("应用 with spaces"));
    Files.createDirectories(root.resolve("data"));
    Files.writeString(root.resolve("data/user.txt"), "keep my data");
    Path image = Files.createDirectory(fixture.resolve("new-image"));
    Path cache = fixture.resolve("cache");
    compile(
        "using System;using System.Threading;class App{static void Main(){Thread.Sleep(60000);}}",
        root.resolve("App.exe"));
    String body =
        fail
            ? "return;"
            : "string j=Environment.GetEnvironmentVariable(\"FX_UPDATER_JOB\");File.WriteAllText(Path.Combine(j,\"ready\"),\"1.1.0\");while(!File.Exists(Path.Combine(j,\"stop\")))Thread.Sleep(100);";
    if (hang)
      body =
          "if(Environment.GetCommandLineArgs().Length>1){string j=Environment.GetEnvironmentVariable(\"FX_UPDATER_JOB\");File.WriteAllText(Path.Combine(j,\"descendant.pid\"),System.Diagnostics.Process.GetCurrentProcess().Id.ToString());Thread.Sleep(60000);return;}var psi=new System.Diagnostics.ProcessStartInfo(Environment.GetCommandLineArgs()[0],\"child\");psi.UseShellExecute=false;var descendant=System.Diagnostics.Process.Start(psi);descendant.WaitForExit();";
    compile(
        "using System;using System.IO;using System.Threading;class App{static void Main(){"
            + body
            + "}}",
        image.resolve("App.exe"));
    Path zip = web.resolve(fail ? (hang ? "hang.zip" : "fail.zip") : "success.zip");
    ReleaseTool.image(image, "test.app", "1.1.0", zip);
    publish(zip, "new-image");
    UpdateConfig c = config(root, cache, "1.0.0");
    UpdateClient client = new UpdateClient(c);
    Release r = client.check().orElseThrow();
    Path download = client.download(r, n -> {});
    String oldHash = UpdateClient.hash(root.resolve("App.exe"));
    Process old =
        new ProcessBuilder(root.resolve("App.exe").toString()).directory(fixture.toFile()).start();
    Path job = null;
    Process helper = null;
    try {
      job = Installer.prepare(r, download, c);
      Properties p = new Properties();
      try (Reader in = Files.newBufferedReader(job.resolve("job.properties"))) {
        p.load(in);
      }
      p.setProperty("pid", Long.toString(old.pid()));
      p.setProperty("timeout", "5");
      try (Writer out = Files.newBufferedWriter(job.resolve("job.properties"))) {
        p.store(out, "");
      }
      helper = Installer.launch(job);
      old.destroy();
      old.waitFor(5, TimeUnit.SECONDS);
      Path result = job.resolve(fail ? "failed" : "installed");
      for (int i = 0; i < 300 && !Files.exists(result); i++) Thread.sleep(100);
      helper.waitFor(5, TimeUnit.SECONDS);
      assertTrue(
          Files.exists(result),
          "Expected result; log: "
              + (Files.exists(job.resolve("install.log"))
                  ? new String(
                      Files.readAllBytes(job.resolve("install.log")),
                      java.nio.charset.StandardCharsets.UTF_8)
                  : "missing"));
      if (!fail) {
        assertEquals("1.1.0", Files.readString(job.resolve("installed")));
        assertEquals("keep my data", Files.readString(root.resolve("data/user.txt")));
        Maintenance.run(config(root, cache, "1.1.0"));
        assertFalse(
            Files.exists(
                root.resolveSibling(root.getFileName() + ".previous-" + p.getProperty("token"))));
        assertTrue(Files.isRegularFile(root.resolve("App.exe")));
        Files.writeString(job.resolve("stop"), "");
      } else {
        for (int i = 0; i < 100 && !Files.exists(root.resolve("App.exe")); i++) Thread.sleep(100);
        assertEquals(oldHash, UpdateClient.hash(root.resolve("App.exe")));
        if (hang) {
          long nested = Long.parseLong(Files.readString(job.resolve("descendant.pid")));
          assertFalse(
              ProcessHandle.of(nested).map(ProcessHandle::isAlive).orElse(false),
              "Failed new application's child JVM must not survive rollback");
        }
      }
    } finally {
      old.destroyForcibly();
      if (job != null) Files.writeString(job.resolve("stop"), "");
      if (job != null) {
        for (String pidFile : List.of("child.pid", "rollback.pid", "descendant.pid")) {
          Path f = job.resolve(pidFile);
          if (Files.exists(f)) {
            long pid = Long.parseLong(Files.readString(f));
            ProcessHandle.of(pid)
                .ifPresent(
                    h -> {
                      h.destroyForcibly();
                      try {
                        h.onExit().get(5, TimeUnit.SECONDS);
                      } catch (Exception ignored) {
                      }
                    });
          }
        }
      }
      ProcessHandle.allProcesses()
          .filter(
              h ->
                  h.info()
                      .command()
                      .map(x -> x.equalsIgnoreCase(root.resolve("App.exe").toString()))
                      .orElse(false))
          .forEach(
              h -> {
                h.destroyForcibly();
                try {
                  h.onExit().get(5, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
              });
      if (helper != null) {
        helper.waitFor(5, TimeUnit.SECONDS);
        helper.destroyForcibly();
      }
      Thread.sleep(300);
    }
  }
}
