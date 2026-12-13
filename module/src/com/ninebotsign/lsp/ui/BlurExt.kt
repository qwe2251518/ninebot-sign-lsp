// 基于 KernelSU-Style-UI-Kit（GPL-3.0）修改，2026-12-13
// 原文件：https://github.com/chenaizhang/KernelSU-Style-UI-Kit
//         app/src/main/java/com/example/kernelsustyleuikit/ui/util/BlurExt.kt
// 改动：换成 com.ninebotsign.lsp 包名，其余保持原样（顶栏毛玻璃容器）
package com.ninebotsign.lsp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun rememberBlurBackdrop(enableBlur: Boolean): LayerBackdrop? {
    // 只有 RuntimeShader 可用时才有毛玻璃（API 33+）；低版本返回 null，顶栏/底栏各自走官方不透明降级
    if (!enableBlur || !isRuntimeShaderSupported()) return null
    // 只建「空」采样层：以前写成 rememberLayerBackdrop { drawRect(surfaceColor) }，
    // 层里预铺了一层纯色，等于把采样源换成底色，顶栏怎么调都只是一块灰。
    return rememberLayerBackdrop()
}

@Composable
fun BlurredBar(
    backdrop: LayerBackdrop?,
    blurActive: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = if (blurActive && backdrop != null && isRuntimeShaderSupported()) {
            Modifier.textureBlur(
                backdrop = backdrop,
                shape = RectangleShape,
                blurRadius = 25f,
                colors = BlurColors(
                    blendColors = listOf(
                        BlendColorEntry(color = MiuixTheme.colorScheme.surface.copy(0.87f)),
                    ),
                ),
            )
        } else {
            Modifier
        },
    ) {
        content()
    }
}
