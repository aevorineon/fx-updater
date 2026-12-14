package com.lxwise.updater;

/** 宿主自定义界面的接口，全部回调在 JavaFX 线程执行。动作由框架提供，界面只负责展示和转发；不要在这些方法中做耗时工作。 */
public interface UpdateView {
  /** 显示手动检查状态；后台检查默认没有此回调。 */
  void checking();

  /**
   * 可取消检查的新接口；旧自定义窗口只实现 checking() 仍可使用。
   *
   * @param cancel 用户关闭检查界面时的取消动作
   */
  default void checking(Runnable cancel) {
    checking();
  }

  /**
   * 显示更新说明；download 触发下载，later 表示稍后。mandatory=true 时界面应禁止跳过。
   *
   * @param release 目标版本、说明及强制升级策略
   * @param download 点击下载后调用的框架动作
   * @param later 用户暂不更新时的动作
   */
  void available(Release release, Runnable download, Runnable later);

  /**
   * fraction 为 0–1 的下载比例；cancel 可中断任务，已下载分片保留。
   *
   * @param fraction 当前完成比例，范围 0–1
   * @param cancel 用户取消检查/下载时调用
   */
  void progress(double fraction, Runnable cancel);

  /**
   * 下载、校验及准备均完成，只有用户确认后才调用 install。
   *
   * @param release 已经准备完成的资源
   * @param install 用户确认退出并安装时调用
   */
  void ready(Release release, Runnable install);

  /** 手动检查没有发现更新；可只显示简短通知。 */
  void upToDate();

  /**
   * 检查、下载或安装准备失败，展示错误并允许用户继续使用宿主。
   *
   * @param error 框架捕获的错误，供宿主展示和诊断
   */
  void error(Throwable error);
}
