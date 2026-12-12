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
}

// 工具链目录：与 build.ps1 相同的约定，NINEBOT_TOOLCHAIN 可覆盖
val toolchain: String = (System.getenv("NINEBOT_TOOLCHAIN")
    ?: "${System.getenv("USERPROFILE")}/.ninebot-toolchain").replace('\\', '/')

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
        versionCode = 330
        versionName = "3.2"

        // 模块只有一张 dex 才稳（Vector 装载与旧 build.ps1 的硬约束一致）
        multiDexEnabled = false
    }

    sourceSets["main"].apply {
        manifest.srcFile("module/AndroidManifest.xml")
        java.srcDirs("module/src")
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
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ninebot")
        }
        debug {
            signingConfig = signingConfigs.getByName("ninebot")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        // 步骤 A2 打开 compose = true 并接 Miuix；A1 先保持纯 Java，便于对照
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
}

// 产物统一命名，便于和旧 build.ps1 的 NinebotSign.apk 对照
androidComponents {
    onVariants(selector().all()) { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("NinebotSign-gradle-${variant.name}.apk")
        }
    }
}
