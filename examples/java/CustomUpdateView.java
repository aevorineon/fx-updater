package example;

import com.lxwise.updater.Release;
import com.lxwise.updater.UpdateView;
import com.lxwise.updater.DefaultUpdateView;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;

/**
 * 完全自定义界面的可编译模板：FXUpdater.init(config, new CustomUpdateView())。
 * 本例用简洁布局展示接口，成品窗口可直接使用框架默认 UI；全部回调在 FX 线程执行。
 */
public final class CustomUpdateView implements UpdateView {
  private final Stage window = new Stage();
  private final Label heading = new Label();
  private final TextArea message = new TextArea();
  private final ProgressBar progress = new ProgressBar();
  private final Button action = new Button(), cancel = new Button("关闭");
  private Runnable onCancel = () -> {};
  private boolean closable = true, dismissed;

  /** 在 FX 线程创建，关闭窗口时转发框架的取消动作。 */
  public CustomUpdateView() {
    this(null);
  }

  /** 在 FX 线程创建，先加载框架基础样式，再叠加宿主品牌 CSS；null 仅用基础样式。 */
  public CustomUpdateView(String stylesheet) {
    message.setEditable(false); message.setWrapText(true);
    message.setPrefRowCount(6);
    heading.getStyleClass().add("update-title");
    message.getStyleClass().add("custom-notes");
    action.getStyleClass().add("update-primary");
    cancel.getStyleClass().add("update-secondary");
    progress.setMaxWidth(Double.MAX_VALUE);
    VBox root = new VBox(16, heading, message, progress, new HBox(10, cancel, action));
    root.getStyleClass().add("fx-updater");
    VBox.setVgrow(message, Priority.ALWAYS);
    root.setPadding(new Insets(24));
    window.setTitle("Desk Notes · 更新");
    Scene scene = new Scene(root, 520, 380);
    scene.getStylesheets().add(DefaultUpdateView.class.getResource("updater.css").toExternalForm());
    if (stylesheet != null) scene.getStylesheets().add(stylesheet);
    window.setScene(scene);
    window.setOnCloseRequest(event -> { event.consume(); dismiss(); });
    cancel.setOnAction(event -> dismiss());
  }

  /** 必须更新或安装启动中不允许跳过；普通状态关闭时取消检查/下载。 */
  private void dismiss() {
    if (!closable) return;
    dismissed = true; onCancel.run(); window.hide();
  }

  /** 每次状态变化都复位按钮，避免旧状态遗留的禁用标记。 */
  private void show(String title, String text, boolean canClose, Runnable cancelAction) {
    dismissed = false; closable = canClose; onCancel = cancelAction;
    heading.setText(title); message.setText(text);
    action.setVisible(false); action.setDisable(false); cancel.setDisable(!closable);
    progress.setProgress(0); window.show();
  }

  /** 主动作点击后立即禁用，防止重复提交。 */
  private void button(String text, Runnable run) {
    action.setText(text); action.setVisible(true);
    action.setOnAction(event -> { action.setDisable(true); run.run(); });
  }

  /** 兼容无取消动作的直接调用。 */
  @Override public void checking() { checking(() -> {}); }

  /** 关闭即取消检查，迟到回调由框架自动过滤。 */
  @Override public void checking(Runnable stop) {
    show("检查更新", "正在获取最新版本信息…", true, stop); progress.setProgress(-1);
  }

  /** 遵守 mandatory 策略，网络下载无需在界面中自行实现。 */
  @Override public void available(Release release, Runnable download, Runnable later) {
    show("发现新版本 " + release.version, release.notes, !release.mandatory, later);
    button("下载更新", download);
  }

  /** 已关闭的窗口不被进度重新打开；必须更新时仍不可取消。 */
  @Override public void progress(double fraction, Runnable stop) {
    if (dismissed) return;
    progress.setProgress(fraction); onCancel = stop; action.setDisable(true);
  }

  /** 校验和解压完成后由用户确认安装，不直接调用系统安装器。 */
  @Override public void ready(Release release, Runnable install) {
    if (dismissed) return;
    show("更新已准备好 " + release.version, release.notes, !release.mandatory, () -> {});
    progress.setProgress(1);
    button("安装并重启", () -> { closable = false; cancel.setDisable(true); install.run(); });
  }

  /** 无新版是正常结果。 */
  @Override public void upToDate() { show("已是最新版本", "无需更新。", true, () -> {}); }

  /** 失败时恢复可关闭状态，允许继续使用宿主。 */
  @Override public void error(Throwable error) { show("更新失败", error.toString(), true, () -> {}); }
}
