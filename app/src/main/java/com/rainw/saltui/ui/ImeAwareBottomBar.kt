package com.rainw.saltui.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * 输入法可见性。
 * Compose 自己的 WindowInsets.isImeVisible 在部分机型 / 窗口配置下一直是 false，
 * 这里以 View 层的 insets 监听结果为准（由 MainActivity 写入），
 * Compose 的值只作为补充，两者任一为真即认为键盘打开。
 */
object ImeState {
    var visible by mutableStateOf(false)
        internal set
}

/** Compose 与 View 两路信号的合并结果，供界面逻辑判断键盘状态 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun isImeShown(): Boolean = ImeState.visible || WindowInsets.isImeVisible

/**
 * 键盘感知的底栏容器。
 * 键盘弹起时整条底栏退出布局（同时也不再占高度，否则列表下方会多出一条和底栏一样高的空白），
 * 键盘收起时以展开动画从下往上滑入。
 */
@Composable
fun ImeAwareBottomBar(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val imeVisible = isImeShown()
    AnimatedVisibility(
        visible = !imeVisible,
        modifier = modifier.fillMaxWidth(),
        enter = expandVertically(
            animationSpec = tween(
                durationMillis = 260,
                easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
            ),
            expandFrom = Alignment.Bottom
        ) + fadeIn(tween(200)),
        // 键盘弹起时它本来就被输入法盖住，直接消失即可，也避免和输入法动画抢时间
        exit = ExitTransition.None
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}
