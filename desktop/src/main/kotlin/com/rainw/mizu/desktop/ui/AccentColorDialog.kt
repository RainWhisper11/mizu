@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import java.awt.Color as AwtColor

/** 强调色选择弹窗：方形调色盘 + 色相条 + 十六进制输入，与手机端颜色选择弹窗一致 */
@Composable
fun AccentColorDialog(
    initial: Color,
    onDismiss: () -> Unit,
    onConfirm: (Color) -> Unit,
    onResetDefault: (() -> Unit)? = null
) {
    val initialHsv = remember {
        val argb = initial.toArgb()
        val hsb = AwtColor.RGBtoHSB(
            (argb shr 16) and 0xFF,
            (argb shr 8) and 0xFF,
            argb and 0xFF,
            null
        )
        hsb
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0] * 360f) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var hex by remember { mutableStateOf(String.format("#%06X", 0xFFFFFF and initial.toArgb())) }
    // 手动改过十六进制后以输入值为准，避免 HSV 往返换算把颜色改掉
    var hexEdited by remember { mutableStateOf(false) }

    val paletteColor = Color.hsv(hue, saturation, value)
    val parsed = remember(hex) { parseAccentHex(hex) }
    val preview = (if (hexEdited) parsed else paletteColor) ?: Color.White
    val canConfirm = !hexEdited || parsed != null

    fun pickColor(h: Float, s: Float, v: Float) {
        hue = h
        saturation = s
        value = v
        hexEdited = false
        hex = String.format("#%06X", 0xFFFFFF and Color.hsv(h, s, v).toArgb())
    }

    AppDialog(onDismiss = onDismiss) { close ->
        Column(
            modifier = Modifier
                .width(300.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(SaltTheme.colors.popup)
                .padding(18.dp)
        ) {
            Text(text = "颜色", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(12.dp))
            AccentColorPad(
                hue = hue,
                saturation = saturation,
                value = value,
                onChange = { s, v -> pickColor(hue, s, v) }
            )
            Spacer(modifier = Modifier.height(10.dp))
            AccentHueBar(hue = hue, onChange = { pickColor(it, saturation, value) })
            Spacer(modifier = Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(preview)
                        .border(1.dp, SaltTheme.colors.stroke, RoundedCornerShape(10.dp))
                )
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SaltTheme.colors.subBackground)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    BasicTextField(
                        value = hex,
                        onValueChange = { raw ->
                            hex = raw.trim()
                            parseAccentHex(hex)?.let { picked ->
                                val argb = picked.toArgb()
                                val hsb = AwtColor.RGBtoHSB(
                                    (argb shr 16) and 0xFF,
                                    (argb shr 8) and 0xFF,
                                    argb and 0xFF,
                                    null
                                )
                                hue = hsb[0] * 360f
                                saturation = hsb[1]
                                value = hsb[2]
                                hexEdited = true
                            }
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = if (parsed != null) {
                                SaltTheme.colors.text
                            } else {
                                SaltTheme.colors.subText
                            },
                            fontSize = 15.sp,
                            fontFamily = AppFontFamily
                        ),
                        cursorBrush = SolidColor(SaltTheme.colors.highlight),
                        modifier = Modifier.fillMaxWidth().trackTextInputFocus()
                    )
                }
            }
            if (parsed == null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "请输入 #RRGGBB 或 #RGB",
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                if (onResetDefault != null) {
                    DialogActionButton(
                        text = "恢复默认",
                        color = SaltTheme.colors.subText,
                        onClick = onResetDefault
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    onClick = close
                )
                Spacer(modifier = Modifier.width(6.dp))
                DialogActionButton(
                    text = "确定",
                    color = if (canConfirm) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    fontWeight = FontWeight.SemiBold,
                    onClick = { if (canConfirm) onConfirm(preview) }
                )
            }
        }
    }
}

/** 方形调色盘：横轴饱和度、纵轴明度，色相由外部传入 */
@Composable
private fun AccentColorPad(
    hue: Float,
    saturation: Float,
    value: Float,
    onChange: (Float, Float) -> Unit
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0 && size.height > 0) {
                        onChange(
                            (offset.x / size.width).coerceIn(0f, 1f),
                            (1f - offset.y / size.height).coerceIn(0f, 1f)
                        )
                    }
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    if (size.width > 0 && size.height > 0) {
                        onChange(
                            (change.position.x / size.width).coerceIn(0f, 1f),
                            (1f - change.position.y / size.height).coerceIn(0f, 1f)
                        )
                    }
                }
            }
    ) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val marker = Offset(saturation * size.width, (1f - value) * size.height)
        drawCircle(
            color = Color.White,
            radius = 8.dp.toPx(),
            center = marker,
            style = Stroke(2.dp.toPx())
        )
        drawCircle(
            color = Color.Black.copy(alpha = 0.35f),
            radius = 10.dp.toPx(),
            center = marker,
            style = Stroke(1.dp.toPx())
        )
    }
}

/** 色相条：横向 0..360° */
@Composable
private fun AccentHueBar(hue: Float, onChange: (Float) -> Unit) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(18.dp)
            .clip(RoundedCornerShape(9.dp))
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) onChange((offset.x / size.width).coerceIn(0f, 1f) * 360f)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    if (size.width > 0) {
                        onChange((change.position.x / size.width).coerceIn(0f, 1f) * 360f)
                    }
                }
            }
    ) {
        drawRect(
            Brush.horizontalGradient(
                listOf(
                    Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
                    Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF),
                    Color(0xFFFF0000)
                )
            )
        )
        val centerY = size.height / 2f
        val x = (hue / 360f).coerceIn(0f, 1f) * size.width
        drawCircle(
            color = Color.White,
            radius = 6.dp.toPx(),
            center = Offset(x, centerY),
            style = Stroke(2.dp.toPx())
        )
        drawCircle(
            color = Color.Black.copy(alpha = 0.3f),
            radius = 7.5.dp.toPx(),
            center = Offset(x, centerY),
            style = Stroke(1.dp.toPx())
        )
    }
}

/** 解析 #RGB / #RRGGBB / #AARRGGBB */
private fun parseAccentHex(raw: String): Color? {
    val text = raw.removePrefix("#").trim()
    val normalized = when (text.length) {
        3 -> "FF" + text.map { "$it$it" }.joinToString("")
        6 -> "FF$text"
        8 -> text
        else -> return null
    }
    return runCatching {
        val value = normalized.toLong(16)
        Color(value.toInt())
    }.getOrNull()
}
