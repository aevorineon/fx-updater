package com.lxwise.updater;

import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import javafx.application.Platform;

/**
 * JavaFX 应用的更新入口，每个 JVM 仅初始化一个实例。
 *
 * <p>在主窗口显示、业务初始化成功后调用 init：这既启动检查，也向安装助手确认新版健康。 网络、校验、解压与安装握手在守护线程执行；UpdateView 和 beforeExit 始终在
 * FX 线程执行。
 */
public final class FXUpdater implements AutoCloseable {
  private static volatile FXUpdater instance;
  private final UpdateConfig config;
  private final UpdateView view;
  private final UpdateClient client;
  private final ExecutorService worker;
  // 同一时刻只接受一个操作。generation 同时隔离取消/关闭前已经排队的 UI 回调。
  private boolean busy;
  private boolean checking;
  private volatile boolean closed;
  private volatile long generation;
  private Future<?> task;

  private FXUpdater(UpdateConfig c, UpdateView v) {
    config = c;
    view = v;
    client = new UpdateClient(c);
    worker =
        Executors.newSingleThreadExecutor(
            r -> {
              Thread t = new Thread(r, "fx-updater");
              t.setDaemon(true);
              return t;
            });
  }

  /**
   * 读取宿主 classpath 根目录的 UTF-8 fx-updater.properties，使用默认窗口。
   *
   * @param application 宿主类，用于读取 classpath 配置
   * @return 此 JVM 的更新器实例
   * @throws IOException 配置读取或新版启动回执失败
   */
  public static FXUpdater init(Class<?> application) throws IOException {
    return init(UpdateConfig.load(application), null);
  }

  /**
   * 初始化并确认启动成功；custom 为 null 时使用默认窗口。 配置 automatic(false) 只关闭启动检查，启动回执和旧文件清理仍会执行。
   *
   * @param config 已验证的宿主配置
   * @param custom 自定义界面，null 使用默认窗口
   * @return 此 JVM 的更新器实例
   * @throws IOException 新版启动事务不匹配或写回执失败
   */
  public static synchronized FXUpdater init(UpdateConfig config, UpdateView custom)
      throws IOException {
    if (!Platform.isFxApplicationThread())
      throw new IllegalStateException("Initialize on JavaFX thread after application startup");
    if (instance != null) throw new IllegalStateException("Updater already initialized");
    Installer.acknowledge(config);
    FXUpdater u = new FXUpdater(config, custom == null ? new DefaultUpdateView(config) : custom);
    instance = u;
    u.worker.submit(
        () -> {
          // 新版回执与助手写 installed 有短暂竞争，重复几轮让首次启动即可清理。
          for (int i = 0; i < 8; i++) {
            Maintenance.run(config);
            try {
              Thread.sleep(500);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              return;
            }
          }
        });
    if (config.automatic) u.check(false);
    return u;
  }

  /** 菜单/按钮调用的手动检查：即使没有新版，也显示“已是最新版本”。 */
  public static void checkUpdate() {
    FXUpdater u = instance;
    if (u == null) throw new IllegalStateException("Call init first");
    u.check(true);
  }

  /**
   * 检查更新；false 为后台检查，无新版或网络失败时仅记录日志，不打扰用户。
   *
   * @param showWhenCurrent true 显示检查结果，false 仅在有新版时提示
   */
  public synchronized void check(boolean showWhenCurrent) {
    // 手动检查优先替换正在进行的后台检查，不丢弃用户的首次点击。
    // 下载或安装期间保持当前事务，不允许检查动作打断它。
    if (busy) {
      if (!checking || !showWhenCurrent) return;
      cancel();
    }
    checking = true;
    submit(
        token -> {
          Optional<Release> release;
          try {
            release = client.check();
          } catch (InterruptedException interrupted) {
            throw interrupted;
          } catch (Exception error) {
            if (showWhenCurrent) throw error;
            System.getLogger("fx-updater")
                .log(
                    System.Logger.Level.WARNING,
                    "Background update check failed: " + error.getMessage());
            return null;
          }
          if (release.isPresent()) {
            Release r = release.get();
            return () -> view.available(r, () -> download(r), this::cancel);
          }
          return showWhenCurrent ? view::upToDate : null;
        });
    // 不等待维护任务、连接或首字节；下一次 FX pulse 就能显示可取消的窗口。
    if (showWhenCurrent) ui(generation, () -> view.checking(this::cancel));
  }

  /**
   * 下载并验证选中的发布包，准备完成后等待用户点击安装，期间不退出宿主。
   *
   * @param r 由当前客户端校验并选中的发布资源
   */
  public void download(Release r) {
    submit(
        token -> {
          // 连接/首字节也可能很慢，先提供取消动作，不等待第一次收到下载字节。
          ui(token, () -> view.progress(0, this::cancel));
          Path file = client.download(r, n -> ui(token, () -> view.progress(n, this::cancel)));
          Path job = Installer.prepare(r, file, config);
          return () -> view.ready(r, () -> install(job));
        });
  }

  /** 先让宿主保存状态，再异步等待独立助手就绪，最后请求 JavaFX 正常退出。 */
  private void install(Path job) {
    try {
      config.beforeExit.run();
      submit(
          token -> {
            Installer.launch(job);
            return Platform::exit;
          });
    } catch (Exception e) {
      view.error(e);
    }
  }

  /** 完成后才释放给 UI 的最终回调，避免自定义界面立即下载时因 busy 尚未复位而失效。 */
  private synchronized void submit(Work work) {
    if (closed) throw new IllegalStateException("Updater is closed");
    if (busy) return;
    busy = true;
    long token = ++generation;
    task =
        worker.submit(
            () -> {
              Runnable result = null;
              try {
                result = work.run(token);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              } catch (Exception e) {
                if (!Thread.currentThread().isInterrupted()) result = () -> view.error(e);
              } finally {
                synchronized (FXUpdater.this) {
                  if (token == generation) {
                    busy = false;
                    checking = false;
                  }
                }
              }
              if (result != null) ui(token, result);
            });
  }

  /** 两次核对代次：取消可以同时丢弃 worker 尚未提交和 FX 队列尚未执行的旧回调。 */
  private void ui(long token, Runnable action) {
    if (closed || token != generation) return;
    Platform.runLater(
        () -> {
          if (!closed && token == generation) action.run();
        });
  }

  /** 中断当前检查/下载并使旧回调失效；已下载的分片保留用于下一次断点续传。 */
  public synchronized void cancel() {
    generation++;
    busy = false;
    checking = false;
    if (task != null) task.cancel(true);
  }

  /** 释放守护线程；建议从 Application.stop 调用。不会清理未确认成功的安装事务。 */
  @Override
  public void close() {
    synchronized (this) {
      if (closed) return;
      closed = true;
      cancel();
      worker.shutdownNow();
    }
    synchronized (FXUpdater.class) {
      if (instance == this) instance = null;
    }
  }

  /** 返回最终界面动作；进度类中间状态单独通过带代次的 ui 提交。 */
  @FunctionalInterface
  private interface Work {
    Runnable run(long token) throws Exception;
  }
}
