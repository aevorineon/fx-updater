package com.lxwise.updater;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javafx.application.Platform;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.stage.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;

/** 默认窗口回归与截图：检查中英文、CSS 覆盖、进度、强制更新、取消和调度器迟到回调。 */
class ViewTest {
  /** 复用同一 JavaFX runtime 验证所有界面状态，最后关闭工具实例和窗口平台。 */
  @Test
  void localizedDefaultWindowAndStylesheet() throws Exception {
    Path customCss = Paths.get("target", "custom-test.css");
    Files.writeString(customCss, ".update-title { -fx-font-size:23px; }");
    CountDownLatch started = new CountDownLatch(1);
    Platform.startup(
        () -> {
          Platform.setImplicitExit(false);
          started.countDown();
        });
    assertTrue(started.await(15, TimeUnit.SECONDS));
    try {
      for (Locale locale : List.of(Locale.SIMPLIFIED_CHINESE, Locale.ENGLISH)) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Platform.runLater(
            () -> {
              try {
                UpdateConfig c =
                    UpdateConfig.builder()
                        .appId("demo.app")
                        .version("1.0.0")
                        .source("https://example.com/update.properties")
                        .locale(locale)
                        .stylesheet(customCss.toUri().toString())
                        .build();
                DefaultUpdateView view = new DefaultUpdateView(c);
                Release r =
                    new Release(
                        "1.1.0",
                        locale.getLanguage().equals("zh")
                            ? "更流畅的桌面体验\n\n• 优化启动速度和常驻内存占用\n• 改进通知、窗口和深色模式的显示效果\n• 修复网络中断后更新下载失败的问题\n\n感谢使用，我们会持续优化每一个细节。"
                            : "A smoother desktop experience\n\n• Faster startup and lower memory usage\n• Improved notifications and window appearance\n• More reliable downloads after a network interruption\n\nThank you for keeping your application up to date.",
                        "a".repeat(64),
                        URI.create("https://example.com/app.zip"),
                        52L * 1024 * 1024,
                        PackageType.APP_IMAGE,
                        false,
                        "",
                        "");
                view.available(r, () -> {}, () -> {});
                Stage stage =
                    (Stage)
                        Window.getWindows().stream()
                            .filter(Window::isShowing)
                            .findFirst()
                            .orElseThrow();
                assertEquals(StageStyle.TRANSPARENT, stage.getStyle());
                Scene scene = stage.getScene();
                scene.getRoot().applyCss();
                scene.getRoot().layout();
                assertTrue(scene.getStylesheets().get(0).endsWith("updater.css"));
                assertTrue(((Label) scene.lookup(".update-title")).getText().contains("1.1.0"));
                assertTrue(scene.getStylesheets().contains(customCss.toUri().toString()));
                assertTrue(
                    ((Label) scene.lookup(".update-title"))
                        .getText()
                        .contains(locale.getLanguage().equals("zh") ? "发现" : "Version"));
                WritableImage image = scene.snapshot(null);
                BufferedImage png =
                    new BufferedImage(
                        (int) image.getWidth(),
                        (int) image.getHeight(),
                        BufferedImage.TYPE_INT_ARGB);
                for (int y = 0; y < png.getHeight(); y++)
                  for (int x = 0; x < png.getWidth(); x++)
                    png.setRGB(x, y, image.getPixelReader().getArgb(x, y));
                Path path = Paths.get("target", "ui-" + locale.getLanguage() + ".png");
                ImageIO.write(png, "png", path.toFile());
                Button primary = (Button) scene.lookup(".update-primary");
                assertTrue(
                    primary.localToScene(primary.getBoundsInLocal()).getMaxY()
                        < scene.getHeight() - 16,
                    "Action buttons should fit in the window");
                view.progress(.42, () -> {});
                assertEquals("42%", ((Label) scene.lookup(".update-percentage")).getText());
                assertTrue(primary.isDisabled());
                view.ready(r, () -> {});
                assertFalse(primary.isDisabled());
                assertEquals(1, ((ProgressBar) scene.lookup(".progress-bar")).getProgress());
                ((Button) scene.lookup(".update-secondary")).fire();
                assertFalse(stage.isShowing());
                view.progress(.5, () -> {});
                assertFalse(stage.isShowing(), "Late progress must not reopen a dismissed window");
                view.ready(r, () -> {});
                assertFalse(
                    stage.isShowing(), "Late completion must not reopen a dismissed window");
                Release mandatory =
                    new Release(
                        r.version,
                        r.notes,
                        r.sha256,
                        r.url,
                        r.size,
                        r.type,
                        true,
                        r.entry,
                        r.archiveRoot);
                view.available(mandatory, () -> {}, () -> {});
                assertTrue(((Button) scene.lookup(".update-close")).isDisabled());
                assertFalse(scene.lookup(".update-secondary").isManaged());
                stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST));
                assertTrue(stage.isShowing());
                view.error(new java.io.IOException("Connection interrupted"));
                assertFalse(((Button) scene.lookup(".update-close")).isDisabled());
                Button secondary = (Button) scene.lookup(".update-secondary");
                secondary.setDisable(true);
                java.util.concurrent.atomic.AtomicInteger cancelled =
                    new java.util.concurrent.atomic.AtomicInteger();
                view.checking(cancelled::incrementAndGet);
                assertFalse(secondary.isDisabled(), "A new state must reset old disabled controls");
                ((Button) scene.lookup(".update-close")).fire();
                assertEquals(
                    1, cancelled.get(), "Closing checking must cancel the underlying task");
                assertFalse(stage.isShowing());
                done.complete(null);
              } catch (Throwable e) {
                done.completeExceptionally(e);
              }
            });
        done.get(15, TimeUnit.SECONDS);
      }
      // 后台检查排在维护任务之后；首次手动点击仍必须立即显示窗口，并替换后台检查。
      CountDownLatch immediateCheck = new CountDownLatch(1);
      CompletableFuture<FXUpdater> immediateUpdater = new CompletableFuture<>();
      Platform.runLater(() -> {
        try {
          UpdateConfig config = UpdateConfig.builder().appId("first.click.test").version("1.0.0")
              .source("http://127.0.0.1:1/update.properties").build();
          UpdateView view = new UpdateView() {
            public void checking() {}
            public void checking(Runnable cancel) { immediateCheck.countDown(); cancel.run(); }
            public void available(Release r, Runnable download, Runnable later) { fail("Cancelled check"); }
            public void progress(double n, Runnable cancel) { fail("Unexpected download"); }
            public void ready(Release r, Runnable install) { fail("Unexpected install"); }
            public void upToDate() { fail("Cancelled check"); }
            public void error(Throwable error) { fail("Cancelled check"); }
          };
          FXUpdater updater = FXUpdater.init(config, view);
          immediateUpdater.complete(updater);
          FXUpdater.checkUpdate();
        } catch (Throwable error) { immediateUpdater.completeExceptionally(error); }
      });
      FXUpdater immediate = immediateUpdater.get(5, TimeUnit.SECONDS);
      try { assertTrue(immediateCheck.await(1, TimeUnit.SECONDS), "First click must not wait for maintenance"); }
      finally { immediate.close(); }
      // 默认取消动作必须传到调度器，取消前已经排队的错误回调不能再次打开窗口。
      CountDownLatch cancelled = new CountDownLatch(1);
      CountDownLatch downloadStarted = new CountDownLatch(1);
      java.util.concurrent.atomic.AtomicInteger failures =
          new java.util.concurrent.atomic.AtomicInteger();
      CompletableFuture<FXUpdater> created = new CompletableFuture<>();
      Platform.runLater(
          () -> {
            try {
              UpdateConfig config =
                  UpdateConfig.builder()
                      .appId("cancel.test")
                      .version("1.0.0")
                      .source("http://127.0.0.1:1/update.properties")
                      .automatic(false)
                      .build();
              UpdateView custom =
                  new UpdateView() {
                    public void checking() {}

                    public void checking(Runnable cancel) {
                      cancel.run();
                      cancelled.countDown();
                    }

                    public void available(Release r, Runnable download, Runnable later) {
                      failures.incrementAndGet();
                    }

                    public void progress(double n, Runnable cancel) {
                      cancel.run();
                      downloadStarted.countDown();
                    }

                    public void ready(Release r, Runnable install) {
                      failures.incrementAndGet();
                    }

                    public void upToDate() {
                      failures.incrementAndGet();
                    }

                    public void error(Throwable error) {
                      failures.incrementAndGet();
                    }
                  };
              FXUpdater u = FXUpdater.init(config, custom);
              created.complete(u);
              u.check(true);
            } catch (Throwable error) {
              created.completeExceptionally(error);
            }
          });
      FXUpdater u = created.get(5, TimeUnit.SECONDS);
      try {
        assertTrue(cancelled.await(10, TimeUnit.SECONDS));
        CompletableFuture<Void> drained = new CompletableFuture<>();
        Platform.runLater(() -> drained.complete(null));
        drained.get(5, TimeUnit.SECONDS);
        assertEquals(0, failures.get());
        // 即使未收到响应字节，也应先给 UI 下载取消动作；取消后旧错误不能回显。
        Platform.runLater(
            () ->
                u.download(
                    new Release(
                        "1.1.0",
                        "",
                        "a".repeat(64),
                        URI.create("http://127.0.0.1:1/app.zip"),
                        1,
                        PackageType.APP_IMAGE,
                        false,
                        "",
                        "")));
        assertTrue(
            downloadStarted.await(5, TimeUnit.SECONDS),
            "Cancellation must be offered before receiving bytes");
        CompletableFuture<Void> downloadDrained = new CompletableFuture<>();
        Platform.runLater(() -> downloadDrained.complete(null));
        downloadDrained.get(5, TimeUnit.SECONDS);
        assertEquals(0, failures.get());
      } finally {
        u.close();
      }
    } finally {
      Platform.exit();
    }
  }
}
