## FXUpdater

<p align="center">
  <a href="https://github.com/aevorineon/fx-updater/">
    <img src="./doc/fx-updater.png" alt="FXUpdater" ">
  </a>
</p>

<p align="center">
FXUpdater是一个JavaFX 应用程序的自动更新启动器。提供了一个一体化的方案来解决基于JavaFX 框架并打包为独立桌面应用程序的应用程序的更新升级问题。
</p>

<p align="center">
   <a target="_blank" href="https://github.com/aevorineon/fx-updater">
      <img src="https://img.shields.io/hexpm/l/plug.svg"/>
      <img src="https://img.shields.io/badge/build-maven-green"/>
      <img src="https://img.shields.io/badge/java-11%2B-%23F27E3F"/>
   </a>
</p>

> **版本**：3.0.0-SNAPSHOT | **Maven 坐标**：`io.github.lxwise:fx-updater:3.0.0-SNAPSHOT`
> 框架最低 Java 11，JavaFX 由业务项目提供。本文完整演练使用 JDK 25、JavaFX 23 和 Windows 本地 Nginx。

[English](README.en.md) · [示例文件导航](examples/README.md)

### 当前快照版的获取方式

本次版本为 **3.0.0-SNAPSHOT**，使用 Sonatype Central 的快照仓库，不是正式版 Central 稳定仓库。业务项目除了依赖还需添加以下仓库（或先在框架源码执行 mvn install 使用本地构建）：

```xml
<repositories>
    <repository>
        <id>central-portal-snapshots</id>
        <url>https://central.sonatype.com/repository/maven-snapshots/</url>
        <releases><enabled>false</enabled></releases>
        <snapshots><enabled>true</enabled></snapshots>
    </repository>
</repositories>
```

以下未带快照后缀的“3.0.0”指未来正式版或 v3 系列，业务软件自己的 1.0.0/2.0.0 等版本保持不变。[Sonatype 快照说明](https://central.sonatype.org/publish/publish-portal-snapshots/)。

## 阅读路线

先读第一、二节理解文件和架构；第三节按不同 JavaFX 项目的结构讲解文件配置与代码接入，并说明 GitHub 发布时要修改的内容。第四节集中给出命令和完整本地升级演练。更多场景见第五节，参数查第六节，框架维护者的 Central 操作在第九节。

1. [先分清版本与配置文件](#一先分清版本与配置文件)
2. [v3 设计架构](#二v3-设计架构)
3. [接入 JavaFX 项目（不同项目的接入示例）](#三接入-javafx-项目)
4. [从零演练一次真实升级（本地 Nginx）](#四从零演练一次真实升级)
5. [更多接入案例](#五更多接入案例)
6. [配置参数逐项说明](#六配置参数逐项说明)
7. [发布工具与签名](#七发布工具与签名)
8. [故障排查与验收](#八故障排查与验收)
9. [框架维护与 Maven Central 发布](#九框架维护与-maven-central-发布)

## 一、先分清版本与配置文件

假设你写了一个叫 Desk Notes 的记事本，现在安装的是 1.0.0，准备发布 1.1.0：

| 名称 | 本文示例 | 在哪里修改 |
| --- | --- | --- |
| 框架版本 | fx-updater 3.0.0-SNAPSHOT | 业务 POM 的依赖版本，不随业务每次发布而改变 |
| 当前业务版本 | desk-notes 1.0.0 | 旧版业务 POM 顶部 version，打进旧程序 |
| 新业务版本 | desk-notes 1.1.0 | 新版业务 POM 顶部 version、发布草稿 version |

接入时需要区分以下文件：

| 文件 | 描述什么 | 放在哪里 | 谁读取 | 是否上传 |
| --- | --- | --- | --- | --- |
| `fx-updater.properties` | 当前安装的身份、版本和更新地址 | **业务项目** src/main/resources 根目录 | 客户端 init | 随业务应用打包，不单独上传 |
| `release-draft.properties` | 新版本、notes、各平台包文件及布局 | 业务项目根目录或发布工作目录 | 发布工具 manifest | 不直接上传 |
| `update.properties` | 自动填好真实大小和摘要的发布清单 | 发布工具输出目录 | 客户端通过网络读取 | 与安装包一起上传 |
| `fx-release.properties` | 完整 ZIP 镜像的身份和版本证明 | 工具写入镜像根目录 | 安装前校验 | 自动随 ZIP 发布，不用手写 |

**更新说明只维护在发布草稿的 `notes` 中，用 `\n` 换行，不需要另建 Markdown 说明文件。**

```properties
# 客户端 fx-updater.properties：当前正在运行的版本
app.id=desk-notes
app.version=1.0.0
update.source=github:your-name/desk-notes
```

```properties
# 发布端 release-draft.properties：准备发布的目标版本
app.id=desk-notes
version=1.1.0
notes=Desk Notes 1.1.0\n\n• 改善编辑体验\n• 修复已知问题
windows-x64.app-image.file=desk-notes-1.1.0-windows-x64.zip
windows-x64.app-image.root=desk-notes
windows-x64.app-image.entry=desk-notes.exe
```

草稿没有 size/sha256，不能直接重命名上传。后面的发布命令会从真实 ZIP 生成这两项。

## 二、v3 设计架构

### 少量接入入口，复杂安装逻辑留在框架内部

```mermaid
flowchart TD
    Host[业务 JavaFX 应用] --> Config[UpdateConfig 客户端配置]
    Host --> Entry[FXUpdater 初始化与调度]
    Entry --> Client[UpdateClient 清单与下载校验]
    Entry --> View[UpdateView 界面接口]
    View --> Default[默认中英文窗口与 CSS]
    View --> Custom[宿主自定义界面]
    Client --> Prepare[内部安装模块 验证与解压暂存]
    Prepare --> Helper[独立 PowerShell 或 sh 助手]
    Helper --> New[旧进程退出后 安装并启动新版]
    New --> Receipt[新版 init 健康回执]
    Receipt --> Cleanup[Maintenance 成功后清理旧文件]
    Publisher[发布者] --> Tool[ReleaseTool 生成包和清单]
    Tool --> Storage[HTTPS 或公开 GitHub Releases]
    Storage --> Client
```

| 模块 | 工作 | 接入者需要做什么 |
| --- | --- | --- |
| FXUpdater | 每 JVM 一个实例，调度检查、下载、安装、生命周期 | 初始化，绑定手动检查，退出时 close |
| UpdateConfig | 读取配置、默认值和参数校验 | 修改客户端配置，或使用 Builder |
| UpdateClient | HTTPS、GitHub 固定版本、验签、Range 续传和摘要校验 | 普通接入不用直接调用；底层方法阻塞 |
| UpdateView / DefaultUpdateView | 默认 UI 或业务自定义 UI，回调在 FX 线程 | 改颜色用 CSS，全替换时实现接口 |
| Installer / Archives / InstallPlan | 内部事务准备、安全解压、系统命令 | 内部实现，不直接调用 |
| install.ps1 / install.sh | 独立于旧 JVM，等待退出、替换、重启、回执与回滚 | 必需运行时资源，不是多余测试脚本 |
| Maintenance | 成功事务清理，占用文件后续重试 | 自动运行 |
| ReleaseTool | metadata/image/manifest/keys/sign 命令 | 发布端使用，同一个 JAR 提供 |

运行时使用 JDK 自带 HTTP、ZIP、加密和日志能力，没有额外 JSON、HTTP、UI 或日志第三方运行时库。JavaFX Controls 是 provided，JUnit 只用于测试。文档、示例和测试不进入运行时 JAR。

### 一次升级的顺序

1. 业务数据和主窗口初始化成功，在 FX 线程调用 init。
2. 框架按系统、JVM 架构、当前安装类型选包，不会把 MSI 安装版盲目切换为 ZIP。
3. 下载、校验和解压在后台执行，用户确认安装前不退出宿主。
4. 用户确认后，先运行 beforeExit 保存动作，再启动独立助手；助手就绪后调用 Platform.exit。
5. 宿主 stop 释放业务线程和连接，旧进程真正退出后助手才修改程序文件。
6. 新版再次 init，核对应用 ID、目标版本与位置后确认健康。
7. 成功后清理旧目录、暂存和下载包；镜像启动失败时恢复旧目录，保留诊断现场。

app-image/DMG 支持目录回滚。原生安装器由系统管理自己的事务。程序回滚不会撤销数据库迁移或外部文件变化。

## 三、接入 JavaFX 项目

本节面向不同类型的 JavaFX 业务项目，说明**文件放在哪里、代码接在哪里、哪些参数必须换成自己的**。先完成下面的通用配置，再选择与你项目结构相似的示例。打包命令、目录复制和真实安装操作放在第四节。

不要求把自己的项目改成示例记事本，也不要求更换已有打包插件。文中的 MyApp、my-app、your-name 都是示例名称。

### 1. 所有项目都先准备这几处改动

| 文件或位置 | 需要做什么 | 是否随客户端打包 |
| --- | --- | --- |
| 业务 pom.xml | 增加 fx-updater 依赖，配置业务版本过滤 | Maven 用来构建项目 |
| src/main/resources/fx-updater.properties | 配置当前应用身份、版本和更新来源 | 是 |
| 已有 Application 类 | 主界面和数据初始化成功后 init，退出时 close | 是 |
| 已有按钮、菜单或 Controller | 将手动检查动作绑定到 checkUpdate | 是 |
| 业务根目录 release-draft.properties | 发布时填写新版本、notes 和各平台的包 | 否，只在发布端使用 |

**框架依赖：** 放进现有 dependencies，保留原有 JavaFX 依赖。

```xml
<dependency>
    <groupId>io.github.lxwise</groupId>
    <artifactId>fx-updater</artifactId>
    <version>3.0.0-SNAPSHOT</version>
</dependency>
```

**业务版本：** 例如自己的 POM 顶部 version 是 2.0.0，下面客户端的当前版本就应是 2.0.0。框架依赖 3.0.0-SNAPSHOT 和业务版本是两回事。

**资源过滤：** 合并到现有 build/resources，不要整体覆盖 POM，也不要创建重复的 build 节点。

```xml
<resources>
    <resource>
        <directory>src/main/resources</directory>
        <filtering>false</filtering>
        <excludes><exclude>fx-updater.properties</exclude></excludes>
    </resource>
    <resource>
        <directory>src/main/resources</directory>
        <filtering>true</filtering>
        <includes><include>fx-updater.properties</include></includes>
    </resource>
</resources>
```

它只把配置里的业务版本占位符替换掉，其他图片等资源不做文本过滤。已有类似规则时整合即可。不使用过滤时，app.version 直接填真实版本，并在每次发布时同步修改。

**客户端配置：** 从 [GitHub 模板](examples/github/fx-updater.properties) 复制到业务 src/main/resources 根目录，改成自己的信息：

```properties
app.id=my-app
app.version=${project.version}
update.source=github:your-name/my-app
app.package=app-image
update.automatic=true
update.locale=zh-CN
update.allowHttp=false
```

| 参数 | 需要替换为什么 |
| --- | --- |
| app.id | 自己软件的稳定身份；可以和仓库名、Java 类名不同，但客户端与发布草稿必须一致 |
| app.version | 保留占位符，由 Maven 写入当前业务版本；不填框架版本 |
| update.source | 自己业务软件的公开 GitHub 仓库，不填 fx-updater 框架仓库 |
| app.package | 本例是完整镜像 ZIP；已安装 MSI、EXE 等类型应使用对应类型 |
| update.automatic | 是否启动后自动检查；false 不影响手动检查 |
| update.locale | 中文 zh-CN 或英文 en，也可以省略跟随系统 |
| update.allowHttp | GitHub 使用 HTTPS，保持 false |

这份配置只描述当前程序，不在这里写新版 notes。你的仓库将来需要在最新稳定 Release 的附件里提供 update.properties。

### 2. 示例 A：直接用 Java 代码创建窗口的项目

适用于记事本、小工具、监控面板等，在 Application.start 中直接创建场景。把下面三个位置的调用合并进自己的 Application：

```java
import com.lxwise.updater.FXUpdater;
import com.lxwise.updater.UpdateConfig;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import java.io.IOException;

public class MyApplication extends Application {
    private FXUpdater updater;

    @Override
    public void start(Stage stage) throws IOException {
        UpdateConfig config = UpdateConfig.load(MyApplication.class);
        Button checkButton = new Button("检查更新");
        checkButton.setOnAction(event -> FXUpdater.checkUpdate());

        // 实际项目继续使用自己的业务界面。
        stage.setScene(new Scene(new VBox(checkButton), 640, 420));
        stage.setTitle("MyApp " + config.version);
        stage.show();

        // 数据和主窗口初始化成功后，在 FX 线程注册一次。
        updater = FXUpdater.init(config, null);
    }

    @Override
    public void stop() {
        // 保留业务原来的保存数据、停止任务、关闭连接池等逻辑。
        if (updater != null) updater.close();
    }
}
```

MyApplication 换成自己的类名。已有 Launcher 继续作为打包入口，不需要改成框架的类。init 可以抛 IOException，纳入已有启动错误处理。完整可打包的项目参考 [quick-start](examples/quick-start/)，不必把它整个复制进自己的项目。

### 3. 示例 B：FXML + Controller 的项目

适用于库存管理、数据库管理、办公客户端等已有 FXML 的项目。依赖和客户端配置与示例 A 相同，更新器仍由 Application 管理，不由每个 Controller 各建一份。

**Application 中：** 保留原加载界面代码，在主窗口成功显示后初始化。

```java
// 类字段：private FXUpdater updater;

FXMLLoader loader = new FXMLLoader(getClass().getResource("/view/main.fxml"));
Parent root = loader.load();
stage.setScene(new Scene(root));
stage.show();
updater = FXUpdater.init(MyApplication.class);

// 在已有 stop 中：if (updater != null) updater.close();
```

这里的 /view/main.fxml 换成自己的资源路径，MyApplication 换成实际 Application 类；FXMLLoader/Parent/Scene 使用项目现有 JavaFX 导入。

**FXML 中：** 已有检查更新按钮时，仅修改事件绑定，不必新增另一个按钮。例如在自己的布局内：

```xml
<Button text="检查更新" onAction="#onCheckUpdate" />
```

**该 FXML 对应的 Controller 中：**

```java
import com.lxwise.updater.FXUpdater;
import javafx.fxml.FXML;

public class MainController {
    @FXML
    private void onCheckUpdate() {
        FXUpdater.checkUpdate();
    }
}
```

沿用自己已有 Controller 类和 fx:controller 声明；如果原来用代码绑定事件，直接把其处理方法改为 checkUpdate 即可。不要在 Controller.initialize 中立即检查，此时 Application 可能还没完成 init；检查动作在用户点击后触发。

使用 Spring 或其他依赖注入加载 Controller 的项目也遵循这个位置关系：容器和业务界面成功启动后，在 FX 线程 init，按钮转发动作，退出时保留原容器关闭逻辑。

### 4. 示例 C：已有“自动检查更新”设置的项目

适用于有设置页的管理工具、常驻软件。先把客户端的 update.automatic 设为 false，避免框架检查和业务检查重复触发。

```java
updater = FXUpdater.init(MyApplication.class);
if (settings.isAutoUpdateEnabled()) {
    updater.check(false);
}
checkMenuItem.setOnAction(event -> FXUpdater.checkUpdate());
```

settings 和 checkMenuItem 分别换成自己已有的设置对象、菜单。保留 Application.stop 的资源释放。

- 自动开关开启：启动后后台检查，无更新或网络失败时不弹窗。
- 自动开关关闭：不做启动检查，手动菜单仍能使用。
- 无论开关状态如何都调用 init，否则手动入口和新版健康回执都不能工作。

### 5. 示例 D：已有统一配置体系，或需要保存业务状态的项目

不方便新增客户端 Properties 的项目，可以用 Builder 提供同样的信息；每项的意义不变。下面的 currentVersion、saveSession 都由业务已有代码提供：

```java
UpdateConfig config = UpdateConfig.builder()
    .appId("my-app")
    .version(currentVersion)
    .source("github:your-name/my-app")
    .automatic(true)
    .beforeExit(this::saveSession)
    .build();
updater = FXUpdater.init(config, null);
```

currentVersion 必须是实际打包的业务版本，不能一直写死旧值；saveSession 是已有的业务保存方法，在 FX 线程调用，异常会阻止本次安装。它不能代替 stop 里的线程、连接和容器关闭。

已有 Properties 配置对象时，也可用 UpdateConfig.load(properties)；调用方负责正确读取 UTF-8。配置只选一种来源，避免一份版本写在文件、另一份写死在代码里。

不使用 jpackage 的项目还需明确正式目录和入口：

```java
.root(Path.of("D:/Apps/MyApp"))
.executable(Path.of("D:/Apps/MyApp/MyApp.exe"))
```

Path 需导入 java.nio.file.Path。这只是 Windows 路径示意，要换成实际平台的正式安装位置，不能填 IDE 工程目录。标准 jpackage 布局通常自动识别，不需要写死绝对路径。

### 6. 不同项目的安装类型和外观如何选择

| 项目现状或需求 | 接入时怎么配置 |
| --- | --- |
| 完整可运行目录，包括启动器、应用 JAR 和运行时 | app.package=app-image，发布完整 ZIP |
| 已由 Windows MSI/EXE 安装 | app.package=msi/exe，发布对应安装器并验证其参数 |
| macOS .app 完整镜像、DMG、PKG | 分别选择 app-image/dmg/pkg，包布局按实际程序填写 |
| Linux DEB/RPM 安装 | 选择 deb/rpm，保留系统包管理器的升级关系 |
| 只想改品牌颜色 | 复制 [品牌 CSS](examples/theme/updater-brand.css)，用 stylesheet 加载资源 URL |
| 想把更新进度嵌入自己的设置页 | 实现 [UpdateView 示例](examples/java/CustomUpdateView.java)，将其传给 init |

“app.id=my-app”不要求启动器一定也叫 my-app.exe。app.id 是身份，root/entry 是真实打包布局，两者不能混为一谈。具体类型模板在 [native](examples/native/)，详细参数在第六节。

### 7. 给自己的项目准备 GitHub 发布草稿

客户端接好后，在业务根目录新增 release-draft.properties。它不放入 resources，也不随客户端打包。下面用 MyApp 的 2.1.0 作为即将发布的新版本：

```properties
app.id=my-app
version=2.1.0
tag=v2.1.0
notes=MyApp 2.1.0\n\n• 新增功能\n• 优化体验\n• 修复已知问题
mandatory=false

windows-x64.app-image.file=my-app-2.1.0-windows-x64.zip
windows-x64.app-image.root=MyApp
windows-x64.app-image.entry=MyApp.exe

macos-arm64.app-image.file=my-app-2.1.0-macos-arm64.zip
macos-arm64.app-image.root=MyApp.app
macos-arm64.app-image.entry=Contents/MacOS/MyApp

linux-x64.app-image.file=my-app-2.1.0-linux-x64.zip
linux-x64.app-image.root=MyApp
linux-x64.app-image.entry=bin/MyApp
```

| 草稿内容 | 自己项目应该改什么 |
| --- | --- |
| app.id | 与客户端完全一致 |
| version/tag | 本次要发布的真实版本及 GitHub 标签 |
| notes | 本次更新说明，用 \n 换行；只维护这一份 |
| file | 各平台将要上传的实际包名，不是 GitHub 的源码 ZIP |
| root | ZIP 内真实应用根目录，可能带 .app，不是硬盘安装路径 |
| entry | 相对于 root 的真实启动器，不重复写 root 前缀 |
| 平台条目 | 只保留本次确实构建并发布的平台，其他整组删除 |

例如只发 Windows 就删除上面的 macOS/Linux 两组。Intel 和 ARM 需分别构建；其他格式参考 [完整发布模板](examples/release-draft.properties)。size/sha256 由发布工具计算，不在草稿里编造数字。

框架的 manifest 工具不会自行替换发布草稿的占位符；草稿直接写本次目标版本，或由你自己的流水线在生成前明确替换。

### 8. 第一次发布与以后发布新版，各改哪些地方

假设当前业务是 2.0.0：首次发一个已经接入框架的 2.0.0 供用户安装；之后发布 2.1.0 才能验证从 2.0.0 自动升级。

| 项目内容 | 首次发布接入版本 2.0.0 | 发布新版 2.1.0 |
| --- | --- | --- |
| 业务 POM 顶部 version | 2.0.0 | 改为 2.1.0 |
| 客户端 app.version | Maven 过滤得到 2.0.0 | 重新打包后得到 2.1.0；手填值则手动改 |
| 客户端 app.id/source | 自己的稳定身份和业务仓库 | 保持不变 |
| 框架依赖 | 3.0.0-SNAPSHOT | 保持不变，除非专门升级框架 |
| 草稿 version/tag | 2.0.0 / v2.0.0 | 改为 2.1.0 / v2.1.0 |
| 草稿 notes | 首次发布说明 | 本次新增、优化与修复 |
| 草稿 file | 2.0.0 的真实包名 | 新版真实包名，通常包含 2.1.0 |
| 草稿 root/entry | 实际布局 | 布局未变则不改，入口相对位置保持稳定 |
| 发布产物 | 生成首版 ZIP 和 update.properties | 重新生成新版 ZIP、真实大小、摘要和清单 |
| GitHub Release | 新建 v2.0.0 | 新建 v2.1.0，保留旧版，不覆盖旧包 |

上一小节的草稿展示 2.1.0；如果正在首次发布 2.0.0，请先把其中 version、tag、notes 和文件名改为 2.0.0。不要让发布草稿声称是新版，但包里实际还是旧程序。

GitHub 托管时的发布顺序：

1. 用自己的打包方式生成各系统完整包。
2. 用框架发布工具根据草稿生成带真实校验字段的 update.properties。
3. 在客户端配置所指向的仓库中新建对应 tag 的草稿 Release。
4. 上传全部包与生成清单，启用签名时同时上传 .sig。
5. 附件齐全后公开为 latest 稳定发布。客户端读取的是清单 notes，不是 GitHub 页面描述。
6. 从保留的旧版点击检查，验证新版、说明、重启和数据保留。

详细打包和安装操作见第四节，发布工具参数见第七节。业务若仍使用历史更新协议，需要先手动安装这次接入 v3 的版本。


## 四、从零演练一次真实升级

本节完整验证：**Windows 旧版 1.0.0 → 本地 Nginx 提供 1.1.0 → 自动关闭、替换、打开新版、保留文字**。其他系统的打包要在对应系统执行。

所有 PowerShell 命令在**同一个终端窗口中按顺序执行**，变量会贯穿后续步骤。第一次使用全新的演练目录，不覆盖自己的正式安装。

### 第 1 步：准备工具和框架 JAR

需要完整 JDK（含 java/javac/jpackage）、Maven、Nginx。下面的 JDK/Nginx 路径要改成自己的：

```powershell
$env:JAVA_HOME='D:/develop/jdk-25'
$env:PATH="$env:JAVA_HOME/bin;$env:PATH"
java -version
mvn -version
jpackage --version
```

打开本框架仓库根目录，在终端执行：

```powershell
$sdk=(Get-Location).Path
mvn install
$tool=Join-Path $sdk 'target/fx-updater-3.0.0-SNAPSHOT.jar'
```

预期 BUILD SUCCESS，且 tool 路径存在。install 只安装到本地 Maven，不上传 Central。3.0.0 未公开发布时先执行本步骤；正式发布后，业务项目可以直接从 Central 引入。

### 第 2 步：复制完整示例并认识文件

```powershell
$lab='D:/fx-updater-lab'
New-Item -ItemType Directory -Force $lab | Out-Null
Copy-Item -LiteralPath (Join-Path $sdk 'examples/quick-start') -Destination "$lab/desk-notes" -Recurse
Set-Location "$lab/desk-notes"
```

这条复制命令在全新 lab 中只执行一次。目录如下：

```text
desk-notes/
  pom.xml                          业务版本、依赖、资源过滤、打包插件
  src/main/java/example/
    Launcher.java                  普通启动类，打包插件的 mainClass
    DeskNotes.java                 业务窗口、手动按钮、init、退出保存
  src/main/resources/
    fx-updater.properties          当前客户端身份、版本、更新来源
  release-draft.properties          新版本、notes、Windows 包及 ZIP 布局
  nginx.conf                       本地静态文件服务器配置
```

| 文件 | 本例已配置什么 | 接自己的软件时改哪里 |
| --- | --- | --- |
| pom.xml | 业务 1.0.0，框架 3.0.0-SNAPSHOT，JavaFX 和打包插件 | 保留业务 POM，只合并依赖和资源规则 |
| Launcher.java | 启动 DeskNotes Application | 已有入口可继续使用，不必新增 |
| DeskNotes.java | show 后 init，按钮手动检查，stop 保存文字 | 在已有 Application 对应位置补调用 |
| fx-updater.properties | desk-notes、localhost:18792、手动检查 | app.id、来源、语言、包类型 |
| release-draft.properties | 目标 1.1.0，notes 和完整 ZIP | 目标版本、说明、实际包名和 root/entry |
| nginx.conf | 监听 localhost:18792，提供 html 文件 | Nginx 路径和端口；不覆盖现有主配置 |

本例客户端 app.version=${project.version} 由 Maven 替换。文字保存到用户主目录 .desk-notes/memo.txt，位于安装目录外。

### 第 3 步：打包旧版，复制到独立安装目录

```powershell
mvn jfx:package
$images=@(Get-ChildItem target/javafx -Directory | Where-Object { Test-Path (Join-Path $_.FullName 'desk-notes.exe') })
if ($images.Count -ne 1) { throw '没有找到唯一完整镜像，请检查打包日志' }
Move-Item -LiteralPath $images[0].FullName -Destination "$lab/initial-build"
New-Item -ItemType Directory -Force "$lab/installed" | Out-Null
Copy-Item -LiteralPath "$lab/initial-build" -Destination "$lab/installed/desk-notes" -Recurse
$installed="$lab/installed/desk-notes"
```

后面运行 installed 中的旧版。不要运行 target 中的 EXE 再重建同一目录，打包插件会清理构建输出。initial-build 保留第一版原始镜像，后续打包不会影响正在测试的安装。

### 第 4 步：启动独立本地 Nginx 和旧应用

```powershell
$server="$lab/update-server"
$nginx='D:/develop/nginx-1.31.1/nginx.exe'
New-Item -ItemType Directory -Force "$server/html","$server/logs","$server/temp" | Out-Null
Copy-Item -LiteralPath nginx.conf -Destination "$server/nginx.conf"
# 暂时提供同版清单，首次点击应显示“已是最新版本”。
[IO.File]::WriteAllText("$server/html/update.properties", "app.id=desk-notes`nversion=1.0.0`n")
& $nginx -t -p "$server/" -c nginx.conf
```

确认最后显示配置检查成功，并确认 18792 没被现有实例占用。再执行：

```powershell
Start-Process -FilePath $nginx -ArgumentList @('-p',"$server/",'-c','nginx.conf') -WindowStyle Hidden
Invoke-WebRequest 'http://127.0.0.1:18792/update.properties' -UseBasicParsing
Start-Process -FilePath "$installed/desk-notes.exe" -WorkingDirectory $installed -WindowStyle Normal
```

预期：业务窗口显示 **Desk Notes 1.0.0**。输入文字，点“检查更新”，看到已是最新版本。关闭更新窗口，保留业务窗口继续运行。

如果改端口，必须同步改 nginx.conf 和客户端来源 URL，并重新打包客户端。测试配置 update.allowHttp=true 仅用于 localhost，正式服务器改 HTTPS 并关闭此开关。

### 第 5 步：准备新版 1.1.0 和更新说明

打开演练项目 pom.xml，**只把项目顶部 version 从 1.0.0 改成 1.1.0**。fx-updater 依赖仍是 3.0.0-SNAPSHOT，打包插件仍保留其版本。

打开根目录 release-draft.properties：

```properties
app.id=desk-notes
version=1.1.0
tag=v1.1.0
notes=Desk Notes 1.1.0\n\n• 优化编辑体验\n• 改善更新稳定性\n\n升级前输入的文字会保留。
mandatory=false
windows-x64.app-image.file=desk-notes-1.1.0-windows-x64.zip
windows-x64.app-image.root=desk-notes
windows-x64.app-image.entry=desk-notes.exe
```

| 参数 | 应该填什么 |
| --- | --- |
| app.id | 与旧版客户端相同，不因版本变化而改变 |
| version | 新版业务版本，必须与新版 POM 相同 |
| tag | GitHub 真实标签，本地服务器保留也无妨 |
| notes | 用户看到的纯文本更新说明，\n 表示换行 |
| file | 将要生成并上传的 ZIP 名称，逐字一致 |
| root | ZIP 顶层应用目录，本例统一为 desk-notes |
| entry | 相对于 root 的可执行入口，不带 root 前缀 |

### 第 6 步：打包新版，生成 ZIP 和完整清单

```powershell
mvn jfx:package
$newImages=@(Get-ChildItem target/javafx -Directory | Where-Object { Test-Path (Join-Path $_.FullName 'desk-notes.exe') })
if ($newImages.Count -ne 1) { throw '没有找到唯一的新版镜像' }
New-Item -ItemType Directory -Force "$lab/release-image" | Out-Null
Copy-Item -LiteralPath $newImages[0].FullName -Destination "$lab/release-image/desk-notes" -Recurse
java -jar $tool image "$lab/release-image/desk-notes" desk-notes 1.1.0 "$server/html/desk-notes-1.1.0-windows-x64.zip"
java -jar $tool manifest release-draft.properties "$server/html" "$server/html/update.properties"
```

image 压缩的是**整个可运行镜像**，包含启动器、应用 JAR、运行时及资源，并加入身份文件。不能只压 EXE，ZIP 也不能输出在被压缩目录内。

manifest 根据真实包自动填写 size/sha256。服务器现在应有：

```text
html/
  desk-notes-1.1.0-windows-x64.zip
  update.properties
```

```powershell
Get-Content -Encoding UTF8 "$server/html/update.properties"
```

应看到 version=1.1.0、notes、正确的包名，以及自动生成的 size/sha256。不是把草稿直接复制为清单。

### 第 7 步：在旧窗口完成升级并验收

1. 回到仍运行的 1.0.0 窗口，点“检查更新”。
2. 确认显示 1.1.0 和草稿里的 notes，再点下载。
3. 下载准备完成后点“安装并重启”。
4. 等旧窗口退出，新窗口自动打开，确认版本是 1.1.0。
5. 确认原来输入的文字仍存在。
6. 等几秒，检查 installed 下旧的 .previous-* 备份被清理。
7. 在用户主目录 .fx-updater/desk-notes/install-* 查看 install.log、installed 和 cleaned。

结束后只停止本演练的 Nginx：

```powershell
& $nginx -p "$server/" -c nginx.conf -s quit
```

重复演练使用新的 lab 目录，或先保存数据/日志再自行重置。不要覆盖运行中的应用，不要按进程名关闭所有 Nginx。

## 五、更多接入案例

### 案例 A：公开 GitHub Releases

复制 [GitHub 客户端模板](examples/github/fx-updater.properties) 和 [GitHub 发布草稿](examples/github/release-draft.properties)。需要改：

1. 客户端 app.id、当前版本、update.source=github:账号/应用仓库。
2. 草稿 app.id、目标 version、真实 tag、notes。
3. 各 file 改实际附件名，ZIP root/entry 改实际目录布局。
4. 未发布的平台条目整组删除；保留的每个 file 都必须有真实资源。

顺序：各系统独立打包 → 生成 ZIP → 所有包集中到 assets → manifest 生成清单 → 创建对应 tag 的草稿 Release → 上传所有包和 update.properties → 确认齐全后公开为稳定发布。

tag=v1.1.0 时，包名绑定到 /releases/download/v1.1.0/文件名，避免下载中 latest 变化。默认方式面向公开稳定发布，私有附件和预发布渠道不能直接套用。

模板中的 aevorineon/desk-notes 是占位地址，要替换，不表示已有可用发布。更新说明写在 Properties 的 notes；GitHub 页面需要同一说明时，从生成清单读取 notes，无须再维护一份说明文件。

### 案例 B：自有 HTTPS 服务器或 CDN

使用 [服务器模板](examples/server/fx-updater.properties)：

```properties
app.id=your-app
app.version=${project.version}
update.source=https://你的域名/your-app/stable/update.properties
update.allowHttp=false
```

修改 app.id、来源域名，保证客户端当前版本正确。服务端只需托管静态文件，不需要业务接口。先上传包，最后发布清单。清单及签名不长期缓存，带版本的包可以长期缓存。

包在独立 CDN 时：先按本地文件名生成摘要，再把生成清单的 .file 改为该包完整 HTTPS URI，最后签名和上传。大小与摘要必须对应同一文件，签名后不要再改内容。

### 案例 C：自动检查由业务设置控制

客户端先配置 update.automatic=false，然后：

```java
updater = FXUpdater.init(YourApplication.class);
if (settings.isAutoUpdateEnabled()) {
    updater.check(false); // 无新版或网络失败时不弹窗
}
checkButton.setOnAction(event -> FXUpdater.checkUpdate());
```

settings 是你已有的设置对象。关闭自动检查时仍要 init，否则手动检查和健康回执都失效。手动检查不受该设置约束，会展示最新版本或错误。

### 案例 D：Windows MSI / EXE

分别参考 [MSI](examples/native/windows-msi.properties) 和 [EXE](examples/native/windows-exe.properties)。原生安装版明确声明已有安装来源：

```properties
app.package=msi
```

发布草稿对应 windows-x64.msi.file，size/sha256 由工具填写。MSI 默认 /passive /norestart，升级关系、安装位置、产品代码和数据迁移由业务打包器配置。

EXE 没有通用静默参数。下面仅以 NSIS 为例，不能直接套到其他安装器：

```properties
app.package=exe
installer.args.count=1
installer.args.0=/S
```

每项是一个完整参数，不用逗号拆分。安装器若启动后台进程就立即退出，需要配置它支持的同步等待参数。3010/1641 记录为需要系统重启，不误报新版已启动。

### 案例 E：macOS 与 Linux

| 方式 | app.package | 资源前缀示例 | 布局或环境 |
| --- | --- | --- | --- |
| macOS 完整 ZIP | app-image | macos-arm64.app-image | root 为完整 .app，entry 通常 Contents/MacOS/程序名 |
| macOS DMG | dmg | macos-arm64.dmg | 唯一顶层 .app，目标目录须用户可写，系统目录用 PKG |
| macOS PKG | pkg | macos-x64.pkg | 系统授权后执行 installer，事务由系统管理 |
| Linux 完整 ZIP | app-image | linux-x64.app-image | 完整镜像，entry 通常 bin/程序名 |
| Debian | deb | linux-x64.deb | pkexec、polkit 授权代理和 dpkg |
| RPM | rpm | linux-x64.rpm | pkexec、polkit 授权代理和 rpm |

从 [native 模板](examples/native/) 选一份复制成客户端 fx-updater.properties，修改身份、版本、来源，再准备对应发布包。Intel/ARM 需分别打包，框架按 JVM 架构选包，未知架构不猜成 x64。

app-image 是完整目录 ZIP，**不是 Linux 单文件 AppImage**。macOS 签名前先 metadata，签名/公证后再 image，用户数据放在 .app 外。macOS/Linux 原生安装仍需对应系统实机验收。

### 案例 F：语言、品牌 CSS 与完全自定义界面

下面的小案例提供一套配套文件，可以合并进已有 JavaFX 项目。默认显示绿色品牌更新窗口；也可以切换到自己实现的更新布局。框架依赖和资源过滤仍按第三节配置，不增加其他依赖。

#### 1. 文件分别放在哪里

```text
你的业务项目/
  src/main/java/example/
    BrandedApplication.java       示例业务窗口、读取配置、加载 CSS、初始化更新器
    CustomUpdateView.java         自定义更新布局，示例 Application 切换模式时使用
  src/main/resources/
    fx-updater.properties         当前业务版本、来源、语言和示例模式开关
    themes/
      updater-brand.css           品牌颜色；默认窗口和自定义窗口共用
```

复制对应源码：[Application](examples/java/BrandedApplication.java)、[CustomUpdateView](examples/java/CustomUpdateView.java)、[客户端配置](examples/theme/fx-updater.properties)、[CSS](examples/theme/updater-brand.css)。Java 类当前包名是 example，放进自己的包时同步修改包名和引用。

如果已有 Application，不需要更换整个业务窗口，把读取配置、加载 CSS 和 init 的部分合并进去即可。这里只改默认窗口颜色时，自己的业务代码也可以直接使用 `FXUpdater.init(config, null)`，不用复制 CustomUpdateView；本例同时展示两种方式，因此包含它。

#### 2. 客户端配置：语言、版本和两种界面模式

放进 src/main/resources/fx-updater.properties：

```properties
app.id=desk-notes
app.version=${project.version}
update.source=github:your-name/desk-notes
update.automatic=false
update.allowHttp=false
update.locale=zh-CN
example.customView=false
```

| 配置 | 你需要怎么改 |
| --- | --- |
| app.id | 换成自己的稳定应用身份，与发布草稿一致 |
| app.version | 使用第三节的 Maven 过滤；不启用过滤就手填当前真实版本 |
| update.source | 换成自己的业务仓库，真实检查才会访问；样式预览不访问网络 |
| update.automatic | 示例为 false，避免打开示例就联网；业务可按需求开启 |
| update.locale | 默认窗口中文 zh-CN、英文 en；修改后重新运行 |
| example.customView | false 使用默认窗口加 CSS；true 使用 CustomUpdateView 布局 |

example.customView **是这个示例 Application 自己读取的开关，不是框架通用配置项**。CustomUpdateView 是中文界面模板，要做多语言时在自己的实现中替换文案；update.locale 直接控制的是框架默认窗口。

#### 3. Application：加载 classpath CSS，并管理更新器

源码如下，导入与生命周期已包含：

```java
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
```

CSS 使用 getResource 转换成 URL，因此开发环境和打进业务 JAR 后都能加载，不需要写电脑上的绝对路径。代码将此 URL 填到 update.css 后再构建配置，其他身份、版本、语言仍来自 Properties。

已有独立 Launcher 时，由它调用 `Application.launch(BrandedApplication.class, args)`；已有自己的 Application 时直接合并逻辑，保留原入口。stop 中仍要保留自己的业务保存、线程和连接释放。

#### 4. CSS：默认窗口叠加品牌色，自定义窗口复用同样类名

放进 src/main/resources/themes/updater-brand.css：

```css
/* 复制进宿主 resources/themes，在 Java 中用 getResource(...).toExternalForm() 加载。
 * 这里只覆盖品牌颜色，其余布局沿用默认窗口，不新增字体/图片依赖。 */
.fx-updater .update-primary { -fx-background-color: #09816e; -fx-border-color: #09816e; }
.fx-updater .update-primary:hover { -fx-background-color: #066554; -fx-border-color: #066554; }
.fx-updater .update-primary:armed { -fx-background-color: #044f43; -fx-border-color: #044f43; }
.fx-updater .progress-bar > .bar { -fx-background-color: #09816e; }
.fx-updater .update-percentage { -fx-text-fill: #09816e; }
.fx-updater .update-symbol { -fx-stroke: #09816e; }
.fx-updater .update-symbol-surface { -fx-background-color: #e6f5f1; }

/* 预览或无更新时也能看到品牌配色；完全自定义布局复用这些类名。 */
.fx-updater .update-secondary { -fx-text-fill: #09816e; -fx-border-color: #a6d7cb; }
.fx-updater .update-secondary:hover { -fx-background-color: #e6f5f1; }
.fx-updater .custom-notes { -fx-text-fill: #36534b; -fx-control-inner-background: #f4faf8; }

/* 仅示例业务窗口使用，避免把业务样式写进所有 JavaFX 窗口。 */
.brand-example { -fx-background-color: #f4faf8; -fx-font-size: 14px; }
.brand-example .button { -fx-background-color: #09816e; -fx-text-fill: white; -fx-padding: 10 18; }
```

默认窗口先加载框架基础样式，再加载这份 CSS，所以只需覆盖想改的部分。`.fx-updater` 限制更新窗口的作用范围，`.brand-example` 只用于示例业务窗口，不会给项目所有按钮都改颜色。

#### 5. 想完全替换界面，具体改哪里

把配置中的 example.customView 改为 true。Application 会选择：

```java
new CustomUpdateView(config.css)
```

自定义类的构造方法把 root 加入 `.fx-updater`，标题和按钮使用 `.update-title`、`.update-primary`、`.update-secondary` 等类名，并依次加载基础 CSS 和同一份品牌 CSS。之后你可以自由修改它的布局、说明区域、按钮位置，继续把下载、取消、安装动作交回框架。

自定义布局仍需要处理框架传入的状态和动作：

| 回调 | 自己的界面负责什么 |
| --- | --- |
| checking(cancel) | 展示检查状态，关闭时转发取消动作 |
| available(release, download, later) | 显示版本与 notes，绑定下载/稍后，遵守 mandatory |
| progress(fraction, cancel) | 展示 0–1 进度，允许取消时转发动作 |
| ready(release, install) | 用户确认后安装，点击后防止重复触发 |
| upToDate / error | 展示结果或错误，允许继续使用业务应用 |

如果不需要模式开关，业务中直接选一种即可：

```java
// 默认界面，config.css 叠加在默认样式之后。
updater = FXUpdater.init(config, null);

// 或者使用自己的界面；不要把两行同时执行。
updater = FXUpdater.init(config, new CustomUpdateView(config.css));
```

#### 6. 怎么确认案例生效

1. 确认配置和 CSS 都复制到了 resources 中，业务版本已过滤为实际数字。
2. 启动后点“预览更新窗口（不联网）”，查看“已是最新版本”状态的绿色图标/按钮。预览只展示样式，不代表已检查服务器，也不执行下载或安装。
3. 默认模式将 update.locale 改为 en，重新运行并预览，确认默认窗口使用英文。
4. 将 example.customView 改为 true，重新运行并预览，确认使用自己的布局，品牌颜色仍生效。
5. 配好真实仓库与发布清单后，再点“检查更新（真实请求）”验证联网流程。只换样式不会生成新版或发布包。

所有 UpdateView 回调和 beforeExit 都在 FX 线程；不要在界面代码中自行同步下载或执行安装器。必须更新、取消、安装前防重复操作等状态可参考 CustomUpdateView 完整源码。

### 案例 G：非 jpackage 项目

依赖、配置来源和 init 相同，再明确正式安装位置：

```properties
app.root=D:/Apps/YourApp
app.executable=D:/Apps/YourApp/YourApp.exe
app.package=app-image
```

入口必须在根目录内，新旧入口相对位置保持一致。缓存与安装目录互不包含。ZIP 仍需完整可运行镜像，带正确身份文件；已有快捷方式依赖的入口不能每版变化。

## 六、配置参数逐项说明

### 客户端 fx-updater.properties

| 参数 | 默认或要求 | 你应该怎样改 |
| --- | --- | --- |
| app.id | 必填 | 稳定身份，仅字母数字、点、下划线、短横线 |
| app.version | 必填 | 当前业务 SemVer，建议 Maven 过滤，不填框架版本 |
| update.source | 必填 | HTTPS 清单 URL 或 github:owner/repo |
| app.package | 自动识别 | 原生安装版明确类型，便携版 app-image |
| app.root/app.executable | 标准 jpackage 自动识别 | 非标准布局指定绝对路径 |
| update.automatic | true | false 仅关闭启动检查，仍需 init |
| update.locale | 系统语言 | zh-CN 或 en |
| update.css | 无 | JavaFX CSS URL；classpath 资源用 Builder 转 URL |
| update.allowHttp | false | 仅本地 Nginx 开启 |
| update.cache | 用户主目录/.fx-updater/appId | 与安装目录互不包含 |
| update.publicKey | 无 | 真实 Base64 RSA 公钥内容，不是文件路径 |
| update.preserve | data,config,logs | app-image 从旧目录复制的相对路径，空值不复制 |
| update.startupTimeoutSeconds | 120 | 新版健康确认秒数，5–600 |
| installer.args.count | 0 | 附加安装参数数目，0–100 |
| installer.args.0 等 | 按 count 指定 | 每项一个完整参数，不自行添加外围引号 |

UTF-8 编码。Windows 路径推荐 /；反斜线必须写成 `\\`。`${project.version}` 是 Maven 过滤占位符，框架本身不会替换。

安装来源优先级：显式 app.package → 安装目录 fx-install.properties 的 type → Linux 包归属查询 → app-image。Windows/macOS 不能仅凭系统名可靠推断最初的安装器。

### 发布草稿 release-draft.properties

| 参数 | 填什么 |
| --- | --- |
| app.id | 与客户端一致 |
| version | 目标业务 SemVer，比旧版高，与新版 POM 一致 |
| tag | GitHub 真实 tag，省略默认为 v加版本 |
| notes | 一份共享纯文本说明，\n 换行 |
| mandatory | true 禁止默认窗口稍后，默认 false |
| minimumVersion | 可选，低于此版本的客户端必须升级 |
| 平台.类型.file | 草稿填 assets 内文件名，最终清单可使用 HTTPS URI |
| 平台.类型.root | ZIP 内应用根目录，不是硬盘安装目录 |
| 平台.类型.entry | 相对于 root 的入口，不包含 root 前缀 |
| 平台.类型.size/sha256 | 工具计算真实值，不手填示例数字 |

完整字段参考 [多平台草稿](examples/release-draft.properties)，覆盖七种格式。未发布的条目整组删除，否则 manifest 因资源缺失失败。客户端、镜像身份、发布草稿的应用 ID 和相关版本必须一致。

## 七、发布工具与签名

同一个框架 JAR 也是发布工具，无需启动 JavaFX。已经从 Central 引入的业务可复制工具：

```powershell
mvn dependency:copy -Dartifact=io.github.lxwise:fx-updater:3.0.0-SNAPSHOT -DoutputDirectory=target/update-tools
$tool='target/update-tools/fx-updater-3.0.0-SNAPSHOT.jar'
```

| 命令 | 参数顺序 | 何时执行 |
| --- | --- | --- |
| metadata | 镜像目录 app.id 目标版本 | 写身份，平台签名前 |
| image | 镜像目录 app.id 目标版本 输出ZIP | 压缩完整镜像，保存执行权限和内部相对链接 |
| manifest | 草稿 assets目录 输出清单 | 根据所有真实包计算大小和摘要 |
| keys | 密钥目录 | 首次生成，后续复用同一密钥 |
| sign | 生成清单 私钥文件 | 所有清单修改完成后最后执行 |

```powershell
New-Item -ItemType Directory -Force release-assets | Out-Null
java -jar $tool metadata release-image/desk-notes desk-notes 1.1.0
# 需要平台签名时，在这里执行自己的签名流程。
java -jar $tool image release-image/desk-notes desk-notes 1.1.0 release-assets/desk-notes-1.1.0-windows-x64.zip
java -jar $tool manifest release-draft.properties release-assets release-assets/update.properties
java -jar $tool keys signing-keys
java -jar $tool sign release-assets/update.properties signing-keys/private.key
```

image 在缺少身份时也会创建；已有身份必须匹配目标版本，不重写破坏平台签名。每版使用新构建镜像，不复用带旧身份的目录。

将 public.key 的单行 Base64 内容配置到客户端 update.publicKey，服务器同时发布 update.properties.sig。私钥仅保存在发布机器/受保护 Secret，不能进仓库、客户端或公开下载目录。签名后不能再改 notes、包地址或换行格式。

未配置公钥时 HTTPS 和摘要仍工作，但不代表发布者数字签名。下载最多三次尝试，支持 Range 和正确缓存复用，响应体连续 60 秒无新数据会超时。摘要、长度、签名或身份不符均拒绝安装。

## 八、故障排查与验收

| 现象 | 检查与处理 |
| --- | --- |
| Maven 找不到 3.0.0-SNAPSHOT | 配置文首快照仓库；尚未上传时可先 mvn install 使用本地构建 |
| Invalid SemVer | 看 target/classes/fx-updater.properties；三段版本，不能残留 Maven 占位符 |
| IDE 检查能用，安装缺路径 | 运行真正打包的启动器，或明确 root/executable |
| 已是最新版本 | 是否从旧版窗口检查；运行新版不会重复更新 |
| No matching package | 核对平台、JVM 架构、app.package 和清单对应条目 |
| ZIP 缺入口/身份错误 | 检查 root/entry，使用 image 工具打完整镜像 |
| 安装后回滚 | 新版是否使用真实版本、调用 init、业务是否初始化成功；看 install.log/failed |
| 旧进程未退出 | stop 是否释放非守护线程、托盘、连接池；助手不强杀旧应用 |
| 备份仍在 | 成功前必须保留；占用文件后续启动重试 |
| GitHub 无更新 | latest 是否公开稳定版，附件名是否 update.properties；默认 GitHub 清单 404 视为暂无更新 |
| 摘要错误 | 包是否在生成清单后又变化；重新生成并完整发布 |
| jpackage 目录已存在 | 关闭该目录程序，保留旧镜像到 target/javafx 以外再构建 |
| Nginx temp 创建失败 | 前缀下先建立 html/logs/temp，-p 指向这个前缀 |

日志默认在用户主目录 `.fx-updater/<app.id>/install-UUID/install.log`。failed 为失败原因，installed 为健康成功，cleaned 为清理完成，reboot-required 表示系统重启要求。失败现场保留供诊断，不自动删除未知目录。

发布验收：正确新版与说明、取消后继续使用、断点下载、安装前保存、旧进程退出、新版打开、数据保留、成功后清理。必须在实际分发系统/安装器验收，清单选择测试不能替代原生安装实机测试。

1.0/2.0 坐标不变且已发布产物保持可用。v3 入口为 com.lxwise.updater.FXUpdater，旧 service 包接口和 JSON 不二进制兼容。先手动安装迁移到 v3 协议的业务版本，再持续自动发布。


## 九、框架维护与 Maven Central 发布

仓库账号已迁移为 **aevorineon**，GitHub/Gitee 链接使用新账号。为了保持既有 Maven 用户兼容，坐标继续使用 **io.github.lxwise:fx-updater**，Java 包名也保持不变。两个 Central namespace 的存在不要求更换已有坐标。

本次发布版本是 **3.0.0-SNAPSHOT**。现有 release profile 使用 publishingServerId=lxwise 读取本机 Maven settings.xml 的发布凭据；这个 server ID 是配置键名，不是当前 GitHub 账号名，不能只因账号更名而单独更改。

```powershell
# 验证并生成带 GPG 签名的主包、源码包和 Javadoc：
mvn -Prelease verify '-Dnginx.home=D:/develop/nginx-1.31.1'
# 确认发布时执行；0.8.0 插件支持直接发布 SNAPSHOT：
mvn -Prelease deploy '-Dnginx.home=D:/develop/nginx-1.31.1'
```

SNAPSHOT 上传到文首 Sonatype 快照仓库，需要对应 io.github.lxwise namespace 开启 SNAPSHOTs；它不会作为正式版列入稳定版 Central。将来发布不带后缀的正式版时，autoPublish=false 会保留 Portal 人工确认步骤，已发布正式版本不能覆盖，快照则可以更新。

CoreTest、NginxTest、ViewTest 是有效回归，运行时 JAR 不包含这些测试、演示源码、IDE 状态或第三方库。install.ps1/install.sh 是独立安装所必需的运行时助手，不能作为“测试脚本”删除。macOS/Linux 原生安装仍需对应平台验收。
