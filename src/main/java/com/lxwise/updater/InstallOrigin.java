package com.lxwise.updater;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** 识别当前应用由何种包安装。显式配置优先于标记文件、Linux 包管理器检测，无法识别时使用便携镜像。 */
final class InstallOrigin {
  /** 配置 > fx-install.properties > Linux 包归属 > app-image；不按安装包列表猜测安装来源。 */
  static PackageType detect(UpdateConfig c, PlatformInfo os) {
    if (c.type != null) return c.type;
    // Native packaging tools can write this marker before signing the application.
    if (c.root != null) {
      Path marker = c.root.resolve("fx-install.properties");
      if (Files.isRegularFile(marker)) {
        try (java.io.Reader r = Files.newBufferedReader(marker)) {
          Properties p = new Properties();
          p.load(r);
          return PackageType.of(p.getProperty("type"));
        } catch (Exception e) {
          throw new IllegalArgumentException("Invalid fx-install.properties", e);
        }
      }
    }
    if (c.executable != null && os.os.equals("linux")) {
      if (owns("dpkg-query", "-S", c.executable.toString())) return PackageType.DEB;
      if (owns("rpm", "-qf", c.executable.toString())) return PackageType.RPM;
    }
    return PackageType.APP_IMAGE;
  }

  /** 限时查询系统包归属，命令不存在或无匹配返回 false，禁止工具输出阻塞进程。 */
  private static boolean owns(String... args) {
    Process p = null;
    try {
      p =
          new ProcessBuilder(args)
              .redirectOutput(ProcessBuilder.Redirect.DISCARD)
              .redirectError(ProcessBuilder.Redirect.DISCARD)
              .start();
      if (!p.waitFor(3, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return false;
      }
      return p.exitValue() == 0;
    } catch (InterruptedException e) {
      if (p != null) p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new java.util.concurrent.CancellationException("Package detection cancelled");
    } catch (java.io.IOException e) {
      return false;
    }
  }
}
