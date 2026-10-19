package com.ninebotsign.lsp;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 九号出行（cn.ninebot.ninebot）自动签到模块。
 *
 * 形态 B：打开 app 时自动签到。签到接口本身不在 APK 的原生代码里（已用自写 DEX 解析器
 * 全量核对：22 个 dex / 91.5 万条字符串 / 82,059 个类中不存在 user-sign、portal/api、
 * consecutiveDays 等任何签到痕迹；签到页是 H5/RN 远端页面），所以模块采用
 * 「进程内捕获凭据 -> 自己发请求」的做法：
 *
 *   1. 捕获 deviceId（BodyParametersProvider / NbHttpClient#setDeviceId）
 *   2. 捕获 token（NbHttpClient#setToken、CommonModule#syncToken 的 access_token）
 *   3. 捕获 app 真实使用的 Authorization（TokenInterceptor#intercept 里读请求头）
 *   4. 捕获 H5 的 JWT 载体（NbHttpClient#getH5BaseJwtUrl、NbH5UrlHelper#getJwtWholeUrl）
 *   5. 凭据齐了就把候选 Authorization 逐个拿去打签到接口，谁返回 code==0 就用谁
 *
 * 签到接口来自第三方开源脚本（waistu/Ninebot）：
 *   POST https://cn-cbu-gateway.ninebot.com/portal/api/user-sign/v2/sign
 *   body {"deviceId":"<deviceId>"}
 *   header 需要 Authorization / deviceId / language: zh / Origin+Referer: h5-bj.ninebot.com
 */
public class SignHook implements IXposedHookLoadPackage {

    static final String TAG = "NinebotSign: ";
    static final String PKG = "cn.ninebot.ninebot";

    static final String GW = "https://cn-cbu-gateway.ninebot.com";
    static final String URL_SIGN_V2 = GW + "/portal/api/user-sign/v2/sign";
    static final String URL_SIGN_V1 = GW + "/portal/api/user-sign/v1/sign";
    static final String URL_STATUS = GW + "/portal/api/user-sign/v2/status";

    /**
     * H5 页面的后端网关（assets/Server.json 里的 web_url_v1 → production api5-h5-app-bj）。
     * 2026-10 实测：这个主机同样提供 /portal/api/user-sign/v2/sign（无效 token 返回
     * code 1 system.error，假路径返回 404 对照），而且 status 端点用 POST 打会返回
     * code 4 "method error" —— 说明路径真实且只收 GET。所以它是 v1/v2 都失败后的最后一张牌。
     */
    static final String GW_H5 = "https://api5-h5-app-bj.ninebot.com";

    /** 第三方脚本实测可用的 H5 客户端 UA */
    static final String UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 15_1 like Mac OS X) "
            + "AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Segway v6 C 609033420";

    // ---------------- 运行时捕获到的凭据 ----------------
    static volatile Context appCtx;
    static volatile boolean isMainProcess;
    static volatile boolean appStarted;

    static volatile String deviceId;    // BodyParametersProvider / NbHttpClient#setDeviceId
    static volatile String uid;         // BodyParametersProvider#setUid

    static volatile String token;       // NbHttpClient#setToken（原生层保存的 access_token）
    static volatile String rnToken;     // CommonModule#syncToken 传给 RN 的 access_token
    static volatile String passportToken; // PassportApiClient#getAccessToken / saveToken（护照层 access_token）
    static volatile String authHeader;  // RealInterceptorChain#proceed 读到的「最终」Authorization
    static volatile String gwAuthHeader; // 同上，但只取目标是 ninebot 域名的请求（最贴近网关口径）

    static volatile String jwtBase;     // NbHttpClient#getH5BaseJwtUrl 返回值
    static volatile String jwtWhole;    // NbH5UrlHelper#getJwtWholeUrl 返回值
    static volatile String webUrl;      // WebView#loadUrl 打开的 H5 页面地址（含签到页）
    static final Set<String> seenWebUrls = new LinkedHashSet<String>();

    /** 当前前台 Activity 名（图片诊断用：判断这条图片是不是主页加载的） */
    static volatile String curActivity = "?";
    /** 图片诊断去重集合与总量上限（诊断用，不能把日志刷爆） */
    static final Set<String> seenImages = new LinkedHashSet<String>();
    static final int IMG_LOG_MAX = 300;

    // ---- 主页车辆图替换（第八轮第二步）----
    /** 车辆图 URL 的特征：Glide 从 oms-oss-public 的 device-config 拉车型图 */
    static final String VEH_IMG_KEY = "device-config";
    /** 配置文件里的开关 / 图片绝对路径（每 5 秒最多重读一次，改完不用重启 app） */
    static volatile boolean vehImgOn = false;
    static volatile String vehImgPath = null;
    static volatile long vehConfAt = 0L;
    /** 配置里写的源图路径；真正喂给 Glide 的是按内容命名的副本，见 effectiveVehPath */
    static volatile String vehSrcPath = null;

    /** 是否正有一次签到在跑（避免并发重复请求） */
    static final AtomicBoolean inFlight = new AtomicBoolean(false);
    /** 上次发起签到的毫秒时刻，用于限速（避免每次 onResume 都真的打接口） */
    static volatile long lastAttemptAt = 0L;
    /** 今天已确认「无需签到」，只提示/记录一次 */
    static volatile boolean quietToday = false;

    static final Set<String> hookLog = new LinkedHashSet<String>();

    // =========================================================================
    // 入口
    // =========================================================================
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!PKG.equals(lp.packageName)) {
            return;
        }
        isMainProcess = PKG.equals(lp.processName) || lp.processName == null;
        log("注入成功 process=" + lp.processName);

        hookApplicationContext(lp);
        hookLifecycle(lp);
        hookImageDiag(lp);
        hookVehicleCmds(lp);
        hookConfigDump(lp);
        hookDashboardSign(lp);
        hookWebDiag(lp);
        hookJsDiag(lp);
        hookConsoleDiag(lp);
        hookNetDiag(lp);
        hookRespDiag(lp.classLoader);
        hookKeyStore(lp.classLoader);
        hookRnBridge(lp.classLoader);
        hookShareDiag(lp.classLoader);
        hookShareDiag2(lp.classLoader);
        hookWxShare(lp.classLoader);
        hookShareDiag3(lp.classLoader);
        hookFakeShare(lp.classLoader);
        hookAutoShareFlow(lp.classLoader);
        hookWebIntent(lp.classLoader);
        hookRnIntent(lp.classLoader);
        hookFakeExpiry(lp);
        hookAutoShare(lp);
        hookDbDiag(lp);
        hookDbDiag2(lp);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() {
                scanDbs();
                exportRnBundle();
            }
        }, 12000);
        startDashboardWatch();

        // ---- deviceId / uid ----
        hook(lp, "cn.ninebot.commonlibs.nbnet.BodyParametersProvider", "setDeviceId",
                new Arg0Saver(new Sink() {
                    public void put(String v) { deviceId = v; }
                }, "deviceId(BodyParametersProvider)"));
        hook(lp, "cn.ninebot.commonlibs.nbnet.NbHttpClient", "setDeviceId",
                new Arg0Saver(new Sink() {
                    public void put(String v) { deviceId = v; }
                }, "deviceId(NbHttpClient)"));
        hook(lp, "cn.ninebot.commonlibs.nbnet.BodyParametersProvider", "setUid",
                new Arg0Saver(new Sink() {
                    public void put(String v) { uid = v; }
                }, "uid"));

        // ---- token ----
        hook(lp, "cn.ninebot.commonlibs.nbnet.NbHttpClient", "setToken",
                new Arg0Saver(new Sink() {
                    public void put(String v) { token = v; }
                }, "token(NbHttpClient#setToken)"));

        // ---- 护照层 token ----
        // PassportApiClient 内部有 accessToken/refreshToken 两个字段，getAccessToken() 是唯一的
        // 读取口（方法体里引用字符串常量 "access_token"），saveToken(String,String) 是写入口
        // （args[0] 就是 access_token）。generateAuthorizationHeaders(String, Map) 方法体里只引用
        // 了常量 "Authorization"，也就是说它把传进来的字符串**原样**放进请求头，九号自己的代码
        // 不加 "Bearer " 前缀（整个 APK 里 "Bearer " 只出现在华为 AGC SDK 里）。
        hook(lp, "cn.ninebot.lib.passport.account.PassportApiClient", "getAccessToken",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object r = p.getResult();
                            if (r instanceof String && ((String) r).length() >= 8) {
                                String s = (String) r;
                                if (!s.equals(passportToken)) {
                                    passportToken = s;
                                    log("捕获 passportToken(getAccessToken)=" + mask(s));
                                }
                            }
                        } catch (Throwable t) {
                        }
                        maybeSign();
                    }
                });
        hook(lp, "cn.ninebot.lib.passport.account.PassportApiClient", "saveToken",
                new Arg0Saver(new Sink() {
                    public void put(String v) { passportToken = v; }
                }, "passportToken(saveToken)"));

        hook(lp, "cn.ninebot.react.modules.CommonModule", "syncToken",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object map = p.args[0];
                            Object v = XposedHelpers.callMethod(map, "getString", "access_token");
                            if (v instanceof String) {
                                rnToken = (String) v;
                                log("捕获 rnToken=" + mask(rnToken));
                            }
                        } catch (Throwable t) {
                            // RN 没传 access_token 时会抛 NoSuchKey，属正常
                        }
                        maybeSign();
                    }
                });

        // ---- 出网请求真身：okhttp 的 RealInterceptorChain#proceed(Request) ----
        // 这是「请求头已经拼完、马上就要发出去」的那一刻，能直接读到最终 Authorization。
        // 比拦截单个 Interceptor 可靠：TokenInterceptor 是 newBuilder().header(...) 之后才
        // proceed 的，在它自己的 afterHookedMethod 里读 chain.request() 拿到的是「改之前的」
        // 原始请求，通常根本没有 Authorization。
        hook(lp, "okhttp3.internal.http.RealInterceptorChain", "proceed",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            Object req = p.args[0];
                            Object h = XposedHelpers.callMethod(req, "header", "Authorization");
                            if (h instanceof String && ((String) h).length() > 0) {
                                String s = (String) h;
                                // 宿主里还跑着微信/QQ/微博/华为 AGC 这些 SDK，它们各自的
                                // Authorization（甚至 Bearer xxx）不是我们要的。只认目标是
                                // ninebot 域名的那份 —— 它跟签到走的同一个网关，口径最接近。
                                String host = "";
                                try {
                                    Object url = XposedHelpers.callMethod(req, "url");
                                    if (url != null) {
                                        host = String.valueOf(XposedHelpers.callMethod(url, "host"));
                                    }
                                } catch (Throwable ignore) {
                                }
                                if (host.contains("ninebot")) {
                                    if (!s.equals(gwAuthHeader)) {
                                        gwAuthHeader = s;
                                        log("捕获 gwAuthHeader(host=" + host + ")=" + mask(s));
                                    }
                                }
                                if (!s.equals(authHeader)) {
                                    authHeader = s;
                                    log("捕获 authHeader(host=" + host + ")=" + mask(s));
                                }
                            }
                            if (deviceId == null) {
                                Object d = XposedHelpers.callMethod(req, "header", "deviceId");
                                if (d instanceof String && ((String) d).length() > 0) {
                                    deviceId = (String) d;
                                    log("捕获 deviceId(请求头)=" + deviceId);
                                }
                            }
                        } catch (Throwable t) {
                        }
                        maybeSign();
                    }
                });

        // ---- 护照层自己生成的 Authorization（generateAuthorizationHeaders 返回 Map）----
        hook(lp, "cn.ninebot.lib.passport.account.PassportApiClient", "generateAuthorizationHeaders",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object r = p.getResult();
                            if (r instanceof java.util.Map) {
                                java.util.Map<?, ?> m = (java.util.Map<?, ?>) r;
                                Object v = m.get("Authorization");
                                if (!(v instanceof String)) {
                                    v = m.get("authorization");
                                }
                                if (v instanceof String && ((String) v).length() > 0) {
                                    authHeader = (String) v;
                                    log("捕获 authHeader(generateAuthorizationHeaders)=" + mask(authHeader));
                                }
                            }
                        } catch (Throwable t) {
                        }
                        maybeSign();
                    }
                });

        // ---- app 真实使用的 Authorization（最可靠的一手凭据）----
        hook(lp, "cn.ninebot.lib.passport.account.TokenInterceptor", "intercept",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object chain = p.args[0];
                            Object req = XposedHelpers.callMethod(chain, "request");
                            Object h = XposedHelpers.callMethod(req, "header", "Authorization");
                            if (h instanceof String && ((String) h).length() > 0) {
                                String s = (String) h;
                                if (!s.equals(authHeader)) {
                                    authHeader = s;
                                    log("捕获 authHeader=" + mask(s));
                                }
                            }
                        } catch (Throwable t) {
                        }
                        maybeSign();
                    }
                });

        // ---- H5 JWT 载体 ----
        hook(lp, "cn.ninebot.commonlibs.nbnet.NbHttpClient", "getH5BaseJwtUrl",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (p.getResult() instanceof String) {
                            String s = (String) p.getResult();
                            if (s.length() > 0 && !s.equals(jwtBase)) {
                                jwtBase = s;
                                log("捕获 jwtBase=" + s);
                            }
                        }
                        maybeSign();
                    }
                });
        hook(lp, "cn.ninebot.commonlibs.nbnet.NbH5UrlHelper", "getJwtWholeUrl",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            if (p.args != null && p.args.length > 0 && p.args[0] instanceof String) {
                                log("getJwtWholeUrl 入参 path=" + p.args[0]);
                            }
                        } catch (Throwable t) {
                        }
                        if (p.getResult() instanceof String) {
                            jwtWhole = (String) p.getResult();
                            log("捕获 jwtWhole=" + clip(jwtWhole, 400));
                        }
                        maybeSign();
                    }
                });
        hook(lp, "cn.ninebot.commonlibs.nbnet.NbH5UrlHelper", "getWholeUrl",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (p.getResult() instanceof String) {
                            String s = (String) p.getResult();
                            if (jwtWhole == null && s.length() > 0) {
                                jwtWhole = s;
                                log("捕获 wholeUrl=" + clip(s, 400));
                            }
                        }
                        maybeSign();
                    }
                });

        // ---- H5 JS Bridge：用来发现签到页真正的接口路径（诊断用）----
        hook(lp, "cn.ninebot.support.web.JsInterfaceImpl", "interactiveWithAndroid",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        log("JS->Android: " + clip(str(p.args, 0), 400));
                    }
                });
        hook(lp, "cn.ninebot.support.web.JsInterfaceImpl", "callUnifiedMethod",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        StringBuilder sb = new StringBuilder("callUnifiedMethod");
                        for (int i = 0; i < p.args.length; i++) {
                            sb.append(" a").append(i).append('=').append(clip(str(p.args, i), 200));
                        }
                        log(sb.toString());
                    }
                });

        // ---- WebView 打开的 H5 页面地址 ----
        // 用户点开「签到」页时，这里能直接把那个页面的 URL 打出来。
        // 拿到 URL 就能在电脑上把那个页面的 JS 抓下来读，从而知道它到底调了哪个接口、
        // 怎么解析响应 —— 这是把「抄来的接口」换成「app 自己用的接口」的最短路径。
        // 只记前 15 个不同的 URL（不然每次 H5 跳转都写一行，日志会被刷爆）。
        hook(lp, "android.webkit.WebView", "loadUrl",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        String u = str(p.args, 0);
                        if (u == null || u.length() < 12
                                || u.startsWith("data:") || u.startsWith("about:")
                                || u.startsWith("javascript:") || u.startsWith("blob:")) {
                            return;
                        }
                        webUrl = u;
                        synchronized (seenWebUrls) {
                            if (seenWebUrls.size() < 15 && seenWebUrls.add(u)) {
                                log("loadUrl: " + clip(u, 400));
                            }
                        }
                    }
                });

        // ---- hook 安装汇总 ----
        // 一次真机运行就能看出有没有哪个目标没挂上：九号版本一变/加固一换，
        // 这里会立刻变成 FAIL，而不是让模块静悄悄地什么都不做。
        int okN = 0, failN = 0;
        for (String s : hookLog) {
            if (s.startsWith("OK ")) {
                okN++;
            } else if (s.startsWith("FAIL")) {
                failN++;
            }
        }
        log("hook 安装汇总：成功 " + okN + " 个，失败 " + failN + " 个"
                + (failN == 0 ? "" : "（失败明细见上面的 hook 失败 行）"));
    }

    /**
     * 拿到 Application 上下文，用于 Toast 与写日志文件；
     * 顺便挂一个延迟自检，hook 全部落空时能立刻从日志看出来。
     */
    private void hookApplicationContext(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            XposedHelpers.findAndHookMethod(android.app.Instrumentation.class,
                    "callApplicationOnCreate", Application.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            try {
                                appCtx = (Application) p.args[0];
                            } catch (Throwable t) {
                            }
                            appStarted = true;
                            log("应用 onCreate，模块开始待命");
                            selfCheckLater();
                        }
                    });
            note("Instrumentation#callApplicationOnCreate 已挂");
        } catch (Throwable t) {
            log("hook Instrumentation 失败: " + t);
        }
    }

    /**
     * 形态 B 的关键：**每次「打开 app」都要有机会签到**，而不只是冷启动那一次。
     *
     * 只挂 Instrumentation#callApplicationOnCreate 的话，进程是从冷启动起来的才会触发；
     * 用户从后台切回来（暖启动）时什么都不会发生 —— 那就不是「每次打开 app 自动签到」了。
     * 所以再挂 Activity 的生命周期：每次有页面回到前台就试一次，由 maybeSign() 里的
     * 「当日已签到文件 + 120 秒限速」保证不会重复打接口。
     */
    private void hookLifecycle(final XC_LoadPackage.LoadPackageParam lp) {
        // Activity 回到前台 -> 再武装一次
        try {
            XposedHelpers.findAndHookMethod(android.app.Activity.class, "onResume",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            try {
                                if (p.thisObject != null) {
                                    curActivity = p.thisObject.getClass().getSimpleName();
                                    if (appCtx == null && p.thisObject instanceof android.content.Context) {
                                        appCtx = ((android.content.Context) p.thisObject).getApplicationContext();
                                    }
                                }
                            } catch (Throwable t) {
                            }
                            maybeSign();
                        }
                    });
            note("Activity#onResume 已挂（暖启动触发）");
        } catch (Throwable t) {
            log("hook Activity#onResume 失败: " + t);
        }

        // Application#onCreate：万一 callApplicationOnCreate 没挂上，这里兜住上下文
        try {
            XposedHelpers.findAndHookMethod(android.app.Application.class, "onCreate",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            if (appCtx == null && p.thisObject instanceof Context) {
                                appCtx = (Context) p.thisObject;
                                log("Application#onCreate 兜住上下文");
                            }
                            appStarted = true;
                        }
                    });
            note("Application#onCreate 已挂（上下文兜底）");
        } catch (Throwable t) {
            log("hook Application#onCreate 失败: " + t);
        }
    }

    private void selfCheckLater() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(25000);
                } catch (InterruptedException e) {
                }
                if (token == null && authHeader == null && rnToken == null && passportToken == null) {
                    String pn = procName();
                    log("提示：本进程（" + pn + "）25 秒内未捕获到任何 token。");
                    if (!"cn.ninebot.ninebot".equals(pn)) {
                        log("本进程不是主进程 —— 辅助进程本来就不建网络层、不存 token，"
                                + "出现这行是正常的，可以忽略。");
                    }
                    log("已挂载的 hook 清单：");
                    for (String s : hookLog) {
                        log("   [" + s + "]");
                    }
                    log("可能原因：九号 app 版本变化导致 hook 点偏移，或本次启动尚未初始化网络层。");
                }
            }
        }).start();
    }

    /** 当前进程名（读 /proc/self/cmdline），只为让日志能自证「这条来自哪个进程」 */
    static String procName() {
        FileInputStream in = null;
        try {
            in = new FileInputStream("/proc/self/cmdline");
            byte[] buf = new byte[256];
            int n = in.read(buf);
            if (n <= 0) {
                return "?";
            }
            int end = 0;
            while (end < n && buf[end] != 0) {
                end++;
            }
            return new String(buf, 0, end, "UTF-8");
        } catch (Throwable t) {
            return "?";
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    // =========================================================================
    // 触发签到
    // =========================================================================
    /** 同一进程内两次真正尝试之间的最小间隔：失败后重开 app 会重试，但不会刷接口 */
    static final long RETRY_INTERVAL_MS = 120000L;

    static void maybeSign() {
        // 设置界面存下的配置优先落盘（写成九号那边的 ninebot-sign.conf），
        // 必须在下面任何读配置的动作之前；没保存过就什么都不做。
        syncUiConf();
        // 设置界面里的「自动签到」开关（配置文件的 signEnabled，缺省为开）
        if (!confOn("signEnabled", true)) {
            if (!signOffLogged) {
                signOffLogged = true;
                log("设置里关掉了自动签到，本轮不签");
            }
            return;
        }
        // 不限制进程：九号 app 有多个进程，凭据在哪个进程里初始化不确定。
        // 重复签到请求是无害的（接口幂等），而「因为跑错进程所以啥也不干」是致命的。
        if (deviceId == null || deviceId.length() == 0) {
            return;
        }
        if (token == null && authHeader == null && rnToken == null && passportToken == null) {
            return;
        }
        // 先做便宜的检查，最后才碰文件（onResume 是主线程调过来的）
        if (inFlight.get()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAttemptAt < RETRY_INTERVAL_MS) {
            return;
        }
        if (okToday()) {
            lastAttemptAt = now;
            if (!quietToday) {
                quietToday = true;
                log("今日已签到成功过（ninebot-sign.ok），今天不再请求");
            }
            return;
        }
        if (!inFlight.compareAndSet(false, true)) {
            return;
        }
        lastAttemptAt = now;
        log("凭据已齐，6 秒后开始签到");
        new Thread(new SignTask()).start();
    }

    static class SignTask implements Runnable {
        public void run() {
            try {
                Thread.sleep(6000);
            } catch (InterruptedException e) {
            }
            try {
                doSign();
            } catch (Throwable t) {
                log("签到过程异常: " + t);
                toast("九号签到：异常，详见 LSPosed 日志");
            } finally {
                inFlight.set(false);
            }
        }

        private void doSign() {
            if (okToday()) {
                if (!quietToday) {
                    quietToday = true;
                    log("今日已签到成功过（ninebot-sign.ok），本次不重复请求");
                }
                return;
            }

            String did = deviceId;
            log("================ 开始签到 ================");
            log("deviceId = " + did);
            log("uid      = " + uid);
            log("gwAuthHeader(ninebot 域名)       = " + mask(gwAuthHeader));
            log("authHeader(RealInterceptorChain) = " + mask(authHeader));
            log("passportToken(getAccessToken)    = " + mask(passportToken));
            log("token(原生 setToken)             = " + mask(token));
            log("rnToken(CommonModule)            = " + mask(rnToken));
            log("jwtBase  = " + clip(jwtBase, 300));
            log("jwtWhole = " + clip(jwtWhole, 300));

            // 先查状态：确认「今天就别签了」就收工。
            // 只在响应明确可解析（HTTP 200 且 code==0 且 currentSignStatus==1）时才跳过，
            // 解析不出来就照签不误 —— 宁可多签一次，不可误判漏签。
            // 凭据优先级：真机日志（2026-10-14）证实「原生 setToken 抓到的裸 token」能让 status
            // 返回 code 0，所以它排第一；其余按可能性依次垫后。
            Resp st = http("GET", URL_STATUS + "?t=" + System.currentTimeMillis(), null,
                    firstNonNull(firstNonNull(firstNonNull(token, gwAuthHeader), authHeader),
                            passportToken));
            log("状态查询 HTTP " + st.httpCode + " | " + explain(st.body) + " -> "
                    + clip(st.body, 500));
            if (st.httpCode == 200 && respCode(st.body) == 0) {
                int cs = deepInt(st.body, "currentSignStatus", -1);
                log("状态解析：currentSignStatus=" + cs
                        + " consecutiveDays=" + deepInt(st.body, "consecutiveDays", -1)
                        + " signCardsNum=" + deepInt(st.body, "signCardsNum", -1)
                        + " blindBoxStatus=" + deepInt(st.body, "blindBoxStatus", -1));
                if (cs == 1) {
                    int days = deepInt(st.body, "consecutiveDays", -1);
                    markOkToday();
                    log("状态接口显示今日已签到（连续 " + days + " 天），不再重复请求");
                    toast("九号签到：今日已签到" + (days > 0 ? "，连续 " + days + " 天" : ""));
                    return;
                }
            }

            String json = "{\"deviceId\":\"" + did + "\"}";
            Set<String> cands = candidateTokens();

            if (cands.isEmpty()) {
                log("没有任何可用凭据，放弃");
                toast("九号签到：没抓到凭据");
                return;
            }

            // 真机日志结论（2026-10-14）：同一个裸 token，不带前缀时 status 返 code 0、
            // v2/sign 返 540004「already signed in」；加上 "Bearer " 之后变成 code 1 系统错误。
            // 所以把所有裸 token 排在前面、Bearer 变体垫底：既不浪费请求，也不会让 Bearer 的
            // 失败把真结果盖住。
            List<String> rawList = new ArrayList<String>();
            List<String> bearerList = new ArrayList<String>();
            for (String c : cands) {
                if (c.startsWith("Bearer ") || c.startsWith("bearer ")) {
                    bearerList.add(c);
                } else {
                    rawList.add(c);
                }
            }
            List<String> ordered = new ArrayList<String>();
            ordered.addAll(rawList);
            ordered.addAll(bearerList);
            log("候选 Authorization 共 " + ordered.size() + " 个（裸 " + rawList.size()
                    + " + Bearer " + bearerList.size() + "）：" + candidateSummary(ordered));

            int i = 0;
            for (String cand : ordered) {
                if (i++ >= 20) {
                    log("候选过多，只试前 20 个");
                    break;
                }
                if (i > 1) {
                    // 别把网关当靶子打：两次尝试之间缓一下，避免被限流误判成失败
                    sleepQuiet(350);
                }
                Resp r = http("POST", URL_SIGN_V2, json, cand);
                log("v2 <- " + mask(cand) + " : HTTP " + r.httpCode + " | "
                        + explain(r.body) + " | " + clip(r.body, 400));
                if (respCode(r.body) == 0) {
                    report(true, r.body, cand);
                    return;
                }
                if (isAlreadySigned(r.body)) {
                    // 服务端明说了「今天签过了」：这不是失败，别误报
                    log("服务端判定今日已签到（原文见上），按已签到处理");
                    markOkToday();
                    toast("九号签到：今日已签到");
                    return;
                }
            }

            String first = ordered.get(0);

            // v2 全失败，试老版本端点（老 app 走 v1）
            sleepQuiet(350);
            Resp r1 = http("POST", URL_SIGN_V1, json, first);
            log("v1 <- " + mask(first) + " : HTTP " + r1.httpCode + " | "
                    + explain(r1.body) + " | " + clip(r1.body, 400));
            if (respCode(r1.body) == 0) {
                report(true, r1.body, first);
                return;
            }

            // 还不行，换 H5 后端的网关再来一次（实测该主机同样提供这个接口）
            sleepQuiet(350);
            Resp r2 = http("POST", GW_H5 + "/portal/api/user-sign/v2/sign", json, first);
            log("h5api <- " + mask(first) + " : HTTP " + r2.httpCode + " | "
                    + explain(r2.body) + " | " + clip(r2.body, 400));
            if (respCode(r2.body) == 0) {
                report(true, r2.body, first);
                return;
            }

            report(false, r2.body, first);
        }

        private void report(boolean ok, String body, String used) {
            if (ok) {
                int days = deepInt(body, "consecutiveDays", -1);
                // 奖励读的是签到页自己 JS 用的真字段 data.rewardList[]（一手证据），
                // 早先按第三方脚本猜的 currency/nb/coin… 全是错的，已删除。
                String extra = (days > 0 ? "，连续 " + days + " 天" : "") + rewardSummary(body);
                log("签到成功" + extra + "，使用凭据 " + mask(used));
                markOkToday();
                toast("九号签到成功" + extra);
            } else {
                log("签到失败，未使用凭据 " + mask(used) + " 成功。请把本日志发给开发者。");
                log("失败原因判读：" + explain(body));
                log("（对照：接口路径本身是存在的——已用无效 token 在线上实测过，"
                        + "写错路径会返回 404 Not Found，而真实路径返回 code 1/2 的业务错误）");
                if (body != null && body.startsWith("EXC ")) {
                    log("提示：请求根本没发出去（异常见上）。若是 SSL 相关，说明宿主对网关做了"
                            + "额外信任限制，需要改为复用 app 自己的网络栈。");
                }
                toast("九号签到失败，详见 LSPosed 日志");
            }
        }
    }

    // =========================================================================
    // 候选凭据
    // =========================================================================
    interface Sink {
        void put(String v);
    }

    /** 当前抓到的全部候选凭据（裸 token 与 Bearer 变体都在里面，顺序不保证） */
    static Set<String> candidateTokens() {
        Set<String> out = new LinkedHashSet<String>();
        addTok(out, gwAuthHeader);
        addTok(out, authHeader);
        addTok(out, passportToken);
        addTok(out, rnToken);
        addTok(out, token);
        addJwtCandidates(out, jwtWhole);
        addJwtCandidates(out, jwtBase);
        addJwtCandidates(out, webUrl);
        return out;
    }

    static void addTok(Set<String> out, String t) {
        if (t == null || t.length() < 8) {
            return;
        }
        t = t.trim();
        out.add(t);
        if (t.startsWith("Bearer ") || t.startsWith("bearer ")) {
            out.add(t.substring(7));
        } else {
            out.add("Bearer " + t);
        }
    }

    /** 从带 JWT 的 URL 里把疑似 token 的查询参数抠出来 */
    static void addJwtCandidates(Set<String> out, String url) {
        if (url == null || url.length() < 10) {
            return;
        }
        int q = url.indexOf('?');
        String qs = q >= 0 ? url.substring(q + 1) : url;
        String[] parts = qs.split("&");
        for (int i = 0; i < parts.length; i++) {
            int e = parts[i].indexOf('=');
            if (e <= 0) {
                continue;
            }
            String k = parts[i].substring(0, e).toLowerCase(Locale.US);
            String v = parts[i].substring(e + 1);
            if (v.length() < 20) {
                continue;
            }
            if (k.contains("jwt") || k.contains("token") || k.contains("auth") || looksJwt(v)) {
                addTok(out, v);
            }
        }
    }

    static boolean looksJwt(String v) {
        int d = 0;
        for (int i = 0; i < v.length(); i++) {
            if (v.charAt(i) == '.') {
                d++;
            }
        }
        return d == 2 && v.length() > 40;
    }

    // =========================================================================
    // HTTP
    // =========================================================================
    static class Resp {
        int httpCode;
        String body = "";
    }

    static Resp http(String method, String urlStr, String body, String auth) {
        Resp out = new Resp();
        HttpURLConnection c = null;
        try {
            URL u = new URL(urlStr);
            c = (HttpURLConnection) u.openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            c.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
            c.setRequestProperty("language", "zh");
            c.setRequestProperty("sys_language", "zh-CN");
            c.setRequestProperty("platform", "h5");
            c.setRequestProperty("from_platform_1", "1");
            c.setRequestProperty("Origin", "https://h5-bj.ninebot.com");
            c.setRequestProperty("Referer", "https://h5-bj.ninebot.com/");
            c.setRequestProperty("User-Agent", UA);
            // device_id（下划线）是签到页自己的 JS 用的请求头名，deviceId（驼峰）是第三方
            // 脚本用的。两个都发，谁读都行 —— 见 README「一手证据」一节。
            c.setRequestProperty("device_id", deviceId == null ? "" : deviceId);
            c.setRequestProperty("deviceId", deviceId == null ? "" : deviceId);
            if (uid != null && uid.length() > 0) {
                c.setRequestProperty("uid", uid);
            }
            if (auth != null) {
                c.setRequestProperty("Authorization", auth);
            }
            if (body != null) {
                c.setDoOutput(true);
                byte[] b = body.getBytes("UTF-8");
                c.setFixedLengthStreamingMode(b.length);
                OutputStream os = c.getOutputStream();
                os.write(b);
                os.flush();
                os.close();
            }
            out.httpCode = c.getResponseCode();
            InputStream is = (out.httpCode >= 200 && out.httpCode < 400)
                    ? c.getInputStream() : c.getErrorStream();
            out.body = is == null ? "" : readAll(is);
        } catch (Throwable t) {
            out.httpCode = -1;
            out.body = "EXC " + t;
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignore) {
                }
            }
        }
        return out;
    }

    static String readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        try {
            is.close();
        } catch (Throwable ignore) {
        }
        return new String(bos.toByteArray(), "UTF-8");
    }

    // =========================================================================
    // 响应解析
    // =========================================================================
    static int respCode(String body) {
        try {
            return new JSONObject(body).optInt("code", -999);
        } catch (Throwable t) {
            return -999;
        }
    }

    /**
     * 解读网关响应的失败签名。下面这几条是用**无效 token 直接打线上网关**实测出来的
     * （2026-10，POST/GET 同一个 user-sign 端点 + 一个故意写错的路径做对照）：
     *
     *   {"code":2,"key":"response.params.error"}   带了 Authorization 但结构不被接受 / 缺参数
     *   {"code":1,"key":"response.system.error"}   凭据被服务器拒绝（真的走到了鉴权那一步）
     *   {"status":404,"error":"Not Found",...}     接口路径不存在（对照组的签名）
     *   code == 0                                  成功
     *
     * 关键的一条：**别把 code 2 说成「走得更远」。** 早先一轮用带两个点的假 JWT 做前缀对照，
     * 观察到裸 token 得 code 2、加 "Bearer " 得 code 1，当时解读成「裸 token 进到了参数校验」。
     * 后来用本文件这套代码（probe/HttpProbe.java）拿 probe-invalid-token 复跑，**两种写法都是
     * code 1**，差异复现不出来。而 params.error 更像参数/结构校验没过（通常发生在鉴权之前），
     * 所以那个「更远」的解读很可能一开始就是反的。结论：这个网关认哪种格式无法判定，
     * 模块对每个 token 都同时试裸版和 Bearer 版，谁 code==0 用谁。
     */
    static String explain(String body) {
        if (body == null) {
            return "无响应体";
        }
        if (body.startsWith("EXC ")) {
            return "请求根本没发出去（异常见上）";
        }
        if (body.indexOf("\"status\":404") >= 0) {
            return "接口路径不存在（404）";
        }
        if (respCode(body) == 0) {
            return "成功";
        }
        // 下面两个码是签到页自己的 JS 里写死的分支（一手证据）：
        //   540004 —— 今日已签到（app 自己也是直接 return，当作正常）
        //   54019  —— 会话失效（app 的做法是 location.reload() 重新取 token）
        if (respCode(body) == 540004) {
            return "今日已签到（服务端明确回绝，属正常）";
        }
        if (respCode(body) == 54019) {
            return "会话失效，需要重新登录（当前 token 过期）";
        }
        if (body.indexOf("response.params.error") >= 0) {
            return "Authorization 结构不被接受/缺参数";
        }
        if (body.indexOf("response.system.error") >= 0) {
            return "凭据被服务器拒绝（token 无效或不是这个接口认的格式）";
        }
        return "未知签名，把原文发我";
    }

    static int deepInt(String body, String key, int def) {
        try {
            JSONObject o = new JSONObject(body);
            if (o.has(key)) {
                return o.optInt(key, def);
            }
            JSONObject d = o.optJSONObject("data");
            if (d != null && d.has(key)) {
                return d.optInt(key, def);
            }
        } catch (Throwable t) {
        }
        return def;
    }

    /**
     * 从签到/补签响应里读出真实奖励，拼成一句人话。
     *
     * 字段来自**签到页自己的 JS 代码**（一手证据，不是第三方脚本）：成功响应
     * data.rewardList[] = { rewardId, name, type, rewardType, rewardValue, medalName, medalUrl }
     * rewardType：1=经验值 2=N币(用 rewardValue) 3=勋章(用 medalName) 4=补签卡 5=商城兑换券
     * 签到页的弹窗就是对 rewardList 逐项 switch 显示这几种。
     */
    static String rewardSummary(String body) {
        try {
            JSONObject o = new JSONObject(body);
            JSONObject d = o.optJSONObject("data");
            if (d == null) {
                return "";
            }
            JSONArray arr = d.optJSONArray("rewardList");
            if (arr == null || arr.length() == 0) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = arr.optJSONObject(i);
                if (r == null) {
                    continue;
                }
                int rt = r.optInt("rewardType", -1);
                String name;
                if (rt == 2) {
                    name = r.optInt("rewardValue", 0) + " N币";
                } else if (rt == 1) {
                    name = r.optInt("rewardValue", 0) + " 经验值";
                } else if (rt == 3) {
                    name = r.optString("medalName", "勋章");
                } else if (rt == 4) {
                    name = r.optInt("rewardValue", 0) + " 张补签卡";
                } else if (rt == 5) {
                    name = "商城兑换券";
                } else {
                    name = r.optString("name", "奖励");
                }
                if (sb.length() > 0) {
                    sb.append(" + ");
                }
                sb.append(name);
            }
            return sb.length() > 0 ? "，获得 " + sb : "";
        } catch (Throwable t) {
            return "";
        }
    }

    // =========================================================================
    // 当日去重
    // =========================================================================
    static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    static File okFile() {
        Context c = appCtx;
        if (c == null) {
            return null;
        }
        File dir = c.getExternalFilesDir(null);
        if (dir == null) {
            dir = c.getFilesDir();
        }
        if (dir == null) {
            return null;
        }
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return new File(dir, "ninebot-sign.ok");
    }

    static boolean okToday() {
        try {
            File f = okFile();
            if (f == null || !f.exists()) {
                return false;
            }
            byte[] b = new byte[(int) f.length()];
            InputStream in = new java.io.FileInputStream(f);
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r <= 0) {
                    break;
                }
                off += r;
            }
            in.close();
            return new String(b, 0, off, "UTF-8").trim().equals(today());
        } catch (Throwable t) {
            return false;
        }
    }

    static void markOkToday() {
        try {
            File f = okFile();
            if (f == null) {
                return;
            }
            FileOutputStream fos = new FileOutputStream(f, false);
            fos.write(today().getBytes("UTF-8"));
            fos.close();
        } catch (Throwable t) {
        }
    }

    // =========================================================================
    // 图片诊断（给「自定义主页车辆图片」定位 hook 点用，不影响签到）
    // =========================================================================

    /**
     * 把 app 加载图片的调用记下来，回答一个静态分析答不了的问题：
     * **主页那张电动车图到底是谁加载的、从哪儿来的？**
     *
     * - 原生图片栈是 Glide（RequestBuilder#load 的所有重载）
     * - RN / Drawee 用 Fresco（SimpleDraweeView#setImageURI、ReactImageView#setSource）
     * - 再兜一层 ImageView#setImageResource / setImageBitmap / setImageDrawable：
     *   这两条能直接打出「哪个 view、哪个资源名」，是辨认主页那张图最有力的证据
     *
     * 每条（来源 + 值 + view）只记一次，总量上限 IMG_LOG_MAX，避免刷爆日志。
     * 如果主页那张图是 H5/WebView 里画的，这里什么都看不到 —— 那就说明得换思路。
     */
    private void hookImageDiag(final XC_LoadPackage.LoadPackageParam lp) {
        // 1) Glide：原生图片加载的入口
        try {
            Class<?> rb = XposedHelpers.findClass("com.bumptech.glide.RequestBuilder", lp.classLoader);
            XposedBridge.hookAllMethods(rb, "load", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        if (p.args == null || p.args.length != 1 || !(p.args[0] instanceof String)) {
                            return;
                        }
                        String s = (String) p.args[0];
                        if (!isVehicleImage(s)) {
                            return;
                        }
                        if (!vehImgEnabled()) {
                            img("glide(车辆图·替换未开启)", s, null);
                            return;
                        }
                        if (vehImgPath == null || vehImgPath.length() == 0) {
                            img("glide(车辆图·还没有可用的图)", s, null);
                            return;
                        }
                        File f = new File(vehImgPath);
                        if (!f.exists() || f.length() <= 0L) {
                            img("glide(车辆图·文件不存在 " + vehImgPath + ")", s, null);
                            return;
                        }
                        // 只把字符串换成 file://：参数类型不变（还是 String），Glide 会走本地文件加载
                        p.args[0] = "file://" + vehImgPath;
                        img("glide(车辆图·已替换)", s + "  ->  file://" + vehImgPath, null);
                    } catch (Throwable t) {
                        log("车辆图替换失败: " + t);
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    img("glide", p.args != null && p.args.length > 0 ? p.args[0] : null, null);
                }
            });
            note("ImageDiag: Glide RequestBuilder#load 已挂");
        } catch (Throwable t) {
            log("ImageDiag: hook Glide 失败 " + t);
        }

        // 2) Fresco / Drawee：RN 与部分原生控件用它
        String[] drawee = new String[]{
                "com.facebook.drawee.view.SimpleDraweeView",
                "com.facebook.drawee.view.DraweeView"};
        for (final String cls : drawee) {
            try {
                Class<?> c = XposedHelpers.findClass(cls, lp.classLoader);
                XposedBridge.hookAllMethods(c, "setImageURI", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        img("drawee", p.args != null && p.args.length > 0 ? p.args[0] : null,
                                p.thisObject);
                    }
                });
                note("ImageDiag: " + cls + "#setImageURI 已挂");
            } catch (Throwable t) {
                log("ImageDiag: hook " + cls + " 失败 " + t);
            }
        }

        // 3) RN 的 <Image>：它自己管 Fresco，不走上面的 setImageURI
        try {
            Class<?> rv = XposedHelpers.findClass(
                    "com.facebook.react.views.image.ReactImageView", lp.classLoader);
            XposedBridge.hookAllMethods(rv, "setSource", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    img("rn", p.args != null && p.args.length > 0 ? p.args[0] : null, p.thisObject);
                }
            });
            note("ImageDiag: ReactImageView#setSource 已挂");
        } catch (Throwable t) {
            log("ImageDiag: hook ReactImageView 失败 " + t);
        }

        // 4) ImageView 层：直接打「view 名 + 资源名」
        try {
            XposedBridge.hookAllMethods(ImageView.class, "setImageResource", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    int id = (p.args != null && p.args.length > 0 && p.args[0] instanceof Integer)
                            ? (Integer) p.args[0] : 0;
                    img("setImageResource", resName(id), p.thisObject);
                }
            });
            XposedBridge.hookAllMethods(ImageView.class, "setImageBitmap", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    img("setImageBitmap", p.args != null && p.args.length > 0 ? p.args[0] : null,
                            p.thisObject);
                }
            });
            XposedBridge.hookAllMethods(ImageView.class, "setImageDrawable", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    img("setImageDrawable", p.args != null && p.args.length > 0 ? p.args[0] : null,
                            p.thisObject);
                }
            });
            note("ImageDiag: ImageView#setImageResource/setImageBitmap/setImageDrawable 已挂");
        } catch (Throwable t) {
            log("ImageDiag: hook ImageView 失败 " + t);
        }
    }

    /** 是不是主页那张车型图（Glide 从 device-config 拉的那张） */
    static boolean isVehicleImage(String s) {
        if (s == null || s.indexOf(VEH_IMG_KEY) < 0) {
            return false;
        }
        return s.indexOf("/category/") >= 0
                || s.indexOf(".png") >= 0
                || s.indexOf(".webp") >= 0
                || s.indexOf(".jpg") >= 0;
    }

    /**
     * 读「主页车辆图替换」配置，最多 5 秒重读一次（改完配置不用重启 app）。
     *
     * 配置文件 = app 私有目录下的 `ninebot-sign.conf`：
     *   vehicleImage=1                     开关（1/true/on 为开，其它为关）
     *   vehicleImagePath=/sdcard/…/x.png   图片绝对路径（缺省 = 同目录 vehicle.png）
     * 紧急关闭：同目录建一个名为 `vehicle-image-off` 的文件即可（无需改配置）。
     */
    static boolean vehImgEnabled() {
        long now = System.currentTimeMillis();
        if (now - vehConfAt > 5000L) {
            vehConfAt = now;
            boolean on = false;
            String path = null;
            String stamp = null;
            try {
                // 配置走 conf()（ninebot-sign.conf + 设置界面两条通道叠加）。只读文件是不行的：
                // 真机上 ninebot-sign.conf 根本写不进去（open failed: EACCES），开关永远是「关」——
                // 这就是 2026-10-15 19:42 日志里「车辆图配置：开关=关」的来由。
                Map<String, String> c = conf();
                on = confOn("vehicleImage", false);
                path = c.get("vehicleImagePath");
                stamp = c.get("vehicleImageStamp");
                File dir = dataDir();
                if (dir != null && new File(dir, "vehicle-image-off").exists()) {
                    on = false;   // 紧急关闭：建个同名文件即可，不用改配置
                }
                if (path == null || path.length() == 0) {
                    path = dir == null ? null : new File(dir, "vehicle.png").getAbsolutePath();
                }
            } catch (Throwable t) {
                log("读 vehicle 配置失败: " + t);
            }
            // 相册选的图优先（走内容提供者），其次才是手工路径
            String src = null;
            if (on) {
                src = (stamp != null && stamp.length() > 0) ? vehicleFromProvider(stamp) : null;
                if (src == null) {
                    src = vehicleFromManual(path);
                }
            }
            String key = (stamp == null ? "" : stamp) + "|" + path + "|" + on;
            if (!key.equals(vehSrcPath)) {
                vehSrcPath = key;
                log("车辆图配置：开关=" + (on ? "开" : "关")
                        + "  用图=" + (src == null ? "(没有)" : src));
            }
            vehImgOn = on;
            vehImgPath = src;
        }
        return vehImgOn && vehImgPath != null && vehImgPath.length() > 0;
    }

    /**
     * 相册选的图：从设置界面的内容提供者读回来，落到九号自己的私有目录。
     *
     * <p>文件名里带「戳」，戳变了就是换了图 —— 既是 Glide 的缓存 key（不换名字它会拿旧图，
     * 与 effectiveVehPath 同一个道理），也顺手把上一张的副本删掉。
     */
    static String vehicleFromProvider(String stamp) {
        try {
            Context ctx = appCtx;
            if (ctx == null) {
                return null;
            }
            File dir = ctx.getFilesDir();
            if (dir == null) {
                return null;
            }
            File dst = new File(dir, "vehicle-" + stamp.replace(':', '-').replace('/', '-') + ".png");
            if (dst.exists() && dst.length() > 0L) {
                return dst.getAbsolutePath();
            }
            java.io.InputStream in = ctx.getContentResolver().openInputStream(
                    android.net.Uri.parse("content://com.ninebotsign.lsp.conf/"
                            + ConfProvider.VEHICLE_SEGMENT));
            if (in == null) {
                log("车辆图：设置界面里还没有图（先去设置界面点「从相册选择图片」）");
                return null;
            }
            FileOutputStream out = new FileOutputStream(dst, false);
            byte[] buf = new byte[8192];
            int n;
            long total = 0L;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            out.flush();
            out.close();
            in.close();
            if (total <= 0L) {
                dst.delete();
                return null;
            }
            log("车辆图：从设置界面取到 " + total + " 字节 → " + dst.getName());
            File[] olds = dir.listFiles();
            if (olds != null) {
                for (int i = 0; i < olds.length; i++) {
                    String nm = olds[i].getName();
                    if (nm.startsWith("vehicle-") && nm.endsWith(".png") && !olds[i].equals(dst)) {
                        olds[i].delete();
                    }
                }
            }
            return dst.getAbsolutePath();
        } catch (Throwable t) {
            log("车辆图：从设置界面取图失败 " + t);
            return null;
        }
    }

    /** 手工填的路径：同样复制进九号私有目录并按内容命名（外部路径注入进程多半读不到） */
    static String vehicleFromManual(String src) {
        try {
            Context ctx = appCtx;
            if (ctx == null || src == null || src.length() == 0) {
                return null;
            }
            File s = new File(src);
            if (!s.exists() || s.length() <= 0L) {
                return null;
            }
            File dir = ctx.getFilesDir();
            if (dir == null) {
                return null;
            }
            File dst = new File(dir,
                    "vehicle-manual-" + s.length() + "-" + s.lastModified() + ".png");
            if (dst.exists() && dst.length() > 0L) {
                return dst.getAbsolutePath();
            }
            java.io.FileInputStream fi = new java.io.FileInputStream(s);
            FileOutputStream fo = new FileOutputStream(dst, false);
            byte[] buf = new byte[8192];
            int n;
            while ((n = fi.read(buf)) > 0) {
                fo.write(buf, 0, n);
            }
            fo.flush();
            fo.close();
            fi.close();
            log("车辆图：复制手工图片 → " + dst.getName());
            return dst.getAbsolutePath();
        } catch (Throwable t) {
            log("车辆图：复制手工图片失败 " + t);
            return null;
        }
    }

    /**
     * 把源图复制成一个**按内容命名**的副本，再把副本路径喂给 Glide。
     *
     * 为什么必须这么做：Glide 的内存/磁盘缓存是按 model 算 key 的。源路径固定是 `vehicle.png` 时，
     * 就算你把文件换成第二张图，Glide 仍会命中第一张图的解码结果（现象：换了图还是旧的，开关
     * 关了再开也一样）。换个文件名（长度 + 修改时间）就等于换了 key，它才会重新解码。
     */
    static String effectiveVehPath(String src) {
        try {
            File f = new File(src);
            if (f.length() <= 0L || !f.exists()) {
                return src;
            }
            long stamp = f.length() * 1000003L + f.lastModified();
            File dir = f.getParentFile();
            if (dir == null) {
                return src;
            }
            File out = new File(dir, "vehicle-cache-" + stamp + ".png");
            if (!out.exists() || out.length() <= 0L) {
                copyFile(f, out);
                File[] olds = dir.listFiles();
                if (olds != null) {
                    for (int i = 0; i < olds.length; i++) {
                        String n = olds[i].getName();
                        if (n.startsWith("vehicle-cache-") && !n.equals(out.getName())) {
                            olds[i].delete();
                        }
                    }
                }
                log("车辆图：源 " + f.getName() + "(" + f.length() + "B) → 副本 " + out.getName());
            }
            return out.getAbsolutePath();
        } catch (Throwable t) {
            log("车辆图副本失败: " + t);
            return src;
        }
    }

    static void copyFile(File in, File out) throws Throwable {
        InputStream is = new FileInputStream(in);
        OutputStream os = new FileOutputStream(out);
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) {
            os.write(buf, 0, n);
        }
        os.flush();
        os.close();
        is.close();
    }

    /** app 私有目录（外部 files 优先，和日志同处） */
    static File dataDir() {
        Context c = appCtx;
        if (c == null) {
            return null;
        }
        File d = c.getExternalFilesDir(null);
        if (d == null) {
            d = c.getFilesDir();
        }
        if (d != null && !d.exists()) {
            d.mkdirs();
        }
        return d;
    }

    /** 记一条图片加载；同一条只记一次，总量到顶就停 */
    static void img(String src, Object value, Object view) {
        if (seenImages.size() >= IMG_LOG_MAX) {
            return;
        }
        String v = describeImg(value);
        String vd = viewName(view);
        if (!seenImages.add(src + "|" + v + "|" + vd)) {
            return;
        }
        log("img " + src + " act=" + curActivity + " view=" + vd + " val=" + v);
        if (seenImages.size() == IMG_LOG_MAX) {
            log("img 诊断已达上限 " + IMG_LOG_MAX + " 条，后续不再记录");
        }
    }

    static String describeImg(Object o) {
        try {
            if (o == null) {
                return "null";
            }
            if (o instanceof String) {
                return trunc(String.valueOf(o), 300);
            }
            if (o instanceof android.net.Uri) {
                return "uri:" + trunc(String.valueOf(o), 300);
            }
            if (o instanceof byte[]) {
                return "bytes[" + ((byte[]) o).length + "]";
            }
            if (o instanceof Bitmap) {
                return "bitmap:" + ((Bitmap) o).getWidth() + "x" + ((Bitmap) o).getHeight();
            }
            if (o instanceof Drawable) {
                return "drawable:" + o.getClass().getSimpleName();
            }
            if (o instanceof Integer) {
                return "res:0x" + Integer.toHexString((Integer) o);
            }
            return o.getClass().getSimpleName() + ":" + trunc(String.valueOf(o), 300);
        } catch (Throwable t) {
            return "?";
        }
    }

    static String resName(int id) {
        if (id == 0) {
            return "0";
        }
        Context c = appCtx;
        if (c != null) {
            try {
                return c.getResources().getResourcePackageName(id) + ":drawable/"
                        + c.getResources().getResourceEntryName(id)
                        + "(0x" + Integer.toHexString(id) + ")";
            } catch (Throwable t) {
            }
        }
        return "res:0x" + Integer.toHexString(id);
    }

    static String viewName(Object view) {
        if (!(view instanceof View)) {
            return "-";
        }
        View v = (View) view;
        String cls = v.getClass().getSimpleName();
        if (cls == null || cls.length() == 0) {
            cls = v.getClass().getName();
        }
        int id = v.getId();
        if (id == 0 || id == View.NO_ID) {
            return cls + "#noid";
        }
        String n;
        try {
            n = v.getResources().getResourceEntryName(id);
        } catch (Throwable t) {
            n = "0x" + Integer.toHexString(id);
        }
        return cls + "#" + n;
    }

    static String trunc(String s, int max) {
        if (s == null) {
            return "null";
        }
        String o = s.replace('\n', ' ').replace('\r', ' ');
        return o.length() <= max ? o : o.substring(0, max) + "...";
    }

    // =========================================================================
    // 设置界面（SettingsActivity）→ 九号那边的配置文件
    // =========================================================================
    // 界面把配置写进模块自己的 SharedPreferences（name=PREF）；注入进九号进程后由
    // 这里把它落成 <九号数据目录>/ninebot-sign.conf，之后一切照旧读这个文件。
    // 绕这一圈的原因：Android 11+ 一个应用写不了别的应用的 Android/data，
    // 只有注入进九号进程的代码（就是这里）写得进去。
    static final String PREF = "ninebot_sign";
    /** 带这行表头就表示文件由设置界面接管：界面每次保存都会整份重写 */
    static final String CONF_HEADER = "# 由「九号自动签到」设置界面生成；想手动改配置就先删掉这一行";
    static volatile long uiConfAt = 0L;

    // ---- 读 ninebot-sign.conf（设置界面或手改都在这里）----
    static volatile long confAt = 0L;
    static volatile Map<String, String> confMap = null;
    /** 「设置里关掉了自动签到」只提示一次，避免每次回前台都刷日志 */
    static volatile boolean signOffLogged = false;

    /** 读配置文件的键值（5 秒缓存，读不到就给空表） */
    static Map<String, String> conf() {
        long now = System.currentTimeMillis();
        Map<String, String> cached = confMap;
        if (cached != null && now - confAt <= 5000L) {
            return cached;
        }
        Map<String, String> out = new LinkedHashMap<String, String>();
        // 1) 手改 / 老版本留下的 ninebot-sign.conf（能读到才合并）
        try {
            File dir = dataDir();
            if (dir != null) {
                File f = new File(dir, "ninebot-sign.conf");
                if (f.exists()) {
                    BufferedReader r = new BufferedReader(
                            new InputStreamReader(new FileInputStream(f), "UTF-8"));
                    String ln;
                    while ((ln = r.readLine()) != null) {
                        putLine(out, ln);
                    }
                    r.close();
                }
            }
        } catch (Throwable t) {
            log("读配置失败: " + t);
        }
        // 2) 设置界面盖在上面（优先级更高）。真机 Android 11+ 上 ninebot-sign.conf 常常
        //    写不进去（open failed: EACCES），所以不能只靠文件，直接读进程内能拿到的界面设置。
        Map<String, String> ui = uiConfMap();
        if (ui != null) {
            out.putAll(ui);
        }
        confMap = out;
        confAt = now;
        return out;
    }

    /** 把一行 key=value（或注释/空行）并进 out；null 安全 */
    static void putLine(Map<String, String> out, String ln) {
        ln = ln == null ? "" : ln.trim();
        if (ln.length() == 0 || ln.charAt(0) == '#') {
            return;
        }
        int e = ln.indexOf('=');
        if (e > 0) {
            out.put(ln.substring(0, e).trim(), ln.substring(e + 1).trim());
        }
    }

    /** 配置里的开关：1/true/on 为开，0/false/off 为关，没写就用默认值 */
    static boolean confOn(String key, boolean def) {
        String v = conf().get(key);
        if (v == null || v.length() == 0) {
            return def;
        }
        if ("1".equals(v) || "true".equalsIgnoreCase(v) || "on".equalsIgnoreCase(v)) {
            return true;
        }
        if ("0".equals(v) || "false".equalsIgnoreCase(v) || "off".equalsIgnoreCase(v)) {
            return false;
        }
        return def;
    }

    static boolean uiOn(String v) {
        return ConfText.on(v);
    }

    static String uiNz(String v) {
        return ConfText.nz(v);
    }

    /** 界面的键值对 → 配置文件内容（纯函数，离线可测） */
    /**
     * 配置文件全文。真正的拼装逻辑在 {@link ConfText} 里：设置界面跑在模块自己的进程，
     * 那里没有 Xposed API，碰 SignHook 会 NoClassDefFoundError，所以两边共用纯文本类。
     */
    static String uiConfText(Map<String, String> m) {
        return ConfText.build(m);
    }

    /** 读设置界面写下的 SharedPreferences（LSPosed 的 XSharedPreferences）；没用过界面返回 null */
    static Map<String, String> uiPrefs() {
        try {
            de.robv.android.xposed.XSharedPreferences p =
                    new de.robv.android.xposed.XSharedPreferences("com.ninebotsign.lsp", PREF);
            p.reload();
            if (!"1".equals(p.getString("ui", ""))) {
                return null;
            }
            String[] keys = {"signEnabled", "vehicleImage", "vehicleImagePath",
                    "venergy", "vnitro", "dashFix", "openDash",
                    "showEnergyOff", "showNitro"};
            Map<String, String> m = new java.util.LinkedHashMap<String, String>();
            for (int i = 0; i < keys.length; i++) {
                String v = p.getString(keys[i], "");
                m.put(keys[i], v == null ? "" : v);
            }
            return m;
        } catch (Throwable t) {
            log("设置界面：读取失败 " + t);
            return null;
        }
    }

    /** 把界面设置全文解析成 key=value map（provider 返回的文本） */
    static Map<String, String> parseConfText(String text) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        if (text == null) {
            return out;
        }
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            putLine(out, lines[i]);
        }
        return out;
    }

    /** 界面的键值：优先内容提供者，其次 XSharedPreferences；读不到返回 null */
    static Map<String, String> uiConfMap() {
        String text = providerConfText();
        if (text != null) {
            return parseConfText(text);
        }
        return uiPrefs();
    }

    /** 内容提供者通道：模块 App 里的 ConfProvider 直接把配置全文给过来 */
    static String providerConfText() {
        // Android 11+ 上九号（targetSdk 34）看不到我们模块 App 的包，AMS 会直接拒绝：
        //   IllegalArgumentException: Unknown authority com.ninebotsign.lsp.conf
        // 真机上量过：adb shell 走 content call 拿得到，九号进程里拿不到 —— 这是包可见性
        // 限制（九号没声明 <queries>），改我们的代码绕不过去。失败三次就认，十分钟内不再
        // 试，改用 XSharedPreferences 那条通道（那条是好的）。
        if (System.currentTimeMillis() < provSkipUntil) {
            return null;
        }
        try {
            android.content.Context ctx = appCtx;
            if (ctx == null) {
                return null;
            }
            android.os.Bundle b = ctx.getContentResolver().call(
                    android.net.Uri.parse("content://com.ninebotsign.lsp.conf"), "conf", null, null);
            if (b == null) {
                return null;
            }
            String s = b.getString("conf");
            return (s == null || s.length() == 0) ? null : s;
        } catch (Throwable t) {
            if (++provFails >= 3) {
                provSkipUntil = System.currentTimeMillis() + 600000L;
                log("内容提供者通道被包可见性挡住，改用 XSharedPreferences：" + t);
            } else {
                logUiWarn("设置界面：内容提供者读不到 " + t);
            }
            return null;
        }
    }

    static volatile int provFails = 0;
    static volatile long provSkipUntil = 0L;

    static volatile long uiWarnAt = 0L;

    /** 「读不到界面设置」这种话不要每 5 秒刷一遍 */
    static void logUiWarn(String s) {
        long now = System.currentTimeMillis();
        if (now - uiWarnAt < 60000L) {
            return;
        }
        uiWarnAt = now;
        log(s);
    }

    /** 每 5 秒最多一次：把界面设置落成 ninebot-sign.conf（内容没变就不写） */
    static void syncUiConf() {
        try {
            long now = System.currentTimeMillis();
            if (now - uiConfAt < 5000L) {
                return;
            }
            uiConfAt = now;
            Map<String, String> m = uiPrefs();
            String text = m == null ? null : uiConfText(m);
            boolean viaProvider = false;
            if (text == null) {
                text = providerConfText();
                viaProvider = text != null;
                if (text == null) {
                    logUiWarn("设置界面：两条通道都没读到界面设置（SharedPreferences 与内容提供者），配置保持原样");
                    return;
                }
            }
            File dir = dataDir();
            if (dir == null) {
                return;
            }
            File f = new File(dir, "ninebot-sign.conf");
            if (text.equals(uiReadText(f))) {
                return;
            }
            // 老版本或手动留下来的 ninebot-sign.conf 可能是 root:root 644（真机上就是，
            // 所以每次覆盖都 EACCES）。目录是九号自己的，删掉重建即可。
            if (f.exists() && !f.canWrite()) {
                boolean gone = f.delete();
                log("配置：旧的 ninebot-sign.conf 不可写（" + (gone ? "已删除重建" : "删不掉，仍试覆盖") + "）");
            }
            FileOutputStream fos = new FileOutputStream(f, false);
            fos.write(text.getBytes("UTF-8"));
            fos.close();
            vehConfAt = 0L;
            confAt = 0L;
            log("设置界面：已写入 ninebot-sign.conf（" + text.length() + " 字节，来源="
                    + (viaProvider ? "内容提供者" : "SharedPreferences")
                    + (text.contains("signEnabled=0") ? "，签到=关" : "，签到=开")
                    + (text.contains("vehicleImage=1") ? "，车图=开" : "，车图=关")
                    + (text.contains("venergy=") ? "，动能回收=" + conf().get("venergy") : "") + "）");
        } catch (Throwable t) {
            logUiWarn("设置界面：同步失败 " + t);
        }
    }

    static String uiReadText(File f) {
        try {
            if (f == null || !f.exists()) {
                return null;
            }
            byte[] b = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r <= 0) {
                    break;
                }
                off += r;
            }
            in.close();
            return new String(b, 0, off, "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    /** 取 JSON 里某个字符串字段（不依赖 org.json，方便在 PC 上用真源码跑探针） */
    static String jsonStr(String body, String key) {
        if (body == null) {
            return null;
        }
        String needle = "\"" + key + "\"";
        int at = body.indexOf(needle);
        while (at >= 0) {
            int c = body.indexOf(':', at + needle.length());
            if (c < 0) {
                return null;
            }
            int i = c + 1;
            while (i < body.length() && Character.isWhitespace(body.charAt(i))) {
                i++;
            }
            if (i < body.length() && body.charAt(i) == '"') {
                StringBuilder sb = new StringBuilder();
                int j = i + 1;
                while (j < body.length()) {
                    char ch = body.charAt(j);
                    if (ch == '\\' && j + 1 < body.length()) {
                        char n = body.charAt(j + 1);
                        if (n == 'n') {
                            sb.append('\n');
                        } else if (n == 't') {
                            sb.append('\t');
                        } else if (n == 'r') {
                            sb.append('\r');
                        } else {
                            sb.append(n);
                        }
                        j += 2;
                        continue;
                    }
                    if (ch == '"') {
                        return sb.toString();
                    }
                    sb.append(ch);
                    j++;
                }
                return null;
            }
            at = body.indexOf(needle, at + needle.length());
        }
        return null;
    }

    /** 取 JSON 里某个整数字段（同样不依赖 org.json） */
    static int jsonInt(String body, String key, int def) {
        if (body == null) {
            return def;
        }
        String needle = "\"" + key + "\"";
        int at = body.indexOf(needle);
        while (at >= 0) {
            int c = body.indexOf(':', at + needle.length());
            if (c < 0) {
                return def;
            }
            int i = c + 1;
            while (i < body.length() && Character.isWhitespace(body.charAt(i))) {
                i++;
            }
            int s = i;
            if (i < body.length() && (body.charAt(i) == '-' || body.charAt(i) == '+')) {
                i++;
            }
            int d = i;
            while (d < body.length() && Character.isDigit(body.charAt(d))) {
                d++;
            }
            if (d > i) {
                try {
                    return Integer.parseInt(body.substring(s, d));
                } catch (Throwable t) {
                    return def;
                }
            }
            at = body.indexOf(needle, at + needle.length());
        }
        return def;
    }

    // =========================================================================
    // hook 工具
    // =========================================================================
    static void hook(XC_LoadPackage.LoadPackageParam lp, String cls, String method,
                     XC_MethodHook cb) {
        try {
            Class<?> c = XposedHelpers.findClass(cls, lp.classLoader);
            XposedBridge.hookAllMethods(c, method, cb);
            hookLog.add("OK   " + cls + "#" + method);
            log("hook 成功 " + cls + "#" + method);
        } catch (Throwable t) {
            hookLog.add("FAIL " + cls + "#" + method + " -> " + t);
            log("hook 失败 " + cls + "#" + method + " -> " + t);
        }
    }

    // =========================================================================
    // 云配置抄写（2026-10-15 加）
    // 九号的页面/命令/功能配置是云端按车型下发的 .nb 文件，内容是**加密**的（base64 密文，
    // 见 /sdcard/.../files/dyncfg 里抄出来的 code/*.nb）。只有 App 自己解得了，所以换个位置下手：
    // App 解密之后要用 Gson 把 JSON 解析成模型，这里盯 Gson#fromJson 的**入参字符串**，
    // 命中「页面配置 / 命令表 / 功能表」就整段抄到外部目录 dyncfg_out/，adb 直接 pull。
    // 顺带记一条 DynamicConfigManager#decryptNbFile 的请求日志（哪个页面在解密）。
    // =========================================================================
    static int cfgDumpCount = 0;

    private void hookConfigDump(final XC_LoadPackage.LoadPackageParam lp) {
        hook(lp, "com.google.gson.Gson", "fromJson",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object a0 = p.args != null && p.args.length > 0 ? p.args[0] : null;
                            if (!(a0 instanceof String)) {
                                return;
                            }
                            String s = (String) a0;
                            if (s.length() < 200) {
                                return;
                            }
                            if (s.indexOf("device_ui") < 0 && s.indexOf("commandList") < 0
                                    && s.indexOf("GearEnergy") < 0 && s.indexOf("energy") < 0
                                    && s.indexOf("items") < 0 && s.indexOf("features") < 0) {
                                return;
                            }
                            String cls = p.args.length > 1 && p.args[1] != null
                                    ? String.valueOf(p.args[1]) : "?";
                            dumpCfgText("gson_" + cls, s);
                        } catch (Throwable t) {
                        }
                    }
                });
        hook(lp, "cn.ninebot.library.bluetooth.dynamic.DynamicConfigManager", "decryptNbFile",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            Object a0 = p.args != null && p.args.length > 0 ? p.args[0] : null;
                            String nm = p.args != null && p.args.length > 1 ? String.valueOf(p.args[1]) : "?";
                            String info = "?";
                            int alen = -1;
                            if (a0 instanceof String) {
                                String s0 = (String) a0;
                                alen = s0.length();
                                info = "String(" + alen + ") " + s0.substring(0, Math.min(30, alen));
                            } else if (a0 instanceof byte[]) {
                                byte[] b0 = (byte[]) a0;
                                alen = b0.length;
                                info = "byte[" + alen + "]";
                                try {
                                    info += " " + new String(b0, 0, Math.min(30, alen), "UTF-8");
                                } catch (Throwable t2) {
                                }
                            } else if (a0 != null) {
                                info = a0.getClass().getName();
                            }
                            // 只记可能和设置页/仪表盘有关的那几次，别被 15 种语言的 strings 刷屏
                            if (alen > 20000 || nm.toLowerCase().contains("setting")) {
                                log("动态配置：要解密 name=" + nm + " args=" + info);
                            }
                        } catch (Throwable t) {
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object r = p.getResult();
                            if (r instanceof String) {
                                String s = (String) r;
                                if (s.length() > 20000) {
                                    log("动态配置：解密结果 String(" + s.length() + ") 含氮气="
                                            + s.contains("string.nitro_speed") + " 含关闭="
                                            + s.contains("setting_tap_lock_state_off") + " 开头="
                                            + s.substring(0, Math.min(40, s.length())));
                                }
                            } else if (r instanceof byte[]) {
                                byte[] b = (byte[]) r;
                                if (b.length > 20000) {
                                    String s = new String(b, "UTF-8");
                                    log("动态配置：解密结果 byte[" + b.length + "] 含氮气="
                                            + s.contains("string.nitro_speed") + " 含关闭="
                                            + s.contains("setting_tap_lock_state_off"));
                                }
                            }
                        } catch (Throwable t) {
                        }
                    }
                });
        // v2.11（2026-10-16）：页面内容不再赌「密文 + 目标机型 IV」。
        // 九号 *.nb 的 AES key 通用，但 **IV 每份云端车型包都不一样**：把为 A 车型加的密文投给 B 车型，
        // App 用本机 IV 解出来只是第一个分组坏掉的垃圾（首字节正好是引号），于是 Gson 报
        // 「配置文件加载失败(Expected BEGIN_OBJECT but was STRING at line 1 column 1 path $)」，
        // 仪表页则一片空白。既然 App 的 loadConfig 本来就有「解密失败就把读到的内容当明文」的回退，
        // 那就把 decrypt 这一环按掉：我们投的是明文 JSON，App 直接用它。
        // （loadConfig 里调用点：cn.ninebot.library.bluetooth.dynamic.utils.UtilsKt.decrypt(String,String,String)）
        hook(lp, "cn.ninebot.library.bluetooth.dynamic.utils.UtilsKt", "decrypt",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            if (!dashFixOn()) {
                                return;
                            }
                            Object a0 = p.args != null && p.args.length > 0 ? p.args[0] : null;
                            if (!(a0 instanceof String)) {
                                return;
                            }
                            String c = ((String) a0).trim();
                            // 真密文是单行 base64（不会以 { 开头）；以 { 开头就说明这是我们放的明文页面
                            if (!c.startsWith("{")) {
                                return;
                            }
                            p.setResult(null);
                            log("仪表修复：页面是明文，让九号走「解密失败当明文」那条路（" + c.length() + " 字符）");
                        } catch (Throwable t) {
                        }
                    }
                });
    }

    static void dumpCfgText(String tag, String text) {
        try {
            Context c = appCtx;
            if (c == null || cfgDumpCount > 400) {
                return;
            }
            cfgDumpCount++;
            File dir = new File(c.getExternalFilesDir(null), "dyncfg_out");
            dir.mkdirs();
            String safe = tag.replaceAll("[^A-Za-z0-9_.$-]", "_");
            if (safe.length() > 90) {
                safe = safe.substring(safe.length() - 90);
            }
            File f = new File(dir, cfgDumpCount + "_" + safe + ".txt");
            java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
            out.write(text.getBytes("UTF-8"));
            out.close();
            log("动态配置：抄出 " + f.getName() + " " + text.length() + " 字符");
        } catch (Throwable t) {
            log("动态配置：抄出失败 " + t);
        }
    }

    // =========================================================================
    // 车控命令诊断（2026-10-15 加）
    // 背景：九号的命令表是云端按车型下发的 JSON（APK 里没有编译期命令号，见 _ninebot\vehicle_cmds.md），
    // 所以「限速 / 定速巡航 / 校准 / 电池」实际的 cmd+index 只能在运行时看。这里记三件事：
    //   ① DynamicCommandFactory.getCommandConfig(name) —— 名字 → s_cmd/s_index/s_data/r_cmd/r_index（每名字一次）
    //   ② CommandExecutorImpl.execute(Command)        —— 真正下发的 cmd/index/target/data
    //   ③ NbBluetoothDevice.onCharacteristicChanged    —— 原始上行帧
    // 三个 hook 全部走 log()（同时进文件与 logcat）；同一条命令只记一次，总条数封顶 CMD_LOG_MAX。
    // 这几个类只存在于九号 App 里，找不到就只记一行失败、不影响别的功能。
    // =========================================================================
    static final java.util.Set<String> cmdNames = new java.util.LinkedHashSet<String>();
    static final java.util.Set<String> cmdFrames = new java.util.LinkedHashSet<String>();
    static int cmdLogCount = 0;
    static final int CMD_LOG_MAX = 600;

    private void hookVehicleCmds(final XC_LoadPackage.LoadPackageParam lp) {
        hostCl = lp.classLoader;   // 拿宿主的类（模块自己的 Class.forName 看不到九号的类）
        // ① 名字 → 命令号
        hook(lp, "cn.ninebot.library.bluetooth.dynamic.DynamicCommandFactory", "getCommandConfig",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            Object cfg = p.getResult();
                            if (cfg == null || p.args == null || p.args.length == 0) {
                                return;
                            }
                            String name = String.valueOf(p.args[0]);
                            if (!cmdNames.add(name) || cmdNames.size() > 200) {
                                return;
                            }
                            log("车控：命令表 name=" + name
                                    + " s_cmd=" + fieldInt(cfg, "s_cmd")
                                    + " s_index=" + fieldInt(cfg, "s_index")
                                    + " s_data=" + fieldStr(cfg, "s_data")
                                    + " r_cmd=" + fieldInt(cfg, "r_cmd")
                                    + " r_index=" + fieldInt(cfg, "r_index")
                                    + " key=" + fieldStr(cfg, "dataValueKey")
                                    + " module=" + fieldStr(cfg, "module")
                                    + " retry=" + fieldInt(cfg, "retryTimes")
                                    + " timeout=" + fieldInt(cfg, "timeout"));
                            // 只要有任意一页问过一次命令，就把整张表倒出来（不用一页页点着找）
                            dumpCommandMapOnce(p.thisObject);
                        } catch (Throwable t) {
                        }
                    }
                });

        // ② 下发
        hook(lp, "cn.ninebot.library.nbbluetooth.command.CommandExecutorImpl", "execute",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            if (p.args != null && p.args.length > 0) {
                                cmdDump("发送", p.args[0]);
                            }
                        } catch (Throwable t) {
                        }
                    }
                });

        // ③ 上行
        hook(lp, "cn.ninebot.library.nbbluetooth.NbBluetoothDevice", "onCharacteristicChanged",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            if (p.args == null || p.args.length == 0 || p.args[0] == null) {
                                return;
                            }
                            Object v = XposedHelpers.callMethod(p.args[0], "getValue");
                            if (v instanceof byte[]) {
                                cmdFrame("上行", (byte[]) v);
                            }
                        } catch (Throwable t) {
                        }
                    }
                });

        // ④ UI 功能 → 命令名：命令名本身来自云端表，所以「哪个页面发了哪个名字」对任何机型都通用。
        //    注意包名是 ...dynamic.viewHolder.BtDynamicViewHolder（不是 ...dynamic.BtDynamicViewHolder）。
        hook(lp, "cn.ninebot.library.bluetooth.dynamic.viewHolder.BtDynamicViewHolder", "sendCommand",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        dumpNameArgs("功能发命令", p.args);
                    }
                });
        hook(lp, "cn.ninebot.library.bluetooth.dynamic.viewHolder.BtDynamicViewHolder", "sendCommandImpl",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        dumpNameArgs("功能发命令 impl", p.args);
                    }
                });

        // ⑤ 建命令（名字 + 载荷）
        hook(lp, "cn.ninebot.library.bluetooth.dynamic.DynamicCommandFactory", "createCommand",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        dumpNameArgs("建命令", p.args);
                    }
                });

        // ⑥ 这次握手走哪一代协议（回答「这台车是 Protocol1/2/3 还是 Encryption2/3」，按机型分代）
        hook(lp, "cn.ninebot.library.bluetooth.dynamic.DynamicDevice", "createPreparatoryProcessor",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            if (p.getResult() != null && !protoLogged) {
                                protoLogged = true;
                                log("车控：本次握手处理器=" + p.getResult().getClass().getName());
                            }
                        } catch (Throwable t) {
                        }
                    }
                });

        // 顺带把云下发的动态配置（files/dynamic_config_new 里的 JSON）导到外部目录，
        // 「动能回收」这类设置项的取值列表、以及还有哪些功能，都写在这份配置里；adb 直接 pull 出来看。
        // 2026-10-16：这套排查用的导出/全盘扫描挺重（一次要抄十几 MB），改成配置里写 diag=1 才跑，
        // 免得平时每次开 App 都扫一遍。
        try {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(9000L);
                    } catch (Throwable t) {
                    }
                    if (!confOn("diag", false)) {
                        return;
                    }
                    dumpDynamicConfigOnce();
                    needleHuntOnce();
                }
            }).start();
        } catch (Throwable t) {
        }

        // 车控发送的应急通道（配置里写 vcmd/venergy 就能发命令，先验证链路再上界面）
        try {
            startVehicleCmdWatch();
        } catch (Throwable t) {
        }
    }

    static boolean dynCfgDumped = false;

    static void dumpDynamicConfigOnce() {
        if (dynCfgDumped) {
            return;
        }
        dynCfgDumped = true;
        try {
            Context c = appCtx;
            if (c == null) {
                log("动态配置：上下文还没好，跳过");
                return;
            }
            File src = new File(c.getFilesDir(), "dynamic_config_new");
            File dst = new File(c.getExternalFilesDir(null), "dyncfg");
            int[] cnt = new int[] { 0 };
            long[] bytes = new long[] { 0 };
            File root = c.getFilesDir().getParentFile();
            log("动态配置：扫描 " + root);
            copyTree(src, dst, 0, cnt, bytes);
            copyTree(new File(root, "shared_prefs"), new File(dst, "_shared_prefs"), 0, cnt, bytes);
            copyTree(new File(root, "databases"), new File(dst, "_databases"), 0, cnt, bytes);
            copyTree(c.getFilesDir(), new File(dst, "_files"), 0, cnt, bytes);
            copyTree(new File(root, "cache"), new File(dst, "_cache"), 0, cnt, bytes);
            log("动态配置：已导出 " + cnt[0] + " 个文件 / " + bytes[0] + " 字节 → " + dst);
            // 诊断（2026-10-16）：九号换了 payload 后仍旧解析旧页面，怀疑它在别处缓存了**解密后的文本**。
            // 把 dynamic_config_new 与 cache/ 的文件明细打进日志，找出那份缓存。
            StringBuilder sb = new StringBuilder();
            listTree(new File(c.getFilesDir(), "dynamic_config_new"), 0, sb);
            listTree(new File(root, "cache"), 0, sb);
            String s = sb.toString();
            log("动态配置：明细共 " + s.length() + " 字符");
            for (int i = 0; i < s.length(); i += 900) {
                log("动态配置：明细 " + s.substring(i, Math.min(s.length(), i + 900)));
            }
        } catch (Throwable t) {
            log("动态配置：导出失败 " + t);
        }
    }

    static boolean needleHunted = false;

    /**
     * 诊断（2026-10-16）：九号换了 payload 后仍旧解析旧页面 —— 全盘找「关闭」那句 JSON，
     * 定位它到底从哪个文件读的设置页文本（v2 变体里没有这句话，命中处就是真凶）。
     */
    static void needleHuntOnce() {
        if (needleHunted) {
            return;
        }
        needleHunted = true;
        try {
            Context c = appCtx;
            if (c == null) {
                return;
            }
            String[] needles = { "setting_tap_lock_state_off", "string.nitro_speed" };
            int[] hits = new int[] { 0 };
            long[] scanned = new long[] { 0 };
            log("查找缓存：扫描 " + c.getDataDir());
            needleWalk(c.getDataDir(), needles, hits, scanned, 0);
            File ext = c.getExternalFilesDir(null);
            if (ext != null) {
                needleWalk(ext, needles, hits, scanned, 0);
            }
            log("查找缓存：扫了 " + scanned[0] + " 字节，命中 " + hits[0] + " 个文件");
            File zip = new File(new File(c.getFilesDir(), "dynamic_config_new"), "14101.zip");
            if (zip.isFile()) {
                File out = new File(new File(c.getExternalFilesDir(null), "dyncfg"), "14101.zip");
                copyFile(zip, out);
                log("查找缓存：14101.zip " + zip.length() + "B → "
                        + (out.isFile() ? out.length() : -1) + "B");
            }
        } catch (Throwable t) {
            log("查找缓存：出错 " + t);
        }
    }

    static void needleWalk(File dir, String[] needles, int[] hits, long[] scanned, int depth) {
        if (dir == null || !dir.exists() || depth > 8 || scanned[0] > 80L * 1024 * 1024) {
            return;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return;
        }
        for (int i = 0; i < kids.length; i++) {
            File f = kids[i];
            if (f.isDirectory()) {
                needleWalk(f, needles, hits, scanned, depth + 1);
                continue;
            }
            long len = f.length();
            if (len <= 0 || len > 3L * 1024 * 1024) {
                continue;
            }
            String n = f.getName().toLowerCase();
            if (n.endsWith(".so") || n.endsWith(".dex") || n.endsWith(".mp4") || n.endsWith(".ttf")
                    || n.endsWith(".apk") || n.endsWith(".mp3") || n.endsWith(".ogg") || n.endsWith(".zip")) {
                continue;
            }
            try {
                byte[] buf = new byte[(int) len];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                int off = 0;
                while (off < buf.length) {
                    int r = in.read(buf, off, buf.length - off);
                    if (r <= 0) {
                        break;
                    }
                    off += r;
                }
                in.close();
                scanned[0] += len;
                String s = new String(buf, 0, off, "UTF-8");
                for (int k = 0; k < needles.length; k++) {
                    int at = s.indexOf(needles[k]);
                    if (at >= 0) {
                        hits[0]++;
                        log("查找缓存：命中 " + f.getAbsolutePath() + " " + len + "B 第 " + at
                                + " 字节起 = " + needles[k]);
                        break;
                    }
                }
            } catch (Throwable t) {
            }
        }
    }

    static int dynCfgLogs = 0;

    /** 诊断用：把一棵目录树的「路径 大小」拼成一行，供日志排查 */ 
    static void listTree(File dir, int depth, StringBuilder sb) {
        if (dir == null || !dir.exists() || depth > 4) {
            return;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return;
        }
        for (int i = 0; i < kids.length; i++) {
            File f = kids[i];
            if (f.isDirectory()) {
                sb.append(f.getName()).append("/ ");
                listTree(f, depth + 1, sb);
            } else {
                sb.append(f.getName()).append(':').append(f.length()).append(' ');
            }
        }
    }

    static void copyTree(File src, File dst, int depth, int[] cnt, long[] bytes) {
        if (src == null || !src.exists() || depth > 3) {
            return;
        }
        if (src.isDirectory()) {
            File[] kids = src.listFiles();
            if (kids == null) {
                return;
            }
            for (int i = 0; i < kids.length; i++) {
                copyTree(kids[i], new File(dst, kids[i].getName()), depth + 1, cnt, bytes);
            }
            return;
        }
        long len = src.length();
        if (dynCfgLogs < 90) {
            dynCfgLogs++;
            log("动态配置：文件 " + src.getAbsolutePath() + " " + len + "B");
        }
        if (len <= 0 || len > 1024L * 1024L || bytes[0] > 24L * 1024 * 1024) {
            return;
        }
        String n = src.getName().toLowerCase();
        if (n.endsWith(".log") || n.endsWith(".mp4") || n.endsWith(".apk") || n.endsWith(".so")
                || n.endsWith(".dex") || n.endsWith(".ttf") || n.endsWith(".mp3")) {
            return;
        }
        try {
            if (dst.getParentFile() != null) {
                dst.getParentFile().mkdirs();
            }
            java.io.FileInputStream in = new java.io.FileInputStream(src);
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
            }
            in.close();
            out.close();
            cnt[0]++;
            bytes[0] += len;
        } catch (Throwable t) {
        }
    }

    static boolean protoLogged = false;
    static boolean cmdMapDumped = false;

    // 整表倒出来：DynamicCommandFactory 的私有实例字段 commandConfigMap 就是云端下发的那张全表，
    // 拿到实例（getCommandConfig 的 thisObject）后反射遍历一次即可，无需一页页点着找功能。
    static void dumpCommandMapOnce(Object factory) {
        if (cmdMapDumped || factory == null) {
            return;
        }
        cmdMapDumped = true;
        try {
            Object map = XposedHelpers.getObjectField(factory, "commandConfigMap");
            if (!(map instanceof java.util.Map)) {
                log("车控：整表 dump 失败，字段=" + (map == null ? "null" : map.getClass().getName()));
                return;
            }
            java.util.Map<?, ?> m = (java.util.Map<?, ?>) map;
            log("车控：整表 dump 开始 条目=" + m.size());
            int n = 0;
            for (java.util.Map.Entry<?, ?> e : m.entrySet()) {
                if (n++ > 700) {
                    log("车控：整表 dump 截断到 700 条");
                    break;
                }
                Object cfg = e.getValue();
                log("车控：整表 name=" + e.getKey()
                        + " s_cmd=" + fieldInt(cfg, "s_cmd")
                        + " s_index=" + fieldInt(cfg, "s_index")
                        + " s_data=" + fieldStr(cfg, "s_data")
                        + " r_cmd=" + fieldInt(cfg, "r_cmd")
                        + " r_index=" + fieldInt(cfg, "r_index")
                        + " key=" + fieldStr(cfg, "dataValueKey")
                        + " module=" + fieldStr(cfg, "module"));
            }
            log("车控：整表 dump 结束");
        } catch (Throwable t) {
            log("车控：整表 dump 异常 " + t);
        }
    }

    static void dumpNameArgs(String tag, Object[] args) {
        if (args == null || args.length == 0) {
            return;
        }
        try {
            Object a0 = args[0];
            Object a1 = args.length > 1 ? args[1] : null;
            String name = a0 == null ? "null" : String.valueOf(a0);
            String val;
            if (a1 instanceof byte[]) {
                val = "bytes[" + ((byte[]) a1).length + "] " + hex((byte[]) a1);
            } else {
                val = a1 == null ? "null"
                        : (String.valueOf(a1) + " (" + a1.getClass().getName() + ")");
            }
            String key = tag + "/" + name + "/" + val;
            if (!cmdFrames.add(key)) {
                return;
            }
            if (cmdLogCount++ > CMD_LOG_MAX) {
                return;
            }
            log("车控：" + tag + " name=" + name + " val=" + val);
        } catch (Throwable t) {
        }
    }

    static void cmdDump(String tag, Object cmd) {
        if (cmd == null) {
            return;
        }
        try {
            int c = XposedHelpers.getByteField(cmd, "cmd") & 0xFF;
            Object idx = null;
            Object si = XposedHelpers.getObjectField(cmd, "startIndex");
            if (si != null) {
                try {
                    idx = XposedHelpers.callMethod(si, "id");
                } catch (Throwable t) {
                }
                if (idx == null) {
                    try {
                        idx = XposedHelpers.callMethod(si, "index");
                    } catch (Throwable t) {
                    }
                }
            }
            if (idx == null) {
                try {
                    idx = XposedHelpers.getObjectField(cmd, "indexValue");
                } catch (Throwable t) {
                }
            }
            Object tgt = null;
            try {
                tgt = XposedHelpers.getObjectField(cmd, "targetId");
            } catch (Throwable t) {
            }
            byte[] data = null;
            try {
                data = (byte[]) XposedHelpers.getObjectField(cmd, "data");
            } catch (Throwable t) {
            }
            String key = "c/" + c + "/" + idx + "/" + hex(data);
            if (!cmdFrames.add(key)) {
                return;
            }
            if (cmdLogCount++ > CMD_LOG_MAX) {
                return;
            }
            log("车控：" + tag + " cmd=0x" + Integer.toHexString(c)
                    + " index=" + idx
                    + " target=" + tgt
                    + " len=" + (data == null ? 0 : data.length)
                    + " data=" + hex(data));
        } catch (Throwable t) {
            log("车控：解析 Command 失败 " + t);
        }
    }

    static void cmdFrame(String tag, byte[] v) {
        if (v == null || v.length == 0) {
            return;
        }
        if (!cmdFrames.add("f/" + hex(v))) {
            return;
        }
        if (cmdLogCount++ > CMD_LOG_MAX) {
            return;
        }
        log("车控：" + tag + " " + v.length + "B " + hex(v));
    }

    static String hex(byte[] b) {
        if (b == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(b.length * 3);
        int n = Math.min(b.length, 64);
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            int x = b[i] & 0xFF;
            if (x < 16) {
                sb.append('0');
            }
            sb.append(Integer.toHexString(x));
        }
        if (b.length > n) {
            sb.append(" …(共").append(b.length).append("B)");
        }
        return sb.toString();
    }

    static int fieldInt(Object o, String f) {
        try {
            return XposedHelpers.getIntField(o, f);
        } catch (Throwable t) {
        }
        try {
            return XposedHelpers.getByteField(o, f) & 0xFF;
        } catch (Throwable t) {
        }
        try {
            Object v = XposedHelpers.getObjectField(o, f);
            return v == null ? -1 : Integer.parseInt(String.valueOf(v));
        } catch (Throwable t) {
            return -1;
        }
    }

    static String fieldStr(Object o, String f) {
        try {
            Object v = XposedHelpers.getObjectField(o, f);
            return v == null ? "null" : String.valueOf(v);
        } catch (Throwable t) {
            return "-";
        }
    }

    static class Arg0Saver extends XC_MethodHook {
        private final Sink sink;
        private final String name;

        Arg0Saver(Sink s, String n) {
            this.sink = s;
            this.name = n;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam p) {
            try {
                if (p.args != null && p.args.length > 0 && p.args[0] instanceof String) {
                    String v = (String) p.args[0];
                    sink.put(v);
                    log("捕获 " + name + "=" + mask(v));
                }
            } catch (Throwable t) {
            }
            maybeSign();
        }
    }

    // =========================================================================
    // 车控命令直发（2026-10-15 22:3x）：让模块能真正往车上发命令
    // 走九号自己的发送链路（见 _ninebot/send_api.md，静态分析 + 字节码验证）：
    //   DynamicConfigManager.Companion.getInstance() → connectedDeviceList.get(0)
    //   → DynamicDevice#sendCommand(String, byte[], boolean, Function1)
    // Function1 用动态代理塞自己的回调，把车上回来的值打进日志。
    // =========================================================================
    private static java.lang.reflect.Method mDevSendBytes;
    private static java.lang.Class<?> clsFunction1;
    private static boolean vcmdWatchStarted;
    /** 宿主的 ClassLoader：模块自己的 Class.forName 看不见九号的类，必须用它 */
    static ClassLoader hostCl;

    static Class<?> hostClass(String name) throws ClassNotFoundException {
        ClassLoader cl = hostCl;
        if (cl == null) {
            throw new ClassNotFoundException(name + "（宿主 ClassLoader 还没拿到）");
        }
        return Class.forName(name, false, cl);
    }

    /** 当前已连接的车（DynamicDevice 实例）；没连上返回 null */
    static Object connectedVehicle() {
        try {
            Class<?> c = hostClass("cn.ninebot.library.bluetooth.dynamic.DynamicConfigManager");
            Object companion = c.getField("Companion").get(null);
            Object mgr = companion.getClass().getMethod("getInstance").invoke(companion);
            if (mgr == null) {
                return null;
            }
            java.lang.reflect.Field f = c.getDeclaredField("connectedDeviceList");
            f.setAccessible(true);
            Object list = f.get(mgr);
            if (list instanceof java.util.List) {
                java.util.List<?> l = (java.util.List<?>) list;
                if (!l.isEmpty()) {
                    return l.get(0);
                }
            }
        } catch (Throwable t) {
            log("车控：取已连接设备失败 " + t);
        }
        return null;
    }

    /** kotlin.jvm.functions.Function1 的动态代理：只把回调参数打进日志 */
    static Object vehicleCallback(final String tag) {
        try {
            if (clsFunction1 == null) {
                clsFunction1 = hostClass("kotlin.jvm.functions.Function1");
            }
            final Class<?> f1 = clsFunction1;
            return java.lang.reflect.Proxy.newProxyInstance(f1.getClassLoader(), new Class<?>[] { f1 },
                    new java.lang.reflect.InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] a) {
                            try {
                                String s = "";
                                if (a != null) {
                                    for (int i = 0; i < a.length; i++) {
                                        s += (i == 0 ? "" : ", ") + describe(a[i]);
                                    }
                                }
                                log("车控回调 " + tag + " → " + m.getName() + "(" + s + ")");
                            } catch (Throwable t) {
                            }
                            return null;
                        }
                    });
        } catch (Throwable t) {
            log("车控：建回调失败 " + t);
            return null;
        }
    }

    static String describe(Object o) {
        if (o == null) {
            return "null";
        }
        if (o instanceof byte[]) {
            return "bytes[" + ((byte[]) o).length + "] " + hex((byte[]) o);
        }
        if (o instanceof Number || o instanceof Boolean || o instanceof String) {
            return String.valueOf(o);
        }
        return o.getClass().getSimpleName() + "@" + Integer.toHexString(o.hashCode());
    }

    /** 发一条命令（data 为 null 表示读）。返回 true＝已交给九号的发送链路 */
    static boolean sendVehicleCmd(String name, byte[] data) {
        Object dev = connectedVehicle();
        if (dev == null) {
            log("车控：没有已连接的车，发不了 " + name);
            return false;
        }
        try {
            if (mDevSendBytes == null) {
                mDevSendBytes = dev.getClass().getMethod("sendCommand", String.class, byte[].class,
                        boolean.class, hostClass("kotlin.jvm.functions.Function1"));
            }
            String tag = name + (data == null ? "(读)" : " " + hex(data));
            mDevSendBytes.invoke(dev, name, data, Boolean.FALSE, vehicleCallback(tag));
            log("车控：已交给发送链路 " + tag);
            return true;
        } catch (Throwable t) {
            log("车控：发送失败 " + name + " " + t);
            return false;
        }
    }

    /** "0,0" / "0x02" 之类 → byte[]；空串返回 null */
    static byte[] parseBytesArg(String s) {
        if (s == null || s.trim().length() == 0) {
            return null;
        }
        String[] parts = s.trim().split("[,;\\s]+");
        byte[] out = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            try {
                if (p.startsWith("0x") || p.startsWith("0X")) {
                    out[i] = (byte) Integer.parseInt(p.substring(2), 16);
                } else {
                    out[i] = (byte) Integer.parseInt(p);
                }
            } catch (Throwable t) {
                out[i] = 0;
            }
        }
        return out;
    }

    /** 从回调参数里抠出字节：byte[] 直接用；Command 之类反射 getData() */
    static byte[] bytesOf(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof byte[]) {
            return (byte[]) o;
        }
        try {
            java.lang.reflect.Method m = o.getClass().getMethod("getData");
            Object r = m.invoke(o);
            if (r instanceof byte[]) {
                return (byte[]) r;
            }
        } catch (Throwable t) {
        }
        try {
            java.lang.reflect.Method m = o.getClass().getMethod("getValue");
            Object r = m.invoke(o);
            if (r instanceof byte[]) {
                return (byte[]) r;
            }
        } catch (Throwable t) {
        }
        return null;
    }

    /**
     * 动能回收：先读 rFunBool（index 125 的两字节寄存器），再把低 2 位改成 mode，写回 setFunBool。
     * 云配置里「动能回收」= rFunBool 的 toInt,0,2（低 2 位），标准=2、弱=1、关闭=0。
     * 其余位是别的开关（坐垫感应 bit9、低电量延长续航 bit3…），所以必须读-改-写，不能整条覆盖。
     */
    static boolean setEnergyRecovery(final int mode) {
        final Object dev = connectedVehicle();
        if (dev == null) {
            log("车控：没有已连接的车，改不了动能回收");
            return false;
        }
        try {
            final Class<?> f1 = hostClass("kotlin.jvm.functions.Function1");
            Object cb = java.lang.reflect.Proxy.newProxyInstance(f1.getClassLoader(), new Class<?>[] { f1 },
                    new java.lang.reflect.InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] a) {
                            try {
                                byte[] b = bytesOf(a == null || a.length == 0 ? null : a[0]);
                                if (b != null && b.length >= 2) {
                                    int cur = (b[0] & 0xFF) | ((b[1] & 0xFF) << 8);
                                    int next = (cur & ~0x0003) | (mode & 0x0003);
                                    log("车控：动能回收 读到当前=0x" + Integer.toHexString(cur)
                                            + " → 写回=0x" + Integer.toHexString(next) + "（目标 " + mode + "）");
                                    sendVehicleCmd("setFunBool",
                                            new byte[] { (byte) (next & 0xFF), (byte) ((next >> 8) & 0xFF) });
                                } else {
                                    log("车控：动能回收 读回来解析不了 "
                                            + describe(a == null || a.length == 0 ? null : a[0]));
                                }
                            } catch (Throwable t) {
                                log("车控：改动能回收失败 " + t);
                            }
                            return null;
                        }
                    });
            if (mDevSendBytes == null) {
                mDevSendBytes = dev.getClass().getMethod("sendCommand", String.class, byte[].class,
                        boolean.class, hostClass("kotlin.jvm.functions.Function1"));
            }
            mDevSendBytes.invoke(dev, "rFunBool", null, Boolean.FALSE, cb);
            log("车控：动能回收 先读 rFunBool（目标 " + mode + "：0关/1弱/2标准）");
            return true;
        } catch (Throwable t) {
            log("车控：动能回收 发读命令失败 " + t);
            return false;
        }
    }

    /**
     * 读两个档位数据块（各 32 字节），用来核对氮气位到底写进去没有。
     * 回调会被 vehicleCallback 打成 hex，offset 28 那两字节就是 gear_nitro_speed。
     */
    static boolean readGearData() {
        boolean a = sendVehicleCmd("rGearData1", null);
        boolean b = sendVehicleCmd("rGearData2", null);
        return a || b;
    }

    /**
     * 氮气加速（2026-10-16 用户：「你看看能不能加一个氮气加速」）。
     *
     * <p>数据来源＝旧版 E300P 配置包（`steeldustE300P(1).zip`，默认 IV 就能解）：
     * <ul>
     *   <li>`device_gear_default.nb` 的 extra_str 里写死了字段布局：
     *       `"gear_nitro_speed":"28, 2, 1, 0"` —— 档位数据块 offset 28、2 字节、默认 1；</li>
     *   <li>`device_ui_gear_m1.nb` / `m2.nb` 里这一项是
     *       `type=gear_cache_switch`，`value = rGearData1 parse "toBoolean, 28, 2, != 0"`，
     *       `on → setGearNitroSpeed data 1`、`off → setGearNitroSpeed data 0`；</li>
     *   <li>命令表：`setGearNitroSpeed` = mcu writeNR s_index 48（S 档/m1），
     *       `setGearNitroSpeed2` = mcu writeNR s_index 72（二档/m2）。</li>
     * </ul>
     * 所以「开氮气加速」＝把这两个字段写成 1（小端两字节），关＝写成 0。
     * 本机（车号 14101）的 device_commands.nb 里这两条命令都在，说明车端支持这套命令。
     */
    static boolean setNitroSpeed(final int on) {
        if (connectedVehicle() == null) {
            log("车控：没有已连接的车，改不了氮气加速");
            return false;
        }
        byte[] v = new byte[] { (byte) (on & 0xFF), (byte) ((on >> 8) & 0xFF) };
        boolean a = sendVehicleCmd("setGearNitroSpeed", v);
        boolean b = sendVehicleCmd("setGearNitroSpeed2", v);
        log("车控：氮气加速=" + on + "（S档 " + a + " / 二档 " + b + "）");
        readGearData();
        return a || b;
    }

    /**
     * 配置里的应急发送通道：`vcmd=setFunBool:2,0`（写）或 `vcmd=rFunBool`（读）；
     * `venergy=0|1|2|off|weak|standard` 直接改动能回收；`vnitro=1|0` 开关氮气加速。
     * 值一变就执行一次 —— 这样在没做界面之前也能手动验证发送链路。
     */
    static void startVehicleCmdWatch() {
        if (vcmdWatchStarted) {
            return;
        }
        vcmdWatchStarted = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                String last = "";
                String lastE = "";
                String lastN = "";
                Object lastDev = null;
                while (true) {
                    try {
                        Thread.sleep(1500);
                        Map<String, String> c = conf();
                        String v = c.get("vcmd");
                        v = v == null ? "" : v.trim();
                        if (v.length() > 0 && !v.equals(last)) {
                            last = v;
                            int sep = v.indexOf(':');
                            if (sep < 0) {
                                sep = v.indexOf('=');
                            }
                            String name = sep < 0 ? v : v.substring(0, sep).trim();
                            String arg = sep < 0 ? "" : v.substring(sep + 1).trim();
                            sendVehicleCmd(name, parseBytesArg(arg));
                        }
                        String e = c.get("venergy");
                        e = e == null ? "" : e.trim().toLowerCase();
                        // 换了一台已连接的车（重连/换车）就把「已下发」标记清掉，重发一次；
                        // 否则这个开关只在进程启动那一瞬间生效，用户改完看不到反应。
                        Object devNow = connectedVehicle();
                        if (devNow != null && devNow != lastDev) {
                            lastDev = devNow;
                            lastE = "";
                            lastN = "";
                            log("车控：车已连接，准备下发动能回收/氮气加速设置");
                        }
                        if (e.length() > 0 && !e.equals(lastE)) {
                            lastE = e;
                            int mode = -1;
                            if ("off".equals(e) || "0".equals(e) || "close".equals(e)) {
                                mode = 0;
                            } else if ("weak".equals(e) || "1".equals(e)) {
                                mode = 1;
                            } else if ("standard".equals(e) || "2".equals(e)) {
                                mode = 2;
                            }
                            if (mode >= 0) {
                                setEnergyRecovery(mode);
                            }
                        }
                        // 氮气加速：vnitro=1 开 / 0 关 / 空＝不管。值一变就下发一次。
                        String n = c.get("vnitro");
                        n = n == null ? "" : n.trim();
                        if (n.length() > 0 && !n.equals(lastN)) {
                            lastN = n;
                            if ("1".equals(n) || "on".equalsIgnoreCase(n) || "true".equalsIgnoreCase(n)) {
                                setNitroSpeed(1);
                            } else if ("0".equals(n) || "off".equalsIgnoreCase(n) || "false".equalsIgnoreCase(n)) {
                                setNitroSpeed(0);
                            } else {
                                log("车控：vnitro=" + n + " 不认识（只认 1/0）");
                            }
                        }
                    } catch (Throwable t2) {
                    }
                }
            }
        }, "NinebotSign-vcmd");
        t.setDaemon(true);
        t.start();
        log("车控：应急发送通道已启动（vcmd=命令名:字节,字节 / venergy=0关|1弱|2标准 / vnitro=1开|0关）");
    }

    // =========================================================================
    // 仪表修复（2026-10-16 加，来源＝酷安帖 feed/74301899）
    //
    // 现象：新版九号出行对 /files/dynamic_config_new/<车号>/code/ 下的资源做**签名校验**
    // （.nb 旁边那个 .sign 是 RSA 签名），校验不过就上报 check_sign_failed（错误码 108）
    // 并从服务器重新下发「不显示时速」的那份仪表配置 —— 于是部分车型时速就没了。
    //
    // 帖主给的两步：① 把 DynamicConfigManager 的实例字段 mCheckSign（默认 true）改成 false，
    // 校验直接向加载器返回 true，进解密阶段；② 把解密出来的明文 JSON 改名成 .nb 丢进
    // <车号>/code/ 目录（原文：文件所有者必须是九号出行自己，否则 Permission denied 会白屏）。
    //
    // 本模块跑在九号进程内、就是九号自己的身份，所以写文件天然不会有属主问题。
    //   · 字段位置：classes20.dex 里 Lcn/ninebot/library/bluetooth/dynamic/DynamicConfigManager;
    //     的私有实例字段 mCheckSign（Z），该类还有 getMCheckSign / setMCheckSign / checkSign /
    //     isCheckSignPass 这些方法（R8 没改名），所以这里同时挂 4 处，哪条都兜得住。
    //   · 写文件：<app files>/dynamic_config_new/<车号>/code/device_ui_dashboard.nb（明文）。
    // =========================================================================
    static final String DCM = "cn.ninebot.library.bluetooth.dynamic.DynamicConfigManager";
    /** 仪表资源的文件名（九号自己的命名，别改） */
    static final String DASH_NB = "device_ui_dashboard.nb";
    /** 自定义仪表文件的候选位置，按顺序取第一个存在的；第一个最方便（MT 管理器就能放） */
    static final String[] DASH_PICK_PATHS = {
            "/sdcard/Android/data/cn.ninebot.ninebot/files/" + DASH_NB,
            "/sdcard/ninebot/" + DASH_NB,
            "/storage/emulated/0/ninebot/" + DASH_NB,
    };
    static volatile boolean dashHookDone = false;
    static volatile boolean dashWatchStarted = false;
    /** 拉仪表界面的那两个调试 hook（finish 栈 + 页面 extra）只装一次 */
    static volatile boolean dashOpenHookDone = false;
    /** 上次写进去的文件长度 + 修改时间，用来判断源文件有没有换 */
    static volatile String dashAppliedSig = "";
    static volatile long dashAppliedAt = -1L;

    /** 界面上的「仪表修复」开关 */
    static boolean dashFixOn() {
        try {
            String v = conf().get("dashFix");
            return v != null && ConfText.on(v);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 把一个实例的 mCheckSign 摁成 false（失败就算了，另有 getMCheckSign 那条兜底） */
    static void killCheckSign(Object obj) {
        try {
            if (obj != null) {
                XposedHelpers.setBooleanField(obj, "mCheckSign", false);
            }
        } catch (Throwable t) {
        }
    }

    private void hookDashboardSign(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            final Class<?> c = XposedHelpers.findClass(DCM, lp.classLoader);
            // 1) 造出来就先把开关关掉
            XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (dashFixOn()) {
                        killCheckSign(p.thisObject);
                    }
                }
            });
            // 2) 谁想再打开都不行
            XposedBridge.hookAllMethods(c, "setMCheckSign", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (!dashFixOn()) {
                        return;
                    }
                    killCheckSign(p.thisObject);
                    p.setResult(null);
                }
            });
            // 3) 读到的永远是 false
            XposedBridge.hookAllMethods(c, "getMCheckSign", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (dashFixOn()) {
                        p.setResult(Boolean.FALSE);
                    }
                }
            });
            // 4) 校验入口：返回 boolean 的直接给 true（帖子里说的「直接向加载器返回 true」）
            String[] names = {"checkSign", "isCheckSignPass"};
            for (int i = 0; i < names.length; i++) {
                XposedBridge.hookAllMethods(c, names[i], new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        if (!dashFixOn()) {
                            return;
                        }
                        killCheckSign(p.thisObject);
                        if (p.method instanceof java.lang.reflect.Method
                                && ((java.lang.reflect.Method) p.method).getReturnType() == boolean.class) {
                            p.setResult(Boolean.TRUE);
                        }
                    }
                });
            }
            dashHookDone = true;
            log("仪表修复：已挂钩 " + DCM + "（mCheckSign / getMCheckSign / checkSign）");

            // 5) 真正干活的校验实现（2026-10-16 静态分析结论：loadConfig 里是直接 iget-boolean
            //    读字段，只 hook getMCheckSign 会漏；最稳的是把校验函数本身拦掉）。
            //    cn.ninebot.device.dynamic.ConfigInterfaceImpl#checkSign(String,String)Z
            //    = 读 .sign + RSA 公钥验签，返回 true 就等于「校验通过」。
            try {
                Class<?> ci = XposedHelpers.findClass(
                        "cn.ninebot.device.dynamic.ConfigInterfaceImpl", lp.classLoader);
                XposedBridge.hookAllMethods(ci, "checkSign", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        if (!dashFixOn()) {
                            return;
                        }
                        if (p.method instanceof java.lang.reflect.Method
                                && ((java.lang.reflect.Method) p.method).getReturnType() == boolean.class) {
                            p.setResult(Boolean.TRUE);
                        }
                    }
                });
                log("仪表修复：已挂钩 ConfigInterfaceImpl#checkSign（验签直接放行）");
            } catch (Throwable t) {
                log("仪表修复：ConfigInterfaceImpl#checkSign 挂钩失败（不影响其它几处）：" + t);
            }
            // 6) 兜底：RSA 验签工具本身（别处若直接调它验仪表文件，也一并放行）
            try {
                Class<?> eu = XposedHelpers.findClass(
                        "cn.ninebot.tools.util.EncryptionUtils", lp.classLoader);
                XposedBridge.hookAllMethods(eu, "rsaCheckSign", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        if (dashFixOn()) {
                            p.setResult(Boolean.TRUE);
                        }
                    }
                });
                XposedBridge.hookAllMethods(eu, "rsaCheckSign$default", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        if (dashFixOn()) {
                            p.setResult(Boolean.TRUE);
                        }
                    }
                });
                log("仪表修复：已挂钩 EncryptionUtils#rsaCheckSign（兜底）");
            } catch (Throwable t) {
                log("仪表修复：EncryptionUtils 没找到（不影响）：" + t);
            }
        } catch (Throwable t) {
            log("仪表修复：挂钩失败 " + t);
        }
    }

    /** <app files>/dynamic_config_new/<车号>/code 目录（有车连过才会有） */
    static List<File> dashCodeDirs() {
        ArrayList<File> out = new ArrayList<File>();
        try {
            Context c = appCtx;
            if (c == null) {
                return out;
            }
            File[] kids = new File(c.getFilesDir(), "dynamic_config_new").listFiles();
            if (kids != null) {
                for (int i = 0; i < kids.length; i++) {
                    File code = new File(kids[i], "code");
                    if (code.isDirectory()) {
                        out.add(code);
                    }
                }
            }
        } catch (Throwable t) {
        }
        return out;
    }

    /**
     * 自定义 payload 在哪：九号私有目录 + 外部 files 目录 + 几个公共路径下的**所有 .nb**。
     * 想换仪表就放 device_ui_dashboard.nb，想改设置页/别的页面就放对应名字的 .nb，
     * 模块按同名写进 <车号>/code/。文件名必须和官方那份一样，App 才认。
     */
    static List<File> dashSources() {
        ArrayList<File> out = new ArrayList<File>();
        ArrayList<File> dirs = new ArrayList<File>();
        try {
            Context c = appCtx;
            if (c != null) {
                dirs.add(c.getFilesDir());
                File ext = c.getExternalFilesDir(null);
                if (ext != null) {
                    dirs.add(ext);
                }
            }
        } catch (Throwable t) {
        }
        for (int i = 0; i < DASH_PICK_PATHS.length; i++) {
            try {
                File parent = new File(DASH_PICK_PATHS[i]).getParentFile();
                if (parent != null && !dirs.contains(parent)) {
                    dirs.add(parent);
                }
            } catch (Throwable t) {
            }
        }
        for (int i = 0; i < dirs.size(); i++) {
            File[] fs = dirs.get(i).listFiles();
            if (fs == null) {
                continue;
            }
            for (int j = 0; j < fs.length; j++) {
                File f = fs[j];
                if (f.isFile() && f.length() > 100 && f.getName().endsWith(".nb") && !out.contains(f)) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    /** 九号设置页文件名（模块按界面上的「显示开关」生成变体，同名写进 <车号>/code/） */
    static final String SETTINGS_NB = "device_ui_settings.nb";

    /**
     * 设置页变体下标：bit0 = 在九号出行里显示「关闭」档，bit1 = 显示「氮气加速」项。
     * 主人 2026-10-16：「不是 开关是显示开关 关闭后九号出行就不会显示关闭按钮 开启同理」
     * —— 这两个开关只决定页面 payload 投哪一份，模块不再给车发命令。
     */
    static int settingsVariant() {
        int i = 0;
        if (confOn("showEnergyOff", false)) {
            i |= 1;
        }
        if (confOn("showNitro", false)) {
            i |= 2;
        }
        return i;
    }

    /** 界面管过设置页显示开关没：没管过就不碰九号那份文件，免得把用户自己放的 payload 顶掉 */
    static boolean settingsManaged() {
        try {
            Map<String, String> c = conf();
            return c.containsKey("showEnergyOff") || c.containsKey("showNitro");
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 这个页面文件当下该用的**明文**内容（模块自己带的正本）：
     *  - 设置页：按界面上的两个「显示开关」选变体 s0..s3，界面没管过就不碰九号那份；
     *  - 仪表盘：模块内置的自定义仪表页面。
     * 其他文件返回 null（照旧用 App 自己的解密结果）。
     */
    static String pagePlain(String name) {
        try {
            if (name == null) {
                return null;
            }
            String n = name.toLowerCase();
            if (n.contains("device_ui_settings")) {
                if (!settingsManaged()) {
                    return null;
                }
                return PayloadsPlain.SETTINGS_VARIANTS[settingsVariant()];
            }
            if (n.contains("device_ui_dashboard")) {
                return PayloadsPlain.DASHBOARD;
            }
        } catch (Throwable t) {
        }
        return null;
    }

    /**
     * 按显示开关取出要投递的设置页 payload。
     * v2.11 起投的是**明文 JSON**（不再按本机 IV 加密）：App 的 loadConfig 在解密失败时会把读到的
     * 内容当明文用，而我们把 UtilsKt.decrypt 那一环按掉了（返回 null）——这样任何机型、任何 IV
     * 都能拿到我们的页面，不会出现「别人机型解出垃圾 → 配置文件加载失败」。
     */
    static byte[] settingsPayload() {
        try {
            return PayloadsPlain.SETTINGS_VARIANTS[settingsVariant()].getBytes("UTF-8");
        } catch (Throwable t) {
            log("仪表修复：设置页变体取字节失败 " + t);
            return null;
        }
    }

    // ================= 本机 IV：内置 payload 不能原样投，必须按本机 IV 重新加密 =================
    //
    // 九号 *.nb = 单行 base64(AES-128-CBC(明文 JSON))，key 固定、IV 每机型一把。
    // 2026-10-16 事故：把按主人机器 IV 加密的成品投到别的机型上，App 用本机 IV 解出来第一个分组是垃圾，
    // 第一个字节正好是引号，Gson 就报「Expected BEGIN_OBJECT but was STRING at line 1 column 1」，
    // 那台车的页面直接「配置文件加载失败」。所以现在：先推导本机 IV，再按本机 IV 重新加密；
    // 推导不出来就什么都不投（宁可不动，也不能把别人的页面弄坏）。

    /** 九号 *.nb 的 AES-128 密钥（ASCII，和机型无关） */
    static final String NB_KEY = "TOGfX#qkYm@0t{83";

    private static byte[] nbIvCache = null;
    private static boolean nbIvTried = false;
    /** 本机解不开、已跳过不投的源文件（别让它一直触发「漂移重投」） */
    static final List<String> skippedSources = new ArrayList<String>();
    /** 本该写进目标的长度（名字 → 长度）：用户放的明文会被加密，长度和源文件不一样，得按这个比 */
    static final Map<String, Integer> payloadLen = new LinkedHashMap<String, Integer>();
    /**
     * 本该写进目标的开头 32 字节（名字 → 字节）。只看长度不够：AES-CBC 换了 IV 之后密文长度一模一样，
     * 而第一个分组一定不同——那位用户机器上的坏页面（别的机型 IV 加密的）就是这样才认不出来的。
     */
    static final Map<String, byte[]> payloadHead = new LinkedHashMap<String, byte[]>();

    /** 目标文件开头是不是我们要的那 32 字节（长度不够/读不到都算不一样） */
    static boolean sameHead(File dst, byte[] head) {
        if (head == null) {
            return false;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(dst);
            byte[] got = new byte[head.length];
            int off = 0;
            while (off < head.length) {
                int n = in.read(got, off, head.length - off);
                if (n <= 0) {
                    return false;
                }
                off += n;
            }
            return Arrays.equals(got, head);
        } catch (Throwable t) {
            return false;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable t) {
                }
            }
        }
    }

    /** payload 的开头 32 字节（短于 32 就整份） */
    static byte[] head32(byte[] data) {
        return data.length >= 32 ? Arrays.copyOf(data, 32) : data;
    }

    /** 九号自己那份官方页面文件：从 <files>/dynamic_config_new/*.zip 的 encrypt/code/<name> 取 */
    static byte[] officialNb(String name) {
        try {
            File root = new File(appCtx.getFilesDir(), "dynamic_config_new");
            File[] kids = root.listFiles();
            if (kids == null) {
                return null;
            }
            for (int i = 0; i < kids.length; i++) {
                File z = kids[i];
                if (!z.isFile() || !z.getName().endsWith(".zip")) {
                    continue;
                }
                ZipFile zf = null;
                try {
                    zf = new ZipFile(z);
                    String[] cands = {"encrypt/code/" + name, "code/" + name, name};
                    for (int c = 0; c < cands.length; c++) {
                        ZipEntry e = zf.getEntry(cands[c]);
                        if (e == null) {
                            continue;
                        }
                        InputStream in = zf.getInputStream(e);
                        try {
                            ByteArrayOutputStream bo = new ByteArrayOutputStream();
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                bo.write(buf, 0, n);
                            }
                            byte[] out = bo.toByteArray();
                            log("仪表修复：从 " + z.getName() + " 取到官方 " + name + "（" + out.length + " 字节）");
                            return out;
                        } finally {
                            try {
                                in.close();
                            } catch (Throwable t) {
                            }
                        }
                    }
                } catch (Throwable t) {
                    log("仪表修复：读 " + z.getName() + " 失败 " + t);
                } finally {
                    if (zf != null) {
                        try {
                            zf.close();
                        } catch (Throwable t) {
                        }
                    }
                }
            }
        } catch (Throwable t) {
            log("仪表修复：找官方页面文件出错 " + t);
        }
        return null;
    }

    static byte[] aesBlockDecrypt(byte[] block16) throws Exception {
        Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(NB_KEY.getBytes("UTF-8"), "AES"));
        return c.doFinal(block16);
    }

    static byte[] aesCbc(byte[] data, byte[] iv, int mode) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(mode, new SecretKeySpec(NB_KEY.getBytes("UTF-8"), "AES"), new IvParameterSpec(iv));
        return c.doFinal(data);
    }

    /**
     * 用「官方密文 + 已知明文前缀」反推本机 IV：IV = D_K(C1) XOR P1（CBC 的定义式），
     * 再用整份文件验一遍（解出来必须是带 "view" 的 JSON）；不成立就返回 null，绝不硬投。
     */
    static byte[] deriveIv(byte[] ct, byte[] plainPrefix) {
        try {
            if (ct == null || ct.length < 32 || ct.length % 16 != 0 || plainPrefix.length < 16) {
                return null;
            }
            byte[] dk1 = aesBlockDecrypt(Arrays.copyOfRange(ct, 0, 16));
            byte[] iv = new byte[16];
            for (int i = 0; i < 16; i++) {
                iv[i] = (byte) (dk1[i] ^ plainPrefix[i]);
            }
            String s = new String(aesCbc(ct, iv, Cipher.DECRYPT_MODE), "UTF-8").trim();
            if (!s.startsWith("{") || !s.endsWith("}") || !s.contains("\"view\"")) {
                return null;
            }
            return iv;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 本机 IV（推导一次就缓存）；推不出来返回 null —— 那就什么都别投 */
    static byte[] nbIv() {
        if (nbIvCache != null) {
            return nbIvCache.length == 0 ? null : nbIvCache;
        }
        if (nbIvTried) {
            return null;
        }
        nbIvTried = true;
        nbIvCache = new byte[0];
        try {
            byte[] off = officialNb(SETTINGS_NB);
            if (off == null) {
                log("仪表修复：没找到九号官方页面文件（dynamic_config_new/*.zip 里的 encrypt/code/" + SETTINGS_NB
                        + "），推导不出本机 IV —— 为了不把页面弄坏，这次不投内置变体");
                return null;
            }
            byte[] ct = Base64.decode(new String(off, "UTF-8").trim(), Base64.DEFAULT);
            byte[] iv = deriveIv(ct, PayloadsPlain.SETTINGS_V0.getBytes("UTF-8"));
            if (iv == null) {
                log("仪表修复：本机 IV 推导失败（官方文件解出来不是页面 JSON）—— 不投内置变体");
                return null;
            }
            nbIvCache = iv;
            log("仪表修复：本机 IV 推导成功 " + new String(iv, "ISO-8859-1"));
            return iv;
        } catch (Throwable t) {
            log("仪表修复：推导本机 IV 出错 " + t);
            return null;
        }
    }

    /** 明文 JSON → 九号格式的 .nb 文本（按本机 IV 加密 + 单行 base64） */
    static byte[] encryptNb(byte[] plainJson) {
        byte[] iv = nbIv();
        if (iv == null) {
            return null;
        }
        try {
            return Base64.encodeToString(aesCbc(plainJson, iv, Cipher.ENCRYPT_MODE), Base64.NO_WRAP)
                    .getBytes("UTF-8");
        } catch (Throwable t) {
            log("仪表修复：加密页面失败 " + t);
            return null;
        }
    }

    /**
     * 用户放进来的 *.nb 能不能用：
     *  - 我们自己管的两个页面（设置页 / 仪表盘）→ 一律投模块内置的**明文**（和源文件内容无关）；
     *  - 其他文件：明文 JSON → 按本机 IV 加密；已经是本机 IV 的密文 → 原样；
     *    别的机型 IV 的成品（本机解不开）→ 跳过并说明原因。
     */
    static byte[] preparePayload(byte[] raw, String name) {
        try {
            String own = pagePlain(name);
            if (own != null) {
                return own.getBytes("UTF-8");
            }
            String t = new String(raw, "UTF-8").trim();
            if (t.startsWith("{")) {
                byte[] enc = encryptNb(t.getBytes("UTF-8"));
                if (enc != null) {
                    log("仪表修复：" + name + " 是明文，已按本机 IV 加密（" + enc.length + " 字节）");
                }
                return enc;
            }
            byte[] iv = nbIv();
            if (iv != null) {
                byte[] pt = aesCbc(Base64.decode(t, Base64.DEFAULT), iv, Cipher.DECRYPT_MODE);
                if (new String(pt, "UTF-8").trim().startsWith("{")) {
                    return raw;
                }
            }
            log("仪表修复：" + name + " 本机解不开（不是按本机 IV 加密的成品？），跳过不投");
            return null;
        } catch (Throwable t) {
            log("仪表修复：处理 " + name + " 出错 " + t);
            return null;
        }
    }

    /** 把一个 payload 按给定文件名写进所有 <车号>/code/ 目标（内容一样就跳过），返回写入次数 */
    static int writePayload(String name, byte[] data, String why) {
        int n = 0;
        List<File> dirs = dashCodeDirs();
        payloadLen.put(name, Integer.valueOf(data.length));
        byte[] head = head32(data);
        payloadHead.put(name, head);
        for (int i = 0; i < dirs.size(); i++) {
            File dst = new File(dirs.get(i), name);
            try {
                if (dst.isFile() && dst.length() == data.length) {
                    if (sameHead(dst, head)) {
                        continue;
                    }
                    // 长度一样、开头不一样：多半是以前按别的机型 IV 加密投进去的（页面会报加载失败），覆盖掉
                    log("仪表修复：" + dst.getAbsolutePath() + " 长度对得上但内容不是这份（旧 IV？），覆盖重写");
                }
                FileOutputStream o = new FileOutputStream(dst);
                try {
                    o.write(data);
                    o.flush();
                } finally {
                    try {
                        o.close();
                    } catch (Throwable t) {
                    }
                }
                n++;
                log("仪表修复：" + why + " → 已写入 " + dst.getAbsolutePath()
                        + "（" + data.length + " 字节）");
            } catch (Throwable t) {
                log("仪表修复：写 " + name + " 失败 " + t);
            }
        }
        return n;
    }

    /** 明文（或解出来的明文）是不是一份页面 JSON */
    static boolean nbPlainOk(byte[] pt) {
        try {
            String s = new String(pt, "UTF-8").trim();
            return s.startsWith("{") && s.endsWith("}");
        } catch (Throwable t) {
            return false;
        }
    }

    /** 目标文件是不是「本机能解开的页面」：明文 JSON，或者用本机 IV 解出来是 { … } 的 JSON */
    static boolean nbLoadable(File f) {
        byte[] iv = nbIv();
        if (iv == null || f == null || !f.isFile()) {
            return false;
        }
        try {
            byte[] raw = readAll(f);
            String t = new String(raw, "UTF-8").trim();
            if (t.startsWith("{")) {
                return true;   // 明文也能渲染（九号解密失败会当明文用）
            }
            return nbPlainOk(aesCbc(Base64.decode(t, Base64.DEFAULT), iv, Cipher.DECRYPT_MODE));
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 目标目录里那份「本机解不开」的页面文件（典型来源：旧版把按别的机型 IV 加密的成品投了进去）：
     * 九号解不开就什么都渲染不出来——仪表页一片空白、设置页弹「配置文件加载失败」。
     * 能拿到官方同名文件就塞回官方那份（官方文件本来就是本机 IV 的），拿不到就删掉让九号自己重下。
     * badRaw 非空时只处理「跟它一模一样」的那份，免得误伤别处放好的文件。返回修好的目标数。
     */
    static int healBadTarget(String name, byte[] badRaw) {
        if (nbIv() == null) {
            return 0;   // 连本机 IV 都没推出来，判断不了好坏，别乱动人家的文件
        }
        List<File> dirs = dashCodeDirs();
        if (dirs.isEmpty()) {
            return 0;
        }
        byte[] badHead = badRaw == null ? null : head32(badRaw);
        byte[] off = officialNb(name);
        int fixed = 0;
        for (int i = 0; i < dirs.size(); i++) {
            File dst = new File(dirs.get(i), name);
            try {
                if (!dst.isFile()) {
                    continue;
                }
                if (badHead != null && !(dst.length() == badRaw.length && sameHead(dst, badHead))) {
                    continue;   // 不是我们刚才跳过的那份，别动
                }
                if (nbLoadable(dst)) {
                    continue;   // 已经是本机能用的，别动
                }
                if (off != null) {
                    writePayload(name, off, "还原官方页面（原来那份本机解不开）");
                    fixed++;
                } else if (dst.delete()) {
                    log("仪表修复：" + name + " 在 " + dst.getAbsolutePath()
                            + " 那份本机解不开、又找不到官方文件，已删掉让九号自己重下");
                    fixed++;
                }
            } catch (Throwable t) {
                log("仪表修复：修 " + name + " 出错 " + t);
            }
        }
        if (fixed > 0) {
            log("仪表修复：把 " + name + " 还原成官方页面（修好 " + fixed + " 处）——页面原来本机解不开，所以是空白/报加载失败");
        }
        return fixed;
    }

    /** 源文件清单的指纹（名字:长度）+ 设置页变体，一变就重投 */
    static String dashSig() {
        StringBuilder sb = new StringBuilder();
        List<File> srcs = dashSources();
        for (int i = 0; i < srcs.size(); i++) {
            File f = srcs.get(i);
            if (SETTINGS_NB.equals(f.getName())) {
                continue;
            }
            sb.append(f.getName()).append(':').append(f.length()).append(';');
        }
        sb.append("SET:").append(settingsManaged() ? settingsVariant() : -1).append(';');
        return sb.toString();
    }

    /**
     * 目标被覆盖了没：九号同步云端配置时会把 <车号>/code/ 里的文件重新下载覆盖，
     * 覆盖后自定义 payload 就没了。按「本该写进去的长度」比，不一致就重投。
     */
    static boolean dashDrift() {
        List<File> dirs = dashCodeDirs();
        List<File> srcs = dashSources();
        for (int i = 0; i < srcs.size(); i++) {
            File s = srcs.get(i);
            if (SETTINGS_NB.equals(s.getName())) {
                continue;   // 这个文件由显示开关生成的变体负责，不看用户放的那份
            }
            if (skippedSources.contains(s.getName())) {
                continue;   // 本机解不开、明知投不了的那份，别一直触发重投
            }
            Integer want = payloadLen.get(s.getName());
            byte[] wh = payloadHead.get(s.getName());
            if (want == null || wh == null) {   // 这个进程里还没投过（用户放的明文会被加密，长度和源文件不一样）
                return true;
            }
            for (int j = 0; j < dirs.size(); j++) {
                File dst = new File(dirs.get(j), s.getName());
                if (!dst.isFile() || dst.length() != want.intValue() || !sameHead(dst, wh)) {
                    return true;
                }
            }
        }
        if (settingsManaged()) {
            byte[] set = settingsPayload();
            if (set != null) {
                byte[] sh = head32(set);
                for (int j = 0; j < dirs.size(); j++) {
                    File dst = new File(dirs.get(j), SETTINGS_NB);
                    if (!dst.isFile() || dst.length() != set.length || !sameHead(dst, sh)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } finally {
            try {
                in.close();
            } catch (Throwable t) {
            }
        }
    }

    /** 把自定义 payload 按同名写进 <车号>/code/（明文靠 mCheckSign=false 放行） */
    static boolean deployDashboard(String why) {
        List<File> dirs = dashCodeDirs();
        if (dirs.isEmpty()) {
            log("仪表修复：还没有 dynamic_config_new/<车号>/code 目录（车没连过蓝牙？）");
            return false;
        }
        int n = 0;
        // 1) 设置页：按界面上两个「显示开关」投对应变体（官方 / +关闭档 / +氮气项 / 两者都加）
        if (settingsManaged()) {
            byte[] set = settingsPayload();
            if (set != null) {
                n += writePayload(SETTINGS_NB, set, why + "·设置页变体 s" + settingsVariant());
            }
        }
        // 2) 用户自己放进来的 *.nb 按同名投（设置页那份交给上面的开关，跳过）
        List<File> srcs = dashSources();
        boolean any = n > 0;
        int skip = 0;
        skippedSources.clear();
        List<byte[]> badRaws = new ArrayList<byte[]>();
        for (int s = 0; s < srcs.size(); s++) {
            File src = srcs.get(s);
            if (SETTINGS_NB.equals(src.getName())) {
                continue;
            }
            any = true;
            try {
                byte[] raw = readAll(src);
                byte[] use = preparePayload(raw, src.getName());
                if (use == null) {
                    skip++;
                    skippedSources.add(src.getName());
                    badRaws.add(raw);
                    continue;
                }
                n += writePayload(src.getName(), use, why);
            } catch (Throwable t) {
                log("仪表修复：读 " + src.getName() + " 失败 " + t);
            }
        }
        // 3) 本机解不开的那份要是已经躺在目标目录里（旧版按别的机型 IV 投进去的成品），页面就再也渲染不出来：
        //    仪表页一片空白、设置页弹「配置文件加载失败」。能拿到官方同名文件就塞回官方那份。
        for (int i = 0; i < skippedSources.size(); i++) {
            n += healBadTarget(skippedSources.get(i), badRaws.get(i));
        }
        if (!settingsManaged()) {
            // 显示开关都关着时也该管一下：目标里那份设置页要是本机解不开，同样得还原成官方那份
            n += healBadTarget(SETTINGS_NB, null);
        }
        dashAppliedSig = dashSig();
        dashAppliedAt = System.currentTimeMillis();
        if (!any) {
            log("仪表修复：" + why + " → 没找到自定义文件（把 *.nb 放到 " + DASH_PICK_PATHS[0]
                    + " 那一层，或者在设置界面打开「显示开关」）");
        } else if (n == 0 && skip == 0) {
            log("仪表修复：" + why + " → 目录里已经是这些文件了，不重复写");
        } else if (skip > 0) {
            log("仪表修复：" + why + " → 有 " + skip + " 个文件本机解不开（多半是别的机型 IV 的成品），已跳过");
        }
        return true;
    }

    /**
     * 仪表界面（cn.ninebot.device.dynamic.sub.DashboardActivity）没导出，adb 起不来，只能在进程内拉。
     * 三个 extra 照抄 App 自己那条路（SubDetailActivity.openDashboard() → CommonDynamicPageActivityKt.dynamicIntent）：
     * device_server_id = DeviceBean.getVehicleType()、device_tag = DeviceBean.getWnumber()、
     * config_name = "device_ui_dashboard"。少了它们，CommonDynamicPageActivity.initView 会直接 finish()。
     */
    static void openDashboard() {
        if (!dashOpenHookDone) {
            dashOpenHookDone = true;
            // 想搞清楚它为什么一起来就自杀：把 finish() 的调用栈打出来
            try {
                XposedHelpers.findAndHookMethod("android.app.Activity", appCtx.getClassLoader(), "finish",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam p) {
                                try {
                                    if (p.thisObject != null && p.thisObject.getClass().getName()
                                            .contains("DashboardActivity")) {
                                        log("仪表修复：DashboardActivity 自己调了 finish()，栈＝\n"
                                                + android.util.Log.getStackTraceString(new Throwable()));
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                        });
            } catch (Throwable ignored) {
            }
            // App 自己进仪表页时带了什么 extra，对照用
            try {
                XposedHelpers.findAndHookMethod("android.app.Activity", appCtx.getClassLoader(), "onCreate",
                        android.os.Bundle.class, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam p) {
                                try {
                                    if (p.thisObject == null) {
                                        return;
                                    }
                                    String cn = p.thisObject.getClass().getName();
                                    // 九号这些动态页（DynamicListActivity 车辆设置页、DynamicPage*、
                                    // DashboardActivity）都带着 device_tag，看到就记下来当车架号缓存
                                    if (!cn.contains("Dynamic") && !cn.contains("Dashboard")) {
                                        return;
                                    }
                                    android.content.Intent in = ((android.app.Activity) p.thisObject).getIntent();
                                    android.os.Bundle b = in == null ? null : in.getExtras();
                                    log("仪表修复：进页面 " + cn
                                            + " config_name=" + (b == null ? null : b.getString("config_name"))
                                            + " device_tag=" + (b == null ? null : b.getString("device_tag"))
                                            + " device_server_id=" + (b == null ? -1 : b.getInt("device_server_id", -1)));
                                    // 只要看到九号自己带着车架号进动态页，就记下来：
                                    // 别的账号/冷启动时 DeviceManager 的 Bean 可能是空的，有这份缓存才拉得起仪表盘
                                    if (b != null) {
                                        String st = b.getString("device_tag");
                                        if (st != null && st.length() > 0) {
                                            writeVtag(st, b.getInt("device_server_id", 0));
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                        });
            } catch (Throwable ignored) {
            }
        }
        try {
            Context c = appCtx;
            if (c == null) {
                log("仪表修复：拿不到 App 上下文，拉不起仪表界面");
                return;
            }
            String[] rt = resolveVtag();
            if (rt[0].length() == 0) {
                // 九号刚起来那会儿设备列表还没拉回来（授权/家庭账号更慢），Bean 是空的。
                // 实测这时候硬开＝一片空白，CommonDynamicPageActivity.initView 立刻 finish()，
                // 用户只看到「闪一下就回去了」。所以这里等它十来秒，等不到就干脆不开。
                log("仪表修复：还没拿到车架号（九号设备列表没加载完），等它 12 秒再开");
                for (int i = 0; i < 10 && rt[0].length() == 0; i++) {
                    try {
                        Thread.sleep(1200L);
                    } catch (InterruptedException ie) {
                        break;
                    }
                    rt = resolveVtag();
                }
            }
            if (rt[0].length() == 0) {
                log("仪表修复：还是拿不到车架号，这次不开仪表盘"
                        + "（先在九号里进一次车辆页，让 App 把设备列表拉出来，再点一次「打开仪表盘」）");
                toast("九号还没加载完车辆信息，请先进一次车辆页，再点「打开仪表盘」");
                return;
            }
            int vt = 0;
            try {
                vt = Integer.parseInt(rt[1]);
            } catch (Throwable ignored) {
            }
            android.content.Intent it = new android.content.Intent();
            it.setClassName("cn.ninebot.ninebot", "cn.ninebot.device.dynamic.sub.DashboardActivity");
            it.putExtra("device_server_id", vt);
            it.putExtra("device_tag", rt[0]);
            it.putExtra("config_name", "device_ui_dashboard");
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(it);
            log("仪表修复：已强制打开仪表界面（device_tag=" + rt[0] + ", vehicleType=" + vt + "）");
        } catch (Throwable t) {
            log("仪表修复：拉仪表界面失败 " + t);
        }
    }

    /**
     * 取「车架号 + 车型」，能取到就顺手落盘。
     *
     * <p>返回 {tag, vehicleType}；都没有就是 {"", "0"}。先问 DeviceManager 的 Bean，
     * 拿不到用上次落盘的那份（很多用户是授权账号，Bean 可能一直取不到）。
     */
    static String[] resolveVtag() {
        Object bean = null;
        try {
            Context c = appCtx;
            ClassLoader cl = c == null ? null : c.getClassLoader();
            if (cl != null) {
                Class<?> dm = cl.loadClass("cn.ninebot.device.DeviceManager");
                bean = staticField(dm, "currentDeviceBean");
                if (bean == null) {
                    Object list = staticField(dm, "mAuthDeviceList");
                    if (list instanceof java.util.List && !((java.util.List) list).isEmpty()) {
                        bean = ((java.util.List) list).get(0);
                    }
                }
            }
        } catch (Throwable t) {
            log("仪表修复：取当前设备失败 " + t);
        }
        int vt = 0;
        String tag = "";
        if (bean != null) {
            try {
                Object v = bean.getClass().getMethod("getVehicleType").invoke(bean);
                if (v instanceof Integer) {
                    vt = (Integer) v;
                }
            } catch (Throwable ignored) {
            }
            try {
                Object w = bean.getClass().getMethod("getWnumber").invoke(bean);
                if (w instanceof String) {
                    tag = (String) w;
                }
            } catch (Throwable ignored) {
            }
        }
        if (tag != null && tag.length() > 0) {
            writeVtag(tag, vt);
            return new String[]{tag, String.valueOf(vt)};
        }
        String[] cached = readVtag();
        if (cached != null) {
            log("仪表修复：设备列表还没好，用上次记下的车架号 " + cached[0]);
            return cached;
        }
        return new String[]{"", "0"};
    }

    /** 车架号缓存文件（放在九号那份外部目录里，注入进程和模块自己都读写得到） */
    static File vtagFile() {
        File dir = dataDir();
        return dir == null ? null : new File(dir, "ninebot-sign.vtag");
    }

    /** 读缓存，格式两行：车架号 / 车型。没有就 null */
    static String[] readVtag() {
        try {
            File f = vtagFile();
            if (f == null || !f.exists()) {
                return null;
            }
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String tag = r.readLine();
            String vt = r.readLine();
            r.close();
            if (tag == null) {
                return null;
            }
            tag = tag.trim();
            if (tag.length() == 0) {
                return null;
            }
            return new String[]{tag, vt == null ? "0" : vt.trim()};
        } catch (Throwable t) {
            return null;
        }
    }

    /** 写缓存；值没变就不写，免得巡检线程每 2 秒重写一次 */
    static void writeVtag(String tag, int vt) {
        try {
            if (tag == null || tag.length() == 0) {
                return;
            }
            String[] old = readVtag();
            if (old != null && tag.equals(old[0]) && String.valueOf(vt).equals(old[1])) {
                return;
            }
            File f = vtagFile();
            if (f == null) {
                return;
            }
            FileOutputStream fo = new FileOutputStream(f, false);
            fo.write((tag + "\n" + vt + "\n").getBytes("UTF-8"));
            fo.close();
            log("仪表修复：记下车架号 " + tag + "（车型 " + vt + "）");
        } catch (Throwable ignored) {
        }
    }

    /** 往桌面上丢一句提示（注入进程在九号里跑，Toast 用 App 自己的上下文弹） */
    // 已有的 toast(String) 在文件末尾（杂项那一节），这里不再重复定义

    /** 读宿主的静态字段（private 也读），读不到就 null */
    static Object staticField(Class<?> cls, String name) {
        try {
            java.lang.reflect.Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 把 conf 里的 `openDash` 复位成 0（一次性触发用掉了）。
     *
     * <p>只动这一行、其余原样写回：conf 是「设置界面整份重写」的文件，注入端整份重写会丢掉
     * 界面还没保存的手改内容。写失败也不影响本次（页面已经开了），下次开 App 会再自动进一次。
     */
    static void clearOpenDash() {
        try {
            File dir = dataDir();
            if (dir == null) {
                return;
            }
            File f = new File(dir, "ninebot-sign.conf");
            if (!f.exists()) {
                return;
            }
            List<String> lines = new ArrayList<String>();
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String ln;
            boolean hit = false;
            while ((ln = r.readLine()) != null) {
                if (ln.trim().startsWith("openDash=")) {
                    ln = "openDash=0";
                    hit = true;
                }
                lines.add(ln);
            }
            r.close();
            if (!hit) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.size(); i++) {
                sb.append(lines.get(i)).append('\n');
            }
            FileOutputStream fo = new FileOutputStream(f, false);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
            // 读配置有 5 秒缓存，这里直接作废，免得复位后还被旧值拉着再开一次
            confMap = null;
            confAt = 0L;
            log("仪表修复：openDash 已复位为 0");
        } catch (Throwable t) {
            log("仪表修复：openDash 复位失败（下次开 App 可能还会自动进仪表页）: " + t);
        }
    }

    /**
     * 界面上「打开仪表盘」按钮写的是一个请求时间戳（毫秒），不是 1。
     *
     * <p>为什么不写进 conf 文件那一行：设置界面每次保存都会拿当前开关重新拼一份 conf 覆盖文件，
     * 真机 2026-10-16 01:01 量到的是——点了按钮两秒后 openDash=1 就没了，等九号被拉起来
     * （还要过 MIUI 的启动确认）时什么也读不到。界面把请求写进模块自己的 SharedPreferences
     * （带时间戳），注入进程用 XSharedPreferences 最多 5 秒就能读到，也不会被那份 conf 覆盖。
     *
     * <p>只认 60 秒内的请求：够九号冷启动 + 系统启动确认走完，又不至于变成「每次开 App 都跳」。
     */
    static boolean freshOpenDash(String v) {
        try {
            long ts = Long.parseLong(v);
            long age = System.currentTimeMillis() - ts;
            return age >= 0L && age < 60000L;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 开关一打开就写一次；之后源文件换了（长度/时间变了）再写 */
    static void startDashboardWatch() {
        if (dashWatchStarted) {
            return;
        }
        dashWatchStarted = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                boolean last = false;
                boolean opened = false;
                // 闩锁记的是「用掉的那个时间戳」而不是一个布尔值：同一个请求只进一次，
                // 但用户再点一次按钮（换了新时间戳）还能再进——真机上九号进程活着时
                // 布尔闩锁会让第二次点击完全没反应，用户只能「多点几次」（其实是等进程被杀）。
                String lastReq = "";
                while (true) {
                    try {
                        Thread.sleep(2000);
                        boolean on = dashFixOn();
                        if (on && !last) {
                            last = true;
                            log("仪表修复：开关已打开（跳过签名校验）");
                            deployDashboard("开关打开");
                        } else if (!on && last) {
                            last = false;
                            log("仪表修复：开关已关闭");
                        } else if (on) {
                            if (!dashSig().equals(dashAppliedSig)) {
                                deployDashboard("源文件变了");
                            } else if (dashDrift()) {
                                deployDashboard("被九号覆盖了，重投");
                            }
                        }
                        // openDash：界面上「打开仪表盘」写的时间戳请求（模块 SharedPreferences）
                        // 或手改 conf / adb 写的 1 → 强制把仪表界面拉起来（仪表 Activity 没导出，
                        // adb 起不来，只能在 App 进程里 startActivity）
                        String od = null;
                        Map<String, String> up = uiPrefs();
                        if (up != null) {
                            od = up.get("openDash");
                        }
                        if (od == null) {
                            od = conf().get("openDash");
                        }
                        if (od == null) {
                            od = "";
                        }
                        od = od.trim();
                        boolean fileFlag = "1".equals(od) || "true".equalsIgnoreCase(od);
                        boolean uiReq = freshOpenDash(od);
                        boolean newReq = uiReq && !od.equals(lastReq);
                        if (newReq) {
                            lastReq = od;
                        }
                        if ((fileFlag && !opened) || newReq) {
                            opened = true;
                            openDashboard();
                            if (fileFlag) {
                                // 一次性触发：用掉就把 conf 里那行改回 0，免得每次开 App 都自动进仪表页
                                clearOpenDash();
                            }
                        } else if (!fileFlag && !uiReq) {
                            opened = false;
                        }
                    } catch (Throwable t2) {
                    }
                }
            }
        }, "NinebotSign-dash");
        t.setDaemon(true);
        t.start();
    }

    // =========================================================================
    // 假有效期（2026-10-16 主人：「再加一个开关 就是里面会员时间是9999年的 不用真的有效
    // 看起来是就行了」、「是服务 智能服务里面的服务有效期限」、「月和日也改了」）
    //
    // 那行（服务页 → 智能服务 卡上的「服务有效期：2027.02.22」）是九号自己 setText 上去的，
    // 日期来自实时接口，本地 dex / resources / Gson 转储里都找不到那串「服务有效期」，
    // 追数据源不可靠。这里只在**显示层**做门面：任何 TextView 的文字里出现
    // 「有效期 + YYYY.MM.DD」，整段日期都换成 9999.12.31（分隔符保持原样），真实数据一概不碰。
    // 换完年份是 9999，不再是 19xx/20xx，天然不会二次命中（不递归）。
    // =========================================================================
    /** 界面上的「有效期显示为 9999 年」开关（conf: fakeExpiry=1） */
    static boolean fakeExpiryOn() {
        try {
            String v = conf().get("fakeExpiry");
            return v != null && ConfText.on(v);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 看起来像日期的整串：年(19xx/20xx) + 分隔符 + 月 + 分隔符 + 日，第 2 组是分隔符 */
    static final java.util.regex.Pattern EXPIRE_YEAR = java.util.regex.Pattern.compile(
            "(?<![0-9])(?:19|20)[0-9]{2}([\\s]*)([.\\-/])([\\s]*)[0-9]{1,2}([\\s]*)([.\\-/])([\\s]*)[0-9]{1,2}");

    /** 把带「有效期」的文字里那串日期换成 9999.12.31；没得换返回 null（纯函数，探针直接测） */
    static String expiryText(String s) {
        if (s == null || s.length() == 0 || s.indexOf("有效期") < 0) {
            return null;
        }
        java.util.regex.Matcher m = EXPIRE_YEAR.matcher(s);
        if (!m.find()) {
            return null;
        }
        String sep = m.group(2);
        return m.replaceFirst("9999" + sep + "12" + sep + "31");
    }

    /** 换过的文字（最多记 8 条，免得刷屏） */
    static final Set<String> expirySeen = new LinkedHashSet<String>();

    private void hookFakeExpiry(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            XposedBridge.hookAllMethods(android.widget.TextView.class, "setText", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (!fakeExpiryOn()) {
                        return;
                    }
                    try {
                        Object o = p.thisObject;
                        if (!(o instanceof android.widget.TextView)) {
                            return;
                        }
                        // 只看最终文本（GetText），这样 CharSequence / Spanned / char[] 三种重载都覆盖
                        CharSequence cs = ((android.widget.TextView) o).getText();
                        if (cs == null) {
                            return;
                        }
                        String fixed = expiryText(cs.toString());
                        if (fixed == null) {
                            return;
                        }
                        ((android.widget.TextView) o).setText(fixed);
                        synchronized (expirySeen) {
                            if (expirySeen.size() < 8 && expirySeen.add(fixed)) {
                                log("界面文字：把有效期那串日期换成 9999.12.31（「" + fixed + "」）");
                            }
                        }
                    } catch (Throwable t) {
                    }
                }
            });
            note("OK   android.widget.TextView#setText（假有效期）");
        } catch (Throwable t) {
            note("FAIL android.widget.TextView#setText（假有效期） -> " + t);
            log("界面文字：假有效期 hook 没装上 " + t);
        }
    }


    private void hookWebDiag(final XC_LoadPackage.LoadPackageParam lp) {
        final int[] budget = new int[]{40};
        try {
            XposedHelpers.findAndHookMethod("android.webkit.WebView", lp.classLoader, "loadUrl",
                    String.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            try {
                                if (budget[0] <= 0) {
                                    return;
                                }
                                Object o = p.args[0];
                                String u = o == null ? "" : String.valueOf(o);
                                if (u.startsWith("http")) {
                                    budget[0]--;
                                    log("H5侦察(loadUrl)：" + (u.length() > 260 ? u.substring(0, 260) : u));
                                    if (u.indexOf("taskCenter") >= 0) {
                                        injectTaskH5(p.thisObject);
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            note("OK   android.webkit.WebView#loadUrl（H5侦察）");
        } catch (Throwable t) {
            note("FAIL android.webkit.WebView#loadUrl（H5侦察） -> " + t);
        }
        try {
            XposedHelpers.findAndHookMethod("android.webkit.WebView", lp.classLoader,
                    "addJavascriptInterface", Object.class, String.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            try {
                                Object obj = p.args[0];
                                log("H5侦察(JSBridge)：name=" + p.args[1] + " class="
                                        + (obj == null ? "null" : obj.getClass().getName()));
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            note("OK   android.webkit.WebView#addJavascriptInterface（H5侦察）");
        } catch (Throwable t) {
            note("FAIL android.webkit.WebView#addJavascriptInterface（H5侦察） -> " + t);
        }
    }


    private void hookJsDiag(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            final Class<?> c = XposedHelpers.findClass("cn.ninebot.support.web.JsInterfaceImpl",
                    lp.classLoader);
            final int[] budget = new int[]{60};
            XposedBridge.hookAllMethods(c, "share", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        StringBuilder sb = new StringBuilder();
                        for (Object a : p.args) {
                            String s = String.valueOf(a);
                            sb.append(s.length() > 200 ? s.substring(0, 200) + "…" : s).append(" | ");
                        }
                        log("JS分享侦察(" + p.method.getName() + ")：" + sb);
                    } catch (Throwable ignored) {
                    }
                }
            });
            XposedBridge.hookAllMethods(c, "*", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        if (budget[0] <= 0) {
                            return;
                        }
                        String n = p.method.getName();
                        if ("toString".equals(n) || "hashCode".equals(n) || "equals".equals(n)) {
                            return;
                        }
                        budget[0]--;
                        StringBuilder sb = new StringBuilder();
                        for (Object a : p.args) {
                            String s = String.valueOf(a);
                            sb.append(s.length() > 160 ? s.substring(0, 160) + "…" : s).append(" | ");
                        }
                        log("JS桥侦察：" + n + "(" + sb + ")");
                    } catch (Throwable ignored) {
                    }
                }
            });
            note("OK   JsInterfaceImpl 全方法（JS桥侦察）");
        } catch (Throwable t) {
            note("FAIL JsInterfaceImpl（JS桥侦察） -> " + t);
        }
    }


    private void hookConsoleDiag(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            XposedHelpers.findAndHookMethod("android.webkit.WebChromeClient", lp.classLoader,
                    "onConsoleMessage", String.class, int.class, String.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            try {
                                String msg = String.valueOf(p.args[0]);
                                if (msg != null && msg.indexOf("[NBTASK]") >= 0) {
                                    log("H5任务：" + (msg.length() > 3000 ? msg.substring(0, 3000) : msg));
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            note("OK   WebChromeClient#onConsoleMessage（H5任务抓取）");
        } catch (Throwable t) {
            note("FAIL WebChromeClient#onConsoleMessage（H5任务抓取） -> " + t);
        }
    }


    private static final String TASK_JS = "(function(){if(window.__nbt4){return}window.__nbt4=1;setTimeout(function(){try{var es=document.querySelectorAll('div,span');for(var i=0;i<es.length;i++){var t=(es[i].textContent||'').trim();if(t==='\u6210\u957f\u4efb\u52a1'){es[i].click();console.log('[NBTASK] tab');break}}}catch(e){}},1200);var L=function(s){try{console.log('[NBTASK] '+s)}catch(e){}};var H=null,SENT={},N=0;var OX=XMLHttpRequest.prototype.open,OS=XMLHttpRequest.prototype.send,OH=XMLHttpRequest.prototype.setRequestHeader;XMLHttpRequest.prototype.open=function(m,u){this.__m=m;this.__u=String(u||'');this.__h={};return OX.apply(this,arguments)};XMLHttpRequest.prototype.setRequestHeader=function(k,v){try{this.__h[k]=v}catch(e){}return OH.apply(this,arguments)};function claim(id){try{if(SENT[id]){return}SENT[id]=1;var h={};for(var k in H){h[k]=H[k]}h['Content-Type']='application/json';var tok=null;try{tok=sessionStorage.getItem('LOGIN_TOKEN')}catch(e){}if(tok&&!h['Authorization']){h['Authorization']=tok}L('claim id='+id+' auth='+(h['Authorization']?'yes':'no'));fetch('https://cn-cbu-gateway.ninebot.com/portal/self-service/task/reward',{method:'POST',headers:h,body:JSON.stringify({taskId:id})}).then(function(r){return r.text()}).then(function(x){L('claim-res '+String(x).slice(0,300))}).catch(function(e){L('claim-err '+e)})}catch(e){L('claim-throw '+e)}}try{XMLHttpRequest.prototype.send=function(b){var t=this;try{if(t.__u&&t.__u.indexOf('ninebot.com')>=0&&N<25){N++;t.addEventListener('load',function(){try{L('XHR '+t.__m+' '+t.__u.split('?')[0]+(b?' BODY='+String(b).slice(0,200):'')+' RESP='+String(t.responseText||'').slice(0,220))}catch(e){}});if(t.__u.indexOf('task/v3/list')>=0){t.addEventListener('load',function(){try{H=t.__h;var j=JSON.parse(t.responseText);var arr=(j&&j.data)||[];for(var i=0;i<arr.length;i++){var it=arr[i];if(it.title&&String(it.title).indexOf('分享')>=0){claim(it.taskId)}}}catch(e){L('parse-err '+e)}})}}}catch(e){}return OS.apply(this,arguments)}}catch(e){}L('installed4')})();";

    private static void injectTaskH5(final Object webView) {
        try {
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            final int[] delays = new int[]{250, 600, 1200, 2000};
            for (int i = 0; i < delays.length; i++) {
                final int d = delays[i];
                h.postDelayed(new Runnable() {
                    public void run() {
                        try {
                            XposedHelpers.callMethod(webView, "evaluateJavascript", TASK_JS, null);
                        } catch (Throwable t) {
                            log("H5注入失败：" + t);
                        }
                    }
                }, d);
            }
        } catch (Throwable t) {
            log("H5注入失败：" + t);
        }
    }


    private void hookDbDiag2(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            XposedHelpers.findAndHookMethod("android.database.sqlite.SQLiteOpenHelper", lp.classLoader,
                    "getWritableDatabase", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            try {
                                Object name = XposedHelpers.callMethod(p.thisObject, "getDatabaseName");
                                String nm = String.valueOf(name);
                                if (!dbSeen.add(nm)) {
                                    return;
                                }
                                Object db = p.getResult();
                                StringBuilder sb = new StringBuilder();
                                java.lang.reflect.Method rq = db.getClass().getMethod("rawQuery",
                                        String.class, String[].class);
                                Object c = rq.invoke(db,
                                        "select name from sqlite_master where type='table'",
                                        (Object) new String[0]);
                                android.database.Cursor cu = (android.database.Cursor) c;
                                boolean hasTrack = false;
                                while (cu != null && cu.moveToNext()) {
                                    String tn = cu.getString(0);
                                    sb.append(tn).append(',');
                                    if ("track_result".equals(tn)) {
                                        hasTrack = true;
                                    }
                                }
                                if (cu != null) {
                                    cu.close();
                                }
                                if (hasTrack) {
                                    try {
                                        Object c2 = rq.invoke(db,
                                                "select mileage,duration,max_speed,start_time from track_result"
                                                        + " order by start_time desc limit 3",
                                                (Object) new String[0]);
                                        android.database.Cursor cu2 = (android.database.Cursor) c2;
                                        sb.append(" ROWS[");
                                        while (cu2 != null && cu2.moveToNext()) {
                                            sb.append(cu2.getDouble(0)).append("/")
                                                    .append(cu2.getLong(1)).append("/")
                                                    .append(cu2.getDouble(2)).append("/")
                                                    .append(cu2.getLong(3)).append(";");
                                        }
                                        if (cu2 != null) {
                                            cu2.close();
                                        }
                                        sb.append("]");
                                    } catch (Throwable t3) {
                                        sb.append(" ROWS_ERR:").append(t3);
                                    }
                                }
                                log("库2：" + nm + " 表=" + sb);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            note("OK   SQLiteOpenHelper#getWritableDatabase（库2）");
        } catch (Throwable t) {
            note("FAIL SQLiteOpenHelper#getWritableDatabase（库2） -> " + t);
        }
    }
    private static void scanDbs() {
        try {
            java.io.File base = new java.io.File("/data/user/0/cn.ninebot.ninebot");
            java.util.List<java.io.File> dbs = new java.util.ArrayList<java.io.File>();
            findDb(base, dbs, 0);
            log("扫描：找到 db 文件数=" + dbs.size());
            for (java.io.File db : dbs) {
                try {
                    android.database.sqlite.SQLiteDatabase d = android.database.sqlite.SQLiteDatabase.openDatabase(db.getAbsolutePath(), null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
                    android.database.Cursor c = d.rawQuery("select name from sqlite_master where type='table'", null);
                    StringBuilder sb = new StringBuilder();
                    while (c.moveToNext()) {
                        String n = c.getString(0);
                        sb.append(n).append(',');
                        if (n.indexOf("track") >= 0 || n.indexOf("travel") >= 0 || n.indexOf("trip") >= 0 || n.indexOf("ride") >= 0) {
                            log("扫描：命中表 " + db.getName() + " / " + n);
                            try {
                                android.database.Cursor c2 = d.rawQuery("select * from " + n + " order by rowid desc limit 2", null);
                                if (c2.moveToFirst()) {
                                    StringBuilder h = new StringBuilder();
                                    for (int k = 0; k < c2.getColumnCount(); k++) {
                                        h.append(c2.getColumnName(k)).append('=');
                                        try {
                                            h.append(c2.getString(k));
                                        } catch (Throwable ig) {
                                            h.append('?');
                                        }
                                        h.append(' ');
                                    }
                                    log("扫描：行 " + h.toString());
                                }
                                c2.close();
                            } catch (Throwable t2) {
                                log("扫描：读行失败 " + t2);
                            }
                        }
                    }
                    c.close();
                    d.close();
                    log("扫描：库 " + db.getAbsolutePath().substring(28) + " 表=" + sb.toString());
                } catch (Throwable t) {
                    log("扫描：打不开 " + db.getName() + " " + t);
                }
            }
        } catch (Throwable t) {
            log("扫描：失败 " + t);
        }
    }

    private static void findDb(java.io.File dir, java.util.List<java.io.File> out, int depth) {
        if (depth > 3) {
            return;
        }
        java.io.File[] fs = dir.listFiles();
        if (fs == null) {
            return;
        }
        for (java.io.File f : fs) {
            if (f.isDirectory()) {
                findDb(f, out, depth + 1);
            } else if (f.getName().endsWith(".db") || f.getName().endsWith(".sqlite")) {
                out.add(f);
            }
        }
    }
    private static Object m(Object o, String name, Object... args) {
        try {
            Class<?> c = o.getClass();
            for (java.lang.reflect.Method mm : c.getMethods()) {
                if (!mm.getName().equals(name)) {
                    continue;
                }
                Class<?>[] ps = mm.getParameterTypes();
                if (ps.length != args.length) {
                    continue;
                }
                boolean ok = true;
                for (int i = 0; i < ps.length; i++) {
                    Object a = args[i];
                    Class<?> p = ps[i];
                    if (p.isPrimitive()) {
                        if (!((p == long.class && a instanceof Long) || (p == int.class && a instanceof Integer))) {
                            ok = false;
                        }
                    } else if (a != null && !p.isAssignableFrom(a.getClass())) {
                        ok = false;
                    }
                    if (!ok) {
                        break;
                    }
                }
                if (ok) {
                    mm.setAccessible(true);
                    return mm.invoke(o, args);
                }
            }
        } catch (Throwable t) {
        }
        return null;
    }

    private static final java.util.Set<String> shareSeen = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<String>());
    private static final java.util.Set<String> urlSeen = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<String>());
    private static void hookRespDiag(ClassLoader cl) {
        try {
            XposedBridge.hookAllMethods(cl.loadClass("okhttp3.internal.http.RealInterceptorChain"), "proceed", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        Object r = p.getResult();
                        if (r == null) {
                            return;
                        }
                        String u = String.valueOf(m(r, "request") == null ? null : m(m(r, "request"), "url"));
                        String pth = u;
                        int qi = u.indexOf(63);
                        if (qi > 0) {
                            pth = u.substring(0, qi);
                        }
                        if (urlSeen.add(pth) && urlSeen.size() <= 4000) {
                            log("URL：" + pth);
                        }
                        if (u.indexOf("travel") < 0 && u.indexOf("query-info") < 0 && u.indexOf("task-center") < 0) {
                            return;
                        }
                        Object body = m(r, "peekBody", 400000L);
                        String b = body == null ? "" : String.valueOf(m(body, "string"));
                        log("响应：" + u.substring(0, Math.min(90, u.length())) + " -> " + b.substring(0, Math.min(2500, b.length())));
                    } catch (Throwable t) {
                        log("响应：读失败 " + t);
                    }
                }
            });
            log("OK   okhttp3 RealInterceptorChain#proceed");
        } catch (Throwable t) {
            log("NG   okhttp3 RealInterceptorChain#proceed " + t);
        }
    }

    private static void hookKeyStore(ClassLoader cl) {
        String[] cls = {"cn.ninebot.commonlibs.keystore.NBKeyStore", "cn.ninebot.commonlibs.keystore.NBKeyStoreKt"};
        for (String cn : cls) {
            try {
                final String tag = cn.substring(cn.lastIndexOf('.') + 1);
                XposedBridge.hookAllMethods(cl.loadClass(cn), "aesDecryptData", new XC_MethodHook() {
                    protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                        Object r = p.getResult();
                        if (r instanceof String) {
                            String s = (String) r;
                            log("解密：" + tag + " -> " + s.substring(0, Math.min(1200, s.length())));
                        } else {
                            Object[] as = p.args;
                            StringBuilder sb = new StringBuilder();
                            for (int i = 0; i < (as == null ? 0 : as.length) && i < 3; i++) {
                                sb.append(String.valueOf(as[i])).append(" | ");
                            }
                            log("解密：" + tag + " 调参 " + sb + " 结果=" + (r == null ? "null" : r.getClass().getSimpleName()));
                        }
                    }
                });
                XposedBridge.hookAllMethods(cl.loadClass(cn), "aesDecryptDataSafe", new XC_MethodHook() {
                    protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                        Object r = p.getResult();
                        if (r instanceof String) {
                            String s = (String) r;
                            log("解密Safe：" + tag + " -> " + s.substring(0, Math.min(1200, s.length())));
                        }
                    }
                });
                log("OK   " + cn + " aesDecrypt");
            } catch (Throwable t) {
                log("NG   " + cn + " aesDecrypt " + t);
            }
        }
    }
    private static void hookRnBridge(ClassLoader cl) {
        try {
            XposedBridge.hookAllMethods(cl.loadClass("com.facebook.react.bridge.CatalystInstanceImpl"), "callNativeModules", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        Object[] as = p.args;
                        if (as == null || as.length < 3) {
                            return;
                        }
                        String s = String.valueOf(as[1]) + " " + String.valueOf(as[2]);
                        if (s.indexOf("travel") < 0 && s.indexOf("peed") < 0 && s.indexOf("rack") < 0) {
                            return;
                        }
                        log("RN桥：" + s.substring(0, Math.min(1500, s.length())));
                    } catch (Throwable t) {
                    }
                }
            });
            log("OK   CatalystInstanceImpl#callNativeModules");
        } catch (Throwable t) {
            log("NG   CatalystInstanceImpl#callNativeModules " + t);
        }
    }
    private static void hookShareDiag(ClassLoader cl) {
        String[] cs = {"cn.ninebot.moment.manager.MomentShareManager", "cn.ninebot.moment.manager.MomentShareActivity", "cn.ninebot.moment.track.SpecialShareClick"};
        for (String cn : cs) {
            try {
                final String tag = cn.substring(cn.lastIndexOf('.') + 1);

            } catch (Throwable ig) {
            }
            try {
                Class<?> c = cl.loadClass(cn);
                for (java.lang.reflect.Method mm : c.getDeclaredMethods()) {
                    final String mn = mm.getName();
                    try {
                        XposedBridge.hookAllMethods(c, mn, new XC_MethodHook() {
                            protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                                try {
                                    Object[] as = p.args;
                                    StringBuilder sb = new StringBuilder();
                                    for (int i = 0; i < (as == null ? 0 : as.length) && i < 3; i++) {
                                        String v = String.valueOf(as[i]);
                                        sb.append(v.length() > 80 ? v.substring(0, 80) : v).append("¦");
                                    }
                                    Object r = p.getResult();
                                    String rs = r == null ? "null" : String.valueOf(r);
                                    if (rs.length() > 120) {
                                        rs = rs.substring(0, 120);
                                    }
                                    String tgx = p.method.getDeclaringClass().getSimpleName();
                                    log("分享：" + tgx + "#" + mn + "(" + sb + ") => " + rs);
                                } catch (Throwable t) {
                                }
                            }
                        });
                    } catch (Throwable ig2) {
                    }
                }
                log("OK   " + cn + " 分享钩子");
            } catch (Throwable t) {
                log("NG   " + cn + " " + t);
            }
        }
    }
    private static void hookShareDiag2(ClassLoader cl) {
        try {
            XposedBridge.hookAllMethods(cl.loadClass("com.facebook.react.modules.share.ShareModule"), "open", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        Object[] as = p.args;
                        String s = as != null && as.length > 1 ? String.valueOf(as[1]) : "";
                        log("分享RN：" + (s.length() > 300 ? s.substring(0, 300) : s));
                    } catch (Throwable t) {
                    }
                }
            });
            log("OK   ShareModule#open");
        } catch (Throwable t) {
            log("NG   ShareModule#open " + t);
        }
        try {
            XposedBridge.hookAllMethods(android.app.Activity.class, "onActivityResult", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        Object[] as = p.args;
                        if (as == null || as.length < 2) {
                            return;
                        }
                        int rc = ((Integer) as[0]).intValue();
                        int res = ((Integer) as[1]).intValue();
                        String act = p.thisObject.getClass().getSimpleName();
                        if (shareSeen.add(act + ":" + rc + ":" + res) && shareSeen.size() < 60) {
                            log("分享回调：" + act + " req=" + rc + " res=" + res);
                        }
                    } catch (Throwable t) {
                    }
                }
            });
            log("OK   Activity#onActivityResult(分享回调)");
        } catch (Throwable t) {
            log("NG   Activity#onActivityResult " + t);
        }
    }
    private static void hookWxShare(ClassLoader cl) {
        String[] cls = {"com.tencent.mm.opensdk.openapi.WXApiImplV10", "com.tencent.tauth.Tencent"};
        String[] mns = {"sendReq", "shareToQQ", "shareToQzone"};
        for (int i = 0; i < cls.length; i++) {
            for (String mn : mns) {
                try {
                    XposedBridge.hookAllMethods(cl.loadClass(cls[i]), mn, new XC_MethodHook() {
                        protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                            try {
                                StringBuilder sb = new StringBuilder();
                                StackTraceElement[] st = Thread.currentThread().getStackTrace();
                                for (int k = 2; k < st.length && k < 8; k++) {
                                    sb.append(st[k].getClassName().substring(st[k].getClassName().lastIndexOf('.') + 1)).append('.').append(st[k].getMethodName()).append(" | ");
                                }
                                log("微信分享：" + p.method.getName() + " => " + p.getResult() + " 调用链 " + sb);
                            } catch (Throwable t) {
                            }
                        }
                    });
                    log("OK   " + cls[i] + "#" + mn);
                } catch (Throwable t) {
                    log("NG   " + cls[i] + "#" + mn);
                }
            }
        }
    }
    private static void hookShareDiag3(ClassLoader cl) {
        try {
            Class<?> c = cl.loadClass("cn.ninebot.moment.MomentsProviderImpl");
            for (java.lang.reflect.Method mm : c.getDeclaredMethods()) {
                try {
                    XposedBridge.hookAllMethods(c, mm.getName(), new XC_MethodHook() {
                        protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                            try {
                                Object[] as = p.args;
                                StringBuilder sb = new StringBuilder();
                                for (int i = 0; i < (as == null ? 0 : as.length) && i < 3; i++) {
                                    String v = String.valueOf(as[i]);
                                    sb.append(v.length() > 60 ? v.substring(0, 60) : v).append('|');
                                }
                                log("分享流程：MomentsProviderImpl#" + p.method.getName() + "(" + sb + ")");
                            } catch (Throwable t) {
                            }
                        }
                    });
                } catch (Throwable ig) {
                }
            }
            log("OK   MomentsProviderImpl 全部方法");
        } catch (Throwable t) {
            log("NG   MomentsProviderImpl " + t);
        }
        try {
            XposedBridge.hookAllMethods(android.content.ContextWrapper.class, "startActivity", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        Object it = p.args != null && p.args.length > 0 ? p.args[0] : null;
                        if (!(it instanceof android.content.Intent)) {
                            return;
                        }
                        android.content.Intent in = (android.content.Intent) it;
                        String comp = String.valueOf(in.getComponent());
                        String pkg = String.valueOf(in.getPackage());
                        String s = comp + " " + pkg;
                        if (s.indexOf("tencent") < 0 && s.indexOf("mm") < 0 && s.indexOf("qzone") < 0 && s.indexOf("moment") < 0) {
                            return;
                        }
                        StringBuilder sb = new StringBuilder();
                        StackTraceElement[] st = Thread.currentThread().getStackTrace();
                        for (int k = 2; k < st.length && k < 9; k++) {
                            sb.append(st[k].getClassName().substring(st[k].getClassName().lastIndexOf('.') + 1)).append('.').append(st[k].getMethodName()).append(" | ");
                        }
                        log("分享目标：" + s + " action=" + in.getAction() + " 调用链 " + sb);
                    } catch (Throwable t) {
                    }
                }
            });
            log("OK   ContextWrapper#startActivity(分享目标)");
        } catch (Throwable t) {
            log("NG   startActivityForResult " + t);
        }
    }
    private static void hookFakeShare(ClassLoader cl) {
        try {
            XposedBridge.hookAllMethods(cl.loadClass("com.tencent.mm.opensdk.channel.MMessageActV2"), "send", new XC_MethodHook() {
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (!fakeShareOn()) {
                            return;
                        }
                        p.setResult(Boolean.TRUE);
                        shareBlocked = true;
                        log("伪造分享：拦下微信启动（MMessageActV2#send）");
                    } catch (Throwable t) {
                    }
                }
            });
            log("OK   MMessageActV2#send(伪造分享)");
        } catch (Throwable t) {
            log("NG   MMessageActV2 " + t);
        }
    }

    static boolean fakeShareOn() {
        String v = conf().get("fakeShare");
        return v != null && (v.equals("1") || v.equals("true") || v.equals("on"));
    }
    static android.app.Activity sWebAct;
    static volatile boolean shareBlocked;

    static boolean autoShareOn() {
        String v = conf().get("autoShare");
        return v != null && (v.equals("1") || v.equals("true") || v.equals("on"));
    }

    private static void tapAt(final android.app.Activity act, final int x, final int y, final String tag) {
        try {
            final android.view.View dv = act.getWindow().getDecorView();
            final long t0 = android.os.SystemClock.uptimeMillis();
            final android.view.MotionEvent d = android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, x, y, 0);
            d.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            final android.view.MotionEvent u = android.view.MotionEvent.obtain(t0, t0 + 60, android.view.MotionEvent.ACTION_UP, x, y, 0);
            u.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            dv.post(new Runnable() {
                public void run() {
                    dv.dispatchTouchEvent(d);
                    dv.dispatchTouchEvent(u);
                }
            });
            log("自动分享：" + tag + " (" + x + "," + y + ")");
        } catch (Throwable t) {
            log("自动分享：点击失败 " + tag + " " + t);
        }
    }

    private static void hookAutoShareFlow(ClassLoader cl) {
        startNewFlow();
    }
    static void openTaskCenter() {
        try {
            android.content.Context ctx = (android.content.Context) Class.forName("android.app.AndroidAppHelper").getMethod("currentApplication").invoke(null);
            if (ctx == null) {
                log("自动领取：拿不到上下文");
                return;
            }
            String url = "https://h5-bj.ninebot.com/ninebotApp/#/taskCenter?immersed=1&statusbar=light&category=motor&language=zh&app_version=610114116&is_dark=0&androidStatusBarHeight=144";
            android.content.Intent in = new android.content.Intent();
            in.setClassName(ctx.getPackageName(), "cn.ninebot.support.web.WebActivity");
            in.putExtra("web_url", url);
            in.putExtra("title", "\u4efb\u52a1\u4e2d\u5fc3");
            in.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(in);
            final android.os.Handler h2 = new android.os.Handler(android.os.Looper.getMainLooper());
            h2.postDelayed(new Runnable() {
                public void run() {
                    log("自动领取：等待脚本自行拉取成长任务");
                }
            }, 7000);
            log("自动领取：已打开任务中心 H5");
        } catch (Throwable t) {
            log("自动领取：打开失败 " + t);
        }
    }
    private static void hookWebIntent(ClassLoader cl) {
        try {
            XposedBridge.hookAllMethods(cl.loadClass("cn.ninebot.support.web.WebActivity"), "onCreate", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        android.app.Activity a = (android.app.Activity) p.thisObject;
                        android.content.Intent in = a.getIntent();
                        android.os.Bundle b = in == null ? null : in.getExtras();
                        StringBuilder sb = new StringBuilder();
                        if (b != null) {
                            for (String k : b.keySet()) {
                                String v = String.valueOf(b.get(k));
                                sb.append(k).append('=').append(v.length() > 120 ? v.substring(0, 120) : v).append(" ; ");
                            }
                        }
                        log("H5页面参数：data=" + (in == null ? "" : in.getDataString()) + " extras=[" + sb + "]");
                    } catch (Throwable t) {
                    }
                }
            });
            XposedBridge.hookAllMethods(cl.loadClass("cn.ninebot.support.web.WebActivity"), "onResume", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    sWebAct = (android.app.Activity) p.thisObject;
                }
            });
            log("OK   WebActivity#onCreate(参数)");
        } catch (Throwable t) {
            log("NG   WebActivity#onCreate " + t);
        }
    }

    private static void hookRnIntent(ClassLoader cl) {
        try {
            XposedBridge.hookAllMethods(cl.loadClass("cn.ninebot.react.NBReactActivity"), "onCreate", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        android.app.Activity a = (android.app.Activity) p.thisObject;
                        android.content.Intent in = a.getIntent();
                        StringBuilder sb = new StringBuilder();
                        android.os.Bundle b = in == null ? null : in.getExtras();
                        if (b != null) {
                            for (String k : b.keySet()) {
                                String v = String.valueOf(b.get(k));
                                sb.append(k).append('=').append(v.length() > 200 ? v.substring(0, 200) : v).append(" ; ");
                            }
                        }
                        log("RN页面参数：cls=" + a.getClass().getName() + " data=" + (in == null ? "" : in.getDataString()) + " extras=[" + sb + "]");
                    } catch (Throwable t) {
                    }
                }
            });
            XposedBridge.hookAllMethods(cl.loadClass("cn.ninebot.react.NBReactActivity"), "onResume", new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        android.content.Intent in = ((android.app.Activity) p.thisObject).getIntent();
                        String route = in == null ? null : in.getStringExtra("route");
                        if (!"MomentDetail".equals(route) || ultraArmed) {
                            return;
                        }
                        if (!"1".equals(conf().get("autoShare"))) {
                            return;
                        }
                        ultraArmed = true;
                        log("极速：帖子页就绪，1.2s 后点分享");
                        final android.os.Handler hu = new android.os.Handler(android.os.Looper.getMainLooper());
                        hu.postDelayed(new Runnable() { public void run() { tapStep(737, 2452, "分享"); } }, 2300);
                        hu.postDelayed(new Runnable() { public void run() { tapStep(456, 1877, "微信"); } }, 3300);
                        hu.postDelayed(new Runnable() { public void run() { try { openTaskCenter(); } catch (Throwable t) {} } }, 4300);
                    } catch (Throwable t) {
                    }
                }
            });
            log("OK   NBReactActivity#onResume(极速触发)");
        } catch (Throwable t) {
            log("NG   NBReactActivity#onCreate " + t);
        }
    }

    static volatile boolean flowStarted;
    static volatile boolean ultraArmed;



    static String todayKey() {
        return new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date());
    }
    static boolean autoShareTodayDone() {
        try {
            File d = dataDir();
            if (d == null) return false;
            File ff = new File(d, "ninebot-autoshare-day.txt");
            if (!ff.exists()) return false;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(ff), "UTF-8"));
            String ln = r.readLine();
            r.close();
            return todayKey().equals(ln == null ? "" : ln.trim());
        } catch (Throwable t) {
            return false;
        }
    }
    static void autoShareMarkToday() {
        try {
            File d = dataDir();
            if (d == null) return;
            File ff = new File(d, "ninebot-autoshare-day.txt");
            java.io.FileOutputStream o = new java.io.FileOutputStream(ff);
            o.write(todayKey().getBytes("UTF-8"));
            o.close();
        } catch (Throwable t) {
            log("写自动分享日期失败 " + t);
        }
    }
    private static void startNewFlow() {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        for (int i = 0; i < 20; i++) {
            final int n = i;
            h.postDelayed(new Runnable() {
                public void run() {
                    try {
                        if (!"1".equals(conf().get("autoShare"))) {
                            return;
                        }
                        if (autoShareTodayDone()) {
                            return;
                        }
                        if (sTopAct == null) {
                            return;
                        }
                        if (flowStarted) {
                            return;
                        }
                        flowStarted = true;
                        autoShareMarkToday();
                        log("自动分享：新流程启动");
                        openPostDirect(sTopAct);
                    } catch (Throwable t) {
                    }
                }
            }, i * 700);
        }
    }

    private static void openPostDirect(android.content.Context ctx) {
        try {
            String pid = conf().get("postId");
            if (pid == null || pid.length() < 3) {
                pid = "22716571";
            }
            android.content.Intent in = new android.content.Intent();
            in.setClassName(ctx.getPackageName(), "cn.ninebot.react.NBReactActivity");
            in.putExtra("module_name", "TimelineModule");
            in.putExtra("from_rn", "TimelineModule");
            in.putExtra("prePgId", "mts");
            in.putExtra("page_location", "2");
            in.putExtra("route", "MomentDetail");
            in.putExtra("circle_id", pid);
            in.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(in);
            log("自动分享：直接打开帖子 circle_id=" + pid);
        } catch (Throwable t) {
            log("自动分享：打开帖子失败 " + t);
        }
    }

    private static void exportRnBundle() {
        try {
            java.io.File src = new java.io.File("/data/user/0/cn.ninebot.ninebot/files/RNPackage/TrackNew");
            java.io.File dst = new java.io.File("/sdcard/Android/data/cn.ninebot.ninebot/files/rnexport");
            dst.mkdirs();
            int n = copyTree(src, dst);
            log("RN 包已导出，文件数=" + n + " -> " + dst.getAbsolutePath());
        } catch (Throwable t) {
            log("RN 导出失败：" + t);
        }
    }

    private static int copyTree(java.io.File src, java.io.File dst) throws java.io.IOException {
        java.io.File[] fs = src.listFiles();
        int n = 0;
        if (fs == null) {
            return 0;
        }
        for (java.io.File c : fs) {
            String p = c.getAbsolutePath();
            if (p.indexOf("/res/") >= 0) {
                continue;
            }
            java.io.File out = new java.io.File(dst, c.getName());
            if (c.isDirectory()) {
                out.mkdirs();
                n += copyTree(c, out);
                continue;
            }
            if (c.length() > 30L * 1024 * 1024) {
                continue;
            }
            java.io.FileInputStream in = new java.io.FileInputStream(c);
            java.io.FileOutputStream o = new java.io.FileOutputStream(out);
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                o.write(buf, 0, r);
            }
            in.close();
            o.close();
            n++;
        }
        return n;
    }
    private static final java.util.Set<String> dbSeen = new java.util.HashSet<String>();

    private void hookDbDiag(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            XposedHelpers.findAndHookMethod("android.database.sqlite.SQLiteDatabase", lp.classLoader,
                    "openDatabase", String.class, android.database.sqlite.SQLiteDatabase.CursorFactory.class,
                    int.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            try {
                                String path = (String) p.args[0];
                                if (path == null || !dbSeen.add(path)) {
                                    return;
                                }
                                Object db = p.getResult();
                                StringBuilder sb = new StringBuilder();
                                try {
                                    java.lang.reflect.Method rq = db.getClass().getMethod("rawQuery",
                                            String.class, String[].class);
                                    Object c = rq.invoke(db,
                                            "select name from sqlite_master where type='table'",
                                            (Object) new String[0]);
                                    android.database.Cursor cu = (android.database.Cursor) c;
                                    boolean hasTrack = false;
                                    while (cu != null && cu.moveToNext()) {
                                        String tn = cu.getString(0);
                                        sb.append(tn).append(',');
                                        if ("track_result".equals(tn)) {
                                            hasTrack = true;
                                        }
                                    }
                                    if (cu != null) {
                                        cu.close();
                                    }
                                    if (hasTrack) {
                                        try {
                                            Object c2 = rq.invoke(db,
                                                    "select mileage,duration,max_speed,start_time from track_result"
                                                            + " order by start_time desc limit 3",
                                                    (Object) new String[0]);
                                            android.database.Cursor cu2 = (android.database.Cursor) c2;
                                            sb.append(" ROWS[");
                                            while (cu2 != null && cu2.moveToNext()) {
                                                sb.append(cu2.getDouble(0)).append("/")
                                                        .append(cu2.getLong(1)).append("/")
                                                        .append(cu2.getDouble(2)).append("/")
                                                        .append(cu2.getLong(3)).append(";");
                                            }
                                            if (cu2 != null) {
                                                cu2.close();
                                            }
                                            sb.append("]");
                                        } catch (Throwable t3) {
                                            sb.append(" ROWS_ERR:").append(t3);
                                        }
                                    }
                                } catch (Throwable t2) {
                                    sb.append("ERR:").append(t2);
                                }
                                log("数据库：" + path + " 表=" + sb);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            note("OK   SQLiteDatabase#openDatabase（数据库侦察）");
        } catch (Throwable t) {
            note("FAIL SQLiteDatabase#openDatabase（数据库侦察） -> " + t);
        }
    }
    private static volatile android.app.Activity sTopAct;

    private void hookAutoShare(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            XposedHelpers.findAndHookMethod("android.app.Activity", lp.classLoader, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        sTopAct = (android.app.Activity) p.thisObject;
                    } catch (Throwable ignored) {
                    }
                }
            });
            note("OK   Activity#onResume（自动分享定位）");
        } catch (Throwable t) {
            note("FAIL Activity#onResume（自动分享定位） -> " + t);
        }
        { if (true) { startNewFlow(); return; } }
        try {
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.postDelayed(new Runnable() {
                public void run() {
                    try {
                        if (!"1".equals(conf().get("autoShare"))) {
                            return;
                        }
                        android.app.Activity a = sTopAct;
                        if (a == null) {
                            log("自动分享：没有前台 Activity，跳过");
                            return;
                        }
                        log("自动分享：开始，点底部「发现」");
                        h.postDelayed(new Runnable() {
                            public void run() {
                                tapStep(347, 2506, "发现");
                            }
                        }, 1000);
                        h.postDelayed(new Runnable() {
                            public void run() {
                                tapStep(322, 1096, "帖子");
                            }
                        }, 8000);
                        h.postDelayed(new Runnable() {
                            public void run() {
                                tapStep(737, 2452, "分享");
                            }
                        }, 16000);
                        h.postDelayed(new Runnable() {
                            public void run() {
                                tapStep(456, 1877, "微信");
                            }
                        }, 20000);
                        h.postDelayed(new Runnable() {
                            public void run() {
                                backToNinebot();
                            }
                        }, 22000);
                        h.postDelayed(new Runnable() {
                            public void run() {
                                backToNinebot();
                            }
                        }, 27000);
                        h.postDelayed(new Runnable() {
                            public void run() {
                                tapStep(1050, 2520, "我的");
                            }
                        }, 32000);
                        h.postDelayed(new Runnable() {
                            public void run() {
                                tapStep(625, 1927, "任务中心");
                            }
                        }, 36000);
                        h.postDelayed(new Runnable() {
                            public void run() {
                                tapStep(514, 808, "成长任务");
                            }
                        }, 47000);
                    } catch (Throwable t) {
                        log("自动分享失败：" + t);
                    }
                }
            }, 7000);
        } catch (Throwable ignored) {
        }
    }

    private static void backToNinebot() {
        try {
            android.content.Context ctx = null;
            try {
                ctx = (android.content.Context) XposedHelpers.callStaticMethod(
                        XposedHelpers.findClass("android.app.AndroidAppHelper", null),
                        "currentApplication");
            } catch (Throwable ignored) {
            }
            if (ctx == null) {
                android.app.Activity a0 = sTopAct;
                ctx = a0;
            }
            if (ctx == null) {
                log("自动分享：拉回九号失败（拿不到 Context）");
                return;
            }
            android.content.Intent i = ctx.getPackageManager()
                    .getLaunchIntentForPackage("cn.ninebot.ninebot");
            if (i == null) {
                log("自动分享：拉回九号失败（launch intent 为空）");
                return;
            }
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ctx.startActivity(i);
            log("自动分享：已把九号拉回前台");
        } catch (Throwable t) {
            log("自动分享：拉回九号失败 " + t);
        }
    }

    private static void tapStep(final int x, final int y, final String tag) {
        try {
            final android.app.Activity a = sTopAct;
            if (a == null) {
                log("自动分享：点" + tag + " 时没有前台 Activity");
                return;
            }
            final android.view.View dv = a.getWindow().getDecorView();
            long t = android.os.SystemClock.uptimeMillis();
            final android.view.MotionEvent d = android.view.MotionEvent.obtain(t, t,
                    android.view.MotionEvent.ACTION_DOWN, x, y, 0);
            final android.view.MotionEvent u = android.view.MotionEvent.obtain(t, t + 90,
                    android.view.MotionEvent.ACTION_UP, x, y, 0);
            d.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            u.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            boolean ok = dv.dispatchTouchEvent(d);
            dv.postDelayed(new Runnable() {
                public void run() {
                    dv.dispatchTouchEvent(u);
                }
            }, 90);
            log("自动分享：点" + tag + " (" + x + "," + y + ") => " + ok);
        } catch (Throwable t) {
            log("自动分享：点" + tag + " 失败 " + t);
        }
    }

    private void hookNetDiag(final XC_LoadPackage.LoadPackageParam lp) {
        try {
            final int[] budget = new int[]{15};
            final java.util.Set<String> seen = new java.util.HashSet<String>();
            final boolean[] fired = new boolean[]{false};
            XposedHelpers.findAndHookMethod("okhttp3.Request$Builder", lp.classLoader, "build",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            try {
                                if (budget[0] <= 0) {
                                    return;
                                }
                                Object req = p.getResult();
                                if (req == null) {
                                    return;
                                }
                                final String u = String.valueOf(XposedHelpers.callMethod(req, "url"));
                                if (u.indexOf("ninebot.com") < 0) {
                                    return;
                                }
                                final int q = u.indexOf('?');
                                final String key = q < 0 ? u : u.substring(0, q);
                                final boolean hot = u.indexOf("task-center") >= 0 || u.indexOf("share") >= 0 || u.indexOf("circle") >= 0;
                                final boolean ana = u.indexOf("snssdk") >= 0;
                                if (!hot && !ana) {
                                    if (budget[0] <= 0) {
                                        return;
                                    }
                                    budget[0]--;
                                }
                                if (!ana && !seen.add(key)) {
                                    return;
                                }
                                String hs = String.valueOf(XposedHelpers.callMethod(req, "headers"));
                                if (hs.length() > 2200) {
                                    hs = hs.substring(0, 2200) + "…";
                                }
                                String bodyText = "";
                                try {
                                    Object b = XposedHelpers.callMethod(req, "body");
                                    if (b != null) {
                                        Class<?> bufCls = XposedHelpers.findClass("okio.Buffer", lp.classLoader);
                                        Object buf = bufCls.getDeclaredConstructor().newInstance();
                                        XposedHelpers.callMethod(b, "writeTo", buf);
                                        bodyText = String.valueOf(XposedHelpers.callMethod(buf, "readUtf8"));
                                        final int cap = ana ? 6000 : 900;
                                        if (bodyText.length() > cap) {
                                            bodyText = bodyText.substring(0, cap) + "…";
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                                if (ana) {
                                    log("埋点：" + u + "\nBODY=" + bodyText);
                                } else {
                                    log("接口侦察：" + u + "\n" + hs + (bodyText.isEmpty() ? "" : "\nBODY=" + bodyText));
                                }
                                if (!fired[0]) {
                                    String uid = hdr(req, "Uid");
                                    if (uid != null && !uid.isEmpty()) {
                                        fired[0] = true;
                                        sUid = uid;
                                        sDeviceId = hdr(req, "Device-Id");
                                        sClientVer = hdr(req, "Client-Ver");
                                        sPlatformVer = hdr(req, "Platform-Ver");
                                        sRegionx = hdr(req, "Regionx");
                                        sLoginCountry = hdr(req, "Login-Country");
                                        new Thread(new Runnable() {
                                            public void run() {
                                                try {
                                                    Thread.sleep(4000);
                                                } catch (Throwable ignored) {
                                                }
                                                diagTaskCall();
                                            }
                                        }).start();
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            note("OK   okhttp3.Request$Builder#build（接口侦察）");
        } catch (Throwable t) {
            note("FAIL okhttp3.Request$Builder#build（接口侦察） -> " + t);
        }
    }

    // =========================================================================
    // 任务接口试验（临时，验证 app-api 能否直接调用）
    // =========================================================================
    static volatile String sUid, sDeviceId, sClientVer, sPlatformVer, sRegionx, sLoginCountry;

    static String hdr(Object req, String name) {
        try {
            Object hdrs = XposedHelpers.callMethod(req, "headers");
            Object v = XposedHelpers.callMethod(hdrs, "get", name);
            return v == null ? null : String.valueOf(v);
        } catch (Throwable t) {
            return null;
        }
    }

    static String nz(String s, String d) {
        return s == null || s.isEmpty() ? d : s;
    }

    static byte[] readAllStream(java.io.InputStream is) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            bo.write(buf, 0, n);
        }
        is.close();
        return bo.toByteArray();
    }

    static String diagPost(String url, String body) {
        return diagPost(url, body, "application/json; charset=utf-8");
    }

    static String diagPost(String url, String body, String ctype) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestMethod("POST");
            c.setRequestProperty("Platform", "Android");
            c.setRequestProperty("Platform-Ver", nz(sPlatformVer, "16"));
            c.setRequestProperty("Client-Ver", nz(sClientVer, "610114116"));
            c.setRequestProperty("Service-Time", String.valueOf(System.currentTimeMillis()));
            c.setRequestProperty("Language", "zh");
            c.setRequestProperty("Sys-Language", "zh-cn");
            c.setRequestProperty("Request-Id", java.util.UUID.randomUUID().toString().replace("-", ""));
            c.setRequestProperty("Business-Type", "1");
            c.setRequestProperty("Regionx", nz(sRegionx, "bj"));
            c.setRequestProperty("Login-Country", nz(sLoginCountry, "CN"));
            c.setRequestProperty("Uid", nz(sUid, ""));
            c.setRequestProperty("Device-Id", nz(sDeviceId, ""));
            c.setRequestProperty("Content-Type", ctype);
            c.setRequestProperty("Accept", "application/json");
            byte[] b = body.getBytes("UTF-8");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(b.length);
            java.io.OutputStream os = c.getOutputStream();
            os.write(b);
            os.flush();
            os.close();
            int code = c.getResponseCode();
            java.io.InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String r = is == null ? "" : new String(readAllStream(is), "UTF-8");
            return code + " " + (r.length() > 500 ? r.substring(0, 500) : r);
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    static void diagTaskCall() {
        final String taskId = "1823622692036079618";
        final String base = "https://cn-cbu-gateway.ninebot.com/app-api/task-center/v1/finish";
        log("任务接口试验：uid=" + sUid + " dev=" + sDeviceId);
        String[][] trials = new String[][]{
                {"json-str", "{\"taskId\":\"" + taskId + "\"}", "application/json; charset=utf-8"},
                {"json-num", "{\"taskId\":" + taskId + "}", "application/json; charset=utf-8"},
                {"json-typed", "{\"taskId\":\"" + taskId + "\",\"typeCode\":2}", "application/json; charset=utf-8"},
                {"form", "taskId=" + taskId, "application/x-www-form-urlencoded"}
        };
        for (int i = 0; i < trials.length; i++) {
            log("finish[" + trials[i][0] + "] → " + diagPost(base, trials[i][1], trials[i][2]));
        }
    }

    // =========================================================================
    // 日志 / 提示
    // =========================================================================
    static void note(String s) {
        hookLog.add(s);
    }
    static void log(String msg) {
        String line = TAG + msg;
        try {
            XposedBridge.log(line);
        } catch (Throwable t) {
        }
        // 同时丢一份到 logcat：这样在电脑上 `adb logcat -s NinebotSign` 就能看到模块自己的
        // 诊断，不用让用户去 LSPosed 里导日志（导日志一次要来回好几轮）
        try {
            android.util.Log.i("NinebotSign", msg);
        } catch (Throwable t) {
        }
        appendFile(msg);
    }

    static void appendFile(String msg) {
        Context c = appCtx;
        if (c == null) {
            return;
        }
        try {
            File dir = c.getExternalFilesDir(null);
            if (dir == null) {
                dir = c.getFilesDir();
            }
            if (dir == null) {
                return;
            }
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File f = new File(dir, "ninebot-sign.log");
            FileOutputStream fos = new FileOutputStream(f, true);
            String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
                    + "  " + msg + "\n";
            fos.write(line.getBytes("UTF-8"));
            fos.close();
        } catch (Throwable t) {
        }
    }

    static void toast(final String msg) {
        final Context c = appCtx;
        if (c == null) {
            return;
        }
        try {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                public void run() {
                    try {
                        Toast.makeText(c, msg, Toast.LENGTH_LONG).show();
                    } catch (Throwable t) {
                    }
                }
            });
        } catch (Throwable t) {
        }
    }

    // =========================================================================
    // 杂项
    // =========================================================================
    static String str(Object[] args, int i) {
        if (args == null || i >= args.length || args[i] == null) {
            return "null";
        }
        return String.valueOf(args[i]);
    }

    static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    /** 睡一会儿，被打断也不抛（这个方法多半跑在后台线程里） */
    static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 从响应体里认出「今天已经签过了」。
     *
     * 判定今日是否已签原本有两条路：签到接口返回 code == 0（刚签成功），
     * 或者 status 接口返回 code == 0 且 data.currentSignStatus == 1（早先签过）。
     * 但 status 的字段名是从第三方脚本抄来的、没有官方文档，万一字段名变了，
     * 一条无害的重复签到会被误报成失败，用户就分不清到底坏没坏。
     * 所以这里加第三重兜底：响应原文里明确出现「已签到 / already / repeat」，
     * 就按已签到处理。匹配故意收得很窄，正常报错（参数错、凭据过期）不会误命中。
     */
    static boolean isAlreadySigned(String body) {
        if (body == null) {
            return false;
        }
        String s = body.toLowerCase(Locale.US);
        return body.contains("已签到") || s.contains("already") || s.contains("repeat");
    }

    static String clip(String s, int n) {
        if (s == null) {
            return "null";
        }
        return s.length() <= n ? s : s.substring(0, n) + "...(+" + (s.length() - n) + ")";
    }

    static String mask(String s) {
        if (s == null) {
            return "null";
        }
        if (s.length() <= 20) {
            return "***len=" + s.length();
        }
        return s.substring(0, 10) + "…" + s.substring(s.length() - 6) + " (len=" + s.length() + ")";
    }

    /** 把候选列表按尝试顺序打成一行，方便从日志判断「到底试了哪几个」 */
    static String candidateSummary(Collection<String> cands) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String c : cands) {
            if (n++ > 0) {
                sb.append(" | ");
            }
            sb.append(mask(c));
            if (n >= 12) {
                break;
            }
        }
        return sb.toString();
    }

}
