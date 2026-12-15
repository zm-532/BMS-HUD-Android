pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // 腾讯地图发布在 Maven Central，优先查询可避免 Google 仓库超时。
        mavenCentral()
        google()
    }
}

rootProject.name = "BmsHudNative"
include(":app")
