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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.ItemTip
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.dialog.YesNoDialog
import com.rainw.saltui.data.LyricOverlaySettings
import com.rainw.saltui.data.LyricOverlayStyle
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphButton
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
    var permitted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var showColorDialog by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }

    // 从系统权限页返回后重新检查，已授权则直接打开开关
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        permitted = Settings.canDrawOverlays(context)
        if (permitted) settings.update { it.copy(enabled = true) }
    }

    val effectiveColor = if (style.colorArgb == 0) themeHighlight else Color(style.colorArgb)
    val displayColor = effectiveColor.copy(alpha = style.alpha)

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            item {
                ItemSwitcher(
                    state = style.enabled && permitted,
                    onChange = { on ->
                        when {
                            !on -> settings.update { it.copy(enabled = false) }
                            permitted -> settings.update { it.copy(enabled = true) }
                            else -> launcher.launch(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        }
                    },
                    text = "显示悬浮窗歌词"
                )
            }
            item {
                ItemTip(
                    text = when {
                        style.enabled && permitted -> "播放中显示在屏幕上层；展开播放页或暂停时淡出。"
                        !permitted -> "尚未授予「显示在其他应用上层」权限，打开开关后会跳转授权。"
                        else -> "打开后会申请悬浮窗权限。"
                    }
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
                    label = "译文间距",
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
                    label = "淡出距离偏移",
                    value = style.fadeOffsetDp,
                    min = -60f,
                    max = 120f,
                    step = 1f,
                    unit = "dp",
                    signed = true,
                    onChange = { settings.update { s -> s.copy(fadeOffsetDp = it) } }
                )
            }
            item {
                ItemTip(text = "淡出距离默认取半个原文行高，这里在此基础上加减。")
            }
            item {
                Item(
                    onClick = { showColorDialog = true },
                    text = "颜色",
                    sub = String.format(
                        "#%06X · 透明度 %d%%",
                        0xFFFFFF and effectiveColor.toArgb(),
                        (style.alpha * 100).roundToInt()
                    ),
                    arrowType = ItemArrowType.Arrow
                )
            }
            item {
                ItemTip(text = "原文与译文共用同一个颜色和透明度；默认跟随主题强调色。")
            }
            item { SectionTitle("对齐与位置") }
            item {
                ItemSwitcher(
                    state = style.alignLeft,
                    onChange = { settings.update { s -> s.copy(alignLeft = it) } },
                    text = "靠左对齐"
                )
            }
            item {
                ItemTip(
                    text = if (style.alignLeft) {
                        "当前靠左对齐，横向偏移为 0 时贴左侧留白。"
                    } else {
                        "当前居中，横向偏移为 0 时保持居中。"
                    }
                )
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
            item { ItemTip(text = "纵向位置允许负值，可把歌词顶到状态栏以外。") }
            item { ItemSpacer() }
            item { ResetDefaultsButton(onClick = { confirmReset = true }) }
            item {
                ItemTip(text = "恢复默认会重置字号、位置、颜色等全部悬浮窗设置。")
            }
        }
    }

    if (confirmReset) {
        YesNoDialog(
            {
                settings.update { LyricOverlayStyle() }
                confirmReset = false
            },
            { confirmReset = false },
            DialogProperties(),
            "恢复默认设置",
            "确定要把悬浮窗歌词的全部设置恢复为默认值吗？",
            {},
            "恢复",
            "取消"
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
private fun OverlaySlider(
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

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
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
                        detectDragGestures { change, _ ->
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

/** 颜色选择：输入十六进制色号 + 透明度滑块 */
@Composable
private fun OverlayColorDialog(
    initial: Color,
    onDismiss: () -> Unit,
    onConfirm: (Color) -> Unit
) {
    var hex by remember { mutableStateOf(String.format("#%06X", 0xFFFFFF and initial.toArgb())) }
    var alpha by remember { mutableFloatStateOf(initial.alpha) }
    val parsed = remember(hex) { parseHexColor(hex) }
    val preview = (parsed ?: Color.White).copy(alpha = alpha)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(300.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(SaltTheme.colors.popup)
                .padding(18.dp)
        ) {
            Text(text = "颜色", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(14.dp))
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
                        onValueChange = { hex = it.trim() },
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
            Text(
                text = if (parsed == null) "请输入 #RRGGBB 或 #RGB" else "透明度 ${(alpha * 100).roundToInt()}%",
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
            AlphaSlider(alpha = alpha, onChange = { alpha = it })
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "确定",
                    color = if (parsed != null) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = parsed != null) {
                            parsed?.let { onConfirm(it) }
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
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
