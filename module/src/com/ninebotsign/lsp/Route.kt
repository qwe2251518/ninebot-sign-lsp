// 九号自动签到 · 导航路由（第 2 步：导航骨架）
// 说明：这里用 Miuix nav 的内存栈 navBackStackOf(...)，它不要求 @Serializable，
//      所以本模块不引入 kotlin-serialization 插件（与主人第 2 条拍板一致）。
package com.ninebotsign.lsp

import top.yukonga.miuix.kmp.nav.core.NavKey

sealed interface Route : NavKey {
    /** pager 容器：四个页签都活在这一层里，License 与它平级。 */
    data object Main : Route
    data object Sign : Route
    data object Look : Route
    data object Lab : Route
    data object About : Route
    data object License : Route
}
