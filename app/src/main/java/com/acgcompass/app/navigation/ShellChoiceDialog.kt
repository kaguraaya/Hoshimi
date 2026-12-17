package com.acgcompass.app.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.acgcompass.core.designsystem.IconWell
import com.acgcompass.core.designsystem.SurfaceLevel
import com.acgcompass.core.designsystem.SurfaceScope
import com.acgcompass.core.designsystem.Surfaces

/**
 * 外壳弹出的选择框：图标 + 标题、正文、一组按钮。高度按内容收紧，按钮放在正文后面，
 * 不像 `AlertDialog` 那样在底部给按钮行留出固定位置；内容太长时可以滚动。
 * 和其它浮层一样，浅色取卡片级、深色取色块级，里面的图标底、色调按钮再深一级。
 */
@Composable
internal fun ShellChoiceDialog(
    icon: ImageVector,
    title: String,
    onDismissRequest: () -> Unit,
    actions: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < DARK_LUMINANCE
    val level = if (dark) SurfaceLevel.Block else SurfaceLevel.Card
    Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = Surfaces.colorOf(level),
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            SurfaceScope(level) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconWell(icon, size = 40.dp)
                        Text(title, style = MaterialTheme.typography.titleLarge)
                    }
                    content()
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        content = actions,
                    )
                }
            }
        }
    }
}

/** 选择框正文里的一条要点：小图标 + 一行说明。 */
@Composable
internal fun DialogPoint(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp).size(18.dp),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val DARK_LUMINANCE = 0.5f
