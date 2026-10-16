# 九号出行自动签到 LSPosed 模块

打开九号出行 App 时自动签到；顺便可以把主页的电动车图片换成自己的图。

- **实测**：2026-10-15 真机运行，打开 App 即自动签到成功。
- **适配版本**：九号出行 **6.10.11**（Segway Mobility，versionCode 610114116）。
  版本更高时若闪退或签到异常，请降级回这一版。
- **安装包**：到 [Releases](https://github.com/qwe2251518/ninebot-sign-lsp/releases) 下载 `NinebotSign.apk`。
- **免责**：仅供学习交流，不破解任何付费内容，账号与设备风险自负。

## 使用说明

### 前提

- 手机已经 **root**（Magisk / KernelSU 等）
- 已装 **LSPosed**（Zygisk 版）并能正常打开
- 九号出行 App 是 **6.10.11** 这一版

### 安装

1. 安装 `NinebotSign.apk`。装完桌面会出现图标**「九号自动签到」**（不在桌面就在应用抽屉里），
   点开就是设置界面，签到开关、换图开关都在里面配，不用手动改配置文件。
2. 打开 **LSPosed → 模块**，找到「九号自动签到」，打开开关。
3. 点进模块，在 **作用域** 里勾选「九号出行」。
4. **强制停止**九号出行，再重新打开。约 6～10 秒后会弹 Toast 报告结果。

之后每次打开九号出行（含从后台切回来）都会自动检查一次；当天已经签过就不再打扰。

### 设置界面

桌面图标「九号自动签到」点开就是（v2.5），能配这几件事：

- **自动签到**：总开关；关掉之后模块就只剩换图这些功能
- **替换主页电动车图片**：勾上开关，再点「**从相册选择图片**」——图存进模块自己的私有目录，
  注入进程通过内容提供者取回来用：不需要任何存储权限，也不碰公共相册
- **九号出行页面（显示开关）**（v2.5，两个开关）：这两个开关**不给车发命令**，只决定
  「九号出行自己的设置页里显不显示那一项」——模块按开关挑一份 `device_ui_settings.nb` 投进去：
  - **显示「关闭」档**：开 = 九号的「能量回收强度」菜单里多出一档「关闭」（官方只有 标准 / 弱）
  - **显示「氮气加速」**：开 = 九号设置页的列表里多出「氮气加速」这一项
  两个都关 = 投官方原版 payload，页面完全恢复（也就是一键回滚）。
  **真正下发命令的还是九号 App 自己**：你在「能量回收强度」里点「关闭」它发 `setFunBool`，
  点「氮气加速」（档位数据偏移 28、2 字节，来自 `device_gear_default` 的字段布局）它发
  `setGearNitroSpeed`（mcu 48）/ `setGearNitroSpeed2`（mcu 72）——车端认不认看 ESC 固件，
  命令表里有这两条才说明这版 App 认为支持。
  前提：「修复仪表不显示时速」也得开着（自定义页面文件要过九号那道签名校验，否则报 108）。
  四份变体（官方 / +关闭 / +氮气 / 两者都有）都编在模块里（`Payloads.SETTINGS_VARIANTS`），
  开关一拨 2 秒内换页面，被九号云端同步覆盖后也会自动重投；日志里搜「设置页变体 s」。
  投进去的内容是**九号同款单行 base64 文本**（v2.6 起；v2.5 误写成「解码后的原始字节」）。
  真机验证（SM-G988N / 九号出行 6.10.11，v2.6）：
  · 两个都开 → 设置列表里有「氮气加速」，打开「能量回收强度」有 标准 / 弱 / **关闭**
  · 只开「氮气加速」→ 有「氮气加速」，菜单里**没有**「关闭」
  · 两个都关 → 列表里**没有**「氮气加速」（页面回官方原样）
  旧的车控下发通道（`ninebot-sign.conf` 里的 `venergy` / `vnitro`）仍然认，界面不再暴露，
  留作应急手改。
- **修复仪表不显示时速（仪表）**：默认关。新版九号出行给动态配置里 `code/` 下的仪表资源加了
  **签名校验**，校验不过就报 108、并重新下发「不显示时速」的默认仪表。打开这个开关后：
  ① 把 `DynamicConfigManager` 的签名校验开关 `mCheckSign` 摁成 false（`getMCheckSign`/`checkSign` 一起兜底）；
  ② 每 2 秒看一眼，把你放在那个目录里的**所有 `*.nb`**（仪表盘 `device_ui_dashboard.nb`、
   设置页 `device_ui_settings.nb`……明文 JSON 或按本机 IV 加密的都可以，两种九号都解得开）
   按同名拷进 `<九号私有目录>/dynamic_config_new/<车号>/code/`——文件由模块在九号进程里写出来，
   属主天然正确；被九号云端同步覆盖回去后 2 秒内会再投一次。
  文件放这里（界面上不再提这行，路径记在这份文档里）：
  `/sdcard/Android/data/cn.ninebot.ninebot/files/`（或 `/sdcard/ninebot/`）。日志里搜「仪表修复」。
- **打开仪表盘（在手机上）**：仪表盘那个页面在九号里**没有导出**，用 adb / 桌面快捷方式都起不来
  （`am start` 会被 `SecurityException: not exported` 顶回来），只能由九号进程自己 `startActivity`。
  这个按钮就是干这个的：点一下 → 模块写一个带时间戳的请求 → 顺带把九号拉到前台 → 九号进程
  2 秒内看到请求就自己打开仪表盘并带上那三个必须的 extra（`device_server_id` / `device_tag` /
  `config_name=device_ui_dashboard`，少一个页面立刻自己 `finish()`）。
  请求 60 秒内有效、用过就作废，所以不会变成「每次开九号都跳仪表盘」。
  想让九号**不用**被拉到前台也行：手改 `ninebot-sign.conf` 加一行 `openDash=1`，注入进程
  每 2 秒复查一次配置，看到就把仪表页拉起来（然后把那行改回 0）。
- **项目主页**：界面底部有按钮，直接打开本项目的 GitHub 页

界面里**没有「保存」按钮**：开关一拨就存、路径框失焦就存。
「打开仪表盘」是个例外，它是一次性请求，不跟着保存走。
换图和签到要**强制停止九号出行再打开**才生效；页面显示开关不用强停——模块 2 秒轮询一次，
拨完重进九号的设置页就能看到（原来的「动能回收」车控通道也还在，注入进程每 1.5 秒复查配置）。
配置存在模块自己那里，注入进程按两条通道读：内容提供者（主通道）+ `ninebot-sign.conf`（手改文件时用；
Android 11+ 上这个文件常常写不进去，那就以内容提供者为准）。
**注意**：界面只要保存过一次，界面里的值就会**盖住** `ninebot-sign.conf` 里手写的同名键
（两个「显示开关」就吃过这个亏——手改 conf 拨不动它，得在界面里拨）。

手改配置文件的老办法仍然保留：界面生成的配置带一行表头
`# 由「九号自动签到」设置界面生成；想手动改配置就先删掉这一行`，
只要这行还在，界面每次保存都会整份覆盖它；想纯手改就把这行删掉。

### 怎么看签到结果

- **Toast**：`九号签到成功，连续 N 天` / `今日已签到` / `签到失败：…`
- **日志**（出问题时看）：`/sdcard/Android/data/cn.ninebot.ninebot/files/ninebot-sign.log`，
  或在 LSPosed 日志里过滤 `NinebotSign`
- 签到成功的当天会写标记文件 `ninebot-sign.ok`。想当天再试一次，删掉它再重开 App。

### 换主页电动车图片（可选，默认关闭）

推荐直接在**设置界面**里勾「替换电动车图片」，再点「**从相册选择图片**」——选完开关会自动打开，
**强制停止九号出行再打开**就换好了。这条路径不需要任何权限：图先存进模块的私有目录，注入进程
通过内容提供者取回九号自己的私有目录，再喂给 Glide（文件名带「戳」，换了图不会拿到旧图）。

想手工放文件也行（模块会把它复制进九号的私有目录再用）：

1. 准备一张图片放在九号能读到的地方，比如 `/sdcard/Pictures/xxx.png`
2. 在设置界面的「**手工指定图片路径**」里填这个路径（或写进 `ninebot-sign.conf`：
   `vehicleImagePath=/sdcard/Pictures/xxx.png`）
3. **强制停止九号出行再打开**

> 注意：**老教程里的 `/sdcard/Android/data/cn.ninebot.ninebot/files/vehicle.png` 在 Android 11+
> 上用不了** —— 那个目录连九号出行自己写都会被系统拒绝（日志里是 `open failed: EACCES`），
> 所以别再往那儿放图，也别指望往那儿写 `ninebot-sign.conf`。

其它开关：

- 临时关掉 → 界面里关掉开关（老办法：九号私有目录里建个空文件 `vehicle-image-off`，需要 root）
- 彻底回滚 → 界面里关掉开关、清空路径

### 常见情况

| 现象 | 说明 |
| --- | --- |
| 弹「检测到该应用在hook环境中运行」 | 九号 App 自带的反 hook 提示，装了 Xposed 模块就会弹，**不影响签到**。不想看到可用 Shamiko / DenyList 隐藏 |
| 九号出行闪退、打不开 | App 版本太高，降级回 **6.10.11** |
| 一直没有 Toast | 检查模块开关、作用域是否勾了「九号出行」、是否强制停止后重开；再看 `ninebot-sign.log` 有没有新行 |
| 日志只有「今日已签到成功过」 | 正常：今天已经签过了，当天不再发请求 |
| 换图没生效 | 开关要打开、**强制停止 App 再打开**；再搜日志里「车辆图配置：开关=…」那行是不是「开」 |
| 相册选图后主页没变 | 换完必须强制停止 App 再打开；日志里搜「车辆图」，出现「从设置界面取到 N 字节」说明图已经到手 |
| 动能回收改了没反应 | 先确认车连着蓝牙（日志里「车控：没有已连接的车」就是没连）；连上后日志搜「车控：动能回收」，会打「读到的 rFunBool → 改后写回的值」；这一项本来就**不保证能用**，也可能被车机/服务端改回去 |
| 仪表开完还是报 108 / 不显示时速 | ① 开关得打开且**强停九号后重开**（hook 只在进程启动时装）；② 仪表文件必须是**解密后的明文** `device_ui_dashboard.nb`，放 `/sdcard/Android/data/cn.ninebot.ninebot/files/`；③ 车得连过一次蓝牙，否则 `dynamic_config_new/<车号>/code` 目录还不存在；④ 日志搜「仪表修复」，会打「已挂钩」「读到 N 字节 → 写入 …」或具体卡在哪一步 |

### 卸载 / 回滚

1. LSPosed → 模块 → 关掉「九号自动签到」，重启九号出行（或重启手机）
2. 像普通应用一样卸载「九号自动签到」
3. 清理残留：删掉 `/sdcard/Android/data/cn.ninebot.ninebot/files/` 下的 `ninebot-sign.ok`、
   `ninebot-sign.log`、`ninebot-sign.ql`、`vehicle.png`、`vehicle-*.png`、`vehicle-cache-*.png`、
   `ninebot-sign.conf`（这个目录 Android 11+ 上一般看不到，要用 MT管理器/root 或干脆不管它）

## 工作原理

- 九号的签到不在 APK 里，签到页是 H5 页面，所以没法去 hook「签到方法」。
- 模块的做法是在 App 进程内拿到登录凭据，自己向签到接口发请求，再把结果用 Toast 报出来。
- 触发时机：冷启动，以及每次有页面回到前台；当天成功过就只记一行日志，不再打扰。
  动手前先查一次签到状态，能确定今天已签就直接收工。
- 主页那张车图是 Glide 加载的远端图片，模块在同一个 hook 点把图源替换成本地图片。
- 仪表修复不去改九号的代码逻辑，只是把它的「资源签名校验」开关关掉，再把你的仪表文件放进它自己的
  目录里；签名校验本身是 `DynamicConfigManager` 的实例字段 `mCheckSign`，模块把它摁成 false，
  并把 `getMCheckSign` / `checkSign` 一起兜住，防止别处再问一遍。

## 从源码构建

```
.\build.ps1   # aapt2 compile(res/图标) -> aapt2 link -> 塞 classes.dex/assets -> zipalign -> apksigner
```

需要 JDK 与 Android SDK build-tools（`aapt2` / `zipalign` / `apksigner`）。产物是 `NinebotSign.apk`。

⚠️ Xposed 模块必须是**单个 `classes.dex`**：AGP 的 debug 构建会拆出 `classes2.dex`，那样 LSPosed
勾选了也不会注入；脚本里有一道硬校验。

## 源码结构

- `module/src/com/ninebotsign/lsp/SignHook.java` —— 注入逻辑与全部功能（单文件）
- `module/src/com/ninebotsign/lsp/SettingsActivity.java` —— 桌面上的设置界面（纯代码搭 UI，不依赖 androidx）
- `module/src/com/ninebotsign/lsp/ConfText.java` / `ConfProvider.java` —— 配置文件文本生成 / 向注入进程供配置
- `module/src/com/ninebotsign/lsp/Payloads.java` —— 四份 `device_ui_settings.nb` 变体（显示开关用；生成脚本见工作区 `_ninebot/_gen_payloads_java.py`）
- `module/res/mipmap-*/ic_launcher.png` —— 设置界面的桌面图标
- `module/AndroidManifest.xml`、`module/assets/xposed_init` —— 模块声明与入口类
- `probe/` —— 离线自测：`HttpProbe.java`（请求与解析复跑）、`ModuleLogicTest.java`（直接编模块源码跑断言）、
  `RequestShapeTest.java`（本地回环抓真实请求，逐个头核对）、`SettingsTest.java`（设置界面 → 配置文件的文本往返），
  各带一份 `.txt` 报告。这些探针在 PC 上用 javac 直接编模块源码跑（报告写到 `probe/`，所以工作目录要在仓库根）。
- `build.ps1` —— 手工出包脚本

## 酷安主页

酷安：[www.coolapk.com/u/3345275](https://www.coolapk.com/u/3345275)
