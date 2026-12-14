package example;

import com.lxwise.updater.UpdateConfig;
import java.net.URL;
import java.nio.file.Path;
import java.util.Locale;

/** Builder 工厂：真实版本由宿主传入，保存动作使用宿主已有实现。 */
public final class ConfiguredApplication {
  private ConfiguredApplication() {}

  /**
   * @param application 用于查找 resources/themes/updater-brand.css 的宿主类
   * @param version 真实应用 SemVer，而不是框架的 3.0.0 版本
   * @param root 非 jpackage 应用的安装根目录；标准 jpackage 应用传 null
   * @param executable 非 jpackage 应用的可执行入口；标准应用传 null
   * @param saveState FX 线程执行的状态保存动作；正常退出还需 stop 释放业务线程
   * @return 传入 FXUpdater.init(config, null) 或自定义界面的配置
   */
  public static UpdateConfig create(Class<?> application, String version, Path root,
      Path executable, Runnable saveState) {
    URL css = application.getResource("/themes/updater-brand.css");
    if (css == null) throw new IllegalStateException("Copy the example CSS into resources/themes");
    return UpdateConfig.builder().appId("desk-notes").version(version)
        .source("github:aevorineon/desk-notes").root(root).executable(executable)
        .locale(Locale.SIMPLIFIED_CHINESE).stylesheet(css.toExternalForm())
        .automatic(false).preserve("data", "config", "logs")
        .startupTimeoutSeconds(120).beforeExit(saveState).build();
  }
}
