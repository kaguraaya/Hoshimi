package com.acgcompass.core.ui

import android.os.Build
import android.view.Window
import android.view.WindowManager.LayoutParams
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * 铺满整个屏幕（包括状态栏和手势条后面）的深色对话框，看大图这类全屏内容用。
 *
 * 不用 `DialogProperties(usePlatformDefaultWidth = false)`：那样 Compose 按 `Configuration.screenHeightDp` 排版，
 * 而目标版本 35 起这个高度包含系统栏，窗口却仍从状态栏下面开始，内容会整体下移、底部的按钮露不全。
 * 这里让窗口自己铺满屏幕，内容按窗口的真实大小排版；要避开系统栏的控件自己加 `safeDrawingPadding`。
 */
@Composable
fun FullScreenDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = true, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        DisposableEffect(view) {
            (view.parent as? DialogWindowProvider)?.window?.fillScreen()
            onDispose { }
        }
        content()
    }
}

private fun Window.fillScreen() {
    setLayout(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    // 对话框窗口默认排在系统栏和挖孔以内，这里都放开。
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        attributes = attributes.apply {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    } else {
        addFlags(LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_INSET_DECOR)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            attributes = attributes.apply {
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
    // 底色是深色，状态栏和手势条用浅色图标。
    WindowCompat.getInsetsController(this, decorView).run {
        isAppearanceLightStatusBars = false
        isAppearanceLightNavigationBars = false
    }
}
