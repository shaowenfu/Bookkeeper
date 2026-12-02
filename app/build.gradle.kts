plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// 签名必须每次构建都一致，否则新 APK 装不上旧版（只能先卸载，数据全丢）。
// 默认用仓库里的 app/bookkeeper-debug.keystore（仅供个人侧载的调试签名，不是机密）。
// 设置下面 4 个环境变量可以改用自己的私有签名（CI 里由 GitHub Secrets 提供）；
// 注意：换签名等于换了一个 App，需要卸载重装一次，先在设置页导出 JSON 备份。
val signStoreFile: String? = System.getenv("BK_KEYSTORE_FILE")
val signStorePassword: String? = System.getenv("BK_KEYSTORE_PASSWORD")
val signKeyAlias: String? = System.getenv("BK_KEY_ALIAS")
val signKeyPassword: String? = System.getenv("BK_KEY_PASSWORD")
val hasFixedSigning = !signStoreFile.isNullOrBlank() && file(signStoreFile!!).exists()

android {
    namespace = "com.shaowenfu.bookkeeper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.shaowenfu.bookkeeper"
        minSdk = 30
        targetSdk = 35
        versionCode = 6
        versionName = "0.4.0"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("bookkeeper-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasFixedSigning) {
            create("fixed") {
                storeFile = file(signStoreFile!!)
                storePassword = signStorePassword
                keyAlias = signKeyAlias
                keyPassword = signKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasFixedSigning) signingConfig = signingConfigs.getByName("fixed")
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (hasFixedSigning) signingConfigs.getByName("fixed")
            else signingConfigs.getByName("debug")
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
        buildConfig = true
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")

    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")

    implementation("androidx.work:work-runtime-ktx:2.10.1")

}
