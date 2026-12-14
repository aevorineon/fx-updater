package com.lxwise.updater;

import java.util.Locale;

/** 平台及 JVM 架构识别。未知架构保留原值而非猜测 x64；使用 JVM 架构保证更新后的 Java 运行时兼容。 */
public final class PlatformInfo {
  /** os 为 windows/macos/linux/unknown，arch 如 x64、arm64、x86。 */
  public final String os, arch;

  /**
   * 构造标准化平台描述；通常使用 current，显式构造主要用于发布清单校验。
   *
   * @param os 标准化系统名
   * @param arch 标准化 JVM 架构
   */
  public PlatformInfo(String os, String arch) {
    this.os = os;
    this.arch = arch;
  }

  /**
   * 读取当前 JVM 的系统与架构，保持下载包与实际运行进程的架构一致。
   *
   * @return 当前 JVM 对应的平台
   */
  public static PlatformInfo current() {
    return detect(System.getProperty("os.name"), System.getProperty("os.arch"));
  }

  /**
   * 归一化 Darwin/macOS、amd64/x86_64、aarch64 等常见名称；先识别 Darwin，避免误匹配 win。
   *
   * @param name 原始 os.name
   * @param cpu 原始 os.arch
   * @return 统一命名后的平台，未知值不会被猜测为其他平台
   */
  public static PlatformInfo detect(String name, String cpu) {
    String n = name.toLowerCase(Locale.ROOT), a = cpu.toLowerCase(Locale.ROOT);
    String os =
        n.contains("mac") || n.contains("darwin")
            ? "macos"
            : n.contains("win") ? "windows" : n.contains("linux") ? "linux" : "unknown";
    String arch =
        a.equals("amd64") || a.equals("x86_64") || a.equals("x64")
            ? "x64"
            : a.equals("aarch64") || a.equals("arm64")
                ? "arm64"
                : a.matches("i[3-6]86") || a.equals("x86") ? "x86" : a;
    return new PlatformInfo(os, arch);
  }

  /**
   * 返回清单前缀，例如 windows-x64 或 macos-arm64。
   *
   * @return 清单中的系统-架构前缀
   */
  public String key() {
    return os + "-" + arch;
  }
}
