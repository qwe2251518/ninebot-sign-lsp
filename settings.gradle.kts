// 九号自动签到模块 —— Gradle 根工程（单模块：本工程即 App 模块）
// 旧的手搓 build.ps1 仍保留在仓库里作为回滚路径（git tag pre-gradle-3.2）
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ninebot-signin"
