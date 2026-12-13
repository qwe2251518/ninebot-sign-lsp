// 九号自动签到 · 设置界面（Miuix / KernelSU 风格，步骤 A2）
// 说明：界面用 Miuix 真实组件（Scaffold / TopAppBar / LazyColumn / Card / SwitchPreference /
//      ArrowPreference / RadioButtonPreference / TextField），单页 + 四张分组卡，无底栏。
//      配置读写仍走 SharedPreferences + ConfText + ConfProvider（与旧界面完全一致）。
// 主题：只跟随系统（ColorMode = SYSTEM），不新增持久化配置项。
package com.ninebotsign.lsp

import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.icon.symbol.ListView
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Community
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Icon
import androidx.compose.ui.input.nestedscroll.nestedScroll
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.nav.transition.navTransitionSource
import top.yukonga.miuix.kmp.glass.GlassCard
import com.ninebotsign.lsp.ui.effect.BgEffectBackground
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.background
import androidx.compose.foundation.Image as ComposeImage
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowInsetsControllerCompat
import android.content.res.Configuration
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.ninebotsign.lsp.ui.BlurredBar
import com.ninebotsign.lsp.ui.rememberBlurBackdrop
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Schedule
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.springAnimateToPage

class SettingsActivity : ComponentActivity() {

    /** 当前版本号：一律从 PackageInfo 读，避免写死（例如 4.0/400）。 */
    private val VER: String by lazy {
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName ?: "4.0" }.getOrDefault("4.0")
    }

    companion object {
        // ConfProvider.java 直接引用这两个常量，必须保持同样的静态字段名
        @JvmField
        val PREF = "ninebot_sign"

        @JvmField
        val VEHICLE_SRC = "vehicle-src.png"

        private const val NINEBOT_DIR = "/sdcard/Android/data/cn.ninebot.ninebot/files"
        private const val REPO = "https://github.com/qwe2251518/ninebot-sign-lsp"
        private const val HOME = "https://www.coolapk.com/u/3345275"
        private const val REQ_PICK = 1001
        private const val REQ_BG = 1002
    }

    // ---- 界面状态 ----
    private var signOn by mutableStateOf(true)
    private var autoShare by mutableStateOf(false)
    private var shareMode by mutableStateOf("wx")
    private var postId by mutableStateOf("22716571")
    private var vehOn by mutableStateOf(false)
    private var vehPath by mutableStateOf("vehicle.png")
    private var vehStatus by mutableStateOf("")
    private var bgOn by mutableStateOf(false)
    private var bgPath by mutableStateOf("")
    private var bgStatus by mutableStateOf("")
    private var fakeExpiry by mutableStateOf(false)
    private var autoCheck by mutableStateOf(false)
    private var apiLog by mutableStateOf(false)
    private var confStatus by mutableStateOf("")
    private var confWarn by mutableStateOf(false)
    private val updTitle: String get() = if (updTag != null) "新版 v" + updTag else "检测更新"
    private var modTag: String = "0.0"
    private var updSummary by mutableStateOf("从 GitHub 拉取最新版本")
    private var busy by mutableStateOf(false)
    private var updTag by mutableStateOf<String?>(null)
    private var updPage by mutableStateOf<String?>(null)
    private var updSize by mutableStateOf(0L)
    private var updApk by mutableStateOf<String?>(null)
    private var updDigest by mutableStateOf<String?>(null)
    private var updErr by mutableStateOf<String?>(null)
    private var updChecked by mutableStateOf(false)
    private var dlState by mutableStateOf(0)
    private var dlPct by mutableStateOf(0)
    private var dlErr by mutableStateOf("")
    private var dlId: Long = -1L
    private var dlTag: String = ""
    private var dlFails = 0
    private var lastBytes: Long = -1L
    private var lastTick: Long = 0L
    private var pendingInstall = false
    private var dlFatal by mutableStateOf(false)
    private var dlExpSize: Long = -1L
    private var dlExpDigest: String? = null
    private val SIG_SHA = "79189f4f7babff3823fbec16b42c985f3527cba85036d3b825c699f42692a00b"

    private var pendingReq = 0

    private fun sp(): SharedPreferences = getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        onPickResult(pendingReq, r.resultCode, r.data)
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        val darkMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        // edge-to-edge：状态栏/手势条都透明，内容铺到屏幕边缘（与示例 app 同一套 SystemBarStyle）
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { darkMode },
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { darkMode },
        )
        if (Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkMode
            isAppearanceLightNavigationBars = !darkMode
        }
        super.onCreate(savedInstanceState)
        modTag = runCatching { getString(R.string.mod_tag) }.getOrDefault("0.0")
        updSummary = "从 GitHub 拉取最新版本（当前 v" + modTag + "）"
        load()
        updateConfStatus()
        ContextCompat.registerReceiver(this, dlReceiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_EXPORTED)
        resumeDl()
        setContent {
            val controller = remember { ThemeController(colorSchemeMode = ColorSchemeMode.System) }
            MiuixTheme(controller = controller) {
                NavScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateConfStatus()
        resumeDl()
        val tag0 = if (dlTag.isNotEmpty()) dlTag else (sp().getString("dlTag", "") ?: "")
        val ready = dlState == 2 || (tag0.isNotEmpty() && dlFile(tag0).exists())
        if ((pendingInstall || sp().getBoolean("dlPending", false)) && ready && canInstall()) {
            if (dlTag.isEmpty()) dlTag = tag0
            val bad = verifyApk(dlFile(dlTag))
            pendingInstall = false
            sp().edit().putBoolean("dlPending", false).apply()
            if (bad == null) {
                dlState = 2
                persistDlState()
                installApk()
            } else {
                blockDl(bad)
            }
        }
        if ("1" == sp().getString("ui", "")) pushConfAsync()
    }

    // ---------------- 导航骨架（第 2 步） ----------------
    // 四个 tab = 四条 Route；底栏用 Miuix 真组件 GlassNavigationBar（液态玻璃），
    // 点击直接换根页面（backStack.clear + add）；二级页（开源许可）用 push 叠在栈上。
    // 页签切换过渡用 NavTransitions.None（不要侧滑）。

    private data class TabSpec(val label: String, val route: Route, val icon: ImageVector)

    private val tabs: List<TabSpec> by lazy {
        listOf(
            TabSpec("签到", Route.Sign, MiuixIcons.Symbol.Schedule.toImageVector()),
            TabSpec("外观", Route.Look, MiuixIcons.Symbol.Image.toImageVector()),
            TabSpec("实验", Route.Lab, MiuixIcons.Symbol.Tune.toImageVector()),
            TabSpec("关于", Route.About, MiuixIcons.Symbol.Info.toImageVector()),
        )
    }

    @Composable
    private fun NavScreen() {
        var sheetOpen by remember { mutableStateOf(false) }
        // 导航栈只留 Main（pager 容器）+ License；四个 tab 是 pager 页，不进 backStack
        val backStack = remember { navBackStackOf(Route.Main) }
        val backdrops = remember { mutableStateMapOf<Route, LayerBackdrop?>() }
        val pagerState = rememberPagerState(pageCount = { tabs.size })
        val mainPagerState = rememberMainPagerState(pagerState)
        // 手指横滑后，选中态跟着 pagerState.currentPage 走（示例 AppContent.kt:204-207 同款）
        LaunchedEffect(mainPagerState) {
            snapshotFlow { mainPagerState.pagerState.currentPage }
                .collect { mainPagerState.syncPage() }
        }
        val selected = mainPagerState.selectedPage
        val currentTab = tabs[selected].route
        // 底栏只采当前可见页：License 在栈顶时采 License，否则采当前 pager 页
        val topRoute = backStack.lastOrNull()
        val navBackdrop = if (topRoute != null && topRoute != Route.Main) backdrops[topRoute] else backdrops[currentTab]

        // 系统返回键：有二级页就 pop；否则从非首页回 page0；首页才交还系统退出
        BackHandler(enabled = backStack.size > 1 || mainPagerState.selectedPage != 0) {
            if (backStack.size > 1) {
                backStack.removeLastOrNull()
            } else {
                mainPagerState.animateToPage(0)
            }
        }

        Box(Modifier.fillMaxSize()) {
            NavDisplay(
                backStack = backStack,
                modifier = Modifier.fillMaxSize(),
                onBack = {
                    if (backStack.size > 1) {
                        backStack.removeLastOrNull()
                    } else if (mainPagerState.selectedPage != 0) {
                        mainPagerState.animateToPage(0)
                    } else {
                        finish()
                    }
                },
                transition = NavTransitions.None,
                effects = NavDisplayEffects(
                    cornerClipRadius = rememberNavSystemCornerRadius(),
                    backdropColor = MiuixTheme.colorScheme.surface,
                ),
            ) {
                // pager 只活在 Main 这一层，License 与它平级（不做第 5 页）
                entry<Route.Main> {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        beyondViewportPageCount = 1,
                        // 弹簧曲线一律用库里的 PagerNavigationSpringSpec，与官方示例一致
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            snapAnimationSpec = PagerNavigationSpringSpec,
                        ),
                    ) { page ->
                        when (page) {
                            0 -> SignScreen(
                                onSheetOpen = { sheetOpen = it },
                                onBackdropReady = { backdrops[Route.Sign] = it },
                            )
                            1 -> LookScreen(
                                onSheetOpen = { sheetOpen = it },
                                onBackdropReady = { backdrops[Route.Look] = it },
                            )
                            2 -> LabScreen(onBackdropReady = { backdrops[Route.Lab] = it })
                            else -> AboutScreen(
                                onBackdropReady = { backdrops[Route.About] = it },
                                onOpenLicense = { backStack.add(Route.License) },
                            )
                        }
                    }
                }
                entry<Route.License>(transition = NavTransitions.MiuixDefault) {
                    LicenseScreen(
                        onBackdropReady = { backdrops[Route.License] = it },
                        onBack = { backStack.removeLastOrNull() },
                    )
                }
            }

            if (!sheetOpen) {
                GlassNavigationBar(
                    items = tabs.map { GlassNavigationItem(icon = it.icon, label = it.label) },
                    selectedIndex = selected,
                    onSelect = { idx -> mainPagerState.animateToPage(idx) },
                    backdrop = navBackdrop,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                )
            }
        }
    }

    /** 底栏切页状态：照示例 MainPagerState 的语义（selectedPage / isNavigating / syncPage）。 */
    @Stable
    private class MainPagerState(
        val pagerState: PagerState,
        private val coroutineScope: CoroutineScope,
    ) {
        var selectedPage by mutableIntStateOf(pagerState.currentPage)
            private set
        var isNavigating by mutableStateOf(false)
            private set
        private var navJob: Job? = null

        fun animateToPage(targetIndex: Int) {
            if (targetIndex == selectedPage) return
            navJob?.cancel()
            selectedPage = targetIndex
            isNavigating = true
            navJob = coroutineScope.launch {
                val myJob = coroutineContext.job
                try {
                    pagerState.springAnimateToPage(targetIndex)
                } finally {
                    if (navJob == myJob) {
                        isNavigating = false
                        if (pagerState.currentPage != targetIndex) selectedPage = pagerState.currentPage
                    }
                }
            }
        }

        fun syncPage() {
            if (!isNavigating && selectedPage != pagerState.currentPage) {
                selectedPage = pagerState.currentPage
            }
        }
    }

    @Composable
    private fun rememberMainPagerState(pagerState: PagerState): MainPagerState {
        val scope = rememberCoroutineScope()
        return remember(pagerState, scope) { MainPagerState(pagerState, scope) }
    }

    /** 顶栏底色：有采样层时透明，让 textureBlur 的模糊透出来；没 shader 时退回不透明 surface。 */
    @Composable
    private fun barColor(backdrop: LayerBackdrop?): Color =
        if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface

    /** 有 backdrop 时把内容画进采样层；没有（API<33 或关了毛玻璃）就什么都不做。 */
    private fun Modifier.recordBackdrop(backdrop: LayerBackdrop?): Modifier =
        if (backdrop == null) this else this.layerBackdrop(backdrop)

    // ---------------- 主题 + 页面 ----------------

    /** 统一页面骨架：毛玻璃顶栏 + LazyColumn；contentPadding 让最后一项能滚出底栏。 */
    @Composable
    private fun SettingsPage(
        title: String,
        backdrop: LayerBackdrop?,
        content: LazyListScope.() -> Unit,
    ) {
        Scaffold(
            topBar = { BlurredBar(backdrop = backdrop) { TopAppBar(title = title, color = barColor(backdrop)) } },
        ) { inner ->
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .recordBackdrop(backdrop)
                    .padding(horizontal = 12.dp),
                contentPadding = PaddingValues(
                        top = inner.calculateTopPadding(),
                        bottom = GlassNavigationBarDefaults.Height + 32.dp,
                    ),
            ) {
                content()
            }
        }
    }

    @Composable
    private fun SignScreen(
    onSheetOpen: (Boolean) -> Unit = {},
    onBackdropReady: (LayerBackdrop?) -> Unit = {},
) {
    val backdrop = rememberBlurBackdrop(enableBlur = true)
    SideEffect { onBackdropReady(backdrop) }
        var showEditPostId by remember { mutableStateOf(false) }
        var editPostId by remember { mutableStateOf(postId) }
        val dividerColor = MiuixTheme.colorScheme.dividerLine
        SettingsPage(title = "签到", backdrop = backdrop) {
            item {
                Card(Modifier.padding(top = 12.dp)) {
                    SwitchPreference(
                        checked = signOn,
                        onCheckedChange = { signOn = it; save(true) },
                        title = "自动签到",
                        summary = "打开九号时自动把当天的签到领掉",
                    )
                    SwitchPreference(
                        checked = autoShare,
                        onCheckedChange = { autoShare = it; save(true) },
                        title = "自动分享",
                        summary = "签到后自动完成分享任务、领 N币",
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawLine(
                                    color = dividerColor,
                                    start = Offset(18.dp.toPx(), 4.dp.toPx()),
                                    end = Offset(18.dp.toPx(), size.height - 4.dp.toPx()),
                                    strokeWidth = 2.dp.toPx(),
                                )
                            }
                            .padding(start = 28.dp),
                    ) {
                            RadioButtonPreference(
                                title = "转发到微信（原版）",
                                selected = shareMode == "wx",
                                onClick = { pickShareMode("wx") },
                                summary = "签到后分享到微信，走原来的分享面板",
                                enabled = autoShare,
                            )
                            RadioButtonPreference(
                                title = "点「更多」",
                                selected = shareMode == "more",
                                onClick = { pickShareMode("more") },
                                summary = "在分享面板里点一下「更多」，点开就算分享",
                                enabled = autoShare,
                            )
                            RadioButtonPreference(
                                title = "后台静默分享（不占屏）",
                                selected = shareMode == "bg",
                                onClick = { pickShareMode("bg") },
                                summary = "直接重放上次的分享请求，不弹任何界面",
                                enabled = autoShare,
                            )
                    }
                    ArrowPreference(
                        title = "自定义帖子 ID",
                        summary = if (postId.isBlank()) "默认 22716571" else postId,
                        startAction = { PrefIcon(MiuixIcons.Symbol.Edit, "自定义帖子 ID") },
                        onClick = { editPostId = postId; showEditPostId = true; onSheetOpen(true) },
                    )
                    if (showEditPostId) {
                        OverlayBottomSheet(
                            show = showEditPostId,
                            onDismissRequest = { showEditPostId = false; onSheetOpen(false) },
                            cornerRadius = 38.dp,
                            outsideMargin = DpSize(16.dp, 16.dp),
                            insideMargin = DpSize(16.dp, 16.dp),
                            backgroundColor = Color.Transparent,
                            title = "编辑 · 自定义帖子 ID",
                            surface = {
                                // 底部留 16dp：露出下两角的大圆角（38dp），默认只圆上两角
                                Modifier
                                    .padding(bottom = 16.dp)
                                    .squircleSurface(color = MiuixTheme.colorScheme.surface, cornerRadius = 38.dp)
                            },
                        ) {
                            TextField(
                                value = editPostId,
                                onValueChange = { editPostId = it },
                                label = "帖子 ID",
                            )
                            Text(
                                text = "留空恢复默认 22716571",
                                fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                TextButton(
                                    text = "恢复默认",
                                    onClick = {
                                        postId = "22716571"
                                        editPostId = "22716571"
                                        save(true)
                                        showEditPostId = false
                                        onSheetOpen(false)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = "确认",
                                    onClick = {
                                        postId = editPostId.trim()
                                        save(true)
                                        showEditPostId = false
                                        onSheetOpen(false)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LookScreen(
    onSheetOpen: (Boolean) -> Unit = {},
    onBackdropReady: (LayerBackdrop?) -> Unit = {},
) {
    val backdrop = rememberBlurBackdrop(enableBlur = true)
    SideEffect { onBackdropReady(backdrop) }
        var showEditVehPath by remember { mutableStateOf(false) }
        var editVehPath by remember { mutableStateOf(vehPath) }
        SettingsPage(title = "外观", backdrop = backdrop) {
            item {
                Card(Modifier.padding(top = 12.dp)) {
                    SwitchPreference(
                        checked = vehOn,
                        onCheckedChange = { vehOn = it; save(true) },
                        title = "替换电动车图片",
                        summary = "只改设备页那张车图，其他页面不动",
                    )
                    ArrowPreference(title = "从相册选择车图", summary = vehStatus, onClick = { pickImage() })
                    SwitchPreference(
                        checked = bgOn,
                        onCheckedChange = { bgOn = it; save(true) },
                        title = "替换主页背景图",
                        summary = "固定的一整层，只铺设备页",
                    )
                    ArrowPreference(title = "从相册选择背景图", summary = bgStatus, onClick = { pickBg() })
                    ArrowPreference(
                        title = "车图路径",
                        summary = if (vehPath.isBlank()) "vehicle.png" else vehPath,
                        startAction = { PrefIcon(MiuixIcons.Symbol.Image, "车图路径") },
                        onClick = { editVehPath = vehPath; showEditVehPath = true; onSheetOpen(true) },
                    )
                    if (showEditVehPath) {
                        OverlayBottomSheet(
                            show = showEditVehPath,
                            onDismissRequest = { showEditVehPath = false; onSheetOpen(false) },
                            cornerRadius = 38.dp,
                            outsideMargin = DpSize(16.dp, 16.dp),
                            insideMargin = DpSize(16.dp, 16.dp),
                            backgroundColor = Color.Transparent,
                            title = "编辑 · 车图路径",
                            surface = {
                                // 底部留 16dp：露出下两角的大圆角（38dp），默认只圆上两角
                                Modifier
                                    .padding(bottom = 16.dp)
                                    .squircleSurface(color = MiuixTheme.colorScheme.surface, cornerRadius = 38.dp)
                            },
                        ) {
                            TextField(
                                value = editVehPath,
                                onValueChange = { editVehPath = it },
                                label = "车图路径",
                            )
                            Text(
                                text = "留空恢复默认 vehicle.png",
                                fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                TextButton(
                                    text = "恢复默认",
                                    onClick = {
                                        vehPath = "vehicle.png"
                                        editVehPath = "vehicle.png"
                                        save(true)
                                        showEditVehPath = false
                                        onSheetOpen(false)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = "确认",
                                    onClick = {
                                        vehPath = editVehPath.trim()
                                        save(true)
                                        showEditVehPath = false
                                        onSheetOpen(false)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LabScreen(onBackdropReady: (LayerBackdrop?) -> Unit = {}) {
    val backdrop = rememberBlurBackdrop(enableBlur = true)
    SideEffect { onBackdropReady(backdrop) }
        SettingsPage(title = "实验", backdrop = backdrop) {
            item {
                Card(Modifier.padding(top = 12.dp)) {
                    SwitchPreference(
                        checked = fakeExpiry,
                        onCheckedChange = { fakeExpiry = it; save(true) },
                        title = "有效期显示为 9999.12.31",
                    )
                    SwitchPreference(
                        checked = apiLog,
                        onCheckedChange = { apiLog = it; save(true) },
                        title = "详细日志",
                    )
                    ArrowPreference(
                        title = "配置通道（必须给权限）",
                        summary = confStatus,
                        titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
                        onClick = { openAllFilesPage() },
                    )
                }
            }
        }
    }

    @Composable
    private fun PrefIcon(symbol: VariableSymbol, label: String) {
        Icon(
            imageVector = symbol.toImageVector(),
            contentDescription = label,
            modifier = Modifier.padding(end = 6.dp),
            tint = MiuixTheme.colorScheme.onBackground,
        )
    }

    @Composable
    private fun AboutScreen(
    onBackdropReady: (LayerBackdrop?) -> Unit = {},
    onOpenLicense: () -> Unit,
) {
    val backdrop = rememberBlurBackdrop(enableBlur = true)
    SideEffect { onBackdropReady(backdrop) }
        val ctx = LocalContext.current
        val versionText = remember(ctx) {
            runCatching {
                val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
                "v" + (pi.versionName ?: VER) + " (" + code + ")"
            }.getOrDefault("v" + VER)
        }
        val scrollBehavior = MiuixScrollBehavior()
        val listState = rememberLazyListState()
        var logoHeight by remember { mutableStateOf(0.dp) }
        val density = LocalDensity.current
        // 官方 AboutPage 的进度算法：以图标区高度为基准，滚过一个图标高度即完全淡出
        val logoHeightPx = with(density) { logoHeight.toPx() }
        val scrollProgress by remember(listState, logoHeightPx) {
            derivedStateOf {
                if (listState.firstVisibleItemIndex > 0) {
                    1f
                } else {
                    val denom = if (logoHeightPx > 1f) logoHeightPx else {
                        val sp = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "aboutSpacer" }
                        (sp?.size ?: 0).toFloat()
                    }
                    if (denom > 1f) {
                        (listState.firstVisibleItemScrollOffset.toFloat() / denom).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
            }
        }
        val smallTitleAlpha by animateFloatAsState(
            targetValue = if (scrollProgress >= 0.45f) 1f else 0f,
            animationSpec = tween(durationMillis = 200),
            label = "aboutSmallTitle",
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.surface)
                .recordBackdrop(backdrop),
        ) {
            // 固定层一：渐变背景，随滚动淡出（API<33 走官方 shaderSupported 降级）
            BgEffectBackground(
                dynamicBackground = true,
                modifier = Modifier.fillMaxSize(),
                alpha = { 1f - scrollProgress },
            ) {}
            // 固定层二：图标 + 应用名 + 版本，位置固定不动，只原地淡出
            Column(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 40.dp)
                    .onGloballyPositioned { logoHeight = with(density) { it.size.height.toDp() } },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(88.dp)
                        .graphicsLayer {
                            val p = ((scrollProgress - 0.35f) / 0.15f).coerceIn(0f, 1f)
                            alpha = 1 - p
                            scaleX = 1 - p * 0.05f
                            scaleY = 1 - p * 0.05f
                        }
                        .squircleSurface(MiuixTheme.colorScheme.surfaceContainer, cornerRadius = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ComposeImage(
                        painter = painterResource(id = R.mipmap.ic_launcher),
                        contentDescription = null,
                        modifier = Modifier.size(74.dp),
                    )
                }
                Text(
                    text = "九号自动签到",
                    fontSize = 35.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 5.dp)
                        .graphicsLayer {
                            val p = ((scrollProgress - 0.20f) / 0.15f).coerceIn(0f, 1f)
                            alpha = 1 - p
                            scaleX = 1 - p * 0.05f
                            scaleY = 1 - p * 0.05f
                        },
                )
                Text(
                    text = versionText,
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.graphicsLayer {
                        alpha = 1 - ((scrollProgress - 0.10f) / 0.15f).coerceIn(0f, 1f)
                    },
                )
            }
            // 滚动层：盖在固定层上面，第一项是透明 spacer，卡片从图标下方开始
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0),
                topBar = {
                    BlurredBar(backdrop = backdrop) {
                        TopAppBar(
                            title = "关于",
                            color = barColor(backdrop),
                            // 展开态的大标题交给固定层显示，这里让它透明；滚动到 45% 后才淡入收起态小标题
                            largeTitleColor = Color.Transparent,
                            titleColor = MiuixTheme.colorScheme.onSurface.copy(alpha = smallTitleAlpha),
                            scrollBehavior = scrollBehavior,
                        )
                    }
                },
            ) { inner ->
                val topPad = inner.calculateTopPadding()
                val spacerRaw = logoHeight + 24.dp - topPad
                val spacerHeight = if (spacerRaw < 140.dp) 140.dp else spacerRaw
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(scrollBehavior.nestedScrollConnection)
                        .padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(
                        top = topPad,
                        bottom = GlassNavigationBarDefaults.Height + 32.dp,
                    ),
                ) {
                    item(key = "aboutSpacer") {
                        Spacer(Modifier.height(spacerHeight))
                    }
                    item {
                        GlassCard(Modifier.padding(top = 12.dp).fillMaxWidth()) {
                            ArrowPreference(
                                title = updTitle,
                                summary = updSummary,
                                startAction = { PrefIcon(MiuixIcons.Symbol.Update, "检测更新") },
                                enabled = !busy,
                                onClick = { onUpdClick() },
                            )
                            SwitchPreference(
                                checked = autoCheck,
                                onCheckedChange = { autoCheck = it; save(true) },
                                title = "自动检测新版本",
                            )
                        }
                    }
                    item {
                        GlassCard(Modifier.padding(top = 12.dp).fillMaxWidth()) {
                            ArrowPreference(
                                title = "项目主页",
                                startAction = { PrefIcon(MiuixIcons.Symbol.Link, "项目主页") },
                                onClick = { openUrl(REPO) },
                            )
                            ArrowPreference(
                                title = "酷安主页",
                                startAction = { PrefIcon(MiuixIcons.Symbol.Community, "酷安主页") },
                                onClick = { openUrl(HOME) },
                            )
                        }
                    }
                    item {
                        GlassCard(Modifier.padding(top = 12.dp).fillMaxWidth()) {
                            ArrowPreference(
                                title = "引用",
                                startAction = { PrefIcon(MiuixIcons.Symbol.Document, "引用") },
                                onClick = onOpenLicense,
                            )
                        }
                    }
                    item {
                        GlassCard(Modifier.padding(vertical = 12.dp).fillMaxWidth()) {
                            ArrowPreference(
                                title = "清空所有配置",
                                startAction = { PrefIcon(MiuixIcons.Symbol.Delete, "清空所有配置") },
                                onClick = { clearAll() },
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LicenseScreen(
    onBackdropReady: (LayerBackdrop?) -> Unit = {},
    onBack: () -> Unit,
) {
    val backdrop = rememberBlurBackdrop(enableBlur = true)
    SideEffect { onBackdropReady(backdrop) }
        Scaffold(
            topBar = {
                BlurredBar(backdrop = backdrop) {
                    TopAppBar(
                        title = "开源许可",
                        color = barColor(backdrop),
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(MiuixIcons.Symbol.Back.toImageVector(), contentDescription = "返回设置")
                            }
                        },
                    )
                }
            },
        ) { inner ->
            LazyColumn(
                Modifier.fillMaxSize().recordBackdrop(backdrop).padding(horizontal = 12.dp),
                contentPadding = PaddingValues(
                        top = inner.calculateTopPadding(),
                        bottom = GlassNavigationBarDefaults.Height + 32.dp,
                    ),
            ) {
                item {
                    Card(Modifier.padding(top = 12.dp)) {
                        Text(
                            "本模块在以下开源项目的基础上构建，遵循各自的许可证；本项目整体以 GPL-3.0 开源。",
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    Card(Modifier.padding(top = 12.dp)) {
                        ArrowPreference(
                            title = "Miuix",
                            summary = "Apache-2.0 · https://github.com/compose-miuix-ui/miuix",
                            onClick = { openUrl("https://github.com/compose-miuix-ui/miuix") },
                        )
                        ArrowPreference(
                            title = "KernelSU-Style-UI-Kit",
                            summary = "GPL-3.0 · https://github.com/chenaizhang/KernelSU-Style-UI-Kit",
                            onClick = { openUrl("https://github.com/chenaizhang/KernelSU-Style-UI-Kit") },
                        )
                    }
                    Card(Modifier.padding(top = 12.dp)) {
                        ArrowPreference(
                            title = "本项目源码（GPL-3.0）",
                            summary = REPO,
                            onClick = { openUrl(REPO) },
                        )
                    }
                }
            }
        }
    }

    // ---------------- 数据读写 ----------------

    private fun load() {
        val p = sp()
        signOn = p.getString("signEnabled", "1") != "0"
        vehOn = p.getString("vehicleImage", "0") == "1"
        vehPath = p.getString("vehicleImagePath", "vehicle.png") ?: "vehicle.png"
        bgPath = p.getString("bgImagePath", "") ?: ""
        bgOn = p.getString("bgImage", "0") == "1"
        val sm = p.getString("shareMode", "") ?: ""
        shareMode = when {
            sm.isNotEmpty() -> sm
            p.getString("shareBg", "0") == "1" -> "bg"
            p.getString("autoShare", "0") == "1" -> "more"
            else -> "wx"
        }
        autoShare = p.getString("autoShare", "0") == "1"
        postId = p.getString("postId", "22716571") ?: "22716571"
        fakeExpiry = p.getString("fakeExpiry", "0") == "1"
        apiLog = p.getString("apiLog", "0") == "1"
        autoCheck = p.getString("autoCheck", "0") == "1"
        updateBgStatus()
        updateVehStatus()
    }

    private fun pickShareMode(mode: String) {
        shareMode = mode
        save(true)
    }

    private fun currentMap(): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m["ui"] = "1"
        m["signEnabled"] = if (signOn) "1" else "0"
        m["vehicleImage"] = if (vehOn) "1" else "0"
        m["vehicleImagePath"] = if (vehPath.trim().isEmpty()) "vehicle.png" else vehPath.trim()
        m["vehicleImageStamp"] = sp().getString("vehicleImageStamp", "") ?: ""
        m["bgImage"] = if (bgOn) "1" else "0"
        m["bgImagePath"] = sp().getString("bgImagePath", "") ?: ""
        m["vnitro"] = sp().getString("vnitro", "") ?: ""
        m["shareMode"] = shareMode
        m["autoShare"] = if (autoShare) "1" else "0"
        m["shareBg"] = if (autoShare && shareMode == "bg") "1" else "0"
        m["fakeShare"] = sp().getString("fakeShare", "0") ?: "0"
        m["postId"] = if (postId.trim().isEmpty()) "22716571" else postId.trim()
        m["fakeExpiry"] = if (fakeExpiry) "1" else "0"
        m["apiLog"] = if (apiLog) "1" else "0"
        m["autoCheck"] = if (autoCheck) "1" else "0"
        val req = sp().getString("openDash", "") ?: ""
        if (req.isNotEmpty()) {
            val fresh = try {
                val age = System.currentTimeMillis() - req.toLong()
                age >= 0L && age < 60000L
            } catch (t: Throwable) {
                false
            }
            if (!fresh) sp().edit().remove("openDash").commit()
        }
        return m
    }

    private fun save(quiet: Boolean) {
        val m = currentMap()
        val e = sp().edit()
        for ((k, v) in m) e.putString(k, v)
        e.commit()
        val text = ConfText.build(m)
        if (writeConfDirectly(text) == null) pushConfViaRoot(text)
        if (!quiet) toast("已保存，打开九号出行时自动写入")
    }

    private fun writeConfDirectly(text: String): String? {
        return try {
            val f = File(NINEBOT_DIR, "ninebot-sign.conf")
            FileOutputStream(f, false).use { fo ->
                fo.write(text.toByteArray(Charsets.UTF_8))
                fo.flush()
            }
            f.absolutePath
        } catch (t: Throwable) {
            Log.i("NinebotSign", "设置界面：直写配置失败 $t")
            null
        }
    }

    private fun pushConfAsync() {
        val text = ConfText.build(sp().let { currentMap() })
        Thread {
            if (writeConfDirectly(text) == null) pushConfViaRoot(text)
        }.start()
    }

    private fun pushConfViaRoot(text: String) {
        try {
            val tmp = File(cacheDir, "conf.push")
            FileOutputStream(tmp, false).use { fo -> fo.write(text.toByteArray(Charsets.UTF_8)) }
            val target = NINEBOT_DIR + "/ninebot-sign.conf"
            val cmd = "mkdir -p '$NINEBOT_DIR'; cp '${tmp.absolutePath}' '$target'; chmod 644 '$target'"
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val code = p.waitFor()
            Log.i("NinebotSign", "设置界面：root 推送配置 exit=$code → $target")
        } catch (t: Throwable) {
            Log.i("NinebotSign", "设置界面：root 推送配置失败 $t")
        }
    }

    private fun clearAll() {
        sp().edit().clear().commit()
        load()
        save(true)
        toast("已清空（九号那边下次启动会把配置覆盖掉）")
    }

    private fun updateConfStatus() {
        val ok = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
        confWarn = !ok
        confStatus = if (ok) {
            "已拿到「所有文件访问」，保存时直接写进九号目录"
        } else {
            "保存时会尽量直写九号目录；失败则走 root 兜底"
        }
    }

    private fun updateVehStatus() {
        val st = sp().getString("vehicleImageStamp", "") ?: ""
        vehStatus = if (st.isEmpty()) "还没从相册选过图" else "已从相册选好图片（换图再点一次）"
    }

    private fun updateBgStatus() {
        val p = sp().getString("bgImagePath", "") ?: ""
        bgStatus = if (p.isEmpty()) "还没选背景图（留空 = 不换）" else "已选：$p"
    }

    // ---------------- 选图 ----------------

    private fun pickImage() {
        pendingReq = REQ_PICK
        try {
            val i = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            i.type = "image/*"
            picker.launch(i)
        } catch (t: Throwable) {
            try {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                i.addCategory(Intent.CATEGORY_OPENABLE)
                i.type = "image/*"
                picker.launch(i)
            } catch (t2: Throwable) {
                toast("打不开相册")
            }
        }
    }

    private fun pickBg() {
        pendingReq = REQ_BG
        try {
            val i = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            i.type = "image/*"
            picker.launch(i)
        } catch (t: Throwable) {
            try {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                i.addCategory(Intent.CATEGORY_OPENABLE)
                i.type = "image/*"
                picker.launch(i)
            } catch (t2: Throwable) {
                toast("打不开相册")
            }
        }
    }

    private fun onPickResult(req: Int, res: Int, data: Intent?) {
        if (res != RESULT_OK || data == null || data.data == null) return
        val uri = data.data!!
        if (req == REQ_BG) {
            if (saveBgSource(uri) == null) {
                toast("读不出这张图，换一张？")
                return
            }
            save(false)
            updateBgStatus()
            toast("背景图已存好，重进九号车控页生效")
            return
        }
        if (req != REQ_PICK) return
        if (saveVehicleSource(uri) == null) {
            toast("没读出这张图，换一张试试")
            return
        }
        vehOn = true
        save(false)
        updateVehStatus()
        toast("图片已存好，打开九号出行就换图")
    }

    private fun saveVehicleSource(src: Uri): String? {
        var input: InputStream? = null
        var out: OutputStream? = null
        return try {
            input = contentResolver.openInputStream(src) ?: return null
            val f = File(filesDir, VEHICLE_SRC)
            out = FileOutputStream(f, false)
            pipe(input, out)
            out.close()
            out = null
            input.close()
            input = null
            if (f.length() <= 0L) return null
            val stamp = f.length().toString() + "-" + f.lastModified()
            sp().edit().putString("vehicleImageStamp", stamp).commit()
            stamp
        } catch (t: Throwable) {
            null
        } finally {
            closeQuietly(input)
            closeQuietly(out)
        }
    }

    private fun saveBgSource(src: Uri): String? {
        var input: InputStream? = null
        var out: OutputStream? = null
        return try {
            input = contentResolver.openInputStream(src) ?: return saveBgFallback(src)
            val dir = File(NINEBOT_DIR)
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, "bg-custom.png")
            out = FileOutputStream(f, false)
            pipe(input, out)
            out.close()
            out = null
            input.close()
            input = null
            if (f.length() <= 0L) return null
            val path = f.absolutePath
            sp().edit().putString("bgImagePath", path).commit()
            try {
                File(path).apply { setReadable(true, false); setWritable(true, false) }
            } catch (t0: Throwable) {
            }
            path
        } catch (t: Throwable) {
            Log.i("NinebotSign", "背景图：主路径失败 $t")
            saveBgFallback(src)
        } finally {
            closeQuietly(input)
            closeQuietly(out)
        }
    }

    private fun saveBgFallback(src: Uri): String? {
        var input: InputStream? = null
        return try {
            input = contentResolver.openInputStream(src) ?: return null
            val dir = File(Environment.getExternalStorageDirectory(), "Pictures")
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, "ninebot-bg.png")
            FileOutputStream(f, false).use { fo ->
                val buf = ByteArray(16384)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    fo.write(buf, 0, n)
                }
                fo.flush()
            }
            if (f.length() <= 0L) return null
            var path = f.absolutePath
            val viaRoot = copyToNinebotByRoot(path)
            if (viaRoot != null) path = viaRoot
            sp().edit().putString("bgImagePath", path).commit()
            try {
                File(path).apply { setReadable(true, false); setWritable(true, false) }
            } catch (t0: Throwable) {
            }
            path
        } catch (t: Throwable) {
            Log.i("NinebotSign", "背景图：备用路径也失败 $t")
            null
        } finally {
            closeQuietly(input)
        }
    }

    private fun copyToNinebotByRoot(src: String): String? {
        return try {
            val dst = "$NINEBOT_DIR/bg-custom.png"
            val cmd = "cp '$src' '$dst' && chmod 666 '$dst' && mkdir -p /data/user/0/cn.ninebot.ninebot/files && " +
                "cp '$src' /data/user/0/cn.ninebot.ninebot/files/bg-custom.png && " +
                "chmod 644 /data/user/0/cn.ninebot.ninebot/files/bg-custom.png"
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val rc = p.waitFor()
            if (rc == 0) {
                Thread.sleep(200L)
                dst
            } else null
        } catch (t: Throwable) {
            Log.i("NinebotSign", "背景图：root 拷贝不可用 $t")
            null
        }
    }

    private fun pipe(input: InputStream, out: OutputStream) {
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        out.flush()
    }

    private fun closeQuietly(o: Any?) {
        try {
            when (o) {
                is InputStream -> o.close()
                is OutputStream -> o.close()
            }
        } catch (t: Throwable) {
        }
    }

    // ---------------- 其它 ----------------

    private fun openAllFilesPage() {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (t2: Throwable) {
                toast("这台机器打不开「所有文件访问」页面")
            }
        }
    }

    private fun checkUpdateNow() {
        if (busy) return
        busy = true
        updSummary = "正在检查…"
        Thread {
            var info: Upd? = null
            var err: String? = null
            try {
                info = checkUpdate()
            } catch (t: Throwable) {
                err = t.message ?: t.javaClass.simpleName
            }
            runOnUiThread {
                busy = false
                val v = info
                if (err != null) {
                    updTag = null
                    updPage = null
                    updApk = null
                    updDigest = null
                    updErr = err
                    updChecked = false
                    refreshUpdSummary()
                } else if (v == null) {
                    updTag = null
                    updPage = null
                    updApk = null
                    updDigest = null
                    updErr = null
                    updChecked = true
                    refreshUpdSummary()
                } else {
                    updTag = v.tag
                    updPage = v.page
                    sp().edit().putString("dlPageUrl", v.page ?: "").apply()
                    updSize = v.size
                    updApk = v.apk
                    updDigest = v.digest
                    updErr = null
                    updChecked = false
                    if (dlState != 1) {
                        dlState = 0
                        dlFails = 0
                        dlFatal = false
                        dlErr = ""
                        persistDlState()
                    }
                    refreshUpdSummary()
                }
            }
        }.start()
    }

    private data class Upd(val tag: String, val page: String, val size: Long, val apk: String?, val digest: String?)

    private fun checkUpdate(): Upd? {
        val c = URL("https://api.github.com/repos/qwe2251518/ninebot-sign-lsp/releases/latest")
            .openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "ninebot-sign-lsp")
        val code = c.responseCode
        if (code != 200) throw RuntimeException("HTTP $code")
        val body = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val o = JSONObject(body)
        var tag = o.optString("tag_name", "")
        if (tag.startsWith("v")) tag = tag.substring(1)
        val page = o.optString("html_url", "")
        if (tag.isEmpty() || page.isEmpty()) throw RuntimeException("no release page")
        if (!isNewerTag(tag)) return null
        var size = 0L
        var apk: String? = null
        var digest: String? = null
        val assets = o.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name", "").endsWith(".apk")) {
                    size = a.optLong("size", 0L)
                    apk = a.optString("browser_download_url", "").ifEmpty { null }
                    digest = a.optString("digest", "").ifEmpty { null }
                    break
                }
            }
        }
        return Upd(tag, page, size, apk, digest)
    }

    private fun isNewerTag(tag: String): Boolean {
        val x = verParts(tag)
        val y = verParts(modTag)
        val n = maxOf(x.size, y.size)
        for (i in 0 until n) {
            val p = if (i < x.size) x[i] else 0
            val q = if (i < y.size) y[i] else 0
            if (p != q) return p > q
        }
        return false
    }

    private fun verParts(v: String?): IntArray {
        if (v == null) return IntArray(0)
        val out = ArrayList<Int>()
        var cur = ""
        for (c in v) {
            if (c in '0'..'9') cur += c
            else if (cur.isNotEmpty()) {
                out.add(cur.toInt())
                cur = ""
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toInt())
        return out.toIntArray()
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            try {
                val cm = getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("link", url))
                val back = runCatching { cm.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
                toast(if (back == url) "没打开浏览器，链接已复制（已校验）" else "没打开浏览器，链接已复制（校验失败）")
            } catch (e: Throwable) {
                toast("没有可用的浏览器")
            }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(dlReceiver) }
        Handler(Looper.getMainLooper()).removeCallbacks(dlPoll)
        super.onDestroy()
    }

    private val dlReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i == null || i.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != -1L && id == dlId) onDlQuery()
        }
    }

    private val dlPoll = object : Runnable {
        override fun run() {
            if (dlState != 1) return
            onDlQuery()
            if (dlState == 1) Handler(Looper.getMainLooper()).postDelayed(this, 400L)
        }
    }

    private fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    private fun dlFile(tag: String): File =
        File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ninebot-sign-lsp-" + tag + ".apk")

    private fun refreshUpdSummary() {
        updSummary = when (dlState) {
            1 -> "正在下载 " + dlPct + "%"
            2 -> "下载完成，点此安装 v" + dlTag
            3 -> if (dlFatal) dlErr + "，点此打开下载页"
            else "下载失败：" + dlErr + if (dlFails >= 2) "，点此打开下载页" else "，点此重试"
            else -> if (updTag != null) "发现 v" + updTag + "（" + fmtSize(updSize) + "），点此下载"
            else if (updErr != null) "检查失败：" + updErr + "，点此重试"
            else if (updChecked) "已是最新版本（v" + modTag + "）"
            else "从 GitHub 拉取最新版本（当前 v" + modTag + "）"
        }
    }

    private fun persistDlState() {
        sp().edit()
            .putInt("dlStateF", dlState)
            .putString("dlErr", dlErr)
            .putBoolean("dlFatal", dlFatal)
            .putInt("dlFails", dlFails)
            .apply()
    }

    private fun resumeDl() {
        if (dlTag.isEmpty()) dlTag = sp().getString("dlTag", "") ?: ""
        if (updPage == null) {
            val p0 = sp().getString("dlPageUrl", "") ?: ""
            if (p0.isNotEmpty()) updPage = p0
        }
        dlExpSize = sp().getLong("dlExpSize", -1L)
        val dg0 = sp().getString("dlExpDigest", "") ?: ""
        dlExpDigest = if (dg0.isEmpty()) null else dg0
        if (dlId < 0) {
            val id = sp().getLong("dlId", -1L)
            if (id > 0) dlId = id
        }
        if (dlId > 0) {
            onDlQuery()
            return
        }
        val st = sp().getInt("dlStateF", 0)
        if (st == 3) {
            dlState = 3
            dlErr = sp().getString("dlErr", "") ?: ""
            dlFatal = sp().getBoolean("dlFatal", false)
            dlFails = sp().getInt("dlFails", 0)
            refreshUpdSummary()
        } else if (st == 2 && dlTag.isNotEmpty() && dlFile(dlTag).exists()) {
            dlState = 2
            dlPct = 100
            refreshUpdSummary()
        } else if (st != 0) {
            sp().edit().putInt("dlStateF", 0).apply()
        }
    }

    private fun onDlQuery() {
        val id = dlId
        if (id < 0) return
        val dm = getSystemService(DownloadManager::class.java) ?: return
        val c = runCatching { dm.query(DownloadManager.Query().setFilterById(id)) }.getOrNull()
        if (c == null || !c.moveToFirst()) {
            if (c != null) c.close()
            failDl("下载记录已丢失")
            return
        }
        val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
        val so = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
        var tot = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
        c.close()
        if (tot <= 0) tot = runCatching { dlFile(dlTag).length() }.getOrDefault(0L)
        when (st) {
            DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING -> {
                val now = System.currentTimeMillis()
                if (so != lastBytes) {
                    lastBytes = so
                    lastTick = now
                } else if (lastTick > 0 && now - lastTick > 30000L) {
                    runCatching { dm.remove(id) }
                    failDl("下载卡住，已取消")
                    return
                }
                dlState = 1
                dlPct = if (tot > 0) ((so * 100L) / tot).toInt() else 0
                refreshUpdSummary()
            }
            DownloadManager.STATUS_SUCCESSFUL -> finishDl()
            DownloadManager.STATUS_FAILED -> failDl(dlReason(reason))
        }
    }

    private fun dlReason(r: Int): String = when (r) {
        DownloadManager.ERROR_CANNOT_RESUME -> "无法续传"
        DownloadManager.ERROR_DEVICE_NOT_FOUND -> "存储不可用"
        DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "文件已存在"
        DownloadManager.ERROR_FILE_ERROR -> "文件读写错误"
        DownloadManager.ERROR_HTTP_DATA_ERROR -> "网络数据错误（可能被中断）"
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "空间不足"
        DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "重定向过多"
        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "服务器返回异常"
        DownloadManager.ERROR_UNKNOWN -> "未知错误"
        else -> "错误码 " + r
    }

    private fun startDl() {
        val url = updApk
        val tag = updTag
        if (url.isNullOrEmpty() || tag.isNullOrEmpty()) {
            val pg = updPage
            if (pg != null) openUrl(pg) else checkUpdateNow()
            return
        }
        val dm = getSystemService(DownloadManager::class.java)
        if (dm == null) {
            failDl("没有下载管理器")
            return
        }
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle("九号自动签到 v" + tag)
            .setDescription("正在下载更新包")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "ninebot-sign-lsp-" + tag + ".apk")
            .addRequestHeader("User-Agent", "ninebot-sign-lsp")
        val id = runCatching { dm.enqueue(req) }.getOrNull()
        if (id == null) {
            failDl("无法启动下载")
            return
        }
        dlTag = tag
        dlId = id
        dlState = 1
        dlPct = 0
        dlErr = ""
        lastBytes = -1L
        lastTick = System.currentTimeMillis()
        dlExpSize = updSize
        dlExpDigest = updDigest
        sp().edit()
            .putLong("dlId", id)
            .putString("dlTag", tag)
            .putLong("dlExpSize", dlExpSize)
            .putString("dlExpDigest", dlExpDigest ?: "")
            .putInt("dlStateF", 1)
            .putBoolean("dlFatal", false)
            .apply()
        refreshUpdSummary()
        Handler(Looper.getMainLooper()).post(dlPoll)
    }

    private fun failDl(msg: String) {
        dlState = 3
        dlErr = msg
        dlFatal = false
        dlFails++
        dlPct = 0
        persistDlState()
        refreshUpdSummary()
    }

    private fun blockDl(msg: String) {
        dlState = 3
        dlErr = msg
        dlFatal = true
        dlPct = 0
        if (dlTag.isNotEmpty()) runCatching { dlFile(dlTag).delete() }
        sp().edit().remove("dlId").apply()
        dlId = -1L
        persistDlState()
        refreshUpdSummary()
    }

    private fun finishDl() {
        val f = dlFile(dlTag)
        val bad = verifyApk(f)
        if (bad != null) {
            runCatching { f.delete() }
            sp().edit().remove("dlId").apply()
            dlId = -1L
            blockDl(bad)
            return
        }
        dlState = 2
        dlFatal = false
        dlPct = 100
        persistDlState()
        refreshUpdSummary()
    }

    private fun sha256Bytes(b: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(b)
        val out = md.digest()
        val sb = StringBuilder(out.size * 2)
        for (x in out) sb.append(String.format(java.util.Locale.US, "%02x", x))
        return sb.toString()
    }

    private fun sha256File(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(8192)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        val out = md.digest()
        val sb = StringBuilder(out.size * 2)
        for (x in out) sb.append(String.format(java.util.Locale.US, "%02x", x))
        return sb.toString()
    }

    private fun verifyApk(f: File): String? {
        if (!f.exists() || f.length() == 0L) return "文件不存在"
        if (dlExpSize > 0 && f.length() != dlExpSize) return "大小不符，已阻止安装"
        val dg = dlExpDigest
        if (!dg.isNullOrEmpty()) {
            val want = dg.removePrefix("sha256:").lowercase()
            if (want != sha256File(f)) return "摘要不符，已阻止安装"
        }
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pi = runCatching { packageManager.getPackageArchiveInfo(f.absolutePath, flags) }.getOrNull() ?: return "读不出包信息"
        val cert = if (Build.VERSION.SDK_INT >= 28) {
            val si = pi.signingInfo ?: return "读不出签名"
            si.apkContentsSigners?.firstOrNull() ?: return "读不出签名"
        } else {
            @Suppress("DEPRECATION")
            pi.signatures?.firstOrNull() ?: return "读不出签名"
        }
        if (!sha256Bytes(cert.toByteArray()).equals(SIG_SHA, true)) return "签名不一致，已阻止安装"
        return null
    }

    private fun installApk() {
        val f = dlFile(dlTag)
        if (!f.exists()) {
            dlState = 0
            refreshUpdSummary()
            return
        }
        val bad = verifyApk(f)
        if (bad != null) {
            blockDl(bad)
            return
        }
        if (!canInstall()) {
            pendingInstall = true
            sp().edit().putBoolean("dlPending", true).apply()
            runCatching {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + packageName)))
            }.onFailure { toast("打不开「允许安装未知应用」页面") }
            return
        }
        val uri = runCatching { FileProvider.getUriForFile(this, "com.ninebotsign.lsp.fileprovider", f) }.getOrNull()
        if (uri == null) {
            toast("生成安装链接失败")
            return
        }
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        pendingInstall = false
        sp().edit().putBoolean("dlPending", false).apply()
        runCatching { startActivity(i) }.onFailure { toast("没有可用的安装器") }
    }

    private fun onUpdClick() {
        if (busy) return
        when (dlState) {
            1 -> { toast("正在下载 " + dlPct + "%"); return }
            2 -> { installApk(); return }
            3 -> {
                if (dlFatal || dlFails >= 2) {
                    val p = updPage
                    if (p != null) openUrl(p) else checkUpdateNow()
                } else startDl()
                return
            }
        }
        if (updTag == null) {
            checkUpdateNow()
            return
        }
        startDl()
    }

    private fun fmtSize(b: Long): String {
        if (b <= 0L) return "未知大小"
        if (b < 1024L * 1024L) return (b / 1024L).toString() + " KB"
        return String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }
}
