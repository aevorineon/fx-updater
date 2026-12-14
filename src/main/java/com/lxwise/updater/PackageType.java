package com.lxwise.updater;

/** 受支持的七种分发格式。app-image 特指包含完整应用镜像的 ZIP，不是 Linux 单文件 AppImage 格式。 */
public enum PackageType {
  /** 完整应用目录的 ZIP，支持备份替换和启动失败回滚。 */
  APP_IMAGE("app-image"),
  /** Windows 安装程序，静默参数由宿主指定。 */
  EXE("exe"),
  /** Windows Installer 数据包。 */
  MSI("msi"),
  /** RPM 系统包。 */
  RPM("rpm"),
  /** Debian 系统包。 */
  DEB("deb"),
  /** macOS Installer 安装包。 */
  PKG("pkg"),
  /** 含单个 .app 的 macOS 磁盘映像。 */
  DMG("dmg");

  /** Properties 清单中使用的小写标识。 */
  public final String id;

  PackageType(String id) {
    this.id = id;
  }

  /**
   * 按清单中的小写类型标识解析；未知类型立即报错。
   *
   * @param id 清单使用的小写包类型标识
   * @return 对应格式枚举
   * @throws IllegalArgumentException 类型不受支持
   */
  public static PackageType of(String id) {
    for (PackageType t : values()) if (t.id.equals(id)) return t;
    throw new IllegalArgumentException("Unknown package type: " + id);
  }

  /**
   * 检查包格式与系统兼容性；应用镜像只支持本框架实现的三个桌面系统。
   *
   * @param os 标准化的系统名 windows、macos 或 linux
   * @return 该格式是否可在此系统处理
   */
  public boolean supports(String os) {
    return (this == APP_IMAGE && (os.equals("windows") || os.equals("macos") || os.equals("linux")))
        || (os.equals("windows") && (this == EXE || this == MSI))
        || (os.equals("macos") && (this == DMG || this == PKG))
        || (os.equals("linux") && (this == DEB || this == RPM));
  }
}
