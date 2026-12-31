package com.rainw.saltui.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.LocaleList

/** 日文歌词使用的区域设置：让系统字体回退统一选日文字形（假名和汉字同一套字形） */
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

/** 日文歌词原文样式：只覆盖区域设置，字体交给系统按 ja-JP 选择日文字形 */
fun TextStyle.asJapaneseLyric(japanese: Boolean): TextStyle {
    if (!japanese) return this
    return copy(localeList = JapaneseLocale)
}
