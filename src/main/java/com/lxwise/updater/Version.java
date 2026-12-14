package com.lxwise.updater;

import java.math.BigInteger;

/** 严格的 SemVer 2.0 版本比较器。数字段使用 BigInteger 防溢出，构建信息不影响优先级，预发布版本低于正式版。 */
public final class Version implements Comparable<Version> {
  private final String[] numbers;
  private final String pre;

  /**
   * 解析三段版本号、可选预发布与构建标识；拒绝前导零和不符合 SemVer 的输入。
   *
   * @param value 完整 SemVer，例如 2.1.0-rc.1+build.42
   * @throws IllegalArgumentException 版本格式不合法
   */
  public Version(String value) {
    if (!value.matches(
        "(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(-[0-9A-Za-z-]+(\\.[0-9A-Za-z-]+)*)?(\\+[0-9A-Za-z-]+(\\.[0-9A-Za-z-]+)*)?"))
      throw new IllegalArgumentException("Invalid SemVer: " + value);
    String v = value.split("\\+", 2)[0];
    String[] parts = v.split("-", 2);
    numbers = parts[0].split("\\.");
    pre = parts.length == 2 ? parts[1] : "";
    for (String s : pre.split("\\."))
      if (s.matches("[0-9]+") && s.length() > 1 && s.startsWith("0"))
        throw new IllegalArgumentException("Leading zero in prerelease");
  }

  /**
   * 先比较三个数值段，再按数字/非数字规则比较预发布段；相同优先级返回零。
   *
   * @param v 待比较版本
   * @return 小于、等于、大于零表示当前版本的优先级关系
   */
  public int compareTo(Version v) {
    for (int i = 0; i < 3; i++) {
      int n = new BigInteger(numbers[i]).compareTo(new BigInteger(v.numbers[i]));
      if (n != 0) return n;
    }
    if (pre.equals(v.pre)) return 0;
    if (pre.isEmpty()) return 1;
    if (v.pre.isEmpty()) return -1;
    String[] a = pre.split("\\."), b = v.pre.split("\\.");
    for (int i = 0; i < Math.min(a.length, b.length); i++) {
      boolean an = a[i].matches("[0-9]+"), bn = b[i].matches("[0-9]+");
      int n =
          an && bn
              ? new BigInteger(a[i]).compareTo(new BigInteger(b[i]))
              : an != bn ? (an ? -1 : 1) : a[i].compareTo(b[i]);
      if (n != 0) return n;
    }
    return Integer.compare(a.length, b.length);
  }
}
