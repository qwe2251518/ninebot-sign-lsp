package com.ninebotsign.lsp;

import java.util.Map;

/**
 * 「设置界面 → ninebot-sign.conf」的文本生成。
 *
 * 单独一个类、而且**不引用 android.* 与 Xposed 的任何东西**是有原因的：
 * SettingsActivity 跑在模块自己的进程里，而 Xposed API（api-82.jar）只在编译期提供、
 * 不会打进 APK —— 只要在那个进程里碰 SignHook 就会
 * NoClassDefFoundError: Failed resolution of: Lcom/ninebotsign/lsp/SignHook; 直接闪退
 * （2026-10-15 真机日志，触发点 SettingsActivity.save → SignHook.uiConfText）。
 * 所以纯文本逻辑放这里，设置界面与注入端共用；PC 上的离线探针也直接编它。
 */
public final class ConfText {

    /** 带这行表头就表示文件由设置界面接管：界面每次保存都会整份重写 */
    public static final String HEADER = "# 由「九号自动签到」设置界面生成；想手动改配置就先删掉这一行";

    private ConfText() {
    }

    /** 把界面上的那份配置 Map 拼成配置文件全文 */
    public static String build(Map<String, String> m) {
        StringBuilder sb = new StringBuilder();
        sb.append(HEADER).append('\n');
        // 自动签到总开关：界面没写过这个键时按「开」处理（老配置兼容）
        String se = nz(m.get("signEnabled"));
        sb.append("signEnabled=").append(se.length() == 0 ? "1" : (on(se) ? "1" : "0")).append('\n');
        if (on(m.get("vehicleImage"))) {
            sb.append("vehicleImage=1\n");
            String p = nz(m.get("vehicleImagePath"));
            if (p.length() > 0 && !"vehicle.png".equals(p)) {
                sb.append("vehicleImagePath=").append(p).append('\n');
            }
            // 相册里选的那张图：图存在设置界面自己的私有目录，注入进程按这个「戳」走内容提供者
            // 取回来。戳变了（换了图）文件名就跟着变，Glide 的缓存 key 自然换新，不会拿到旧图。
            String st = nz(m.get("vehicleImageStamp"));
            if (st.length() > 0) {
                sb.append("vehicleImageStamp=").append(st).append('\n');
            }
        } else {
            sb.append("vehicleImage=0\n");
        }
        // 动能回收（车控）：off / weak / standard —— 注入端据此读-改-写 rFunBool 的低 2 位
        // （云配置里 0=关闭、1=弱、2=标准）。留空表示「模块不管这项」。
        String en = nz(m.get("venergy"));
        if (en.length() > 0) {
            sb.append("venergy=").append(en).append('\n');
        }
        // 氮气加速（车控）：1 开 / 0 关 —— 注入端据此把两个档位数据块的 gear_nitro_speed
        // （offset 28，2 字节）写成 1/0，命令是 setGearNitroSpeed（S档）/ setGearNitroSpeed2（二档）。
        // 留空表示「模块不管这项」。
        String nv = nz(m.get("vnitro"));
        if (nv.length() > 0) {
            sb.append("vnitro=").append(nv).append('\n');
        }
        // 显示开关（2026-10-16 用户：「不是 开关是显示开关 关闭后九号出行就不会显示关闭按钮 开启同理」）：
        // 只决定九号出行**自己的设置页**里显不显示那一项，模块按 1/0 换一份 device_ui_settings payload
        // 投进去（两个都关＝官方原版）。碰过界面才写这两行；不写＝模块完全不动九号那份页面文件。
        String so = nz(m.get("showEnergyOff"));
        if (so.length() > 0) {
            sb.append("showEnergyOff=").append(on(so) ? "1" : "0").append('\n');
        }
        String sn = nz(m.get("showNitro"));
        if (sn.length() > 0) {
            sb.append("showNitro=").append(on(sn) ? "1" : "0").append('\n');
        }
        // 仪表修复：打开后注入端让 DynamicConfigManager 的 mCheckSign 一直为 false
        // （跳过仪表资源的签名校验），并把自定义仪表文件拷进 <车号>/code/。0/1 都写。
        sb.append("dashFix=").append(on(m.get("dashFix")) ? "1" : "0").append('\n');
        // 假有效期（2026-10-16 主人：「再加一个开关 就是里面会员时间是9999年的 不用真的有效 看起来是就行了」）：
        // 只换界面上文字里的年份，不动任何真实数据。0/1 都写。
        sb.append("fakeExpiry=").append(on(m.get("fakeExpiry")) ? "1" : "0").append('\n');
        // 「打开仪表盘」的一次性请求：值是当时的时间戳（毫秒）。带在 conf 里的唯一原因是，
        // 设置界面每次保存都整份重写这个文件（onResume 也会推一次），不带上就会把请求抹掉
        // ——真机 2026-10-16 01:01 量到：点完按钮两秒后 openDash=1 就没了，九号起来时读不到。
        // 注入端只认 60 秒内的值，所以留一行过期的死值也不会「每次开 App 都跳」。
        String od = nz(m.get("openDash"));
        if (od.length() > 0) {
            sb.append("openDash=").append(od).append('\n');
        }
        sb.append("autoShare=").append(on(m.get("autoShare")) ? "1" : "0").append('\n');
        sb.append("fakeShare=").append(on(m.get("fakeShare")) ? "1" : "0").append('\n');
        String pid0 = m.get("postId");
        sb.append("postId=").append(pid0 == null || pid0.trim().length() == 0 ? "22716571" : pid0.trim()).append('\n');
        return sb.toString();
    }

    /** 开关值：1/true/on 为开 */
    public static boolean on(String v) {
        if (v == null) {
            return false;
        }
        v = v.trim();
        return "1".equals(v) || "true".equalsIgnoreCase(v) || "on".equalsIgnoreCase(v);
    }

    /** 单行值：去掉首尾空白，换行会把 key=value 的格式撑破，直接拍掉 */
    public static String nz(String v) {
        if (v == null) {
            return "";
        }
        v = v.trim();
        if (v.indexOf('\n') < 0 && v.indexOf('\r') < 0) {
            return v;
        }
        return v.replace("\r", "").replace("\n", "");
    }
}
