import java.util.Properties

// Supabase 配置写在 local.properties（已被 .gitignore 排除，不进仓库）
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
// 取值顺序：local.properties > 同名环境变量（CI/命令行）。两处都没有时返回空串。
fun prop(key: String): String =
    localProps.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: ""

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.ethan72.skyguide"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.ethan72.skyguide"
        minSdk = 24
        targetSdk = 36
        versionCode = 4
        versionName = "1.3-stage12"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "SUPABASE_URL", "\"${prop("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${prop("SUPABASE_ANON_KEY")}\"")
        // 第三方数据接口（api.t1qq.com）密钥：由原生注入给 H5，不写进 assets/www 产物。
        // 未配置时不是致命错误：H5 侧会退到 Supabase 的运行时配置（app_config.web_api_key）兜底。
        val webApiKey = prop("WEB_API_KEY")
        if (webApiKey.isBlank()) {
            logger.warn(
                "[sky-guide] 未配置 WEB_API_KEY（local.properties 或环境变量），" +
                    "APK 内嵌页将依赖 H5 远程运行时配置兜底；如需离线可用请补齐该配置。"
            )
        }
        buildConfigField("String", "WEB_API_KEY", "\"$webApiKey\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation(libs.material)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 表情/GIF 渲染：Glide 核心内置 GIF 解码，load(url) 自动播放动态 GIF
    implementation("com.github.bumptech.glide:glide:4.16.0")
    // 二维码生成 + 相机扫码（扫一扫 / 我的二维码）
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
