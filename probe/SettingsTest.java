package com.ninebotsign.lsp;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 设置界面 → 配置文件 这条链路的离线验证。
 *
 * 编译的是模块真源码（同包直接调 static 成员），只测纯函数 uiConfText()/uiOn()/uiNz()：
 * 它们决定 SignHook 会往 ninebot-sign.conf 里写什么，而注入端又按
 * 「key=value 一行、# 注释、按第一个 = 切分」读回同一个文件，所以这里既断言生成
 * 文本的逐行内容，也用同样的规则把它读回来做一次往返核对。
 *
 * 报告写 probe/settings_report.txt。不联网、不碰设备。
 */
public class SettingsTest {

    static final StringBuilder REP = new StringBuilder();
    static int pass = 0;
    static int fail = 0;

    static void say(String s) {
        REP.append(s).append('\n');
    }

    static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
        } else {
            fail++;
        }
        say((ok ? "  [PASS] " : "  [FAIL] ") + name
                + (detail == null || detail.isEmpty() ? "" : "   (" + detail + ")"));
    }

    /** 界面「保存」时会写下的那套键（与 SettingsActivity.save() 保持一致） */
    static Map<String, String> conf() {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("ui", "1");
        m.put("signEnabled", "1");
        m.put("vehicleImage", "0");
        m.put("vehicleImagePath", "vehicle.png");
        return m;
    }

    /** 按注入端读配置的规则把配置文本读回成 Map（key=value 一行、# 注释、忽略空行） */
    static Map<String, String> parse(String text) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (String line : text.split("\n")) {
            String s = line.trim();
            if (s.length() == 0 || s.startsWith("#")) {
                continue;
            }
            int e = s.indexOf('=');
            if (e <= 0) {
                continue;
            }
            out.put(s.substring(0, e).trim().toLowerCase(java.util.Locale.US), s.substring(e + 1).trim());
        }
        return out;
    }

    static int countLines(String s) {
        if (s == null || s.length() == 0) {
            return 0;
        }
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }

    /** 读一份源码（探针的工作目录就是仓库根） */
    static String slurp(String path) {
        try {
            java.io.File f = new java.io.File(path);
            if (!f.isFile()) {
                return null;
            }
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    /** 去掉注释行（这个用途按行首判断就够） */
    static String noComments(String src) {
        if (src == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        String[] lines = src.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) {
                continue;
            }
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    /** 命中处的上下文，失败时方便看根因 */
    static String ctx(String src, String needle) {
        if (src == null) {
            return "读不到源码";
        }
        int i = src.indexOf(needle);
        if (i < 0) {
            return "";
        }
        int a = Math.max(0, i - 40);
        int b = Math.min(src.length(), i + needle.length() + 40);
        return src.substring(a, b).replace("\n", " ");
    }

    public static void main(String[] args) throws Exception {
        say("九号自动签到 —— 设置界面 → ninebot-sign.conf 离线验证");
        say("");

        // ------------------------------------------------------------------
        say("-- 1. 都关（默认） --");
        String t1 = SignHook.uiConfText(conf());
        say(t1.replace("\n", "\\n"));
        check("第一行是 '#' 表头", t1.startsWith("#"), t1.substring(0, Math.min(24, t1.length())));
        check("关掉车图时写 vehicleImage=0", parse(t1).get("vehicleimage").equals("0"), null);
        check("车图关时不写 vehicleImagePath", !t1.contains("vehicleImagePath"), null);
        check("文本以换行结尾、没有 CR", t1.endsWith("\n") && !t1.contains("\r"), null);
        check("没有多余空行", countLines(t1) == 5, "lines=" + countLines(t1));

        // ------------------------------------------------------------------
        say("");
        say("-- 2. 车图开（含自定义路径） --");
        Map<String, String> m2 = conf();
        m2.put("vehicleImage", "1");
        m2.put("vehicleImagePath", "/sdcard/Pictures/car.png");
        String t2 = SignHook.uiConfText(m2);
        say(t2.replace("\n", "\\n"));
        Map<String, String> p2 = parse(t2);
        check("车图开写成 vehicleImage=1", "1".equals(p2.get("vehicleimage")), p2.get("vehicleimage"));
        check("自定义图片路径写入", "/sdcard/Pictures/car.png".equals(p2.get("vehicleimagepath")), p2.get("vehicleimagepath"));
        check("键名全是小写比较能命中（配置读回时按小写匹配）", p2.containsKey("vehicleimagepath"), null);

        // ------------------------------------------------------------------
        say("");
        say("-- 3. 车图开但用默认文件名 --");
        Map<String, String> m3 = conf();
        m3.put("vehicleImage", "1");
        String t3 = SignHook.uiConfText(m3);
        check("默认 vehicle.png 不写 vehicleImagePath", !t3.contains("vehicleImagePath"), null);
        check("vehicleImage=1 仍在", parse(t3).get("vehicleimage").equals("1"), null);

        // ------------------------------------------------------------------
        say("");
        say("-- 5. 值里的换行 / 首尾空格 --");
        Map<String, String> m5 = conf();
        m5.put("vehicleImage", "1");
        m5.put("vehicleImagePath", "  /sdcard/a\nb.png  ");
        String t5 = SignHook.uiConfText(m5);
        say(t5.replace("\n", "\\n"));
        Map<String, String> p5 = parse(t5);
        check("路径首尾空格被去掉、里头的换行被拍掉",
                "/sdcard/ab.png".equals(p5.get("vehicleimagepath")), p5.get("vehicleimagepath"));
        check("行数没有因为注入的换行变多", countLines(t5) == 6, "lines=" + countLines(t5));

        // ------------------------------------------------------------------
        say("");
        say("-- 6. uiOn / uiNz 的真值判断 --");
        check("uiOn(\"1\")", SignHook.uiOn("1"), null);
        check("uiOn(\" 1 \") 也认", SignHook.uiOn(" 1 "), null);
        check("uiOn(\"true\") / \"TRUE\" / \"ON\"", SignHook.uiOn("true") && SignHook.uiOn("TRUE") && SignHook.uiOn("on"), null);
        check("uiOn(\"0\") 为假", !SignHook.uiOn("0"), null);
        check("uiOn(null) / \"\" 为假", !SignHook.uiOn(null) && !SignHook.uiOn(""), null);
        check("uiOn(\"no\") 为假（不是随便什么非空都算开）", !SignHook.uiOn("no"), null);
        check("uiNz(null) 给空串", "".equals(SignHook.uiNz(null)), null);
        check("uiNz 去首尾空格", "abc".equals(SignHook.uiNz("  abc  ")), null);

        // ------------------------------------------------------------------
        say("");
        say("-- 7. 格式自检：每一行要么是注释要么是 key=value --");
        int bad = 0;
        for (String line : t2.split("\n")) {
            if (line.length() == 0) {
                bad++;
            } else if (line.startsWith("#")) {
                continue;
            } else if (line.indexOf('=') <= 0) {
                bad++;
            }
        }
        check("没有空行 / 没有缺 '=' 的行", bad == 0, "bad=" + bad);

        say("-- 8. 自动签到总开关 signEnabled --");
        Map<String, String> ms1 = conf();
        ms1.put("signEnabled", "1");
        String ts1 = SignHook.uiConfText(ms1);
        check("开着时写 signEnabled=1", "1".equals(parse(ts1).get("signenabled")), parse(ts1).get("signenabled"));
        check("signEnabled 是文件里的第一个键（读配置时最先看到）",
                ts1.split("\n")[1].startsWith("signEnabled="), ts1.split("\n")[1]);

        Map<String, String> ms0 = conf();
        ms0.put("signEnabled", "0");
        String ts0 = SignHook.uiConfText(ms0);
        check("关掉时写 signEnabled=0", "0".equals(parse(ts0).get("signenabled")), parse(ts0).get("signenabled"));
        check("关掉签到不影响其它键（车图仍会写）", ts0.contains("vehicleImage="), ts0);
        check("confOn 的真值判断认得 0/false/off", !SignHook.uiOn("0") && !SignHook.uiOn("off") && !SignHook.uiOn("false"), null);

        Map<String, String> msOld = conf();
        msOld.remove("signEnabled");   // 老版本界面存下的配置里没有这个键
        String tsOld = SignHook.uiConfText(msOld);
        check("老配置（没有这个键）按「开」处理", "1".equals(parse(tsOld).get("signenabled")), parse(tsOld).get("signenabled"));

        say("");
        say("-- 9. 动能回收 venergy（关闭 off / 弱 weak / 标准 standard） --");
        Map<String, String> me1 = conf();
        me1.put("venergy", "off");
        String te1 = SignHook.uiConfText(me1);
        check("选「关闭」时写 venergy=off", "off".equals(parse(te1).get("venergy")), parse(te1).get("venergy"));
        Map<String, String> me2 = conf();
        me2.remove("venergy");
        String te2 = SignHook.uiConfText(me2);
        check("选「不管」时不写这一行（注入端就不会碰车）", te2.indexOf("venergy=") < 0, null);
        check("venergy 与签到/车图互不影响",
                te1.contains("vehicleImage=") && te1.contains("signEnabled="), null);
        Map<String, String> me3 = conf();
        me3.put("venergy", "weak");
        Map<String, String> me4 = conf();
        me4.put("venergy", "standard");
        check("venergy 的三种取值都能原样落进配置",
                "weak".equals(parse(SignHook.uiConfText(me3)).get("venergy"))
                        && "standard".equals(parse(SignHook.uiConfText(me4)).get("venergy")), null);

        say("");
        say("-- 9b. 仪表修复 dashFix（跳过签名校验 + 自动塞仪表文件） --");
        Map<String, String> md1 = conf();
        md1.put("dashFix", "1");
        check("开时写 dashFix=1", "1".equals(parse(SignHook.uiConfText(md1)).get("dashfix")),
                parse(SignHook.uiConfText(md1)).get("dashfix"));
        Map<String, String> md2 = conf();
        md2.put("dashFix", "0");
        check("关时写 dashFix=0（显式写，不靠缺键）",
                "0".equals(parse(SignHook.uiConfText(md2)).get("dashfix")), null);
        Map<String, String> md3 = conf();
        md3.remove("dashFix");
        check("老配置（没有这个键）＝关", "0".equals(parse(SignHook.uiConfText(md3)).get("dashfix")), null);
        check("dashFix 不影响签到",
                SignHook.uiConfText(md1).indexOf("signEnabled=") >= 0, null);
        String hookSrc = slurp("module/src/com/ninebotsign/lsp/SignHook.java");
        check("注入端挂钩了 DynamicConfigManager 的 mCheckSign",
                hookSrc != null && hookSrc.contains("mCheckSign")
                        && hookSrc.contains("cn.ninebot.library.bluetooth.dynamic.DynamicConfigManager"),
                null);
        check("注入端往 <车号>/code 里写 device_ui_dashboard.nb",
                hookSrc != null && hookSrc.contains("device_ui_dashboard.nb")
                        && hookSrc.contains("dynamic_config_new"), null);
        String cpSrcDash = slurp("module/src/com/ninebotsign/lsp/ConfProvider.java");
        check("ConfProvider 的 KEYS 带上了 dashFix",
                cpSrcDash != null && cpSrcDash.contains("\"dashFix\""), null);
        check("ConfProvider 的 KEYS 带上了 openDash（否则按钮的请求传不到九号进程）",
                cpSrcDash != null && cpSrcDash.contains("\"openDash\""), null);
        String mfSrc = slurp("module/AndroidManifest.xml");
        check("版本号已升到 2.12",
                mfSrc != null && mfSrc.contains("versionName=\"2.12\"")
                        && mfSrc.contains("versionCode=\"2120\""), null);
        {
            String setSrc0 = slurp("module/src/com/ninebotsign/lsp/SettingsActivity.java");
            int iDash = setSrc0 == null ? -1 : setSrc0.indexOf("section(root, \"仪表\")");
            int iPage = setSrc0 == null ? -1 : setSrc0.indexOf("section(root, \"九号出行页面（显示开关）\")");
            check("「仪表」卡片排在「九号出行页面（显示开关）」前面",
                    iDash >= 0 && iPage >= 0 && iDash < iPage, null);
            check("显示开关那一段注了「开启「修复仪表不显示时速」开关后生效」",
                    setSrc0 != null && setSrc0.contains("开启「修复仪表不显示时速」开关后生效"), null);
            check("显示开关卡片里那段长说明（「这两个开关只换九号出行的页面文件」）已删掉",
                    setSrc0 != null && !setSrc0.contains("这两个开关只换九号出行的页面文件"), null);
        }
        say("");
        say("-- 9c. 「打开仪表盘」按钮：写 openDash=1 → 注入端拉起并复位 --");
        String setSrc = slurp("module/src/com/ninebotsign/lsp/SettingsActivity.java");
        check("设置界面有「打开仪表盘」按钮",
                setSrc != null && setSrc.contains("打开仪表盘（在手机上）"), null);
        check("按钮走 openDashboardOnce（请求带时间戳写进模块 SharedPreferences，不写 conf 文件）",
                setSrc != null && setSrc.contains("openDashboardOnce()")
                        && setSrc.contains(".putString(\"openDash\"")
                        && setSrc.contains("System.currentTimeMillis()"), null);
        String setCode = setSrc == null ? null : noComments(setSrc);
        check("按钮不直接 startActivity 仪表页（它没导出，别的应用起不来）",
                setCode != null && setCode.indexOf("DashboardActivity") < 0, null);
        check("注入端用掉 openDash 后复位成 0",
                hookSrc != null && hookSrc.contains("clearOpenDash()")
                        && hookSrc.contains("\"openDash=0\""), null);
        check("按钮顺带把九号拉到前台（九号在后台时后台启动 Activity 会被系统拦）",
                setSrc != null && setSrc.contains("launchNinebot")
                        && setSrc.contains("getLaunchIntentForPackage"), null);
        check("注入端认 60 秒内的界面请求（时间戳），过期的请求装看不见",
                hookSrc != null && hookSrc.contains("freshOpenDash(od)")
                        && hookSrc.contains("age < 60000L"), null);
        check("闩锁记的是用掉的时间戳（同一个请求只进一次，再点一次按钮还能再进）",
                hookSrc != null && hookSrc.contains("newReq") && hookSrc.contains("!od.equals(lastReq)"), null);
        check("没有请求时不写 openDash 行（不会凭空多出来）",
                !ConfText.build(conf()).contains("openDash"), null);
        Map<String, String> mOd = conf();
        mOd.put("openDash", "1700000000000");
        check("界面整份重写 conf 时会原样带上「打开仪表盘」请求（否则两点后就被抹掉）",
                ConfText.build(mOd).contains("openDash=1700000000000"), null);
        say("");
        say("-- 9d. 显示开关 showEnergyOff / showNitro（2026-10-16 主人：「不是 开关是显示开关」） --");
        // 这两个开关不往车上发命令，而是在注入端挑一份九号设置页 payload 投进去：
        //   开 = 九号出行自己的设置页里多出「关闭」档 / 「氮气加速」项；关 = 投官方原版。
        Map<String, String> msw = conf();
        msw.put("showEnergyOff", "1");
        msw.put("showNitro", "1");
        String tsw = ConfText.build(msw);
        check("两个显示开关都为开时写进配置",
                "1".equals(parse(tsw).get("showenergyoff")) && "1".equals(parse(tsw).get("shownitro")), null);
        Map<String, String> mswOff = conf();
        mswOff.put("showEnergyOff", "0");
        mswOff.put("showNitro", "0");
        String tswOff = ConfText.build(mswOff);
        check("开关是显式 1/0（关掉也写 0，不靠缺键）",
                tswOff.contains("showEnergyOff=0") && tswOff.contains("showNitro=0"), null);
        Map<String, String> msw0 = conf();
        msw0.remove("showEnergyOff");
        msw0.remove("showNitro");
        check("没拨过开关就不写这两行（＝不碰九号的页面文件）",
                !ConfText.build(msw0).contains("showEnergyOff")
                        && !ConfText.build(msw0).contains("showNitro"), null);
        check("ConfProvider 的 KEYS 带上了这两个显示开关",
                cpSrcDash != null && cpSrcDash.contains("\"showEnergyOff\"")
                        && cpSrcDash.contains("\"showNitro\""), null);
        check("注入端按开关挑 payload 变体（settingsVariant / settingsManaged）",
                hookSrc != null && hookSrc.contains("settingsVariant()")
                        && hookSrc.contains("settingsManaged()"), null);
        check("四份变体从 PayloadsPlain.SETTINGS_VARIANTS 里取，且按本机 IV 现加密（encryptNb）",
                hookSrc != null && hookSrc.contains("PayloadsPlain.SETTINGS_VARIANTS")
                        && hookSrc.contains("encryptNb("), null);
        check("注入端不再内置「按主人机器 IV 加密好的成品」（那是别人机器报配置文件加载失败的根因）",
                hookSrc != null && !hookSrc.contains("Payloads.SETTINGS_VARIANTS"), null);
        check("注入端把 device_ui_settings.nb 也按同名投进 <车号>/code",
                hookSrc != null && hookSrc.contains("SETTINGS_NB")
                        && hookSrc.contains("writePayload(SETTINGS_NB"), null);
        check("变体指纹带着显示开关（换了开关能认出来要重投）",
                hookSrc != null && hookSrc.contains("\"SET:\""), null);
        String paySrc = slurp("module/src/com/ninebotsign/lsp/PayloadsPlain.java");
        check("PayloadsPlain.java 里四份明文变体齐全",
                paySrc != null && paySrc.contains("SETTINGS_V0") && paySrc.contains("SETTINGS_V1")
                        && paySrc.contains("SETTINGS_V2") && paySrc.contains("SETTINGS_V3"), null);
        say("");
        say("-- 9e. 本机 IV：从官方页面文件反推 IV，再按本机 IV 重新加密（跨机型的关键） --");
        check("有推导 IV / 取官方文件 / 按本机 IV 加密的实现",
                hookSrc != null && hookSrc.contains("deriveIv(") && hookSrc.contains("officialNb(")
                        && hookSrc.contains("nbIv()") && hookSrc.contains("preparePayload("), null);
        check("推不出 IV 就不投（不再硬塞内置成品）",
                hookSrc != null && hookSrc.contains("推导不出本机 IV")
                        && hookSrc.contains("不投内置变体"), null);
        check("用户放的明文 *.nb 会按本机 IV 加密后再投",
                hookSrc != null && hookSrc.contains("是明文，已按本机 IV 加密"), null);
        check("本机解不开的 *.nb（别的机型 IV 的成品）跳过不投",
                hookSrc != null && hookSrc.contains("本机解不开"), null);
        try {
            byte[] offTxt = java.nio.file.Files.readAllBytes(java.nio.file.Paths
                    .get("probe/fixtures/device_ui_settings.official.nb"));
            byte[] v3Txt = java.nio.file.Files.readAllBytes(java.nio.file.Paths
                    .get("probe/fixtures/device_ui_settings.v3.nb"));
            byte[] off = java.util.Base64.getMimeDecoder()
                    .decode(new String(offTxt, "UTF-8").trim());
            byte[] prefix = PayloadsPlain.SETTINGS_V0.substring(0, 16).getBytes("UTF-8");
            byte[] iv = SignHook.deriveIv(off, prefix);
            check("从官方页面文件里反推出来的 IV 就是本机那把 (ON5K1kfB!ZGaSYB",
                    iv != null && "(ON5K1kfB!ZGaSYB".equals(new String(iv, "ISO-8859-1")),
                    iv == null ? "deriveIv 返回 null" : new String(iv, "ISO-8859-1"));
            byte[] ct = SignHook.aesCbc(PayloadsPlain.SETTINGS_V3.getBytes("UTF-8"), iv,
                    javax.crypto.Cipher.ENCRYPT_MODE);
            String b64 = java.util.Base64.getEncoder().encodeToString(ct);
            check("按反推的 IV 加密 v3，和之前用 openssl 做出来的那份逐字符一致",
                    b64.equals(new String(v3Txt, "UTF-8").trim()), null);
            byte[] ct0 = SignHook.aesCbc(PayloadsPlain.SETTINGS_V0.getBytes("UTF-8"), iv,
                    javax.crypto.Cipher.ENCRYPT_MODE);
            check("按反推的 IV 加密 v0，也和官方那份逐字符一致（等于没改过的官方页面）",
                    java.util.Base64.getEncoder().encodeToString(ct0)
                            .equals(new String(offTxt, "UTF-8").trim()), null);
            byte[] wrong = SignHook.deriveIv(off, "XXXXXXXXXXXXXXX{".getBytes("UTF-8"));
            check("明文前缀不对时推导会失败（deriveIv 自带整份校验，不会瞎猜一个 IV 就投）",
                    wrong == null, null);
        } catch (Throwable t) {
            check("本机 IV 推导测试能跑", false, String.valueOf(t));
        }
        say("");
        say("-- 9g. 目标里那份「本机解不开」的页面要换回官方那份（页面空白 / 报「配置文件加载失败」的补救） --");
        check("有「目标文件本机能不能解开」的判断（解出来是不是页面 JSON）",
                hookSrc != null && hookSrc.contains("static boolean nbLoadable(File f)")
                        && hookSrc.contains("static boolean nbPlainOk(byte[] pt)"), null);
        check("判断链路是「取文件 → 本机 IV 解密 → 看是不是 JSON」",
                hookSrc != null && hookSrc.contains(
                        "nbPlainOk(aesCbc(Base64.decode(t, Base64.DEFAULT), iv, Cipher.DECRYPT_MODE))"), null);
        check("有把目标还原成官方页面的处理",
                hookSrc != null && hookSrc.contains("static int healBadTarget(String name, byte[] badRaw)")
                        && hookSrc.contains("还原官方页面（原来那份本机解不开）"), null);
        check("跳过的源文件会去目标里把那份坏的换掉",
                hookSrc != null && hookSrc.contains("skippedSources.add(")
                        && hookSrc.contains("healBadTarget(skippedSources.get(i), badRaws.get(i))"), null);
        check("显示开关都关着时也管设置页那份",
                hookSrc != null && hookSrc.contains("if (!settingsManaged())")
                        && hookSrc.contains("healBadTarget(SETTINGS_NB, null)"), null);
        check("只动「和我们跳过的那份一模一样」的目标文件，别误伤别处放好的",
                hookSrc != null && hookSrc.contains("不是我们刚才跳过的那份，别动"), null);
        check("推不出本机 IV 时不动人家的文件",
                hookSrc != null && hookSrc.contains("连本机 IV 都没推出来"), null);
        check("解不开的源文件不再一直触发重投（漂移检查跳过它）",
                hookSrc != null && hookSrc.contains("skippedSources.contains(s.getName())"), null);
        check("设置界面说明了不再挑机型（明文投递）",
                setSrc != null && setSrc.contains("页面文件按明文投递")
                        && setSrc.contains("按掉九号的解密这一步"), null);
        try {
            String offTxt2 = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths
                    .get("probe/fixtures/device_ui_settings.official.nb")), "UTF-8").trim();
            byte[] offRaw = java.util.Base64.getMimeDecoder().decode(offTxt2);
            byte[] iv2 = SignHook.deriveIv(offRaw,
                    PayloadsPlain.SETTINGS_V0.substring(0, 16).getBytes("UTF-8"));
            check("官方那份用本机 IV 解出来就是页面 JSON（目录里那份是好的）",
                    SignHook.nbPlainOk(SignHook.aesCbc(offRaw, iv2,
                            javax.crypto.Cipher.DECRYPT_MODE)), null);
            byte[] nbWrong = java.util.Base64.getEncoder().encodeToString(SignHook.aesCbc(
                    PayloadsPlain.SETTINGS_V3.getBytes("UTF-8"), new byte[16],
                    javax.crypto.Cipher.ENCRYPT_MODE)).getBytes("UTF-8");
            check("别人的 IV 加的密、本机 IV 解出来不是 JSON（认得出是坏的 → 换回官方）",
                    !SignHook.nbPlainOk(SignHook.aesCbc(
                            java.util.Base64.getMimeDecoder()
                                    .decode(new String(nbWrong, "UTF-8").trim()),
                            iv2, javax.crypto.Cipher.DECRYPT_MODE)), null);
            check("明文 JSON 也算页面（九号解密失败会当明文渲染）",
                    SignHook.nbPlainOk(PayloadsPlain.SETTINGS_V0.getBytes("UTF-8")), null);
            check("不是页面的垃圾内容认得出不能用",
                    !SignHook.nbPlainOk("not a page file at all".getBytes("UTF-8")), null);
        } catch (Throwable t) {
            check("坏文件识别测试能跑", false, String.valueOf(t));
        }
        say("");
        say("-- 9f. 旧 IV 的坏文件要被认出来重写（长度一样也得比内容） --");
        check("记了「本该写进去的开头 32 字节」",
                hookSrc != null && hookSrc.contains("payloadHead")
                        && hookSrc.contains("static byte[] head32("), null);
        check("写之前不光比长度，还比开头（同长度不同 IV 的成品会被覆盖重写）",
                hookSrc != null && hookSrc.contains("长度对得上但内容不是这份")
                        && hookSrc.contains("sameHead(dst, head)"), null);
        check("漂移检查也比开头（不然那种坏文件永远认不出来）",
                hookSrc != null && hookSrc.contains("!sameHead(dst, wh)")
                        && hookSrc.contains("!sameHead(dst, sh)"), null);
        check("设置界面在「仪表」卡片里说明了「明文投递、不再挑机型」",
                setSrc != null && setSrc.contains("页面文件按明文投递")
                        && setSrc.contains("不再挑机型"), null);
        check("设置界面有「显示开关」这一节和两个开关",
                setSrc != null && setSrc.contains("显示开关") && setSrc.contains("显示「关闭」档")
                        && setSrc.contains("显示「氮气加速」") && setSrc.contains("showEnergyOff")
                        && setSrc.contains("showNitro"), null);
        check("界面里没有单选框了（v2.4 的 RadioGroup 已拆掉）",
                setSrc != null && setSrc.indexOf("RadioGroup") < 0
                        && setSrc.indexOf("RadioButton") < 0, null);
        check("旧的 venergy / vnitro 只原样带着（应急手改通道），界面不再写它的值",
                setSrc != null && setSrc.contains("sp().getString(\"venergy\"")
                        && setSrc.contains("sp().getString(\"vnitro\"")
                        && setSrc.indexOf("setEnergyRecovery") < 0, null);
        say("");
        say("-- 10. 设置界面不能碰 Xposed 类（2026-10-15 真机闪退的根因） --");
        Map<String, String> m13 = conf();
        m13.put("venergy", "standard");
        check("SignHook.uiConfText 与 ConfText.build 结果一致（同一份逻辑）",
                SignHook.uiConfText(m13).equals(ConfText.build(m13)), null);
        String actCode = noComments(slurp("module/src/com/ninebotsign/lsp/SettingsActivity.java"));
        check("SettingsActivity 源码（去掉注释）里不再引用 SignHook",
                actCode != null && actCode.indexOf("SignHook") < 0, ctx(actCode, "SignHook"));
        String ctSrc = slurp("module/src/com/ninebotsign/lsp/ConfText.java");
        check("ConfText.java 能读到", ctSrc != null, null);
        check("ConfText 不 import android.*（它要能跑在没有 Android 的进程里）",
                ctSrc != null && ctSrc.indexOf("import android") < 0, null);
        check("ConfText 不引用 Xposed",
                ctSrc != null && ctSrc.indexOf("robv.android.xposed") < 0
                        && ctSrc.indexOf("XposedBridge") < 0, null);
        // 2026-10-15：注入进程读不到模块的 SharedPreferences（真机日志里那个键读不出来），
        // 加了 ConfProvider 这条内容提供者通道；它和设置界面在同一个进程里，同样不能碰 Xposed 类。
        String cpSrc = noComments(slurp("module/src/com/ninebotsign/lsp/ConfProvider.java"));
        check("ConfProvider.java 能读到", cpSrc != null, null);
        check("ConfProvider 不引用 SignHook / Xposed（它和设置界面同一个进程）",
                cpSrc != null && cpSrc.indexOf("SignHook") < 0
                        && cpSrc.indexOf("robv.android.xposed") < 0, null);
        String mf = slurp("module/AndroidManifest.xml");
        check("Manifest 里注册了 exported 的 ConfProvider（authority 对得上）",
                mf != null && mf.indexOf(".ConfProvider") >= 0
                        && mf.indexOf("com.ninebotsign.lsp.conf") >= 0, null);
        check("SignHook 只在 handleLoadPackage 之外仍保留 uiConfText 供探针比对",
                SignHook.uiConfText(conf()).indexOf("signEnabled=") >= 0, null);

        say("");
        say("-- 11. conf() 叠加界面设置（真机写不进 ninebot-sign.conf 时的保底） --");
        Map<String, String> pc = SignHook.parseConfText(
                "# 由设置界面生成\nsignEnabled=1\nvenergy=off\n\nveh=0");
        check("parseConfText 跳过注释/空行", pc.size() == 3, "size=" + pc.size());
        check("parseConfText 取到 venergy=off", "off".equals(pc.get("venergy")), pc.get("venergy"));
        check("parseConfText 取到 signEnabled=1", "1".equals(pc.get("signEnabled")), pc.get("signEnabled"));

        say("");
        say("-- 12. 相册选图（走内容提供者取图，不再拷公共相册） --");
        Map<String, String> mv = conf();
        mv.put("vehicleImage", "1");
        mv.put("vehicleImageStamp", "12345-1700000000");
        String tv = SignHook.uiConfText(mv);
        check("相册选的图会写 vehicleImageStamp",
                tv.contains("vehicleImageStamp=12345-1700000000"), tv);
        Map<String, String> mvOff = conf();
        mvOff.put("vehicleImage", "0");
        mvOff.put("vehicleImageStamp", "12345-1700000000");
        check("车图开关关掉时不写 vehicleImageStamp",
                !SignHook.uiConfText(mvOff).contains("vehicleImageStamp="), null);
        Map<String, String> mvNoStamp = conf();
        mvNoStamp.put("vehicleImage", "1");
        check("开关开着但没在相册选过图 → 不写这一行",
                !SignHook.uiConfText(mvNoStamp).contains("vehicleImageStamp="), null);
        String actAfter = noComments(slurp("module/src/com/ninebotsign/lsp/SettingsActivity.java"));
        check("设置界面不再往公共相册写图（copyViaMediaStore 已删）",
                actAfter != null && actAfter.indexOf("copyViaMediaStore") < 0, null);
        check("设置界面把选中的图存进私有目录（VEHICLE_SRC）",
                actAfter != null && actAfter.indexOf("VEHICLE_SRC") >= 0, null);
        String shSrc = noComments(slurp("module/src/com/ninebotsign/lsp/SignHook.java"));
        check("注入端车图开关走 conf()（不再只读 ninebot-sign.conf 文件）",
                shSrc != null && shSrc.indexOf("confOn(\"vehicleImage\"") >= 0, null);
        check("注入端从内容提供者把图取回来",
                shSrc != null && shSrc.indexOf("vehicleFromProvider") >= 0, null);
        check("模块日志同时写进 logcat（adb logcat -s NinebotSign 直接看）",
                shSrc != null && shSrc.indexOf("android.util.Log.i(\"NinebotSign\"") >= 0, null);
        say("");
        say("-- 9h. 拉不起仪表盘时不再硬开（车架号缓存 + 等设备列表 + 提示）--");
        check("注入端有车架号缓存文件 ninebot-sign.vtag",
                shSrc != null && shSrc.indexOf("ninebot-sign.vtag") >= 0, null);
        check("注入端有读缓存 readVtag()", shSrc != null && shSrc.indexOf("static String[] readVtag()") >= 0, null);
        check("注入端有写缓存 writeVtag()", shSrc != null && shSrc.indexOf("static void writeVtag(") >= 0, null);
        check("注入端把「取车架号」抽成 resolveVtag()（Bean 取不到就用缓存）",
                shSrc != null && shSrc.indexOf("static String[] resolveVtag()") >= 0
                        && shSrc.indexOf("readVtag();") > shSrc.indexOf("static String[] resolveVtag()"), null);
        check("九号自己进动态页时把车架号记下来",
                shSrc != null && shSrc.indexOf("writeVtag(st, b.getInt(\"device_server_id\", 0))") >= 0, null);
        check("拿不到车架号时先等设备列表（12 秒 × 1.2 秒重试）",
                shSrc != null && shSrc.indexOf("Thread.sleep(1200L)") >= 0
                        && shSrc.indexOf("还没拿到车架号（九号设备列表没加载完）") >= 0, null);
        check("等不到就不开（不再出现空白页 + 立刻 finish）",
                shSrc != null && shSrc.indexOf("还是拿不到车架号，这次不开仪表盘") >= 0
                        && shSrc.indexOf("没拿到 device_tag（车架号），仪表界面会自己 finish()") < 0, null);
        check("等不到时给用户弹一句提示（toast）",
                shSrc != null && shSrc.indexOf("static void toast(") >= 0
                        && shSrc.indexOf("toast(\"九号还没加载完车辆信息") >= 0, null);
        say("");
        say("-- 9i. v2.11：不再赌目标机型的 IV —— 投明文 + 把 App 的解密那环按掉 --");
        check("注入端有 pagePlain(name)：设置页取变体、仪表盘取内置页面",
                shSrc != null && shSrc.indexOf("static String pagePlain(String name)") >= 0
                        && shSrc.indexOf("PayloadsPlain.SETTINGS_VARIANTS[settingsVariant()]") >= 0
                        && shSrc.indexOf("return PayloadsPlain.DASHBOARD;") >= 0, null);
        check("按掉了九号的解密函数 UtilsKt#decrypt（loadConfig 里那条调用）",
                shSrc != null
                        && shSrc.indexOf("\"cn.ninebot.library.bluetooth.dynamic.utils.UtilsKt\", \"decrypt\"") >= 0
                        && shSrc.indexOf("p.setResult(null);") >= 0, null);
        check("只对以 { 开头的明文页面（= 我们放的那份）动手，且受 dashFixOn 守门",
                shSrc != null && shSrc.indexOf("!c.startsWith(\"{\")") >= 0
                        && shSrc.indexOf("if (!dashFixOn()) {") >= 0, null);
        check("设置页 payload 改成直接投明文（不再 encryptNb）",
                shSrc != null
                        && shSrc.indexOf("PayloadsPlain.SETTINGS_VARIANTS[settingsVariant()].getBytes(\"UTF-8\")") >= 0
                        && shSrc.indexOf("return encryptNb(PayloadsPlain.SETTINGS_VARIANTS") < 0, null);
        check("preparePayload 对自己管的那两个页面一律给明文",
                shSrc != null && shSrc.indexOf("String own = pagePlain(name);") >= 0
                        && shSrc.indexOf("return own.getBytes(\"UTF-8\");") >= 0, null);
        check("仪表盘页面是模块内置的正本（DASHBOARD）",
                PayloadsPlain.DASHBOARD != null && PayloadsPlain.DASHBOARD.length() > 5000, null);
        check("内置仪表盘是合法页面 JSON（以 { 开头以 } 结尾、含 \"view\"）",
                PayloadsPlain.DASHBOARD != null && PayloadsPlain.DASHBOARD.startsWith("{")
                        && PayloadsPlain.DASHBOARD.endsWith("}")
                        && PayloadsPlain.DASHBOARD.indexOf("\"view\"") > 0, null);
        check("pagePlain 认得出这两种页面文件（带/不带 .nb 都行）",
                PayloadsPlain.DASHBOARD.equals(SignHook.pagePlain("device_ui_dashboard.nb"))
                        && PayloadsPlain.DASHBOARD.equals(SignHook.pagePlain("device_ui_dashboard")), null);
        check("别的页面文件不碰（照旧用 App 自己的解密结果）",
                SignHook.pagePlain("device_ui_detail.nb") == null
                        && SignHook.pagePlain("device_ui_commands.nb") == null
                        && SignHook.pagePlain(null) == null, null);
        {
            byte[] pd = SignHook.preparePayload("x".getBytes("UTF-8"), "device_ui_dashboard.nb");
            check("仪表盘 payload 出来就是明文 JSON（不经过加密）",
                    pd != null && new String(pd, "UTF-8").equals(PayloadsPlain.DASHBOARD), null);
        }
        say("");
        say("-- 9j. v2.12：「有效期显示为 9999 年」只是个门面 --");
        check("注入端挂钩 TextView#setText（九号那行日期就是这么画上去的）",
                shSrc != null && shSrc.indexOf("hookFakeExpiry") >= 0
                        && shSrc.indexOf("android.widget.TextView.class, \"setText\"") >= 0, null);
        check("替换后回写（setText(fixed)），且只在开关开着时动手",
                shSrc != null && shSrc.indexOf("((android.widget.TextView) o).setText(fixed);") >= 0
                        && shSrc.indexOf("if (!fakeExpiryOn()) {") >= 0, null);
        check("只看带「有效期」的文字（别的文字一律不碰）",
                shSrc != null && shSrc.indexOf("s.indexOf(\"有效期\") < 0") >= 0, null);
        check("开关 key 是 fakeExpiry，且已进 ConfProvider 的 KEYS（否则传不到九号进程）",
                shSrc != null && shSrc.indexOf("conf().get(\"fakeExpiry\")") >= 0
                        && slurp("module/src/com/ninebotsign/lsp/ConfProvider.java") != null
                        && slurp("module/src/com/ninebotsign/lsp/ConfProvider.java").indexOf("\"fakeExpiry\"") >= 0, null);
        check("ConfText 会写 fakeExpiry（0/1 都写）",
                slurp("module/src/com/ninebotsign/lsp/ConfText.java") != null
                        && slurp("module/src/com/ninebotsign/lsp/ConfText.java").indexOf("fakeExpiry=") >= 0, null);
        {
            String sset = slurp("module/src/com/ninebotsign/lsp/SettingsActivity.java");
            check("设置界面有「有效期显示为 9999.12.31」这一项，且排在「关于」之前",
                    sset != null && sset.contains("有效期显示为 9999.12.31")
                            && sset.indexOf("有效期显示为 9999.12.31") < sset.indexOf("section(root, \"关于\")"), null);
            check("设置界面里那个开关双向绑定到 fakeExpiry",
                    sset != null && sset.contains("p.getString(\"fakeExpiry\", \"0\")")
                            && sset.contains("m.put(\"fakeExpiry\""), null);
        }
        check("年月日整串都换（2027.02.22 → 9999.12.31）",
                "服务有效期：9999.12.31".equals(SignHook.expiryText("服务有效期：2027.02.22")), null);
        check("分隔符保持原样（2020-5-1 → 9999-12-31）",
                "有效期至 9999-12-31".equals(SignHook.expiryText("有效期至 2020-5-1")), null);
        check("已经写过 9999.12.31 的不再动手（天然不递归）",
                SignHook.expiryText("服务有效期：9999.12.31") == null, null);
        check("不带「有效期」的文字一律不动",
                SignHook.expiryText("2027.02.22 签到成功") == null, null);
        check("空串 / null 不炸",
                SignHook.expiryText("") == null && SignHook.expiryText(null) == null, null);
        check("不像日期的一串数字不换（有效期剩余 20270222 天）",
                SignHook.expiryText("有效期剩余 20270222 天") == null, null);
        check("同一句里只换第一处日期（不会把别处的数字也吞掉）",
                "有效期 9999.12.31，订单 20250101".equals(
                        SignHook.expiryText("有效期 2020.1.1，订单 20250101")), null);
        say("== 结果：PASS=" + pass + " FAIL=" + fail + " ==");
        try {
            java.io.OutputStream os = new java.io.FileOutputStream("probe/settings_report.txt");
            os.write(REP.toString().getBytes("UTF-8"));
            os.close();
        } catch (Throwable t) {
            say("写报告失败: " + t);
        }
        System.out.println(REP.toString());
        System.out.println("PASS=" + pass + " FAIL=" + fail);
        System.exit(fail == 0 ? 0 : 1);
    }
}
