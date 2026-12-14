package com.lxwise.updater;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** 安全解压完整应用镜像；限制条目数/总大小，最后恢复 ReleaseTool 保存的权限与相对链接。 */
final class Archives {
  private Archives() {}

  /**
   * 解压到必须不存在的目标目录；拒绝越界/重复名称，最多十万条目、24 GiB 展开数据，并响应取消。
   *
   * @param zip 完整镜像 ZIP 文件
   * @param destination 尚不存在的解压目标目录
   * @throws IOException 读取失败、取消或检测到不安全包内容
   */
  static void extract(Path zip, Path destination) throws IOException {
    Path root = destination.toAbsolutePath().normalize();
    Files.createDirectory(root);
    Set<Path> entries = new HashSet<>();
    long total = 0;
    int count = 0;
    try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
      for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
        String name = e.getName();
        Path out = root.resolve(name).normalize();
        if (++count > 100000
            || name.contains("\\")
            || name.contains(":")
            || !out.startsWith(root)
            || out.equals(root)
            || !entries.add(out)) throw new IOException("Unsafe or duplicate ZIP entry");
        if (e.isDirectory()) {
          Files.createDirectories(out);
          continue;
        }
        Files.createDirectories(out.getParent());
        try (OutputStream stream = Files.newOutputStream(out, StandardOpenOption.CREATE_NEW)) {
          byte[] b = new byte[65536];
          for (int n; (n = in.read(b)) != -1; ) {
            if (Thread.currentThread().isInterrupted())
              throw new InterruptedIOException("Cancelled");
            total += n;
            if (total > 24L * 1024 * 1024 * 1024)
              throw new IOException("Expanded archive too large");
            stream.write(b, 0, n);
          }
        }
      }
    }
    Path attrs = root.resolve(".fx-image.properties");
    if (Files.isRegularFile(attrs)) {
      Properties metadata = new Properties();
      try (Reader reader = Files.newBufferedReader(attrs)) {
        metadata.load(reader);
      }
      for (String key : metadata.stringPropertyNames())
        if (key.startsWith("exec.")) {
          Path f = contained(root, key.substring(5));
          if (Files.isRegularFile(f)) f.toFile().setExecutable(true, false);
        }
      Set<Path> links = new HashSet<>();
      for (String key : metadata.stringPropertyNames())
        if (key.startsWith("link.")) links.add(contained(root, key.substring(5)));
      // 先创建普通目录，再创建链接。禁止链接作为另一个链接的父目录，以免创建时越界。
      for (Path link : links) {
        for (Path parent = link.getParent(); !parent.equals(root); parent = parent.getParent())
          if (links.contains(parent)) throw new IOException("Nested image symlink");
        Files.createDirectories(link.getParent());
      }
      for (String key : metadata.stringPropertyNames())
        if (key.startsWith("link.")) {
          Path link = contained(root, key.substring(5)),
              value = Paths.get(metadata.getProperty(key));
          Path resolved = link.getParent().resolve(value).normalize();
          if (value.isAbsolute()
              || !resolved.startsWith(root)
              || Files.exists(link, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Unsafe image symlink");
          Files.createSymbolicLink(link, value);
        }
      // 仅做词法检查不足以防止 a/../b 经由多层链接逃出根目录；核对最终真实路径。
      for (Path link : links)
        if (!link.toRealPath().startsWith(root))
          throw new IOException("Image symlink escapes root");
    }
  }

  /** 解析镜像内的相对路径，不接受空值、根目录自身、绝对路径或越出根目录的结果。 */
  static Path contained(Path root, String relative) throws IOException {
    Path p = root.resolve(relative).normalize();
    if (relative.isBlank()
        || Paths.get(relative).isAbsolute()
        || !p.startsWith(root)
        || p.equals(root)) throw new IOException("Invalid relative application path");
    return p;
  }
}
