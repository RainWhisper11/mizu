# AGENTS.md

本文件记录本项目固定的工作习惯，任何对话开始时先读它。

## 项目概况

- SaltPlayer 的 Kotlin + Compose Multiplatform 复刻，应用包名 `com.rainw.saltui`。
- 所有界面文案、代码注释一律用中文。
- 版本锁定：SaltUI 2.8.6 / Kotlin 2.3.0 / Compose Multiplatform 1.10.0-rc02 / AGP 8.13.0 / Gradle 8.13 / compileSdk 36 / minSdk 29 / JVM 21。
- `settings.gradle.kts` 使用阿里云镜像，不要改回官方仓库。

## 构建（每次改完代码都执行）

PowerShell 5，在项目根目录运行：

```powershell
$env:JAVA_HOME='D:\RainW\tools\jdk\jdk-21.0.13.1+2'; $env:ANDROID_HOME='D:\RainW\tools\sdk'; $env:ANDROID_SDK_ROOT='D:\RainW\tools\sdk'; & 'D:\RainW\tools\gradle-8.13\gradle-8.13\bin\gradle.bat' assembleDebug --console=plain 2>&1 | Select-String -Pattern '^e:|error:|FAILED|BUILD' | Select-Object -First 30
```

## 安装到真机（构建成功后立即执行）

```powershell
& 'D:\RainW\tools\sdk\platform-tools\adb.exe' -s 192.168.1.2:5555 install -r -t 'd:\RainW\saltui\app\build\outputs\apk\debug\app-debug.apk' 2>&1 | Select-Object -Last 4
```

- 设备地址固定为无线调试 `192.168.1.2:5555`，连接不上时先执行
  `& 'D:\RainW\tools\sdk\platform-tools\adb.exe' connect 192.168.1.2:5555`。
- 安装成功的标志是输出 `Success`。

## 验证方式

- 不自动截图、不跑单元测试、不启动模拟器。
- 流程始终是：改代码 → `assembleDebug` → `adb install` → 由用户在真机上看效果并反馈。
- 构建或安装失败时，把关键报错原文贴出来再修，不要反复盲试。

## 环境注意

- 涉及 `D:\RainW\tools`（JDK / SDK / Gradle）的 shell 命令需要 `dangerouslyDisableSandbox: true`。
- PowerShell 5 不支持 `&&`、三元运算；不要用 `cd` 串联，直接用工具的 `cwd` 参数。
- 长输出统一用 `2>&1 | Select-Object -Last N` 截断，避免刷屏。

## 协作要求

- 只做用户明确要求的事，不主动加功能、不顺手重构。
- 需要确认的设计取舍先用 AskUserQuestion 问，不要自行决定后大改。
