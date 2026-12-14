package com.lxwise.updater;

import java.nio.file.*;
import java.util.*;

/** 构造系统安装命令。每个参数保持独立，避免路径中的空格、引号变成 shell 命令；权限由系统工具申请。 */
final class InstallPlan {
  private InstallPlan() {}

  /**
   * 返回不可变 argv；ZIP/DMG 由镜像安装逻辑处理，其他类型等待真实系统安装命令退出。
   *
   * @param r 已选中的原生安装资源
   * @param file 安装包本地文件
   * @param c 宿主配置，提供附加安装参数
   * @return 不经 shell 拆分的不可变命令参数列表
   */
  static List<String> command(Release r, Path file, UpdateConfig c) {
    List<String> a = new ArrayList<>();
    switch (r.type) {
      case MSI:
        Collections.addAll(a, "msiexec.exe", "/i", file.toString(), "/passive", "/norestart");
        break;
      case EXE:
        a.add(file.toString());
        break;
      case DEB:
        Collections.addAll(a, "pkexec", "/usr/bin/dpkg", "-i", file.toString());
        break;
      case RPM:
        Collections.addAll(a, "pkexec", "/usr/bin/rpm", "-U", file.toString());
        break;
      case PKG:
        // open -W 只能表示 Installer 窗口被关闭，无法区分用户取消和真正安装成功。
        // 使用系统 installer 返回真实退出状态；路径和附加参数由 AppleScript 单独引用。
        Collections.addAll(
            a,
            "/usr/bin/osascript",
            "-e",
            "on run argv\nset cmd to \"/usr/sbin/installer -pkg \" & quoted form of (item 1 of argv) & \" -target /\"\nrepeat with i from 2 to count of argv\nset cmd to cmd & \" \" & quoted form of (item i of argv)\nend repeat\ndo shell script cmd with administrator privileges\nend run",
            file.toString());
        break;
      default:
        throw new IllegalArgumentException("This format uses image installation");
    }
    a.addAll(c.installerArgs);
    return List.copyOf(a);
  }
}
