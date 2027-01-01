package com.rainw.mizu.desktop.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.platform.Font

/**
 * 歌词用日文字体：Noto Sans JP（SIL OFL 1.1）。
 * 主界面仍用 MiSans；只有日文歌词原文切到这套字体，避免同一行里假名是日文、
 * 汉字却落到中文字形。
 *
 * 原版 Noto Sans JP 可变字体单个文件 9.6MB、含 100~900 全字重（gvar 变体数据占很大一块）。
 * 歌里实际只用 Medium（500），已用 fontTools 冻结成静态单字重（5.8MB、压缩后约 3.3MB），
 * 去掉其余不用的字重数据，既保留日文字形又省掉不必要的体积。
 */
val JapaneseLyricFontFamily: FontFamily = FontFamily(
    Font(
        "fonts/NotoSansJP-Medium.ttf",
        weight = FontWeight.Medium,
        style = FontStyle.Normal
    )
)

val JapaneseLocale: LocaleList = LocaleList("ja-JP")

/** 是否包含平假名 / 片假名（含片假名扩展与半角片假名） */
fun containsKana(text: String): Boolean = text.any {
    it in '\u3040'..'\u30FF' || it in '\u31F0'..'\u31FF' || it in '\uFF66'..'\uFF9F'
}

/** 是否包含汉字（CJK 统一表意文字、扩展 A 与兼容区） */
fun containsHan(text: String): Boolean = text.any {
    it in '\u4E00'..'\u9FFF' || it in '\u3400'..'\u4DBF' || it in '\uF900'..'\uFAFF'
}

/**
 * 判断一行歌词原文是否按日文渲染：
 * 1. 出现假名直接视为日文；
 * 2. 日文歌极端情况下整行可能只有汉字，因此原文含汉字且当前行有译文时也视为日文
 *    （中文歌一般没有译文行）。
 */
fun isJapaneseLyric(text: String, hasTranslation: Boolean): Boolean =
    containsKana(text) || (hasTranslation && containsHan(text))

/** 日文歌词原文样式：统一日文字体和 ja-JP 区域设置，让同行假名与汉字使用同一套日文字形 */
fun TextStyle.asJapaneseLyric(japanese: Boolean): TextStyle {
    if (!japanese) return this
    return copy(fontFamily = JapaneseLyricFontFamily, localeList = JapaneseLocale)
}
