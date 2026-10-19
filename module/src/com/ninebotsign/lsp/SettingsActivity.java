package com.ninebotsign.lsp;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模块的设置界面（桌面图标「九号自动签到」）。界面只做一件事：把配置写进自己的
 * SharedPreferences（name = PREF），九号出行启动时由注入的模块把这份配置落地。
 * 不在这里直接改九号的配置文件：Android 11+ 一个应用写不了别的应用的 Android/data，
 * 只能由注入到九号进程里的代码去写。
 *
 * 界面风格照着 MIUI 走：浅灰底、白色圆角卡片、列表行 + 右侧开关、灰底输入框、蓝色主按钮。
 */
public class SettingsActivity extends Activity {

    /** 与 SignHook.PREF 保持一致 */
    public static final String PREF = "ninebot_sign";

    /** 九号出行的数据目录（注入后模块真正写的地方） */
    private static final String NINEBOT_DIR = "/sdcard/Android/data/cn.ninebot.ninebot/files";

    private static final int BG = 0xFFF5F5F7;
    private static final int CARD = 0xFFFFFFFF;
    private static final int TEXT = 0xFF191919;
    private static final int SUB = 0xFF8C8C8C;
    private static final int ACCENT = 0xFF3482FF;
    private static final int DIVIDER = 0xFFEDEDED;
    private static final int FIELD_BG = 0xFFF2F3F5;
    /** 浅蓝底按钮 */
    private static final int TINT = 0x1F3482FF;
    /** 浅红底按钮 */
    private static final int RED_TINT = 0x1FE64340;
    private static final int RED = 0xFFE64340;

    /** 版本号（与 AndroidManifest 的 versionName 保持一致） */
    private static final String VER = "2.14";

    /** 项目主页 */
    private static final String REPO = "https://github.com/qwe2251518/ninebot-sign-lsp";
    /** 我的酷安主页 */
    private static final String HOME = "https://www.coolapk.com/u/3345275";

    private Switch signOn, vehOn;
    /** 仪表修复：跳过九号对仪表资源的签名校验，并把自定义仪表文件自动塞进九号目录 */
    private Switch dashOn;
    /**
     * 车控：动能回收开关（2026-10-16 用户：「改为显示开关」）。
     * 开＝标准（rFunBool 低 2 位 = 2）／关＝关闭（= 0）。
     */
    private Switch energyOn;
    /** 车控：氮气加速开关（开＝1 / 关＝0） */
    private Switch nitroOn;
    /** 界面文字：有效期显示为 9999 年（纯显示，不碰真实数据） */
    private Switch fakeExpiryOn;
    private Switch autoShareSw;
    private Switch fakeShareSw;
    private android.widget.EditText postIdIn;
    /**
     * 这两个开关「这次被动过」的标记：没动过就按 conf 里原来的值原样带上，
     * 一个从来没设过的（空值）就不干预车上的设置。
     */
    private boolean energyTouched = false;
    private boolean nitroTouched = false;
    private EditText vehPath;
    private TextView vehStatus;
    private TextView confStatus;
    /** 载入配置时不要触发开关的自动保存 */
    private boolean loading = false;
    private static final int REQ_PICK = 1001;
    /** 相册里选的那张图，存在本应用私有目录里的文件名（注入进程走 ConfProvider 来取） */
    public static final String VEHICLE_SRC = "vehicle-src.png";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("九号自动签到");
        try {
            getWindow().setStatusBarColor(BG);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            getWindow().setNavigationBarColor(CARD);
        } catch (Throwable t) {
        }
        setContentView(buildUi());
        load();
    }

    // ---------------------------------------------------------------- 基础件

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 18));
        // 底部留一点白：卡片最后一项若是按钮（按钮自身没有下外边距），卡片会被切得贴着按钮
        c.setPadding(0, 0, 0, dp(10));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dp(16);
        p.rightMargin = dp(16);
        p.topMargin = dp(8);
        p.bottomMargin = dp(8);
        c.setLayoutParams(p);
        return c;
    }

    private TextView sectionLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(SUB);
        t.setPadding(dp(30), dp(18), dp(30), dp(6));
        return t;
    }

    private View divider() {
        View v = new View(this);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.5f)));
        p.leftMargin = dp(16);
        p.rightMargin = dp(16);
        v.setLayoutParams(p);
        v.setBackgroundColor(DIVIDER);
        return v;
    }

    private TextView label(String text, int size, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private Switch mkSwitch() {
        Switch s = new Switch(this);
        s.setShowText(false);
        ColorStateList track = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ACCENT, 0xFFDFE0E4});
        ColorStateList thumb = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{0xFFFFFFFF, 0xFFFFFFFF});
        s.setTrackTintList(track);
        s.setThumbTintList(thumb);
        return s;
    }

    /** 一行：左边图标 + 标题（可选一行副标题），右边控件 */
    private LinearLayout row(int glyph, String title, String sub, View control) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        r.setMinimumHeight(dp(56));

        if (glyph >= 0) {
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(24), dp(24));
            ip.rightMargin = dp(14);
            r.addView(new Glyph(this, glyph), ip);
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(label(title, 15, TEXT));
        if (sub != null && sub.length() > 0) {
            TextView s = label(sub, 12, SUB);
            s.setPadding(0, dp(2), 0, 0);
            col.addView(s);
        }
        r.addView(col);
        if (control != null) {
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.leftMargin = dp(12);
            control.setLayoutParams(cp);
            r.addView(control);
        }
        return r;
    }

    /** 手画的小图标（24dp 栅格） */
    static final class Glyph extends View {
        static final int CHECK = 1, IMAGE = 2, INFO = 5;
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glyph(Context c, int kind) {
            super(c);
            this.kind = kind;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(1.7f * c.getResources().getDisplayMetrics().density);
            p.setColor(SUB);
        }

        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            float l = (w - s) / 2f, t = (h - s) / 2f;
            float u = s / 24f;
            if (kind == CHECK) {
                cv.drawCircle(l + 12 * u, t + 12 * u, 8.5f * u, p);
                Path path = new Path();
                path.moveTo(l + 7.5f * u, t + 12.2f * u);
                path.lineTo(l + 10.8f * u, t + 15.5f * u);
                path.lineTo(l + 16.5f * u, t + 9 * u);
                cv.drawPath(path, p);
            } else if (kind == IMAGE) {
                cv.drawRoundRect(l + 3 * u, t + 4.5f * u, l + 21 * u, t + 19.5f * u,
                        2.5f * u, 2.5f * u, p);
                cv.drawCircle(l + 8 * u, t + 9 * u, 1.5f * u, p);
                Path path = new Path();
                path.moveTo(l + 4.5f * u, t + 17.5f * u);
                path.lineTo(l + 10.5f * u, t + 12.5f * u);
                path.lineTo(l + 15 * u, t + 17.5f * u);
                cv.drawPath(path, p);
            } else {
                cv.drawCircle(l + 12 * u, t + 12 * u, 8.5f * u, p);
                cv.drawLine(l + 12 * u, t + 11 * u, l + 12 * u, t + 16.5f * u, p);
                cv.drawPoint(l + 12 * u, t + 7.6f * u, p);
            }
        }
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(SUB);
        e.setTextColor(TEXT);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        e.setBackground(round(FIELD_BG, 12));
        e.setPadding(dp(14), dp(11), dp(14), dp(11));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dp(16);
        p.rightMargin = dp(16);
        p.topMargin = dp(2);
        p.bottomMargin = dp(10);
        e.setLayoutParams(p);
        return e;
    }

    private TextView note(String text) {
        TextView t = label(text, 12, SUB);
        t.setPadding(dp(16), dp(2), dp(16), dp(12));
        return t;
    }

    private TextView mkButton(String text, int bgColor, int textColor, boolean bold) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(15);
        b.setTextColor(textColor);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(bgColor, 22));
        b.setPadding(dp(16), dp(13), dp(16), dp(13));
        if (bold) {
            b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dp(16);
        p.rightMargin = dp(16);
        p.topMargin = dp(10);
        b.setLayoutParams(p);
        return b;
    }

    // ---------------------------------------------------------------- UI

    private View buildUi() {
        ScrollView sc = page("九号自动签到", "v" + VER + " · 自动签到 · 换主页图");
        LinearLayout root = rootOf(sc);

        // 签到
        LinearLayout c1 = section(root, "签到");
        signOn = mkSwitch();
        signOn.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean checked) {
                if (!loading) {
                    save(true);
                }
            }
        });
        c1.addView(row(Glyph.CHECK, "自动签到", null, signOn));

        // 主页图片
        LinearLayout c2 = section(root, "主页图片");
        vehOn = mkSwitch();
        vehOn.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean checked) {
                if (!loading) {
                    save(true);
                }
            }
        });
        c2.addView(row(Glyph.IMAGE, "替换电动车图片", null, vehOn));
        c2.addView(divider());
        TextView pick = mkButton("从相册选择图片", TINT, ACCENT, true);
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickImage();
            }
        });
        LinearLayout.LayoutParams pp = (LinearLayout.LayoutParams) pick.getLayoutParams();
        pp.topMargin = dp(12);
        pp.bottomMargin = dp(2);
        c2.addView(pick);
        vehStatus = note("");
        c2.addView(vehStatus);
        vehPath = field("手工指定图片路径（一般不用填）");
        vehPath.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean has) {
                if (!has && !loading) {
                    save(true);
                }
            }
        });
        c2.addView(vehPath);

        // 配置通道
        LinearLayout c3 = section(root, "配置通道");
        confStatus = note("配置通道：检查中…");
        confStatus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!Environment.isExternalStorageManager()) {
                    openAllFilesPage();
                }
            }
        });
        c3.addView(confStatus);
        c3.addView(note("改完不用强停九号：注入进程每秒复查一次配置。"));

        // 仪表修复（2026-10-16；酷安 feed/74301899）—— 放在「显示开关」前面：显示开关要靠它才生效
        // 新版 App 给 /files/dynamic_config_new/<车号>/code 里的资源加了签名校验，校验不过就
        // 报 108 并重新下发「不显示时速」的仪表配置。开这个开关＝让校验直接放行，并把自定义
        // 页面文件（*.nb，仪表盘 device_ui_dashboard.nb、设置页 device_ui_settings.nb……）
        // 按同名自动拷进 <车号>/code/（模块就在九号进程里，写出来的文件属主天然正确）；
        // 九号同步云端配置把文件覆盖回去后，模块下一轮会再投一次。
        LinearLayout dashC = section(root, "仪表");
        dashOn = mkSwitch();
        dashOn.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean checked) {
                if (!loading) {
                    save(true);
                }
            }
        });
        dashC.addView(row(Glyph.INFO, "修复仪表不显示时速",
                "跳过九号对页面资源的签名校验，并把自定义页面文件（*.nb：仪表盘、设置页等）按同名自动塞进九号目录", dashOn));
        // 2026-10-16：v2.11 起不再按机型 IV 加密——页面文件直接投**明文**，模块把九号的解密这一步按掉，
        // 九号自己的 loadConfig 会把读到的内容当明文用。IV 每份云端车型包都不一样，照搬别的机型的成品
        // 会让对方页面空白 / 报「配置文件加载失败」；现在任何机型都读我们放进去的这份。
        dashC.addView(note("页面文件按明文投递（模块同时按掉九号的解密这一步）：不再挑机型，"
                + "别人的成品密文才会让页面空白 / 报「配置文件加载失败」。"));
        dashC.addView(divider());
        // 「打开仪表盘」（2026-10-16 用户：「加一个按钮进软件就行了」）
        // 仪表页 Activity 没导出（adb am start 报 SecurityException），只有九号进程自己起得来，
        // 所以按钮不直接跳转：往模块 prefs 写一个「当前时间戳」请求（openDash），界面整份重写
        // conf 时经 ConfProvider 把它带出去，注入进程轮询到时间戳新鲜就打开页面并复位。
        TextView dashOpen = mkButton("打开仪表盘（在手机上）", TINT, ACCENT, true);
        dashOpen.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openDashboardOnce();
            }
        });
        dashC.addView(dashOpen);

        // 显示开关（2026-10-15 用户：「做一个关闭动能回收」；2026-10-16 用户澄清：
        //   「不是 开关是显示开关 关闭后九号出行就不会显示关闭按钮 开启同理」）
        // 做法：不给车发命令，而是换一份九号设置页 payload 投进 <车号>/code/：
        //   bit0 = 设置页「能量回收强度」里多出「关闭」档（官方只有 标准/弱）
        //   bit1 = 设置页列表里多出「氮气加速」开关（官方设置页根本没有这一项）
        // 真正下发命令的是九号 App 自己（点「关闭」/点氮气开关时它发 setFunBool / setGearNitroSpeed），
        // 模块只负责把那一项“露”出来；关掉开关就投回官方那份。
        LinearLayout pageC = section(root, "九号出行页面（显示开关）");
        pageC.addView(note("开启「修复仪表不显示时速」开关后生效"));
        energyOn = mkSwitch();
        energyOn.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean checked) {
                if (!loading) {
                    energyTouched = true;
                    save(true);
                }
            }
        });
        pageC.addView(row(Glyph.INFO, "显示「关闭」档",
                "开＝九号 App 的「能量回收强度」里多一档「关闭」（官方只有 标准/弱），"
                        + "在那里点「关闭」才是真下发命令；关＝恢复官方那两项。",
                energyOn));

        // 氮气加速（2026-10-16 用户：「你看看能不能加一个氮气加速」，随后：「放软件里面」）
        // 旧版 E300P 配置包解出来的 device_ui_gear_m1/m2.nb 里，「氮气加速」就是设置页上的一个开关：
        // value = rGearData1 的 offset 28 两字节（!=0 即开），on/off 发 setGearNitroSpeed data 1/0。
        pageC.addView(divider());
        nitroOn = mkSwitch();
        nitroOn.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean checked) {
                if (!loading) {
                    nitroTouched = true;
                    save(true);
                }
            }
        });
        pageC.addView(row(Glyph.INFO, "显示「氮气加速」",
                "开＝九号 App 设置页的列表里多一项「氮气加速」开关（点它由九号自己下发 setGearNitroSpeed）；"
                        + "关＝那一项不显示，恢复官方页面。",
                nitroOn));

        // 假有效期（2026-10-16 主人：「再加一个开关 就是里面会员时间是9999年的 不用真的有效
        //   看起来是就行了」→「是服务 智能服务里面的服务有效期限」）
        // 纯门面：服务页 → 智能服务 卡上那行「服务有效期：2027.02.22」是九号自己 setText 上去的，
        // 日期来自实时接口（本地 dex/resources/Gson 转储里都没有那串字）。模块不追数据源，
        // 只在显示层把带「有效期」的文字里的年份换成 9999，月份日不动，真实数据一概不碰。
        LinearLayout expC = section(root, "界面文字");
        fakeExpiryOn = mkSwitch();
        fakeExpiryOn.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean checked) {
                if (!loading) {
                    save(true);
                }
            }
        });
        expC.addView(row(Glyph.INFO, "有效期显示为 9999.12.31",
                "只看样子：九号里「服务有效期：2027.02.22」这类文字，整串日期统一显示成 9999.12.31；"
                        + "不改任何真实数据，也不影响能不能用。",
                fakeExpiryOn));

        LinearLayout nC = section(root, "自动领 N币");
        autoShareSw = mkSwitch();
        autoShareSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean checked) {
                if (!loading) {
                    save(true);
                }
            }
        });
        nC.addView(row(Glyph.INFO, "自动分享并领取", "打开九号后自己走一遍「分享到微信」并领取当天的 N 币；微信不会真的弹出来。", autoShareSw));
        fakeShareSw = mkSwitch();
        fakeShareSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean checked) {
                if (!loading) {
                    save(true);
                }
            }
        });
        nC.addView(row(Glyph.INFO, "伪造分享（不打开微信）", "点分享后直接算成功，不拉起微信、也不会真的发出去。", fakeShareSw));
        postIdIn = new android.widget.EditText(this);
        postIdIn.setHint("自定义帖子 ID（默认 22716571）");
        postIdIn.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        postIdIn.setOnFocusChangeListener(new android.view.View.OnFocusChangeListener() {
            public void onFocusChange(android.view.View v, boolean hasFocus) {
                if (!hasFocus && !loading) {
                    save(true);
                }
            }
        });
        nC.addView(postIdIn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 关于
        LinearLayout c4 = section(root, "关于");
        c4.addView(row(Glyph.INFO, "项目主页", REPO, null));
        TextView gh = mkButton("打开 GitHub 项目页", TINT, ACCENT, false);
        gh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openUrl(REPO);
            }
        });
        c4.addView(gh);
        c4.addView(row(Glyph.INFO, "酷安主页", HOME, null));
        TextView me = mkButton("打开酷安主页", TINT, ACCENT, false);
        me.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openUrl(HOME);
            }
        });
        c4.addView(me);
        final TextView updNote = note("\u5f53\u524d\u7248\u672c " + VER);
        c4.addView(updNote);
        final TextView updBtn = mkButton("\u68c0\u6d4b\u66f4\u65b0", TINT, ACCENT, false);
        final boolean[] updBusy = new boolean[] { false };
        final String[] updFound = new String[] { null };
        updBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (updFound[0] != null) {
                    openUrl(updFound[0]);
                    return;
                }
                if (updBusy[0]) {
                    return;
                }
                updBusy[0] = true;
                updBtn.setText("\u6b63\u5728\u68c0\u6d4b\u2026");
                new Thread(new Runnable() {
                    public void run() {
                        String okv = null;
                        String err = null;
                        try {
                            okv = checkUpdate();
                        } catch (Throwable t) {
                            err = String.valueOf(t);
                        }
                        final String fOk = okv;
                        final String fErr = err;
                        runOnUiThread(new Runnable() {
                            public void run() {
                                updBusy[0] = false;
                                if (fOk != null) {
                                    String[] p = fOk.split("\\|");
                                    updNote.setText("\u53d1\u73b0\u65b0\u7248\u672c " + p[0] + "\uff08" + p[2] + " \u5b57\u8282\uff09");
                                    updFound[0] = p[1];
                                    updBtn.setText("\u4e0b\u8f7d " + p[0]);
                                } else if (fErr != null) {
                                    updNote.setText("\u68c0\u6d4b\u5931\u8d25\uff1a" + fErr);
                                    updBtn.setText("\u68c0\u6d4b\u66f4\u65b0");
                                } else {
                                    updNote.setText("\u5df2\u662f\u6700\u65b0\u7248\u672c");
                                    updBtn.setText("\u68c0\u6d4b\u66f4\u65b0");
                                }
                            }
                        });
                    }
                }).start();
            }
        });
        c4.addView(updBtn);
        TextView reset = mkButton("清空所有配置", RED_TINT, RED, false);
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                clear();
            }
        });
        c4.addView(reset);

        return sc;
    }


    static int[] verParts(String v) {
        java.util.ArrayList<Integer> out = new java.util.ArrayList<Integer>();
        if (v == null) {
            return new int[0];
        }
        String cur = "";
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c >= '0' && c <= '9') {
                cur = cur + c;
            } else if (cur.length() > 0) {
                out.add(Integer.valueOf(Integer.parseInt(cur)));
                cur = "";
            }
        }
        if (cur.length() > 0) {
            out.add(Integer.valueOf(Integer.parseInt(cur)));
        }
        int[] a = new int[out.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = out.get(i).intValue();
        }
        return a;
    }

    static int verCmp(String a, String b) {
        int[] x = verParts(a);
        int[] y = verParts(b);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int p = i < x.length ? x[i] : 0;
            int q = i < y.length ? y[i] : 0;
            if (p != q) {
                return p > q ? 1 : -1;
            }
        }
        return 0;
    }

    static String checkUpdate() throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("https://api.github.com/repos/qwe2251518/ninebot-sign-lsp/releases/latest").openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "ninebot-sign-lsp");
        int code = c.getResponseCode();
        if (code != 200) {
            throw new Exception("HTTP " + code);
        }
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String ln;
        while ((ln = r.readLine()) != null) {
            sb.append(ln);
        }
        r.close();
        org.json.JSONObject o = new org.json.JSONObject(sb.toString());
        String tag = o.optString("tag_name", "");
        if (tag.startsWith("v")) {
            tag = tag.substring(1);
        }
        org.json.JSONArray as = o.optJSONArray("assets");
        String url = null;
        long size = 0;
        if (as != null && as.length() > 0) {
            url = as.getJSONObject(0).optString("browser_download_url", null);
            size = as.getJSONObject(0).optLong("size", 0);
        }
        if (url == null) {
            throw new Exception("no apk asset");
        }
        if (verCmp(tag, VER) <= 0) {
            return null;
        }
        return tag + "|" + url + "|" + size;
    }
    /** 一个页面：整页可滚动，顶上是大标题 + 一行说明 */
    private ScrollView page(String title, String sub) {
        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(16), 0, dp(24));
        sc.addView(root);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(28), dp(8), dp(28), dp(6));
        head.addView(label(title, 26, TEXT));
        TextView hs = label(sub, 13, SUB);
        hs.setPadding(0, dp(6), 0, 0);
        head.addView(hs);
        root.addView(head);
        sc.setTag(root);
        return sc;
    }

    private static LinearLayout rootOf(ScrollView sc) {
        return (LinearLayout) sc.getTag();
    }

    /** 一节：小标题 + 一张卡片，返回卡片 */
    private LinearLayout section(LinearLayout root, String title) {
        root.addView(sectionLabel(title));
        LinearLayout c = card();
        root.addView(c);
        return c;
    }

    // ---------------------------------------------------------------- 读写

    private SharedPreferences sp() {
        return getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private void load() {
        loading = true;
        SharedPreferences p = sp();
        signOn.setChecked(!"0".equals(p.getString("signEnabled", "1")));
        vehOn.setChecked("1".equals(p.getString("vehicleImage", "0")));
        vehPath.setText(p.getString("vehicleImagePath", "vehicle.png"));
        // 仪表修复（默认关）
        if (dashOn != null) {
            dashOn.setChecked("1".equals(p.getString("dashFix", "0")));
        }
        // 显示开关：1＝在九号出行的设置页里显示对应项（关闭档 / 氮气加速），0 或空＝不显示、投官方页面。
        // 键用新的 showEnergyOff / showNitro，和旧的 venergy / vnitro（车控下发通道）互不干扰。
        if (energyOn != null) {
            energyOn.setChecked("1".equals(p.getString("showEnergyOff", "0")));
        }
        energyTouched = false;
        if (nitroOn != null) {
            nitroOn.setChecked("1".equals(p.getString("showNitro", "0")));
        }
        nitroTouched = false;
        // 界面文字：有效期显示为 9999 年（默认关）
        if (autoShareSw != null) {
            autoShareSw.setChecked("1".equals(p.getString("autoShare", "0")));
        }
        if (fakeShareSw != null) {
            fakeShareSw.setChecked("1".equals(p.getString("fakeShare", "0")));
        }
        if (postIdIn != null) {
            postIdIn.setText(p.getString("postId", "22716571"));
        }
        if (fakeExpiryOn != null) {
            fakeExpiryOn.setChecked("1".equals(p.getString("fakeExpiry", "0")));
        }
        loading = false;
        updateVehStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateConfStatus();
        // 用过界面（ui=1）的人：回到界面就把当前配置推一次。真机上 LSPosed 的 prefs 通道
        // 在模块重装后会读不到（日志「两条通道都没读到界面设置」），打开一次设置界面
        // 就等于把配置重新喂给注入进程；从系统设置授权「所有文件访问」回来也会走这里。
        if ("1".equals(sp().getString("ui", ""))) {
            pushConfAsync();
        }
    }

    /** 配置到底送不送得到九号 —— 这一行就是答案，点它去授权 */
    private void updateConfStatus() {
        if (confStatus == null) {
            return;
        }
        boolean ok = Environment.isExternalStorageManager();
        if (ok) {
            confStatus.setText("配置通道：已拿到「所有文件访问」，每次保存都会直接写进九号目录 ✓");
            confStatus.setTextColor(0xFF6B6B6B);
        } else {
            confStatus.setText("配置通道：保存时会把配置直接写进九号目录；如果提示失败，"
                    + "请在 root 管理器里允许本模块（LSPosed 的 prefs 通道在模块更新后常常读不到）");
            confStatus.setTextColor(ACCENT);
        }
    }

    /** 打开系统设置里的「所有文件访问」页 */
    private void openAllFilesPage() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable t2) {
                toast("这台机器打不开「所有文件访问」页面，可以用 root 或手动放配置");
            }
        }
    }

    private void save(boolean quiet) {
        Map<String, String> m = currentMap();
        SharedPreferences.Editor e = sp().edit();
        for (Map.Entry<String, String> en : m.entrySet()) {
            e.putString(en.getKey(), en.getValue());
        }
        e.commit();
        // 注意：这里不能用 SignHook.xxx —— 本进程里没有 Xposed API，会 NoClassDefFoundError 闪退。
        // 纯文本拼装逻辑在 ConfText 里（与注入进程共用）。
        String direct = null;
        try {
            direct = writeConfDirectly(ConfText.build(m));
        } catch (Throwable t) {
            direct = null;
        }
        if (direct == null) {
            // 直写不行（Android 11+ 的 scoped storage）就走 root 那一手
            pushConfViaRoot(ConfText.build(m));
        }
        if (quiet) {
            return;
        }
        toast("已保存，打开九号出行时自动写入");
    }

    /** 界面上的配置 → 键值表（保存、以及「打开界面就推送」共用） */
    private Map<String, String> currentMap() {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("ui", "1");
        m.put("signEnabled", signOn.isChecked() ? "1" : "0");
        m.put("vehicleImage", vehOn.isChecked() ? "1" : "0");
        m.put("vehicleImagePath", or(vehPath.getText().toString().trim(), "vehicle.png"));
        // 相册选过的图：戳（长度-修改时间）存在 prefs 里，每次保存原样带上，注入进程按戳取图
        m.put("vehicleImageStamp", sp().getString("vehicleImageStamp", ""));
        // 显示开关（九号出行页面）：碰过就写 1/0，之后一直带着，注入进程据此挑 payload 变体：
        //   两个都关 → 官方原版；开能量回收 → 多「关闭」档；开氮气 → 多「氮气加速」项；都开 → 两者都加。
        // 没碰过、以前也没设过时**不写**：模块就不去动九号那份页面文件，用户自己放的 payload 不会被顶掉。
        String se = sp().getString("showEnergyOff", "");
        if (energyTouched && energyOn != null) {
            se = energyOn.isChecked() ? "1" : "0";
        }
        if (se != null && se.length() > 0) {
            m.put("showEnergyOff", se);
        }
        String sn = sp().getString("showNitro", "");
        if (nitroTouched && nitroOn != null) {
            sn = nitroOn.isChecked() ? "1" : "0";
        }
        if (sn != null && sn.length() > 0) {
            m.put("showNitro", sn);
        }
        // 旧的 venergy / vnitro（车控下发通道）原样带上，别再改它，留作应急手改通道
        String eVal = sp().getString("venergy", "");
        m.put("venergy", eVal == null ? "" : eVal);
        String nVal = sp().getString("vnitro", "");
        m.put("vnitro", nVal == null ? "" : nVal);
        // 仪表修复开关
        m.put("dashFix", dashOn != null && dashOn.isChecked() ? "1" : "0");
        // 界面文字：有效期显示为 9999 年（0/1 都写；注入端只做显示层替换）
        m.put("autoShare", autoShareSw != null && autoShareSw.isChecked() ? "1" : "0");
        m.put("fakeShare", fakeShareSw != null && fakeShareSw.isChecked() ? "1" : "0");
        m.put("postId", postIdIn != null && postIdIn.getText().toString().trim().length() > 0 ? postIdIn.getText().toString().trim() : "22716571");
        m.put("fakeExpiry", fakeExpiryOn != null && fakeExpiryOn.isChecked() ? "1" : "0");
        // 「打开仪表盘」的一次性请求：带着它一起保存，界面每次整份重写时才不会把它抹掉。
        // 只带 60 秒内的（注入端也只认 60 秒内的），过期的顺手清掉，免得文件里留一行死值。
        String req = sp().getString("openDash", "");
        if (req != null && req.length() > 0) {
            boolean fresh = false;
            try {
                long age = System.currentTimeMillis() - Long.parseLong(req);
                fresh = age >= 0L && age < 60000L;
            } catch (Throwable t) {
                fresh = false;
            }
            if (fresh) {
                m.put("openDash", req);
            } else {
                sp().edit().remove("openDash").commit();
            }
        }
        return m;
    }

    /**
     * 「打开仪表盘」按钮：把当前配置 + `openDash=1` 写进 conf。
     *
     * <p>为什么不在这儿直接 startActivity：仪表页（cn.ninebot.device.dynamic.sub.DashboardActivity）
     * 没导出，别的应用 start 会被 AMS 拒（SecurityException not exported from uid），而且它还要
     * device_tag / device_server_id 两个 extra 才不自杀 —— 这些只有九号进程里拿得到。
     * 所以走 conf：注入进程每 2 秒复查一次，见到 openDash=1 就在九号进程内 startActivity，
     * 用掉之后把那一行复位成 0。
     */
    private void openDashboardOnce() {
        // 请求就是当时的时间戳，存两处：
        //  - 模块共享配置（currentMap/ConfText 会带上它，界面整份重写 conf 也抹不掉）
        //  - ninebot-sign.conf（注入进程真机上读文件最稳；带时间戳就不会「每次开 App 都跳」）
        try {
            sp().edit().putString("openDash", String.valueOf(System.currentTimeMillis())).commit();
        } catch (Throwable t) {
            Log.w("NinebotSign", "写「打开仪表盘」请求失败: " + t);
        }
        save(true);
        launchNinebot();
        toast("已发送：正在把九号拉到前台，几秒内自动打开仪表盘");
    }

    /**
     * 把九号拉到前台。
     *
     * <p>九号在后台时，注入进程虽然能发 Intent，但 Android 10+ 的后台启动限制会让仪表页起不到前台；
     * 本应用此刻在前台，拉起九号的桌面 Activity 不算后台启动，九号上来之后再由注入进程开仪表页。
     */
    private void launchNinebot() {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage("cn.ninebot.ninebot");
            if (it == null) {
                // 没有声明 <queries> 时这里才会走到：直接指名九号的桌面 Activity 再试一次
                // （桌面入口是 .mainshell.SplashActivity，不是 MainActivity）
                it = new Intent(Intent.ACTION_MAIN);
                it.setClassName("cn.ninebot.ninebot", "cn.ninebot.ninebot.mainshell.SplashActivity");
            }
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            Log.i("NinebotSign", "已把九号拉到前台: " + it.getComponent());
        } catch (Throwable t) {
            Log.w("NinebotSign", "拉起九号失败: " + t);
        }
    }

    /** 后台把配置推一次（直写 → 不行就 root），别卡界面 */
    private void pushConfAsync() {
        final String text = ConfText.build(currentMap());
        Thread t = new Thread(new Runnable() {
            public void run() {
                if (writeConfDirectly(text) == null) {
                    pushConfViaRoot(text);
                }
            }
        }, "ninebot-conf-push");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 用 root 把 conf 写进九号的文件目录。
     *
     * <p>为什么需要这一手：Android 11+ 上九号（targetSdk 34）看不见我们模块 App 的包，
     * 内容提供者调用被 AMS 直接拒掉（Unknown authority）；XSharedPreferences 在模块 App
     * 重新安装之后也会读不到（真机日志「两条通道都没读到界面设置」）。两条都不通时，
     * 注入进程里的开关永远是「关」，用户看到的就是「开了没效果」。
     * LSPosed 用户的机器一般都有 root，代价是第一次会弹一次授权。
     */
    private void pushConfViaRoot(String text) {
        try {
            File tmp = new File(getCacheDir(), "conf.push");
            FileOutputStream fo = new FileOutputStream(tmp, false);
            fo.write(text.getBytes("UTF-8"));
            fo.close();
            String target = NINEBOT_DIR + "/ninebot-sign.conf";
            String cmd = "mkdir -p '" + NINEBOT_DIR + "'; cp '" + tmp.getAbsolutePath()
                    + "' '" + target + "'; chmod 644 '" + target + "'";
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            int code = p.waitFor();
            Log.i("NinebotSign", "设置界面：root 推送配置 exit=" + code + " → " + target);
        } catch (Throwable t) {
            Log.i("NinebotSign", "设置界面：root 推送配置失败 " + t);
        }
    }

    private static String or(String v, String def) {
        return v == null || v.isEmpty() ? def : v;
    }

    /** 「从相册选好了吗」那一行小字 */
    private void updateVehStatus() {
        if (vehStatus == null) {
            return;
        }
        String st = sp().getString("vehicleImageStamp", "");
        vehStatus.setText(st.length() == 0
                ? "还没从相册选过图；也可以手工填一个路径（如 /sdcard/Pictures/x.png）"
                : "已从相册选好图片（存在模块里，换图再点一次「从相册选择图片」）");
    }

    private void clear() {
        SharedPreferences.Editor e = sp().edit();
        e.clear();
        e.commit();
        load();
        toast("已清空（九号那边下次启动会把配置覆盖掉）");
    }

    /** 九号的数据目录能写就直接写（给了「所有文件访问」权限时能成） */
    private String writeConfDirectly(String text) {
        try {
            File f = new File(NINEBOT_DIR, "ninebot-sign.conf");
            FileOutputStream fo = new FileOutputStream(f, false);
            try {
                fo.write(text.getBytes("UTF-8"));
                fo.flush();
            } finally {
                // FUSE 层上 close 偶发失败，但内容已经落盘了，别当成整体失败去做 root 兜底
                try {
                    fo.close();
                } catch (Throwable ignored) {
                }
            }
            return f.getAbsolutePath();
        } catch (Throwable t) {
            Log.i("NinebotSign", "设置界面：直写配置失败 " + t);
            return null;
        }
    }

    // ---------------------------------------------------------------- 相册选图

    private void pickImage() {
        try {
            // 用系统相册（ACTION_PICK + 图库 Uri），不是文档选择器
            Intent i = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            i.setType("image/*");
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable t) {
            // 个别设备 ACTION_PICK 打不开，退回文档选择器兜底
            try {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                startActivityForResult(i, REQ_PICK);
            } catch (Throwable t2) {
                toast("打不开相册");
            }
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        if (saveVehicleSource(data.getData()) == null) {
            toast("没读出这张图，换一张试试");
            return;
        }
        loading = true;
        vehOn.setChecked(true);
        loading = false;
        save(false);
        updateVehStatus();
        toast("图片已存好，打开九号出行就换图");
    }

    /**
     * 相册里选的图 → 存进本应用私有目录，返回「戳」（长度-修改时间）。
     *
     * <p>为什么不拷到公共相册：注入进程跑在九号的身份下，Android 11+ 读别的应用的媒体
     * 文件要权限、读 `Android/data/…` 又被 FUSE 拦掉（真机上连九号自己写自己那个目录都会
     * EACCES）。存自己私有目录 + 走 {@link ConfProvider} 交给注入进程，是唯一不依赖权限的路。
     */
    private String saveVehicleSource(Uri src) {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = getContentResolver().openInputStream(src);
            if (in == null) {
                return null;
            }
            File f = new File(getFilesDir(), VEHICLE_SRC);
            out = new FileOutputStream(f, false);
            pipe(in, out);
            close(out);
            out = null;
            close(in);
            in = null;
            if (f.length() <= 0L) {
                return null;
            }
            String stamp = f.length() + "-" + f.lastModified();
            sp().edit().putString("vehicleImageStamp", stamp).commit();
            return stamp;
        } catch (Throwable t) {
            return null;
        } finally {
            close(in);
            close(out);
        }
    }

    private static void pipe(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        out.flush();
    }

    private static void close(Object o) {
        try {
            if (o instanceof InputStream) {
                ((InputStream) o).close();
            } else if (o instanceof OutputStream) {
                ((OutputStream) o).close();
            }
        } catch (Throwable t) {
        }
    }

    /** 用浏览器打开一个网址 */
    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            toast("没有可用的浏览器");
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
