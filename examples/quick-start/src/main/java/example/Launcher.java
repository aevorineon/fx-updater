package example;

import javafx.application.Application;

/** 普通 Java 启动类，供现有打包插件调用，避免直接以 Application 子类作为 classpath 入口。 */
public final class Launcher {
  private Launcher() {}
  public static void main(String[] args) { Application.launch(DeskNotes.class, args); }
}
