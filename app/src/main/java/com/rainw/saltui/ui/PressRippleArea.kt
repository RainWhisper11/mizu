package com.rainw.saltui.ui

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import com.moriafly.salt.ui.SaltTheme
import kotlinx.coroutines.launch

/** 什么都不画的按压指示：用来顶掉 Compose 默认那种整块变灰的按压遮罩 */
private object SilentIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = SilentNode()

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = 0

    private class SilentNode : Modifier.Node(), DrawModifierNode {
        override fun ContentDrawScope.draw() {
            drawContent()
        }
    }
}

/**
 * 给任意可点击内容叠一层和媒体列表一致的按压波浪。
 * 这里只是在 Initial 阶段旁听指针事件，不消费事件，所以内部的点击 / 开关不受影响。
 */
@Composable
fun PressRippleArea(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val light = SaltTheme.colors.background.luminance() > 0.5f
    val interaction = remember { MutableInteractionSource() }
    // 指针作用域是受限协程，发交互事件要通过普通作用域
    val scope = rememberCoroutineScope()
    CompositionLocalProvider(LocalIndication provides SilentIndication) {
        Box(
            modifier = modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial
                        )
                        val press = PressInteraction.Press(down.position)
                        scope.launch { interaction.emit(press) }
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                scope.launch { interaction.emit(PressInteraction.Release(press)) }
                                break
                            }
                            // 手指移动超过触摸阈值视为滚动，撤销这次波浪
                            val moved = (change.position - down.position).getDistance()
                            if (moved > viewConfiguration.touchSlop) {
                                scope.launch { interaction.emit(PressInteraction.Cancel(press)) }
                                break
                            }
                        }
                    }
                }
            }
        ) {
            // 波浪画在内容下方，保持纯色
            PressRipple(
                interactionSource = interaction,
                color = if (light) RippleColorLight else RippleColorDark,
                modifier = Modifier.matchParentSize()
            )
            content()
        }
    }
}
