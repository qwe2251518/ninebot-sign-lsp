# NOTICE

本项目（九号自动签到 / ninebot-sign-lsp）整体以 **GPL-3.0** 开源，源码仓库：
<https://github.com/qwe2251518/ninebot-sign-lsp>

```
Copyright (C) 2026 qwe2251518
SPDX-License-Identifier: GPL-3.0-or-later
```

本项目在以下第三方开源项目的基础上构建，各自的许可与版权归原作者所有：

## 1. Miuix

- 项目：Miuix（Compose Multiplatform 组件库）
- 许可：**Apache License 2.0**（全文见 `LICENSES/Apache-2.0.txt`）
- 源码：<https://github.com/compose-miuix-ui/miuix>
- 使用方式：Gradle 依赖 `top.yukonga.miuix.kmp:miuix-ui / miuix-preference / miuix-icons-symbol / miuix-blur :0.9.5-rc06`，
  设置界面的 Scaffold / TopAppBar / LazyColumn / Card / SwitchPreference / ArrowPreference /
  RadioButtonPreference / TextField / SmallTitle 等全部为 Miuix 真实组件。

## 2. KernelSU-Style-UI-Kit

- 项目：KernelSU-Style-UI-Kit（Miuix 风格的 KernelSU Manager 界面参考实现）
- 许可：**GNU General Public License v3.0**（全文见 `LICENSES/GPL-3.0.txt`）
- 源码：<https://github.com/chenaizhang/KernelSU-Style-UI-Kit>
- 使用方式：设置界面的页面结构、分组卡片布局与顶栏毛玻璃容器参考该项目；
  `module/src/com/ninebotsign/lsp/ui/BlurExt.kt` 基于该项目的
  `app/src/main/java/com/example/kernelsustyleuikit/ui/util/BlurExt.kt` 修改
  （改动：包名、按 Miuix 0.9.5-rc06 实际 API 调整 `rememberLayerBackdrop` / `textureBlur` 调用、
  API 33 以下退回不透明顶栏），文件头已保留原项目地址与「基于 … 修改」标注。
