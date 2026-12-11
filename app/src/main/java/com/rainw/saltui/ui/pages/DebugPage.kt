package com.rainw.saltui.ui.pages

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.ItemButton
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.UnstableSaltUiApi

/** 功能调试：放一些只在排查问题时才用的入口 */
@OptIn(UnstableSaltUiApi::class)
@Composable
fun DebugPage(
    onTriggerUpdate: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item { SectionTitle(text = "更新") }
        item {
            ItemButton(
                onClick = onTriggerUpdate,
                text = "手动触发更新弹窗"
            )
        }
        item { ItemSpacer() }
    }
}
