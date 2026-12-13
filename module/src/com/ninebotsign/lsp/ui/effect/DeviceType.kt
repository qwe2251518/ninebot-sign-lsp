// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// 改动（2026-12-13，九号自动签到）：包名改为 com.ninebotsign.lsp.ui.effect；
//   example 私有的 ui.isInDarkTheme / utils.shouldShowSplitPane 换成
//   androidx.compose.foundation.isSystemInDarkTheme() 与固定手机判断 (false)。
//   其余逻辑保持官方原样。

package com.ninebotsign.lsp.ui.effect

enum class DeviceType {
    PHONE,
    PAD,
}
