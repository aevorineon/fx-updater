package com.lxwise.updater;

import java.net.URI;

/** 清单解析后选中的单个平台/架构/安装类型资源。字段只读，不能由 UI 改写下载地址、摘要或安装布局。 */
public final class Release {
  /** 目标 SemVer、纯文本更新说明与下载包 SHA-256。 */
  public final String version, notes, sha256;

  /** ZIP 内的入口及应用根目录，均相对包内容；原生安装包不使用。 */
  public final String entry, archiveRoot;

  /** 固定到具体发布版本的下载地址。 */
  public final URI url;

  /** 精确下载字节数，用于进度和超限校验。 */
  public final long size;

  /** 已根据平台和当前安装来源选中的分发格式。 */
  public final PackageType type;

  /** mandatory 或 minimumVersion 策略计算出的最终强制更新标记。 */
  public final boolean mandatory;

  Release(
      String v,
      String n,
      String hash,
      URI u,
      long s,
      PackageType t,
      boolean mandatory,
      String entry,
      String root) {
    version = v;
    notes = n;
    sha256 = hash;
    url = u;
    size = s;
    type = t;
    this.mandatory = mandatory;
    this.entry = entry;
    archiveRoot = root;
  }
}
