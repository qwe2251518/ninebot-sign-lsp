# 九号出行增强 LSPosed 模块

打开九号出行 App 时自动签到；顺便能换主页的电动车图片与背景图、把服务有效期的年份显示成 9999，
以及自动完成社区「分享」任务并领取当天的 N 币。

**v4.0 相对 v3.2 的主要变化**：设置界面从单页列表重做为 Miuix（Compose）四页签，补齐悬浮胶囊底栏、
弹簧切页与二级页侧滑转场、顶栏/底栏毛玻璃、edge-to-edge 沉浸式、关于页渐变背景；构建链由
`build.ps1` 迁到 Gradle。完整更新日志见 [Releases](https://github.com/qwe2251518/ninebot-sign-lsp/releases)。

- **实测**：Android 16 真机跑通全部功能。
- **适配版本**：九号出行 **6.10.11**（Segway Mobility，versionCode 610114116）与 **6.6.8**（versionCode 606083576，易盾加固包）。
  6.6.8 下模块会自动探测业务 ClassLoader 再补装 hook，签到、分享、领 N 币都实测跑通。
  版本更高时若闪退或功能异常，请降级回这两版之一。
- **安装包**：到 [Releases](https://github.com/qwe2251518/ninebot-sign-lsp/releases) 下载带版本号的
  `NinebotSign-<版本>.apk`（当前为 `NinebotSign-4.0.5.apk`）。
  当前版本 **versionCode 400 / versionName 4.0**，包名与 hook 行为不变，可直接覆盖安装。
- **免责**：仅供学习交流，不破解任何付费内容，账号与设备风险自负。

## 使用说明

### 前提

- 手机已经 **root**（Magisk / KernelSU / SukiSU 等）
- 已装 **LSPosed**（Zygisk 版）并能正常打开
- 九号出行 App 是 **6.10.11**这一版

### 安装

1. 安装 `NinebotSign-4.0.5.apk`。装完桌面会出现图标**「九号自动签到」**（不在桌面就在应用抽屉里），
   点开就是设置界面，所有开关都在里面配，不用手改配置文件。
2. 打开 **LSPosed → 模块**，找到「九号自动签到」，打开开关。
3. 点进模块，在 **作用域** 里勾选「九号出行」。
4. 给模块 **「所有文件访问」权限**（见下面「配置通道」），否则设置里的开关写不进九号能读到的目录，表现就是「开了没效果」。
5. **强制停止**九号出行，再重新打开。约 6～10 秒后会弹 Toast 报告签到结果。

之后每次打开九号出行（含从后台切回来）都会自动检查一次；当天已经签过就不再打扰。

### 设置界面（v4.0）

桌面图标「九号自动签到」点开就是设置界面：**Miuix（Compose）四页签底栏**——签到 / 外观 / 实验 / 关于。

- 悬浮胶囊底栏（16dp 外边距），**点底栏或手指横滑**都能切页，切页是官方弹簧过渡；
  二级页「开源许可」为侧滑进出，顶栏 ← 可返回。
- 顶栏、底栏磨砂，运行时着色器可用时生效（**API 33+**），低版本自动降级为不透明；
  edge-to-edge 沉浸式，状态栏与手势条透明，深浅色模式下系统图标自动反色。
- 界面里**没有「保存」按钮**：开关一拨就存、路径框失焦就存。
  换图、页面类功能要**强制停止九号出行再打开**才生效。

#### 签到

- **自动签到**：总开关；关掉之后模块就只剩其它功能。
- **自动分享**：签到后自动完成分享任务、领 N 币。下方三项作为分享方式**常显三选一**（选中项为蓝色对勾）：
  - **转发到微信（原版）**：走原来的分享面板
  - **点「更多」**：在分享面板里点一下「更多」，点开就算分享
  - **后台静默分享（不占屏）**：直接重放上次的分享请求，不弹任何界面

  关掉「自动分享」时三项一起置灰不可点，模块侧也会跳过分享流程。
- **自定义帖子 ID**：点开弹框填写，用来完成任务的帖子 ID，留空或「恢复默认」回到 `22716571`。

#### 外观

- **替换电动车图片** + **从相册选择车图**：只改设备页那张车图，其他页面不动；图存进模块私有目录，
  注入进程通过内容提供者取回来用，不需要存储权限，也不碰公共相册。
- **替换主页背景图** + **从相册选择背景图**：固定的一整层，只铺设备页。
- **车图路径**：可手工填路径，留空恢复默认 `vehicle.png`。

#### 实验

- **有效期显示为 9999.12.31**：只看样子，把「服务有效期：2027.1.1」这类文字显示成 9999，不改任何真实数据。
- **详细日志**：出问题排查时再开。
- **配置通道（必须给权限）**：显示是否已经拿到「所有文件访问」，每次保存会直接写进九号目录；
  没给权限时保存会尽量直写、失败走 root 兜底，仍可能读不到。

#### 关于

渐变背景 + 六项：检测更新（从 GitHub 拉取最新版本）、自动检测新版本、项目主页、酷安主页、
**引用**（→ 开源许可页，侧滑进入）、清空所有配置。

### 自动分享与 N 币

任务每天刷新，刷新后打开一次九号即可。三种分享方式的区别见上；其中「伪造分享」类方式
拦截拉起微信的最后一步（`MMessageActV2#send`）并直接返回成功，分享算完成但**不会真的发出去**。
日志里 `claim-res {"code":0}` 表示领到，`{"code":43003}` 表示当天已经领过或没达标。

### 怎么看结果

- **Toast**：`九号签到成功，连续 N 天` / `今日已签到` / `签到失败：…`
- **日志**（出问题时看）：`/sdcard/Android/data/cn.ninebot.ninebot/files/ninebot-sign.log`，
  或在 LSPosed 日志里过滤 `NinebotSign`
- 签到成功的当天会写标记文件 `ninebot-sign.ok`。想当天再试一次，删掉它再重开 App。

### 换主页电动车图片（可选，默认关闭）

推荐直接在设置界面里勾「替换电动车图片」，再点「**从相册选择车图**」——选完开关会自动打开，
**强制停止九号出行再打开**就换好了。这条路径不需要任何权限：图先存进模块的私有目录，注入进程
通过内容提供者取回九号自己的私有目录，再喂给 Glide（文件名带「戳」，换了图不会拿到旧图）。

想手工放文件也行（模块会把它复制进九号的私有目录再用）：

1. 准备一张图片放在九号能读到的地方，比如 `/sdcard/Pictures/xxx.png`
2. 在设置界面的路径框里填这个路径（或写进 `ninebot-sign.conf`：`vehicleImagePath=/sdcard/Pictures/xxx.png`）
3. **强制停止九号出行再打开**

> 注意：**老教程里的 `/sdcard/Android/data/cn.ninebot.ninebot/files/vehicle.png` 在 Android 11+
> 上用不了** —— 那个目录连九号出行自己写都会被系统拒绝（日志里是 `open failed: EACCES`）。

### 常见情况

| 现象 | 说明 |
| --- | --- |
| 弹「检测到该应用在hook环境中运行」 | 九号 App 自带的反 hook 提示，装了 Xposed 模块就会弹，**不影响功能**。不想看到可用 Shamiko / DenyList 隐藏 |
| 九号出行闪退、打不开 | App 版本太高，降级回 **6.10.11** |
| 一直没有 Toast | 检查模块开关、作用域是否勾了「九号出行」、是否强制停止后重开；再看 `ninebot-sign.log` 有没有新行 |
| 开关开了没效果 | 先去「实验 → 配置通道（必须给权限）」确认「所有文件访问」已给；配置写不进九号目录时开关不会生效 |
| 日志只有「今日已签到成功过」 | 正常：今天已经签过了，当天不再发请求 |
| 换图没生效 | 开关要打开、**强制停止 App 再打开**；再搜日志里「车辆图配置：开关=…」那行是不是「开」 |
| N 币没领到（43003） | 当天已经领过或任务没达标；等第二天任务刷新后再打开一次九号 |

### 卸载 / 回滚

1. LSPosed → 模块 → 关掉「九号自动签到」，重启九号出行（或重启手机）
2. 像普通应用一样卸载「九号自动签到」
3. 清理残留：删掉 `/sdcard/Android/data/cn.ninebot.ninebot/files/` 下的 `ninebot-sign.ok`、
   `ninebot-sign.log`、`ninebot-sign.conf`、`vehicle-*.png`、`ninebot-sign.vtag`、`rnexport/` 等
## 工作原理

- 九号的签到不在 APK 里，签到页是 H5 页面，所以没法去 hook「签到方法」。
  模块的做法是在 App 进程内拿到登录凭据，自己向签到接口发请求，再把结果用 Toast 报出来。
- 触发时机：冷启动，以及每次有页面回到前台；当天成功过就只记一行日志，不再打扰。
- 主页那张车图是 Glide 加载的远端图片，模块在同一个 hook 点把图源替换成本地图片。
- 自动分享：按所选方式拦截或直接重放分享流程，分享算完成但不真的发出去；
  随后打开任务中心 H5，在页面里调用官方领取接口把奖励领掉。
- 设置里的开关通过内容提供者 / 直写配置文件通道传给注入九号进程的模块，
  Android 11+ 上依赖「所有文件访问」权限。

## 从源码构建

构建链已由 `build.ps1` 迁到 **Gradle（AGP 9.5.3）+ Kotlin/Compose**：

```
gradlew.bat assembleRelease
```

- 需要 **JDK 21** 与 Android SDK（compileSdk 37 / minorApi 2、minSdk 26、targetSdk 34），
  Kotlin 与 Java 编译目标同为 JVM 21。
- `api-82.jar`（Xposed API）走 `compileOnly`，只在编译期可见、绝不打进 APK；
  默认从 `%USERPROFILE%\.ninebot-toolchain\` 读取，可用环境变量 `NINEBOT_TOOLCHAIN` 覆盖。
- release 开启 R8 只做 shrink，`proguard-rules.pro` 全量 keep `com.ninebotsign.lsp.**`，
  绝不混淆 `SignHook` / `ConfProvider` / `ConfText` / `PayloadsPlain` / `SettingsActivity`。
- 产物：`build/outputs/apk/release/NinebotSign-gradle-release.apk`。
  `signingConfigs` 引用仓库根目录的 `debug.keystore`（与历史版本同一证书，保证可覆盖安装），
  该文件按 `.gitignore` **不入库**，自行构建需自备或改成自己的签名配置。
- ⚠️ Xposed 模块必须是**单个 `classes.dex`**：`multiDexEnabled = false`，
  混淆与依赖裁剪后也要确认只有 `classes.dex`，否则 LSPosed 勾选了也不会注入。
- 旧的手搓 `build.ps1` 仍保留在仓库里作为回滚路径（`git tag pre-gradle-3.2`），
  与它配套的旧清单另存为 `module/AndroidManifest.legacy.xml`。

## 源码结构

- `module/src/com/ninebotsign/lsp/SignHook.java` —— 注入逻辑与全部功能
- `module/src/com/ninebotsign/lsp/SettingsActivity.kt` —— 设置界面（Kotlin + Compose + Miuix 真实组件）
- `module/src/com/ninebotsign/lsp/Route.kt` —— 导航路由（`Route.Main` 包四页签，`Route.License` 与之平级）
- `module/src/com/ninebotsign/lsp/ui/BlurExt.kt` —— 毛玻璃 backdrop 接线（基于 KernelSU-Style-UI-Kit 修改）
- `module/src/com/ninebotsign/lsp/ui/effect/` —— 关于页的 BgEffect 渐变背景（复制自 Miuix 官方 example）
- `module/src/com/ninebotsign/lsp/ConfProvider.java`、`ConfText.java`、`PayloadsPlain.java` —— 配置通道、配置文本、App 页面 JSON
- `module/AndroidManifest.xml`、`module/assets/xposed_init`、`module/res/mipmap-*/ic_launcher.png` —— 模块声明、入口类、桌面图标
- `build.gradle.kts`、`settings.gradle.kts`、`gradle.properties`、`proguard-rules.pro`、`build.ps1` —— 构建链
- `probe/` —— 离线自测：`HttpProbe.java`、`ModuleLogicTest.java`、`RequestShapeTest.java`、`SettingsTest.java`
  及各 `.txt` 报告，在 PC 上用 javac 直接编模块源码跑断言

## 开源许可与致谢

本项目整体以 **GPL-3.0** 开源（`LICENSE`，`SPDX-License-Identifier: GPL-3.0-or-later`），
并在以下第三方项目基础上构建，各自许可与版权归原作者所有：

- **Miuix**（Compose Multiplatform 组件库）—— Apache-2.0，设置界面全部使用其真实组件
- **KernelSU-Style-UI-Kit** —— GPL-3.0，界面结构与毛玻璃容器参考
- **Miuix 官方 example 的 BgEffect 背景** —— Apache-2.0，关于页渐变背景

许可证全文见 `LICENSES/`，使用方式与改动说明见 [NOTICE.md](NOTICE.md)。
v4.0 已清理源码、git 历史与 APK 中的个人标识信息（手机号、真实 uid、设备型号），并保留各文件版权头。

## 酷安主页

酷安：[www.coolapk.com/u/3345275](https://www.coolapk.com/u/3345275)