import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val secretsProperties = Properties().apply {
    val secretsFile = rootProject.file("secrets.properties")
    if (secretsFile.exists()) {
        secretsFile.inputStream().use(::load)
    }
    getProperty("RELEASE_PROPERTIES")?.let { path ->
        rootProject.file(path).takeIf { it.isFile }?.inputStream()?.use(::load)
    }
}

fun releaseSecret(propertyName: String, environmentName: String): String? =
    secretsProperties.getProperty(propertyName)?.takeIf(String::isNotBlank)
        ?: System.getenv(environmentName)?.takeIf(String::isNotBlank)

val releaseStorePassword = releaseSecret(
    propertyName = "RELEASE_STORE_PASSWORD",
    environmentName = "BMS_HUD_RELEASE_STORE_PASSWORD",
)
val releaseKeyPassword = releaseSecret(
    propertyName = "RELEASE_KEY_PASSWORD",
    environmentName = "BMS_HUD_RELEASE_KEY_PASSWORD",
) ?: releaseStorePassword
val releaseBuildRequested = gradle.startParameter.taskNames.any {
    it.contains("release", ignoreCase = true)
}
if (releaseBuildRequested) {
    require(!releaseStorePassword.isNullOrBlank()) {
        "缺少正式签名密码，请在 secrets.properties 中配置 RELEASE_STORE_PASSWORD。"
    }
    require(!releaseKeyPassword.isNullOrBlank()) {
        "缺少正式密钥密码，请在 secrets.properties 中配置 RELEASE_KEY_PASSWORD。"
    }
}

android {
    namespace = "com.bmshud.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bmshud.ride"
        minSdk = 26
        targetSdk = 35
        versionCode = 123
        versionName = "1.2.1"
        resValue("string", "app_version", versionName!!)
        resValue("string", "app_build_id", "123-ride")

        // 地图 Key 仅从本地密钥文件注入，避免写入业务源码。
        val offline = providers.gradleProperty("rideWithoutMaps").isPresent
        val mapKey = if (offline) "" else secretsProperties.getProperty("TENCENT_MAP_KEY", "").trim()
        val locationKey = if (offline) "" else secretsProperties.getProperty("TENCENT_LOCATION_KEY", mapKey).trim()
        manifestPlaceholders["TENCENT_MAP_KEY"] = mapKey
        manifestPlaceholders["TENCENT_LOCATION_KEY"] = locationKey
        resValue("bool", "has_map_key", mapKey.isNotEmpty().toString())
        resValue("bool", "has_location_key", locationKey.isNotEmpty().toString())

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(secretsProperties.getProperty("RELEASE_STORE_FILE", "bms-hud-release.jks"))
            storePassword = releaseStorePassword
            keyAlias = "bms-hud"
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            // Compose 资源裁剪在部分 Windows/AGP 组合下不稳定；R8 代码压缩仍保持开启。
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    lint {
        lintConfig = rootProject.file("lint.xml")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    // 腾讯地图 5.10.0 经 Jetifier 转换后依赖该无障碍辅助类。
    implementation("androidx.customview:customview:1.2.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.tencent.map:tencent-map-vector-sdk:5.10.0")
    implementation("com.tencent.map.geolocation:TencentLocationSdk-openplatform:8.7.5.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
