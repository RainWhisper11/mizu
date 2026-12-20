package com.rainw.saltui.ui.pages

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.rainw.saltui.data.OverlayPermission
import com.rainw.saltui.data.ProgressBarSettings
import com.rainw.saltui.ui.PressRippleArea
import java.util.Locale
import kotlin.math.roundToInt

/** 顶部进度条设置子页面：总开关 + 高度、线条粗细、末尾圆角与色号 */
@OptIn(UnstableSaltUiApi::class)
@Composable
fun ProgressBarPage(
    settings: ProgressBarSettings,
    themeHighlight: Color
) {
    val context = LocalContext.current
    val style = settings.style
    val trusted = OverlayPermission.trusted
    var systemPermitted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val permitted = trusted || systemPermitted
    var showColorDialog by remember { mutableStateOf(false) }

    // 从系统权限页返回后重新检查，已授权则直接打开开关
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        systemPermitted = Settings.canDrawOverlays(context)
        if (systemPermitted) settings.update { it.copy(enabled = true) }
    }

    val effectiveColor = if (style.colorArgb == 0) themeHighlight else Color(style.colorArgb)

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
                    text = "显示顶部进度条"
                )
            }
        }
        item { SectionTitle("样式") }
        item {
            OverlaySlider(
                label = "高度",
                value = style.barHeightDp,
                min = -30f,
                max = 40f,
                step = 0.5f,
                unit = "dp",
                signed = true,
                onChange = { settings.update { s -> s.copy(barHeightDp = it) } }
            )
        }
        item {
            OverlaySlider(
                label = "粗细",
                value = style.lineHeightDp,
                min = 1f,
                max = 30f,
                step = 0.5f,
                unit = "dp",
                onChange = { settings.update { s -> s.copy(lineHeightDp = it) } }
            )
        }
        item {
            PressRippleArea {
                ItemSwitcher(
                    state = style.roundedEnd,
                    onChange = { settings.update { s -> s.copy(roundedEnd = it) } },
                    text = "末尾圆角"
                )
            }
        }
        item {
            PressRippleArea {
                Item(
                    onClick = { showColorDialog = true },
                    text = "颜色",
                    sub = String.format(
                        Locale.US,
                        "#%06X · 不透明度 %d%%",
                        0xFFFFFF and (if (style.colorArgb == 0) themeHighlight else effectiveColor).toArgb(),
                        (style.alpha * 100).roundToInt()
                    ),
                    arrowType = ItemArrowType.Arrow
                )
            }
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
