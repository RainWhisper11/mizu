package com.rainw.mizu.desktop.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

/**
 * 桌面端界面字体：内嵌 MiSans（小米免费商用字体），只保留常规 / 半粗两个字重以控制安装包体积，
 * 中等与粗体由 Compose 自动映射到相近字重，让 Windows 端中文观感接近手机端。
 */
val AppFontFamily: FontFamily = FontFamily(
    Font("fonts/MiSans-Regular.ttf", FontWeight.Normal, FontStyle.Normal),
    Font("fonts/MiSans-Semibold.ttf", FontWeight.SemiBold, FontStyle.Normal)
)
