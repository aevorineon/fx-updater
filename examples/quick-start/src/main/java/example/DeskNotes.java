package example;

import com.lxwise.updater.FXUpdater;
import com.lxwise.updater.UpdateConfig;
import java.io.IOException;
import java.nio.file.*;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** 最小可打包宿主：有业务文字、检查按钮及退出保存，演练升级后数据是否保留。 */
public final class DeskNotes extends Application {
  private final Path memo = Path.of(System.getProperty("user.home"), ".desk-notes", "memo.txt");
  private final TextArea editor = new TextArea();
  private FXUpdater updater;

  @Override public void start(Stage stage) throws IOException {
    UpdateConfig config = UpdateConfig.load(DeskNotes.class);
    if (Files.exists(memo)) editor.setText(Files.readString(memo));
    editor.setPromptText("输入文字，再检查更新；新版启动后这段文字应仍在。");
    Button check = new Button("检查更新");
    check.setOnAction(event -> FXUpdater.checkUpdate());
    VBox root = new VBox(16, new Label("Desk Notes " + config.version), editor, check);
    root.setPadding(new Insets(24));
    stage.setTitle("Desk Notes " + config.version);
    stage.setScene(new Scene(root, 620, 380));
    stage.show();
    // 主窗口和数据读取成功后初始化。每个版本都必须调用，才能向安装助手确认健康。
    updater = FXUpdater.init(config, null);
  }

  @Override public void stop() throws IOException {
    try {
      // 数据放在安装目录外；旧进程退出后才替换程序，不把数据库/用户文件放进更新 ZIP。
      Files.createDirectories(memo.getParent());
      Files.writeString(memo, editor.getText());
    } finally { if (updater != null) updater.close(); }
  }
}
