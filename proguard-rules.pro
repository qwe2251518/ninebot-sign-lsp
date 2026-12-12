# ===== 九号自动签到模块的 R8 规则（步骤 A3）=====
# 红线：模块自己的类一个都不许被裁剪或改名。
# SignHook 是 assets/xposed_init 里写死的入口，靠反射装载，改名即失效。
-keep class com.ninebotsign.lsp.** { *; }

# ConfProvider 直接引用 SettingsActivity.PREF / SettingsActivity.VEHICLE_SRC（@JvmField 静态字段）
-keepclassmembers class com.ninebotsign.lsp.SettingsActivity {
    public static java.lang.String PREF;
    public static java.lang.String VEHICLE_SRC;
}

# Xposed API 82 是 compileOnly，运行时由 Vector/LSPosed 提供，R8 不必也管不了
-dontwarn de.robv.android.xposed.**
-dontwarn org.apache.http.**

# Kotlin/Compose 需要保留元数据，否则组合体与 @JvmField 反射会出问题
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-keepclassmembers class kotlin.Metadata { public <methods>; }
