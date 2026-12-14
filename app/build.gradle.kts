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
        versionCode = 16
        versionName = "0.3.8"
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
    implementation("io.github.moriafly:salt-ui:2.8.6")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.animation)
    implementation(compose.ui)
}
