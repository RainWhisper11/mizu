import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// 桌面版版本号唯一来源：安装包版本与 APP 内「当前版本 / 检查更新」比较都读这里
val mizuVersion = "0.5.4"

plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    // 图标：只打包 Glyphs.kt 用到的图标类（合并自 material-icons-core / extended），
    // 不再依赖 material-icons-core，避免把整套核心图标都打进安装包
    implementation(files(layout.projectDirectory.file("libs/material-icons-selected.jar")))
    // 与手机端一致的 SaltUI 主题与组件（该库提供 desktop 目标）
    implementation("io.github.moriafly:salt-ui:2.8.6")
    // 音频标签读取（标题 / 歌手 / 专辑 / 封面 / 时长 / 码率）
    implementation("net.jthink:jaudiotagger:3.0.1")
    // MP3 解码
    implementation("javazoom:jlayer:1.0.1")
    // FLAC 解码
    implementation("org.jflac:jflac-codec:1.5.2")
    // M4A（AAC）解复用与解码（纯 Java，自带 JAAD AAC 解码器）
    implementation("org.jcodec:jcodec:0.2.5")
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    // 网易云扫码登录二维码生成
    implementation("com.google.zxing:core:3.5.3")
    // 离线假名标注（与安卓端一致的 Kuromoji + IPADIC 分词）
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    // Windows 原生对话框与 COM（IFileOpenDialog 选择文件夹）
    implementation("net.java.dev.jna:jna:5.18.1")
    implementation("net.java.dev.jna:jna-platform:5.18.1")
}

compose.desktop {
    application {
        mainClass = "com.rainw.mizu.desktop.MainKt"
        // 轻量化：限制堆上限与元空间预留；不限制 CPU 核数、不使用停顿较长的 GC，不限制 GPU 资源缓存，避免动画掉帧
        jvmArgs += listOf(
            "-Xms32m",
            "-Xmx256m",
            "-XX:ReservedCodeCacheSize=64m",
            "-XX:MaxMetaspaceSize=160m",
            // 供 UpdateManager 读取当前版本号，和 packageVersion 保持一致
            "-Dmizu.version=$mizuVersion"
        )

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Mizu"
            packageVersion = mizuVersion
            description = "Mizu 桌面版"
            vendor = "RainWhisper"
            windows {
                // 应用、任务栏与安装包统一使用 Mizu 图标
                iconFile.set(project.file("icons/mizu.ico"))
                menu = true
                shortcut = true
                // 让安装包文件名带上版本号，便于区分
                upgradeUuid = "6f0f7f6e-2f7b-4f6a-9d2e-6c1b2f7a9c11"
            }
        }
    }
}
