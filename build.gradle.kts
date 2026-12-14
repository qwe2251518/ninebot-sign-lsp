// 九号自动签到模块 —— Gradle 构建（步骤 A1：只换构建链，功能与 3.2 完全一致）
// 旧 build.ps1 保留不动，可用 `git checkout pre-gradle-3.2` 整体回滚。
//
// 迁移要点：
//   * 源码目录仍是 module/src（Java），不搬文件，避免与注入端逻辑产生 diff；
//   * api-82.jar 走 compileOnly：Xposed API 只在编译期可见，绝不打进 APK；
//   * manifest / res / assets 指向 module/ 下原文件，xposed 三项 meta-data 原样保留；
//   * 签名沿用仓库里的 debug.keystore（与 3.2 同一个证书），保证 adb install -r 能直接覆盖。
plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
}

// 工具链目录：与 build.ps1 相同的约定，NINEBOT_TOOLCHAIN 可覆盖
val toolchain: String = (System.getenv("NINEBOT_TOOLCHAIN")
    ?: "${System.getenv("USERPROFILE")}/.ninebot-toolchain").replace('\\', '/')

val modTag: String = runCatching {
    providers.exec { commandLine("git", "describe", "--tags", "--abbrev=0") }
        .standardOutput.asText.get().trim().removePrefix("v")
}.getOrDefault("0.0")
logger.lifecycle("MOD_TAG=" + modTag)

android {
    namespace = "com.ninebotsign.lsp"

    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.ninebotsign.lsp"
        minSdk = 26
        targetSdk = 34
        versionCode = 410
        versionName = "4.1.0"
        resValue("string", "mod_tag", modTag)

        // 模块只有一张 dex 才稳（Vector 装载与旧 build.ps1 的硬约束一致）
        multiDexEnabled = false
    }

    sourceSets["main"].apply {
        manifest.srcFile("module/AndroidManifest.xml")
        java.srcDirs("module/src")
        // Kotlin 与 Java 同目录存放（AGP 9 内置 Kotlin 支持，无需 kotlin-android 插件）
        kotlin.srcDirs("module/src")
        res.srcDirs("module/res")
        assets.srcDirs("module/assets")
    }

    signingConfigs {
        create("ninebot") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            // 步骤 A3：R8 只做 shrink（删第三方库未用代码），自家模块类靠 proguard-rules.pro 全量 keep，
            // 绝不混淆 SignHook / ConfProvider / ConfText / PayloadsPlain / SettingsActivity
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("ninebot")
        }
        debug {
            signingConfig = signingConfigs.getByName("ninebot")
        }
    }

    compileOptions {
        // Miuix 0.9.5-rc06 的库字节码是按 JVM 21 编译的（inline 函数会内联进我们的代码里），
        // 因此 Kotlin/Java 的编译目标必须同为 21，否则报 INLINE_FROM_HIGHER_PLATFORM。
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        }
    }

    buildFeatures {
        // 步骤 A2：设置界面用 Kotlin + Compose + Miuix 真实组件
        compose = true
        resValues = true
        buildConfig = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // 只在编译期提供：XposedBridge / XC_MethodHook / XposedHelpers 等（api-82）
    compileOnly(files("$toolchain/api-82.jar"))

    // 设置界面（A2）：Miuix 真实组件 + 毛玻璃顶栏
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-blur:0.9.5-rc06")
    // 步骤 2：导航（NavDisplay/NavBackStack/NavTransitions）+ 液态玻璃底栏（GlassNavigationBar）
    implementation("top.yukonga.miuix.kmp:miuix-nav:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-glass:0.9.5-rc06")
    // 关于页的 BgEffect 渐变背景需要 RuntimeShader / isRuntimeShaderSupported
    implementation("top.yukonga.miuix.kmp:miuix-material:0.9.5-rc06")
}

// 产物统一命名，便于和旧 build.ps1 的 NinebotSign.apk 对照
androidComponents {
    onVariants(selector().all()) { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("NinebotSign-gradle-${variant.name}.apk")
        }
    }
}
