package com.lxwise.updater;

import java.util.Locale;
import java.util.Objects;
import javafx.animation.*;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.stage.*;
import javafx.util.Duration;

/** 默认更新窗口：自绘标题栏、双语文案、可滚动说明与平滑进度。所有方法必须在 JavaFX 线程调用；可用 CSS 覆盖样式。 */
public final class DefaultUpdateView implements UpdateView {
  private final UpdateConfig config;
  private final boolean zh;
  private Stage stage;
  private Label title, status, notes, detail, percentage, notesHeading;
  private ProgressBar progress;
  private VBox progressArea;
  private ScrollPane notesArea;
  private Button primary, later, close;
  private boolean cancellable = true, dismissed;
  private Runnable onClose = () -> {};
  private Timeline progressMotion;
  private double dragX, dragY;

  /**
   * 保存配置并选择中英文文案，窗口延迟到首次显示才创建。
   *
   * @param config 宿主配置，提供语言、当前版本及可选覆盖样式
   */
  public DefaultUpdateView(UpdateConfig config) {
    this.config = Objects.requireNonNull(config);
    zh = config.locale.getLanguage().equals("zh");
  }

  /** 默认 UI 的双语选择；不引入国际化资源库。 */
  private String tr(String cn, String en) {
    return zh ? cn : en;
  }

  /** 创建带稳定 CSS 类名的文本节点，方便宿主主题覆盖。 */
  private static Label label(String text, String style) {
    Label l = new Label(text);
    l.getStyleClass().add(style);
    return l;
  }

  /** 同时设置 visible/managed，隐藏的控件不再占布局空间。 */
  private static void visible(Node n, boolean value) {
    n.setVisible(value);
    n.setManaged(value);
  }

  /** 构建可拖动的透明窗口及所有状态共用的布局；按钮和说明使用标准 JavaFX 节点，外观由 CSS 定义。 */
  private void create() {
    if (stage != null) return;
    stage = new Stage(StageStyle.TRANSPARENT);
    stage.setResizable(false);
    stage.setTitle(tr("软件更新", "Software update"));
    Window.getWindows().stream().filter(Window::isShowing).findFirst().ifPresent(stage::initOwner);
    Label caption = label(tr("软件更新", "SOFTWARE UPDATE"), "update-caption");
    Region spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);
    SVGPath cross = new SVGPath();
    cross.setContent("M 4 4 L 14 14 M 14 4 L 4 14");
    cross.getStyleClass().add("update-close-icon");
    close = new Button();
    close.setGraphic(cross);
    close.getStyleClass().add("update-close");
    close.setAccessibleText(tr("关闭更新窗口", "Close update window"));
    close.setOnAction(e -> dismiss());
    HBox bar = new HBox(caption, spacer, close);
    bar.getStyleClass().add("update-window-bar");
    bar.setAlignment(Pos.CENTER_LEFT);
    bar.setOnMousePressed(
        e -> {
          dragX = e.getScreenX() - stage.getX();
          dragY = e.getScreenY() - stage.getY();
        });
    bar.setOnMouseDragged(
        e -> {
          if (e.isPrimaryButtonDown()) {
            stage.setX(e.getScreenX() - dragX);
            stage.setY(e.getScreenY() - dragY);
          }
        });

    SVGPath arrow = new SVGPath();
    arrow.setContent("M 12 3 L 12 17 M 6 11 L 12 17 L 18 11 M 4 19 L 4 23 L 20 23 L 20 19");
    arrow.getStyleClass().add("update-symbol");
    StackPane symbol = new StackPane(arrow);
    symbol.getStyleClass().add("update-symbol-surface");
    symbol.setMinSize(56, 56);
    symbol.setMaxSize(56, 56);
    title = label("", "update-title");
    title.setWrapText(true);
    status = label("", "update-status");
    status.setWrapText(true);
    VBox headline = new VBox(7, title, status);
    headline.setAlignment(Pos.CENTER_LEFT);
    HBox.setHgrow(headline, Priority.ALWAYS);
    HBox hero = new HBox(18, symbol, headline);
    hero.setAlignment(Pos.CENTER_LEFT);

    notesHeading = label(tr("更新内容", "WHAT'S NEW"), "update-section-label");
    notes = label("", "update-notes");
    notes.setWrapText(true);
    notes.setMaxWidth(Double.MAX_VALUE);
    notesArea = new ScrollPane(notes);
    notesArea.setFitToWidth(true);
    notesArea.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    notesArea.setPrefViewportHeight(136);
    notesArea.setMinHeight(90);
    notesArea.getStyleClass().add("update-notes-scroll");
    VBox.setVgrow(notesArea, Priority.ALWAYS);
    VBox releaseNotes = new VBox(12, notesHeading, notesArea);
    releaseNotes.getStyleClass().add("update-release-notes");
    VBox.setVgrow(releaseNotes, Priority.ALWAYS);

    Label downloading = label(tr("下载进度", "Download progress"), "update-progress-label");
    percentage = label("", "update-percentage");
    Region gap = new Region();
    HBox.setHgrow(gap, Priority.ALWAYS);
    HBox progressText = new HBox(downloading, gap, percentage);
    progress = new ProgressBar(0);
    progress.setMaxWidth(Double.MAX_VALUE);
    progressArea = new VBox(9, progressText, progress);
    visible(progressArea, false);
    detail = label("", "update-detail");
    detail.setWrapText(true);
    later = new Button();
    later.getStyleClass().add("update-secondary");
    primary = new Button();
    primary.getStyleClass().add("update-primary");
    primary.setDefaultButton(true);
    HBox actions = new HBox(10, later, primary);
    actions.setAlignment(Pos.CENTER_RIGHT);
    VBox footer = new VBox(16, progressArea, detail, actions);
    footer.getStyleClass().add("update-footer");
    VBox content = new VBox(24, hero, releaseNotes, footer);
    content.getStyleClass().add("update-content");
    VBox.setVgrow(content, Priority.ALWAYS);
    VBox surface = new VBox(bar, content);
    surface.getStyleClass().add("fx-updater");
    StackPane outer = new StackPane(surface);
    outer.getStyleClass().add("update-window");
    outer.setPadding(new Insets(16));
    Scene scene = new Scene(outer, 584, 540, Color.TRANSPARENT);
    scene
        .getStylesheets()
        .add(Objects.requireNonNull(getClass().getResource("updater.css")).toExternalForm());
    if (config.css != null) scene.getStylesheets().add(config.css);
    scene.setOnKeyPressed(
        e -> {
          if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE) {
            dismiss();
            e.consume();
          }
        });
    stage.setScene(scene);
    stage.setOnCloseRequest(
        e -> {
          e.consume();
          dismiss();
        });
  }

  /** 显式进入新展示状态并清除之前的关闭标记。 */
  private void show() {
    create();
    dismissed = false;
    if (!stage.isShowing()) stage.show();
    stage.toFront();
  }

  /** 允许关闭时停止动画并调用当前取消/稍后动作，再隐藏窗口；必须更新时不接受关闭。 */
  private void dismiss() {
    if (!cancellable) return;
    dismissed = true;
    if (progressMotion != null) progressMotion.stop();
    onClose.run();
    stage.hide();
  }

  /** 更新次要按钮和标题栏关闭行为，并复位上一状态遗留的禁用标志。 */
  private void dismissAction(String text, Runnable action) {
    later.setDisable(false);
    later.setText(text);
    later.setOnAction(e -> dismiss());
    onClose = action;
    visible(later, cancellable);
    close.setDisable(!cancellable);
  }

  /** 设置主动作并在点击后禁用，防止用户重复触发下载或安装。 */
  private void action(String text, Runnable action) {
    visible(primary, true);
    primary.setDisable(false);
    primary.setText(text);
    primary.setOnAction(
        e -> {
          primary.setDisable(true);
          action.run();
        });
  }

  /** 显示纯文本更新说明；空说明使用默认文案，新说明从顶部开始显示。 */
  private void notes(String text) {
    notes.setText(
        text == null || text.isBlank()
            ? tr("包含体验优化与问题修复。", "Improvements and fixes for a better experience.")
            : text);
    notesArea.setVvalue(0);
  }

  /** 停止旧动画并清空进度，避免上个任务的动画污染新状态。 */
  private void resetProgress() {
    if (progressMotion != null) progressMotion.stop();
    visible(progressArea, false);
    progress.setProgress(0);
    percentage.setText("");
  }

  /** 显示实际下载大小及当前 JVM 平台，不把包文件名当作产品名称。 */
  private void packageInfo(Release release) {
    String size =
        release.size >= 1024 * 1024
            ? String.format(Locale.ROOT, "%.1f MB", release.size / (1024d * 1024))
            : String.format(Locale.ROOT, "%.0f KB", release.size / 1024d);
    detail.setText(tr("更新包 ", "Download size: ") + size + "  ·  " + PlatformInfo.current().key());
  }

  /** 兼容不提供取消动作的手动窗口预览。 */
  @Override
  public void checking() {
    checking(() -> {});
  }

  /** 显示检查中状态，用户关闭时转发框架提供的检查取消动作。 */
  @Override
  public void checking(Runnable cancel) {
    show();
    cancellable = true;
    resetProgress();
    notesHeading.setText(tr("版本信息", "VERSION INFO"));
    title.setText(tr("正在检查更新", "Checking for updates"));
    status.setText(tr("当前版本 ", "Current version ") + config.version);
    notes(tr("正在获取最新版本信息，请稍候。", "Looking for the latest release. This will only take a moment."));
    detail.setText(tr("你可以继续使用应用。", "You can keep using the application."));
    visible(progressArea, true);
    progress.setProgress(-1);
    percentage.setText("…");
    visible(primary, false);
    dismissAction(tr("取消", "Cancel"), cancel);
  }

  /** 展示版本差异、更新说明与下载动作；强制更新隐藏稍后按钮并禁止关闭。 */
  @Override
  public void available(Release release, Runnable download, Runnable laterAction) {
    show();
    cancellable = !release.mandatory;
    resetProgress();
    title.setText(tr("发现新版本 ", "Version available: ") + release.version);
    status.setText(tr("当前版本 ", "Current version ") + config.version + "  →  " + release.version);
    notes(release.notes);
    notesHeading.setText(tr("更新内容", "WHAT'S NEW"));
    packageInfo(release);
    action(tr("下载更新", "Download update"), download);
    dismissAction(tr("稍后再说", "Not now"), laterAction);
  }

  /** 节流后的下载进度使用短动画平滑显示；已经关闭的窗口不会被迟到进度重新打开。 */
  @Override
  public void progress(double fraction, Runnable cancel) {
    create();
    if (dismissed) return;
    if (!stage.isShowing()) stage.show();
    visible(progressArea, true);
    double n = Math.max(0, Math.min(1, fraction));
    if (progressMotion != null) progressMotion.stop();
    progressMotion =
        new Timeline(
            new KeyFrame(
                Duration.millis(120),
                new KeyValue(progress.progressProperty(), n, Interpolator.EASE_BOTH)));
    progressMotion.play();
    percentage.setText(String.format(Locale.ROOT, "%.0f%%", n * 100));
    primary.setDisable(true);
    primary.setText(n >= 1 ? tr("正在校验…", "Verifying…") : tr("正在下载…", "Downloading…"));
    detail.setText(
        n >= 1
            ? tr("正在校验更新包并准备安装。", "Verifying the download and preparing installation.")
            : tr(
                "下载期间可继续使用，完成后由你决定何时重启。",
                "Keep working. You can choose when to restart after the download."));
    dismissAction(tr("取消下载", "Cancel download"), cancel);
  }

  /** 展示校验和解压完成状态，点击安装后禁止二次操作；用户仍可选择稍后重启。 */
  @Override
  public void ready(Release release, Runnable install) {
    create();
    if (dismissed) return;
    show();
    cancellable = !release.mandatory;
    if (progressMotion != null) progressMotion.stop();
    visible(progressArea, true);
    progress.setProgress(1);
    percentage.setText("100%");
    title.setText(tr("更新已准备好", "Ready to install"));
    status.setText(tr("即将升级至 ", "Updating to version ") + release.version);
    notes(release.notes);
    detail.setText(
        tr("重启后即可使用新版本，你的设置将会保留。", "Restart to use the new version. Your settings will be kept."));
    action(
        tr("安装并重启", "Install and restart"),
        () -> {
          cancellable = false;
          close.setDisable(true);
          later.setDisable(true);
          primary.setText(tr("正在重启…", "Restarting…"));
          onClose = () -> {};
          install.run();
        });
    dismissAction(tr("稍后重启", "Restart later"), () -> {});
    later.setDisable(false);
  }

  /** 手动检查且没有更新时显示当前版本；恢复普通可关闭状态。 */
  @Override
  public void upToDate() {
    show();
    cancellable = true;
    resetProgress();
    notesHeading.setText(tr("版本信息", "VERSION INFO"));
    title.setText(tr("已是最新版本", "You're up to date"));
    status.setText(tr("当前版本 ", "Current version ") + config.version);
    notes(
        tr(
            "你正在使用最新版本，感谢保持更新。",
            "You're running the latest version. Thanks for staying up to date."));
    detail.setText(tr("有新版本时会及时通知你。", "We'll let you know when a new version is available."));
    visible(primary, false);
    dismissAction(tr("完成", "Done"), () -> {});
    later.setDisable(false);
  }

  /** 展示可诊断的错误信息，允许关闭并继续使用当前版本，不自动退出宿主。 */
  @Override
  public void error(Throwable error) {
    show();
    cancellable = true;
    resetProgress();
    title.setText(tr("暂时无法完成更新", "Update couldn't finish"));
    status.setText(tr("请稍后再试，或检查网络连接。", "Try again later or check your connection."));
    notes(error.getMessage() == null ? error.toString() : error.getMessage());
    notesHeading.setText(tr("详细信息", "DETAILS"));
    detail.setText(
        tr("你可以关闭此窗口，继续使用当前版本。", "Close this window to continue using the current version."));
    visible(primary, false);
    dismissAction(tr("关闭", "Close"), () -> {});
    later.setDisable(false);
  }
}
