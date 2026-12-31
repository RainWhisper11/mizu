import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

android {
    namespace = "com.rainw.saltui"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rainw.rainwy"
        minSdk = 29
        targetSdk = 36
        versionCode = 26
        versionName = "0.5.0"

        ndk {
            // 远程互联内置的 EasyTier 原生库只有 arm64 版本
            abiFilters += "arm64-v8a"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
        }
    }

    packaging {
        // 原生库采用传统压缩打包，减小下载体积
        jniLibs {
            useLegacyPackaging = true
        }
        // dex 也压缩进 APK，把体积降到 100 MB 以内
        dex {
            useLegacyPackaging = true
        }
        resources {
            // kuromoji-core / kuromoji-ipadic 各自带了一份相同的 META-INF 说明文件
            excludes += setOf(
                "META-INF/CONTRIBUTORS.md",
                "META-INF/LICENSE.md",
                "META-INF/NOTICE.md"
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    // 在线音源插件（MusicFree 格式 JS）用 Rhino 原样执行
    implementation("org.mozilla:rhino:1.7.15")
    // 离线假名标注：纯 Java 形态素分析 + IPADIC 词典（Apache-2.0）
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    // 实验性播放器背景取色：Google Material Color Utilities（KMP 移植版，Apache-2.0 / MIT）
    implementation("com.materialkolor:material-color-utilities-android:4.1.1")
    implementation("io.github.moriafly:salt-ui:2.8.6")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.animation)
    implementation(compose.ui)
    // 远程连接二维码生成
    implementation("com.google.zxing:core:3.5.3")
    // 扫码页相机预览与二维码识别（ML Kit 内置模型，离线可用）
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
}
