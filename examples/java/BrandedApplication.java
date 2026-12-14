package example;

import com.lxwise.updater.DefaultUpdateView;
import com.lxwise.updater.FXUpdater;
import com.lxwise.updater.UpdateConfig;
import com.lxwise.updater.UpdateView;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** 品牌主题小例子：配置、Application 和 CSS 配套，支持默认界面或自定义界面。 */
public final class BrandedApplication extends Application {
  private FXUpdater updater;

  /** 读取业务配置并将 classpath CSS 转为实际 URL，JAR 内资源也可加载。 */
  @Override
  public void start(Stage stage) throws IOException {
    Properties properties = new Properties();
    try (InputStream in = getClass().getResourceAsStream("/fx-updater.properties")) {
      if (in == null) throw new FileNotFoundException("缺少 resources/fx-updater.properties");
      properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
    }
    URL css = getClass().getResource("/themes/updater-brand.css");
    if (css == null) throw new FileNotFoundException("缺少 resources/themes/updater-brand.css");
    properties.setProperty("update.css", css.toExternalForm());
    UpdateConfig config = UpdateConfig.load(properties);
    boolean custom = Boolean.parseBoolean(properties.getProperty("example.customView", "false"));

    Button check = new Button("检查更新（真实请求）");
    check.setOnAction(event -> FXUpdater.checkUpdate());
    Button preview = new Button("预览更新窗口（不联网）");
    // 独立预览窗口只显示“已是最新版本”状态，不影响真实检查、下载或安装事务。
    preview.setOnAction(event -> createView(config, custom).upToDate());
    VBox root = new VBox(16, new Label("Desk Notes " + config.version), check, preview);
    root.setPadding(new Insets(24));
    root.getStyleClass().add("brand-example");
    Scene scene = new Scene(root, 440, 230);
    scene.getStylesheets().add(css.toExternalForm());
    stage.setTitle("品牌更新窗口示例");
    stage.setScene(scene);
    stage.show();
    updater = FXUpdater.init(config, createView(config, custom));
  }

  /** false 沿用框架窗口并叠加 CSS，true 使用自己的布局并加载相同品牌 CSS。 */
  private UpdateView createView(UpdateConfig config, boolean custom) {
    return custom ? new CustomUpdateView(config.css) : new DefaultUpdateView(config);
  }

  /** 在已有业务应用中，还需保留原来的数据保存、连接池及线程退出逻辑。 */
  @Override
  public void stop() {
    if (updater != null) updater.close();
  }
}
