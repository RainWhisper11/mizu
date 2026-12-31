@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.LyricOverlaySettings
import com.rainw.mizu.desktop.data.LyricOverlayStyle
import com.rainw.mizu.desktop.data.ProgressBarSettings
import java.awt.Color as AwtColor
import java.util.Locale
import kotlin.math.roundToInt

/** 悬浮窗类设置弹窗的外框：标题栏 + 关闭按钮 + 滚动内容 */
@Composable
private fun OverlaySettingsDialogFrame(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    AppDialog(onDismiss = onDismiss) { close ->
        Column(
            modifier = Modifier
                .width(460.dp)
                .heightIn(max = 700.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                GlyphButton(
                    glyph = Glyph.Close,
                    onClick = close,
                    size = 36.dp,
                    iconSize = 18.dp,
                    tint = SaltTheme.colors.subText
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(SaltTheme.colors.stroke)
            )
            content()
        }
    }
}

/** 顶部进度条设置弹窗 */
@Composable
fun ProgressBarDialog(
    settings: ProgressBarSettings,
    onDismiss: () -> Unit
) {
    val style = settings.style
    val themeHighlight = SaltTheme.colors.highlight
    val effectiveColor = if (style.colorArgb == 0) themeHighlight else Color(style.colorArgb)
    var showColorDialog by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    OverlaySettingsDialogFrame(title = "顶部进度条", onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .smoothScroll(scrollState)
                .verticalScroll(scrollState)
                .padding(bottom = 16.dp)
        ) {
            ItemSwitcher(
                state = style.enabled,
                onChange = { on -> settings.update { it.copy(enabled = on) } },
                text = "显示顶部进度条"
            )
            SectionTitle(text = "样式")
            OverlaySlider(
                label = "高度",
                value = style.barHeightDp,
                min = -30f,
                max = 40f,
                step = 0.5f,
                unit = "dp",
                signed = true
            ) { value -> settings.update { it.copy(barHeightDp = value) } }
            OverlaySlider(
                label = "粗细",
                value = style.lineHeightDp,
                min = 1f,
                max = 30f,
                step = 0.5f,
                unit = "dp"
            ) { value -> settings.update { it.copy(lineHeightDp = value) } }
            ItemSwitcher(
                state = style.roundedEnd,
                onChange = { on -> settings.update { it.copy(roundedEnd = on) } },
                text = "末尾圆角"
            )
            SettingRow(
                title = "颜色",
                sub = String.format(
                    Locale.US,
                    "#%06X · 不透明度 %d%%",
                    0xFFFFFF and effectiveColor.toArgb(),
                    (style.alpha * 100).roundToInt()
                ),
                onClick = { showColorDialog = true }
            )
        }
    }

    if (showColorDialog) {
        OverlayColorDialog(
            initial = effectiveColor.copy(alpha = style.alpha),
            onDismiss = { showColorDialog = false },
            onConfirm = { picked ->
                settings.update {
                    it.copy(
                        colorArgb = picked.toArgb() or (0xFF shl 24),
                        alpha = picked.alpha
                    )
                }
                showColorDialog = false
            }
        )
    }
}

/** 悬浮窗歌词设置弹窗 */
@Composable
fun LyricOverlayDialog(
    settings: LyricOverlaySettings,
    onDismiss: () -> Unit
) {
    val style = settings.style
    val themeHighlight = SaltTheme.colors.highlight
    val effectiveColor = if (style.colorArgb == 0) themeHighlight else Color(style.colorArgb)
    var showColorDialog by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    OverlaySettingsDialogFrame(title = "悬浮窗歌词", onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .smoothScroll(scrollState)
                .verticalScroll(scrollState)
                .padding(bottom = 16.dp)
        ) {
            ItemSwitcher(
                state = style.enabled,
                onChange = { on -> settings.update { it.copy(enabled = on) } },
                text = "显示悬浮窗歌词"
            )
            SectionTitle(text = "对齐与位置")
            ItemSwitcher(
                state = style.alignLeft,
                onChange = { on -> settings.update { it.copy(alignLeft = on) } },
                text = "靠左对齐"
            )
            OverlaySlider(
                label = "横向偏移",
                value = style.xOffset,
                min = -2f,
                max = 2f,
                step = 0.01f,
                unit = "",
                signed = true
            ) { value -> settings.update { it.copy(xOffset = value) } }
            OverlaySlider(
                label = "纵向位置",
                value = style.yFraction,
                min = -0.5f,
                max = 1.5f,
                step = 0.001f,
                unit = "",
                signed = true
            ) { value -> settings.update { it.copy(yFraction = value) } }
            SectionTitle(text = "文字")
            OverlaySlider(
                label = "原文字号",
                value = style.originalSizeSp,
                min = 8f,
                max = 60f,
                step = 0.1f,
                unit = "sp"
            ) { value -> settings.update { it.copy(originalSizeSp = value) } }
            OverlaySlider(
                label = "译文字号",
                value = style.translationSizeSp,
                min = 6f,
                max = 48f,
                step = 0.1f,
                unit = "sp"
            ) { value -> settings.update { it.copy(translationSizeSp = value) } }
            OverlaySlider(
                label = "译文间距（日文原文）",
                value = style.lineGapDp,
                min = -40f,
                max = 80f,
                step = 0.5f,
                unit = "dp",
                signed = true
            ) { value -> settings.update { it.copy(lineGapDp = value) } }
            OverlaySlider(
                label = "译文间距（英文原文）",
                value = style.lineGapEnDp,
                min = -40f,
                max = 80f,
                step = 0.5f,
                unit = "dp",
                signed = true
            ) { value -> settings.update { it.copy(lineGapEnDp = value) } }
            ItemSwitcher(
                state = style.hardCut,
                onChange = { on -> settings.update { it.copy(hardCut = on) } },
                text = "关闭动画"
            )
            SettingRow(
                title = "颜色",
                sub = String.format(
                    Locale.US,
                    "#%06X · 不透明度 %d%%",
                    0xFFFFFF and effectiveColor.toArgb(),
                    (style.alpha * 100).roundToInt()
                ),
                onClick = { showColorDialog = true }
            )
            Spacer(modifier = Modifier.height(10.dp))
            ResetOverlayDefaultsButton(onClick = { confirmReset = true })
        }
    }

    if (confirmReset) {
        ConfirmDialog(
            title = "恢复默认设置",
            message = "确定要把悬浮窗歌词的全部设置恢复为默认值吗？",
            onConfirm = {
                settings.update { LyricOverlayStyle() }
                confirmReset = false
            },
            onDismiss = { confirmReset = false }
        )
    }

    if (showColorDialog) {
        OverlayColorDialog(
            initial = effectiveColor.copy(alpha = style.alpha),
            onDismiss = { showColorDialog = false },
            onConfirm = { picked ->
                settings.update {
                    it.copy(
                        colorArgb = picked.toArgb() or (0xFF shl 24),
                        alpha = picked.alpha
                    )
                }
                showColorDialog = false
            }
        )
    }
}

/** 恢复默认按钮：全宽圆角，悬停时底色变化 */
@Composable
private fun ResetOverlayDefaultsButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val light = isLightTheme()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "resetOverlayDefaultsHover"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SaltTheme.colors.subBackground)
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(text = "恢复默认设置", color = SaltTheme.colors.subText, fontSize = 14.sp)
    }
}

/** 悬浮窗设置滑块：点击或拖动轨道改值；数值显示精度跟随步长 */
@Composable
fun OverlaySlider(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    step: Float,
    unit: String,
    signed: Boolean = false,
    onChange: (Float) -> Unit
) {
    val decimals = when {
        step >= 1f -> 0
        step >= 0.05f -> 2
        else -> 3
    }
    fun emit(raw: Float) {
        val clamped = raw.coerceIn(min, max)
        val quantized = if (step <= 0f) clamped else ((clamped / step).roundToInt() * step)
        onChange(quantized.coerceIn(min, max))
    }
    val fraction = ((value - min) / (max - min)).coerceIn(0f, 1f)
    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, fontSize = 14.sp)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = when {
                    decimals == 0 -> "${value.roundToInt()}$unit"
                    signed -> (if (value >= 0f) "+" else "") +
                        String.format(Locale.US, "%.${decimals}f", value) + unit
                    else -> String.format(Locale.US, "%.${decimals}f", value) + unit
                },
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        DragSlider(
            value = fraction,
            onValueChange = { ratio -> emit(min + (max - min) * ratio) },
            modifier = Modifier.fillMaxWidth(),
            thumbRadius = 5.dp,
            trackHeight = 2.dp
        )
    }
}

/** 颜色选择弹窗：方形调色盘 + 色相条 + 十六进制输入 + 不透明度滑块 */
@Composable
fun OverlayColorDialog(
    initial: Color,
    onDismiss: () -> Unit,
    onConfirm: (Color) -> Unit,
    showAlpha: Boolean = true,
    onResetDefault: (() -> Unit)? = null
) {
    val initialHsb = remember {
        val argb = initial.toArgb()
        AwtColor.RGBtoHSB(
            (argb shr 16) and 0xFF,
            (argb shr 8) and 0xFF,
            argb and 0xFF,
            null
        )
    }
    var hue by remember { mutableFloatStateOf(initialHsb[0] * 360f) }
    var saturation by remember { mutableFloatStateOf(initialHsb[1]) }
    var value by remember { mutableFloatStateOf(initialHsb[2]) }
    var hex by remember { mutableStateOf(String.format("#%06X", 0xFFFFFF and initial.toArgb())) }
    // 手动改过十六进制后以输入值为准，避免 HSV 往返换算把颜色改掉
    var hexEdited by remember { mutableStateOf(false) }
    var alpha by remember { mutableFloatStateOf(initial.alpha) }

    val paletteColor = Color.hsv(hue, saturation, value)
    val parsed = remember(hex) { parseOverlayHex(hex) }
    val previewAlpha = if (showAlpha) alpha else 1f
    val preview = (if (hexEdited) parsed else paletteColor)
        ?.copy(alpha = previewAlpha) ?: Color.White.copy(alpha = previewAlpha)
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
            OverlayColorPad(
                hue = hue,
                saturation = saturation,
                value = value,
                onChange = { s, v -> pickColor(hue, s, v) }
            )
            Spacer(modifier = Modifier.height(10.dp))
            OverlayHueBar(hue = hue, onChange = { pickColor(it, saturation, value) })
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
                            parseOverlayHex(hex)?.let { picked ->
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
            Spacer(modifier = Modifier.height(10.dp))
            if (parsed == null) {
                Text(
                    text = "请输入 #RRGGBB 或 #RGB",
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp
                )
            } else if (showAlpha) {
                Text(
                    text = "不透明度 ${(alpha * 100).roundToInt()}%",
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp
                )
            }
            if (showAlpha) {
                DragSlider(
                    value = alpha,
                    onValueChange = { alpha = it.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    thumbRadius = 6.dp,
                    trackHeight = 3.dp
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
private fun OverlayColorPad(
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
private fun OverlayHueBar(hue: Float, onChange: (Float) -> Unit) {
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
private fun parseOverlayHex(raw: String): Color? {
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
