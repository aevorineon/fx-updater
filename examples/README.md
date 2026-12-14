# 示例索引

接入自己的项目先读 [第三节不同 JavaFX 项目的接入示例](../README.md#三接入-javafx-项目)；运行完整示例看 [第四节本地升级演练](../README.md#四从零演练一次真实升级)，再选择下面的模板。示例只保存在源码仓库，不进入 Maven 发布的框架 JAR。

| 目录/文件 | 解决什么问题 | 复制到哪里、改什么 |
| --- | --- | --- |
| [quick-start](quick-start/) | 可打包的完整 JavaFX 记事本，配套本地 Nginx，演练 1.0.0 → 1.1.0 | 整个目录复制到独立工作目录；按主 README 操作 |
| [quick-start/pom.xml](quick-start/pom.xml) | 业务版本、JavaFX、框架依赖、资源过滤和现有打包插件 | 自己的项目只合并需要的配置，勿整体覆盖原 POM |
| [quick-start/src/main/resources/fx-updater.properties](quick-start/src/main/resources/fx-updater.properties) | 描述当前运行程序 | 放宿主 resources 根目录；修改 app.id、来源、语言和安装类型 |
| [quick-start/release-draft.properties](quick-start/release-draft.properties) | 描述新版本，配置 notes 和 Windows ZIP | 放发布工作目录，不能放进客户端 resources；改 version、notes、包名和布局 |
| [quick-start/nginx.conf](quick-start/nginx.conf) | 本地静态更新服务器 | 复制到独立测试前缀；端口与客户端来源保持一致 |
| [github](github/) | 把清单和安装包托管到公开 GitHub Releases | 客户端替换仓库名，发布草稿改目标版本与资源；参见主 README 案例 A |
| [server](server/) | 使用自己的 HTTPS 服务器或 CDN | 客户端替换域名；发布包后最后切换清单；参见案例 B |
| [native](native/) | MSI、EXE、DEB、RPM、PKG、DMG 安装来源 | 选一份复制为 fx-updater.properties；必须核对真实安装器的权限和参数 |
| [java/BrandedApplication.java](java/BrandedApplication.java) | 语言、品牌 CSS、默认/自定义界面切换和离线预览 | 配合 theme 中的 CSS/配置，按主 README 案例 F 复制 |
| [theme/fx-updater.properties](theme/fx-updater.properties) | 品牌案例的客户端配置 | 复制到业务 resources 根目录；改身份、版本、仓库和语言 |
| [java/ConfiguredApplication.java](java/ConfiguredApplication.java) | Builder、保存回调、非标准安装路径、自定义主题 | 方法合并到宿主；传入真实应用版本和保存动作 |
| [java/CustomUpdateView.java](java/CustomUpdateView.java) | 完全替换更新界面 | 将类复制到自己的包，传给 FXUpdater.init(config, view) |
| [theme/updater-brand.css](theme/updater-brand.css) | 只修改默认窗口品牌颜色 | 复制到宿主 resources/themes，通过 getResource URL 加载 |
| [release-draft.properties](release-draft.properties) | 多平台、多架构和七种格式字段参考 | 按实际打包布局修改，未发布的资源整组删除，不能直接上传草稿 |

所有案例使用 `desk-notes` 作为业务示例。`lxwise/desk-notes`、example.com 均为需要自行替换的示例地址，并不表示已经存在可用发布。只有 quick-start 的 localhost 地址可配合给出的 Nginx 配置直接本地运行。

统一约定：更新说明始终写在发布草稿 `.properties` 的 `notes` 字段，使用 `\n` 换行；无需另建 Markdown 更新说明文件。`size` 和 `sha256` 由框架发布工具生成，不能填演示数字当作真实校验值。
