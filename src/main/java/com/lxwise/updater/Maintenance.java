package com.lxwise.updater;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** 启动后的事务清理器。只有新版确认启动成功，才允许删除旧目录和下载包。 失败任务保留现场供诊断；被占用的文件留待下一次启动重试，单个坏任务不会阻塞其他任务。 */
final class Maintenance {
  private Maintenance() {}

  /** 扫描本应用的缓存目录；先过滤事务目录，避免下载文件挤占每轮的处理额度。 */
  static void run(UpdateConfig c) {
    if (c.root == null || !Files.isDirectory(c.cache)) return;
    try (java.util.stream.Stream<Path> jobs = Files.list(c.cache)) {
      for (Path job : (Iterable<Path>) jobs.filter(Maintenance::pending).limit(200)::iterator) {
        try {
          clean(job, c);
        } catch (IOException | IllegalArgumentException e) {
          log("Cleanup will retry " + job.getFileName() + ": " + e.getMessage());
        }
      }
    } catch (IOException e) {
      log("Cannot scan update cache: " + e.getMessage());
    }
  }

  /** 只接受 SDK 创建的事务目录；cleaned 标记使后续启动跳过已经处理完的诊断日志。 */
  private static boolean pending(Path job) {
    return !Files.isSymbolicLink(job)
        && Files.isDirectory(job, LinkOption.NOFOLLOW_LINKS)
        && job.getFileName().toString().matches("install-[a-f0-9-]{36}")
        && !Files.exists(job.resolve("cleaned"))
        && Files.isRegularFile(job.resolve("job.properties"));
  }

  /** 核对应用、安装位置与回执，再按事务归属清理；绝不扫描并删除任意旧版本目录。 */
  private static void clean(Path job, UpdateConfig c) throws IOException {
    Properties p = new Properties();
    try (Reader in = Files.newBufferedReader(job.resolve("job.properties"))) {
      p.load(in);
    }
    if (!c.appId.equals(p.getProperty("id")) || !c.root.toString().equals(p.getProperty("target")))
      return;
    // 稍后安装或准备完成后取消，可能留下从未启动助手的任务；仅回收宿主已退出的暂存。
    // 一旦复制过助手脚本则保留现场，避免与仍在握手的独立进程竞争。
    if (!Files.exists(job.resolve("installed"))
        && !Files.exists(job.resolve("reboot-required"))
        && !Files.exists(job.resolve("install.ps1"))
        && !Files.exists(job.resolve("install.sh"))) {
      long pid = Long.parseLong(UpdateClient.required(p, "pid"));
      if (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) return;
      removeStaging(p, c);
      delete(job);
      return;
    }
    if (!Files.exists(job.resolve("installed")) && !Files.exists(job.resolve("reboot-required")))
      return;
    // MSI 3010/1641 需要系统重启，只有实际运行到目标版本才能补发安装成功回执。
    if (!Files.exists(job.resolve("installed")) && c.version.equals(p.getProperty("version")))
      Files.writeString(job.resolve("installed"), c.version);
    if (!Files.isRegularFile(job.resolve("installed"))
        || !Files.readString(job.resolve("installed")).equals(p.getProperty("version"))) return;
    String token = job.getFileName().toString().substring(8);
    delete(c.root.resolveSibling(c.root.getFileName() + ".previous-" + token));
    removeStaging(p, c);
    Path archive = Paths.get(UpdateClient.required(p, "archive")).toAbsolutePath().normalize();
    if (c.cache.equals(archive.getParent())) Files.deleteIfExists(archive);
    // 保留很小的 job.properties/install.log，故障定位时仍能查到此次升级的结果。
    Files.writeString(job.resolve("cleaned"), p.getProperty("version"));
  }

  /** 暂存目录必须在当前安装同级且有 SDK 前缀，不能按任意事务属性递归删除。 */
  private static void removeStaging(Properties p, UpdateConfig c) throws IOException {
    String staging = p.getProperty("staging");
    if (staging == null) return;
    Path stage = Paths.get(staging).toAbsolutePath().normalize();
    if (c.root.getParent().equals(stage.getParent())
        && stage.getFileName().toString().startsWith(".fx-update-")) delete(stage);
  }

  /** 不跟随符号链接或目录联接；只删除经过验证的目录树本身。 */
  static void delete(Path path) throws IOException {
    if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return;
    Path realRoot = path.toRealPath();
    if (Files.isSymbolicLink(path) || !realRoot.equals(path.toAbsolutePath().normalize()))
      throw new IOException("Refusing linked cleanup root");
    Files.walkFileTree(
        path,
        new SimpleFileVisitor<Path>() {
          @Override
          public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a)
              throws IOException {
            if (!d.toRealPath().startsWith(realRoot))
              throw new IOException("Linked directory escapes cleanup root");
            return FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
            // chmod/设置可写不能跟随链接，否则会改变目录树外的用户文件权限。
            if (!a.isSymbolicLink()) f.toFile().setWritable(true);
            Files.delete(f);
            return FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
            if (e != null) throw e;
            d.toFile().setWritable(true);
            Files.delete(d);
            return FileVisitResult.CONTINUE;
          }
        });
  }

  private static void log(String message) {
    System.getLogger("fx-updater").log(System.Logger.Level.WARNING, message);
  }
}
