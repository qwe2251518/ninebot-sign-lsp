// 九号自动签到 · 设置界面（Miuix / KernelSU 风格，步骤 A2）
// 说明：界面用 Miuix 真实组件（Scaffold / TopAppBar / LazyColumn / Card / SwitchPreference /
//      ArrowPreference / RadioButtonPreference / TextField），单页 + 四张分组卡，无底栏。
//      配置读写仍走 SharedPreferences + ConfText + ConfProvider（与旧界面完全一致）。
// 主题：只跟随系统（ColorMode = SYSTEM），不新增持久化配置项。
package com.ninebotsign.lsp

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ninebotsign.lsp.ui.BlurredBar
import com.ninebotsign.lsp.ui.rememberBlurBackdrop
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

class SettingsActivity : ComponentActivity() {

    companion object {
        // ConfProvider.java 直接引用这两个常量，必须保持同样的静态字段名
        @JvmField
        val PREF = "ninebot_sign"

        @JvmField
        val VEHICLE_SRC = "vehicle-src.png"

        private const val NINEBOT_DIR = "/sdcard/Android/data/cn.ninebot.ninebot/files"
        private const val VER = "3.2"
        private const val REPO = "https://github.com/qwe2251518/ninebot-sign-lsp"
        private const val HOME = "https://www.coolapk.com/u/3345275"
        private const val REQ_PICK = 1001
        private const val REQ_BG = 1002
    }

    // ---- 界面状态 ----
    private var signOn by mutableStateOf(true)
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
    private var updTitle by mutableStateOf("检测更新")
    private var updSummary by mutableStateOf("从 GitHub 拉取最新版本（" + VER + "）")
    private var showLicense by mutableStateOf(false)
    private var busy by mutableStateOf(false)

    private var pendingReq = 0

    private fun sp(): SharedPreferences = getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        onPickResult(pendingReq, r.resultCode, r.data)
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        load()
        updateConfStatus()
        setContent {
            val controller = remember { ThemeController(colorSchemeMode = ColorSchemeMode.System) }
            MiuixTheme(controller = controller) {
                val backdrop = rememberBlurBackdrop(enableBlur = true)
                if (showLicense) {
                    BackHandler { showLicense = false }
                    LicenseScreen(backdrop)
                } else {
                    SettingsScreen(backdrop)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateConfStatus()
        if ("1" == sp().getString("ui", "")) pushConfAsync()
    }

    // ---------------- 主题 + 页面 ----------------

    @Composable
    private fun SettingsScreen(backdrop: top.yukonga.miuix.kmp.blur.LayerBackdrop?) {
        Scaffold(
            topBar = { BlurredBar(backdrop = backdrop) { TopAppBar(title = "九号自动签到") } },
        ) { inner ->
            LazyColumn(Modifier.fillMaxSize().padding(inner).padding(horizontal = 12.dp)) {
                item {
                    SmallTitle("签到")
                    Card(Modifier.padding(top = 12.dp)) {
                        SwitchPreference(
                            checked = signOn,
                            onCheckedChange = { signOn = it; save(true) },
                            title = "自动签到",
                            summary = "打开九号时自动把当天的签到领掉",
                        )
                        RadioButtonPreference(
                            title = "转发到微信（原版）",
                            selected = shareMode == "wx",
                            onClick = { pickShareMode("wx") },
                            summary = "签到后分享到微信，走原来的分享面板",
                        )
                        RadioButtonPreference(
                            title = "点「更多」",
                            selected = shareMode == "more",
                            onClick = { pickShareMode("more") },
                            summary = "在分享面板里点一下「更多」，点开就算分享",
                        )
                        RadioButtonPreference(
                            title = "后台静默分享（不占屏）",
                            selected = shareMode == "bg",
                            onClick = { pickShareMode("bg") },
                            summary = "直接重放上次的分享请求，不弹任何界面",
                        )
                        TextField(
                            value = postId,
                            onValueChange = { postId = it; save(true) },
                            label = "自定义帖子 ID（默认 22716571）",
                        )
                    }
                }
                item {
                    SmallTitle("外观")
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
                        TextField(
                            value = vehPath,
                            onValueChange = { vehPath = it; save(true) },
                            label = "车图路径（一般不用填）",
                        )
                    }
                }
                item {
                    SmallTitle("实验")
                    Card(Modifier.padding(top = 12.dp)) {
                        SwitchPreference(
                            checked = fakeExpiry,
                            onCheckedChange = { fakeExpiry = it; save(true) },
                            title = "有效期显示为 9999.12.31",
                            summary = "把界面上的服务有效期日期换掉",
                        )
                        SwitchPreference(
                            checked = autoCheck,
                            onCheckedChange = { autoCheck = it; save(true) },
                            title = "自动检测新版本",
                            summary = "进九号时顺便查一次 GitHub 是否有新版",
                        )
                        SwitchPreference(
                            checked = apiLog,
                            onCheckedChange = { apiLog = it; save(true) },
                            title = "详细日志",
                            summary = "把接口请求、车控表等写进 ninebot-sign.log",
                        )
                        ArrowPreference(
                            title = "配置通道",
                            summary = confStatus,
                            onClick = { openAllFilesPage() },
                        )
                    }
                }
                item {
                    SmallTitle("关于")
                    Card(Modifier.padding(top = 12.dp)) {
                        ArrowPreference(title = "版本 " + VER, summary = "九号自动签到 · 自动签到 · 换主页图")
                        ArrowPreference(
                            title = updTitle,
                            summary = updSummary,
                            onClick = { checkUpdateNow() },
                        )
                    }
                    Card(Modifier.padding(top = 12.dp)) {
                        ArrowPreference(title = "开源许可", summary = "Miuix(Apache-2.0) · KernelSU-Style-UI-Kit(GPL-3.0)", onClick = { showLicense = true })
                        ArrowPreference(title = "项目主页", summary = REPO, onClick = { openUrl(REPO) })
                        ArrowPreference(title = "酷安主页", summary = HOME, onClick = { openUrl(HOME) })
                    }
                    Card(Modifier.padding(top = 12.dp)) {
                        ArrowPreference(
                            title = "清空所有配置",
                            summary = "只清本模块的设置，九号那边下次启动会覆盖 conf",
                            onClick = { clearAll() },
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun LicenseScreen(backdrop: top.yukonga.miuix.kmp.blur.LayerBackdrop?) {
        Scaffold(
            topBar = { BlurredBar(backdrop = backdrop) { TopAppBar(title = "开源许可") } },
        ) { inner ->
            LazyColumn(Modifier.fillMaxSize().padding(inner).padding(horizontal = 12.dp)) {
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
                    Card(Modifier.padding(top = 12.dp)) {
                        ArrowPreference(title = "返回设置", summary = "回到上一页", onClick = { showLicense = false })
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
        m["autoShare"] = if (shareMode == "bg") "0" else "1"
        m["shareBg"] = if (shareMode == "bg") "1" else "0"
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
        updTitle = "检测更新"
        updSummary = "正在检查…"
        Thread {
            var info: String? = null
            var err: String? = null
            try {
                info = checkUpdate()
            } catch (t: Throwable) {
                err = "检查失败：" + (t.message ?: t.javaClass.simpleName)
            }
            runOnUiThread {
                busy = false
                val v = info
                if (err != null) {
                    updTitle = "检测更新"
                    updSummary = err
                } else if (v == null) {
                    updTitle = "检测更新"
                    updSummary = "已是最新版本（" + VER + "）"
                } else {
                    val parts = v.split("|")
                    updTitle = "下载 " + parts[0]
                    updSummary = "发现新版本 " + parts[0] + "，点此打开下载页"
                    downloadedUrl = parts.getOrNull(1) ?: ""
                }
            }
        }.start()
    }

    private var downloadedUrl = ""

    private fun checkUpdate(): String? {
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
        val assets = o.optJSONArray("assets")
        if (assets == null || assets.length() == 0) throw RuntimeException("no apk asset")
        val url = assets.getJSONObject(0).optString("browser_download_url", null)
        if (url == null || url.isEmpty()) throw RuntimeException("no apk asset")
        if (verCmp(tag, VER) <= 0) return null
        return tag + "|" + url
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

    private fun verCmp(a: String?, b: String?): Int {
        val x = verParts(a)
        val y = verParts(b)
        val n = maxOf(x.size, y.size)
        for (i in 0 until n) {
            val p = if (i < x.size) x[i] else 0
            val q = if (i < y.size) y[i] else 0
            if (p != q) return if (p > q) 1 else -1
        }
        return 0
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            toast("没有可用的浏览器")
        }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }
}
