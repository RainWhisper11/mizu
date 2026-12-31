package com.rainw.mizu.desktop.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

/**
 * 桌面端界面字体：内嵌 MiSans（小米免费商用字体），提供常规 / 中等 / 半粗 / 粗体四个字重，
 * 让 Windows 端中文观感接近手机端。
 */
val AppFontFamily: FontFamily = FontFamily(
    Font("fonts/MiSans-Regular.ttf", FontWeight.Normal, FontStyle.Normal),
    Font("fonts/MiSans-Medium.ttf", FontWeight.Medium, FontStyle.Normal),
    Font("fonts/MiSans-Semibold.ttf", FontWeight.SemiBold, FontStyle.Normal),
    Font("fonts/MiSans-Bold.ttf", FontWeight.Bold, FontStyle.Normal)
)
