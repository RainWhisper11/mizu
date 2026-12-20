package com.rainw.saltui.ui.pages

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.LyricOverlaySettings
import com.rainw.saltui.data.LyricOverlayStyle
import com.rainw.saltui.data.OverlayPermission
import com.rainw.saltui.ui.DialogActionButton
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphButton
import com.rainw.saltui.ui.PressRippleArea
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** 悬浮窗歌词设置子页面：总开关 + 字号、颜色、对齐与位置 */
@OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
@Composable
fun LyricOverlayPage(
    settings: LyricOverlaySettings,
    themeHighlight: Color
) {
    val context = LocalContext.current
    val style = settings.style
    // 系统权限检测 + 小米等机型的手动信任兜底
    val trusted = OverlayPermission.trusted
    var systemPermitted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val permitted = trusted || systemPermitted
    var showColorDialog by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }

    // 从系统权限页返回后重新检查，已授权则直接打开开关
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        systemPermitted = Settings.canDrawOverlays(context)
        if (systemPermitted) settings.update { it.copy(enabled = true) }
    }

    val effectiveColor = if (style.colorArgb == 0) themeHighlight else Color(style.colorArgb)
    val displayColor = effectiveColor.copy(alpha = style.alpha)

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            item {
                PressRippleArea {
                    ItemSwitcher(
                        state = style.enabled && permitted,
                        onChange = { on ->
                            when {
                                !on -> settings.update { it.copy(enabled = false) }
                                permitted -> settings.update { it.copy(enabled = true) }
                                else -> {
                                    OverlayPermission.markRedirected(context)
                                    launcher.launch(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                }
                            }
                        },
                        text = "显示悬浮窗歌词"
                    )
                }
            }
            item { SectionTitle("对齐与位置") }
            item {
                PressRippleArea {
                    ItemSwitcher(
                        state = style.alignLeft,
                        onChange = { settings.update { s -> s.copy(alignLeft = it) } },
                        text = "靠左对齐"
                    )
                }
            }
            item {
                OverlaySlider(
                    label = "横向偏移",
                    value = style.xOffset,
                    min = -2f,
                    max = 2f,
                    step = 0.01f,
                    unit = "",
                    signed = true,
                    onChange = { settings.update { s -> s.copy(xOffset = it) } }
                )
            }
            item {
                OverlaySlider(
                    label = "纵向位置",
                    value = style.yFraction,
                    min = -0.5f,
                    max = 1.5f,
                    step = 0.001f,
                    unit = "",
                    signed = true,
                    onChange = { settings.update { s -> s.copy(yFraction = it) } }
                )
            }
            item { SectionTitle("文字") }
            item {
                OverlaySlider(
                    label = "原文字号",
                    value = style.originalSizeSp,
                    min = 8f,
                    max = 60f,
                    step = 0.1f,
                    unit = "sp",
                    onChange = { settings.update { s -> s.copy(originalSizeSp = it) } }
                )
            }
            item {
                OverlaySlider(
                    label = "译文字号",
                    value = style.translationSizeSp,
                    min = 6f,
                    max = 48f,
                    step = 0.1f,
                    unit = "sp",
                    onChange = { settings.update { s -> s.copy(translationSizeSp = it) } }
                )
            }
            item {
                OverlaySlider(
                    label = "译文间距（日文原文）",
                    value = style.lineGapDp,
                    min = -40f,
                    max = 80f,
                    step = 0.5f,
                    unit = "dp",
                    signed = true,
                    onChange = { settings.update { s -> s.copy(lineGapDp = it) } }
                )
            }
            item {
                OverlaySlider(
                    label = "译文间距（英文原文）",
                    value = style.lineGapEnDp,
                    min = -40f,
                    max = 80f,
                    step = 0.5f,
                    unit = "dp",
                    signed = true,
                    onChange = { settings.update { s -> s.copy(lineGapEnDp = it) } }
                )
            }
            item {
                PressRippleArea {
                    ItemSwitcher(
                        state = style.hardCut,
                        onChange = { settings.update { s -> s.copy(hardCut = it) } },
                        text = "关闭动画"
                    )
                }
            }
            item {
                PressRippleArea {
                    Item(
                        onClick = { showColorDialog = true },
                        text = "颜色",
                        sub = String.format(
                            "#%06X · 不透明度 %d%%",
                            0xFFFFFF and effectiveColor.toArgb(),
                            (style.alpha * 100).roundToInt()
                        ),
                        arrowType = ItemArrowType.Arrow
                    )
                }
            }
            item { ItemSpacer() }
            item { ResetDefaultsButton(onClick = { confirmReset = true }) }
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

/** 简易滑块：点击或拖动轨道改值；色相/位置类数值只有整数或一位小数 */
@Composable
internal fun OverlaySlider(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    step: Float,
    unit: String,
    signed: Boolean = false,
    onChange: (Float) -> Unit
) {
    val accent = SaltTheme.colors.highlight
    val track = SaltTheme.colors.stroke
    // 显示精度跟随步长：0.1 显示两位，0.001 显示三位
    val decimals = when {
        step >= 1f -> 0
        step >= 0.05f -> 2
        else -> 3
    }

    fun emit(raw: Float) {
        val clamped = raw.coerceIn(min, max)
        val quantized = if (step <= 0f) clamped else ((clamped / step).roundToLong() * step)
        onChange(quantized.coerceIn(min, max))
    }

    Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, color = SaltTheme.colors.text, fontSize = 14.sp)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = when {
                    decimals == 0 -> "${value.roundToInt()}$unit"
                    signed -> (if (value >= 0f) "+" else "") +
                        String.format(Locale.US, "%.${decimals}f", value) + unit
                    else -> String.format(Locale.US, "%.${decimals}f", value) + unit
                },
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(min, max, step) {
                        detectTapGestures { offset ->
                            if (size.width > 0) {
                                emit(min + (max - min) * (offset.x / size.width).coerceIn(0f, 1f))
                            }
                        }
                    }
                    .pointerInput(min, max, step) {
                        detectHorizontalDragGestures { change, _ ->
                            if (size.width > 0) {
                                emit(
                                    min + (max - min) *
                                        (change.position.x / size.width).coerceIn(0f, 1f)
                                )
                            }
                        }
                    }
            ) {
                val centerY = size.height / 2f
                val fraction = ((value - min) / (max - min)).coerceIn(0f, 1f)
                drawLine(
                    color = track,
                    start = Offset(0f, centerY),
                    end = Offset(size.width, centerY),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = accent,
                    start = Offset(0f, centerY),
                    end = Offset(size.width * fraction, centerY),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = accent,
                    radius = 7.dp.toPx(),
                    center = Offset(size.width * fraction, centerY)
                )
            }
        }
    }
}

/** 颜色选择：方形调色盘 + 色相条 + 十六进制输入 + 不透明度滑块 */
@Composable
internal fun OverlayColorDialog(
    initial: Color,
    onDismiss: () -> Unit,
    onConfirm: (Color) -> Unit,
    showAlpha: Boolean = true,
    onResetDefault: (() -> Unit)? = null
) {
    val initialHsv = remember {
        val argb = initial.toArgb()
        FloatArray(3).also { hsv ->
            android.graphics.Color.RGBToHSV(
                (argb shr 16) and 0xFF,
                (argb shr 8) and 0xFF,
                argb and 0xFF,
                hsv
            )
        }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var hex by remember { mutableStateOf(String.format("#%06X", 0xFFFFFF and initial.toArgb())) }
    // 手动改过十六进制后以输入值为准，避免 HSV 往返换算把颜色改掉
    var hexEdited by remember { mutableStateOf(false) }
    var alpha by remember { mutableFloatStateOf(initial.alpha) }

    val paletteColor = Color.hsv(hue, saturation, value)
    val parsed = remember(hex) { parseHexColor(hex) }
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

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(300.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(SaltTheme.colors.popup)
                .padding(18.dp)
        ) {
            Text(text = "颜色", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(12.dp))
            ColorPad(
                hue = hue,
                saturation = saturation,
                value = value,
                onChange = { s, v -> pickColor(hue, s, v) }
            )
            Spacer(modifier = Modifier.height(10.dp))
            HueBar(hue = hue, onChange = { pickColor(it, saturation, value) })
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
                            parseHexColor(hex)?.let { picked ->
                                val argb = picked.toArgb()
                                val hsv = FloatArray(3)
                                android.graphics.Color.RGBToHSV(
                                    (argb shr 16) and 0xFF,
                                    (argb shr 8) and 0xFF,
                                    argb and 0xFF,
                                    hsv
                                )
                                hue = hsv[0]
                                saturation = hsv[1]
                                value = hsv[2]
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
                            fontSize = 15.sp
                        ),
                        cursorBrush = SolidColor(SaltTheme.colors.highlight),
                        modifier = Modifier.fillMaxWidth()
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
                AlphaSlider(alpha = alpha, onChange = { alpha = it })
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                if (onResetDefault != null) {
                    DialogActionButton(
                        text = "恢复默认",
                        color = SaltTheme.colors.subText,
                        fontSize = 15.sp,
                        horizontalPadding = 14,
                        onClick = onResetDefault
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    horizontalPadding = 14,
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(6.dp))
                DialogActionButton(
                    text = "确定",
                    color = if (canConfirm) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    enabled = canConfirm,
                    horizontalPadding = 14,
                    onClick = { onConfirm(preview) }
                )
            }
        }
    }
}

/** 方形调色盘：横轴饱和度、纵轴明度，色相由外部传入 */
@Composable
private fun ColorPad(
    hue: Float,
    saturation: Float,
    value: Float,
    onChange: (Float, Float) -> Unit
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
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
private fun HueBar(hue: Float, onChange: (Float) -> Unit) {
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

@Composable
private fun AlphaSlider(alpha: Float, onChange: (Float) -> Unit) {
    val accent = SaltTheme.colors.highlight
    val track = SaltTheme.colors.stroke
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) onChange((offset.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    if (size.width > 0) {
                        onChange((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                }
            }
    ) {
        val centerY = size.height / 2f
        drawLine(
            color = track,
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = accent,
            start = Offset(0f, centerY),
            end = Offset(size.width * alpha, centerY),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawCircle(
            color = accent,
            radius = 7.dp.toPx(),
            center = Offset(size.width * alpha, centerY)
        )
    }
}

/** 解析 #RGB / #RRGGBB / #AARRGGBB */
private fun parseHexColor(raw: String): Color? {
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
