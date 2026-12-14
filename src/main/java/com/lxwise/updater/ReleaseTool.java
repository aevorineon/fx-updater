package com.lxwise.updater;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.*;
import java.util.zip.*;

/** 零第三方依赖的发布工具：生成镜像元数据、ZIP、清单及 RSA 签名。仅发布端执行，不依赖 JavaFX 初始化。 */
public final class ReleaseTool {
  private ReleaseTool() {}

  /**
   * 校验命令与参数数量，再调用对应发布操作；密钥使用 CREATE_NEW，避免覆盖正在使用的签名身份。
   *
   * @param args metadata、image、manifest、keys 或 sign 命令及对应参数
   * @throws Exception 参数错误、文件/密钥读取或发布产物生成失败
   */
  public static void main(String[] args) throws Exception {
    Map<String, Integer> counts =
        Map.of("metadata", 4, "image", 5, "manifest", 4, "keys", 2, "sign", 3);
    if (args.length == 0 || args.length != counts.getOrDefault(args[0], -1))
      throw new IllegalArgumentException(
          "Commands: metadata <directory> <app-id> <version> | image <directory> <app-id> <version> <zip> | manifest <draft.properties> <assets-directory> <output> | keys <directory> | sign <manifest> <private-key>");
    switch (args[0]) {
      case "metadata":
        metadata(Paths.get(args[1]), args[2], args[3]);
        break;
      case "image":
        image(Paths.get(args[1]), args[2], args[3], Paths.get(args[4]));
        break;
      case "manifest":
        manifest(Paths.get(args[1]), Paths.get(args[2]), Paths.get(args[3]));
        break;
      case "keys":
        Path d = Paths.get(args[1]);
        Files.createDirectories(d);
        if (Files.exists(d.resolve("private.key")) || Files.exists(d.resolve("public.key")))
          throw new IOException("Key files already exist; refusing to replace a key pair");
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(3072);
        KeyPair k = g.generateKeyPair();
        Files.writeString(
            d.resolve("public.key"),
            Base64.getEncoder().encodeToString(k.getPublic().getEncoded()),
            StandardOpenOption.CREATE_NEW);
        Files.writeString(
            d.resolve("private.key"),
            Base64.getEncoder().encodeToString(k.getPrivate().getEncoded()),
            StandardOpenOption.CREATE_NEW);
        break;
      case "sign":
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(
            KeyFactory.getInstance("RSA")
                .generatePrivate(
                    new PKCS8EncodedKeySpec(
                        Base64.getMimeDecoder().decode(Files.readString(Paths.get(args[2]))))));
        s.update(Files.readAllBytes(Paths.get(args[1])));
        Files.writeString(
            Paths.get(args[1] + ".sig"), Base64.getEncoder().encodeToString(s.sign()));
        break;
      default:
        throw new IllegalArgumentException("Unknown command");
    }
  }

  /**
   * 在镜像中写 app.id/version；必须在平台签名之前执行，已有匹配元数据不会重写。
   *
   * @param root 应用镜像根目录
   * @param id 稳定应用身份
   * @param version 镜像的真实 SemVer
   * @throws IOException 写入失败或已有身份/版本不匹配
   */
  public static void metadata(Path root, String id, String version) throws IOException {
    new Version(version);
    if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) throw new IOException("Invalid app.id");
    Path file = root.resolve("fx-release.properties");
    Properties p = new Properties();
    if (Files.exists(file)) {
      try (Reader in = Files.newBufferedReader(file)) {
        p.load(in);
      }
      if (!id.equals(p.getProperty("app.id")) || !version.equals(p.getProperty("version")))
        throw new IOException("Existing image metadata does not match");
      return;
    }
    p.setProperty("app.id", id);
    p.setProperty("version", version);
    try (Writer out = Files.newBufferedWriter(file)) {
      p.store(out, "Create before platform code signing");
    }
  }

  /**
   * 压缩整个镜像并记录可执行位/内部相对链接，先写临时 ZIP，成功后再替换输出，失败不留下半成品。
   *
   * @param directory 已打包的完整镜像根目录
   * @param id 稳定应用身份
   * @param version 镜像的真实 SemVer
   * @param archive 位于源镜像外的输出 ZIP
   * @throws IOException 目录不安全、身份不匹配或压缩失败
   */
  public static void image(Path directory, String id, String version, Path archive)
      throws IOException {
    new Version(version);
    Path root = directory.toRealPath();
    Path output = archive.toAbsolutePath().normalize();
    // 对父目录取 realPath，防止经由目录链接把输出文件写回镜像内部。
    if (output.getParent().toRealPath().resolve(output.getFileName()).startsWith(root))
      throw new IOException("Archive must be outside image");
    metadata(root, id, version);
    Properties attrs = new Properties();
    String prefix = root.getFileName() + "/";
    Path temporary = Files.createTempFile(output.getParent(), ".fx-image-", ".zip");
    try {
      try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(temporary));
          java.util.stream.Stream<Path> paths = Files.walk(root)) {
        for (Path f : (Iterable<Path>) paths::iterator) {
          if (f.equals(root)) continue;
          String name = prefix + root.relativize(f).toString().replace('\\', '/');
          if (Files.isSymbolicLink(f)) {
            Path link = Files.readSymbolicLink(f);
            if (link.isAbsolute() || !f.getParent().resolve(link).normalize().startsWith(root))
              throw new IOException("External image symlink");
            attrs.setProperty("link." + name, link.toString());
            continue;
          }
          if (Files.isDirectory(f)) {
            out.putNextEntry(new ZipEntry(name + "/"));
            out.closeEntry();
            continue;
          }
          out.putNextEntry(new ZipEntry(name));
          Files.copy(f, out);
          out.closeEntry();
          if (Files.isExecutable(f)) attrs.setProperty("exec." + name, "true");
        }
        out.putNextEntry(new ZipEntry(".fx-image.properties"));
        StringWriter w = new StringWriter();
        attrs.store(w, "Image executable bits and relative symbolic links");
        out.write(w.toString().getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
      }
      Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  /**
   * 从本地草稿和安装包计算 size/sha256；拒绝空清单、越界或指向资源目录外的链接。
   *
   * @param draft UTF-8 发布草稿
   * @param assets 包含所有草稿附件的本地目录
   * @param output 生成的 UTF-8 清单文件
   * @throws IOException 字段错误、资源缺失/越界或输出失败
   */
  public static void manifest(Path draft, Path assets, Path output) throws IOException {
    Properties p = new Properties();
    try (Reader in = Files.newBufferedReader(draft)) {
      p.load(in);
    }
    new Version(UpdateClient.required(p, "version"));
    if (!UpdateClient.required(p, "app.id").matches("[A-Za-z0-9][A-Za-z0-9._-]*"))
      throw new IOException("Invalid app.id");
    Path assetsRoot = assets.toRealPath();
    int packages = 0;
    for (String key : new TreeSet<>(p.stringPropertyNames()))
      if (key.endsWith(".file")) {
        if (!key.matches(
            "(windows|macos|linux)-[a-z0-9_]+\\.(app-image|exe|msi|rpm|deb|pkg|dmg)\\.file"))
          throw new IOException("Invalid package key: " + key);
        String name = p.getProperty(key);
        Path relative = Paths.get(name);
        Path file = assetsRoot.resolve(relative).normalize();
        if (relative.isAbsolute()
            || !file.startsWith(assetsRoot)
            || !Files.isRegularFile(file)
            || !file.toRealPath().startsWith(assetsRoot))
          throw new IOException("Missing local asset: " + name);
        packages++;
        String stem = key.substring(0, key.length() - 4);
        p.setProperty(stem + "size", Long.toString(Files.size(file)));
        p.setProperty(stem + "sha256", UpdateClient.hash(file));
      }
    if (packages == 0) throw new IOException("Manifest has no packages");
    try (Writer out = Files.newBufferedWriter(output)) {
      p.store(out, "FX Updater release manifest");
    }
  }
}
