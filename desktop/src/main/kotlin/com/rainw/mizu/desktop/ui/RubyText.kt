package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.Text

/**
 * 桌面版歌词原文渲染：保留手机端的注音参数接口，
 * 暂不引入 kuromoji 分词依赖，按原文逐行显示。
 */
@Composable
fun RubyText(
    text: String,
    hasTranslation: Boolean,
    color: Color,
    fontSizeSp: Float,
    lineHeightSp: Float,
    rubySizeSp: Float,
    rubyGapDp: Float,
    rubyGapWrapDp: Float,
    rubyLineSpacingDp: Float,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = text,
            color = color,
            fontSize = fontSizeSp.sp,
            lineHeight = lineHeightSp.sp,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
