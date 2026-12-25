package com.acgcompass.core.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import java.util.WeakHashMap

/**
 * 放在登录、授权这类页面里：页面显示期间，别的应用的悬浮窗盖在上面时不接收点击，免得被诱导点下「同意」。
 *
 * Android 12 起系统默认拦下穿过不受信任悬浮窗的点击；这里补上 Android 8–11。作用于当前窗口的根视图，
 * 页面离开后恢复原样；同一窗口里有几处同时要求时，最后一处离开才恢复。
 */
@Composable
fun BlockObscuredTouches() {
    val view = LocalView.current
    DisposableEffect(view) {
        ObscuredTouchGuard.acquire(view)
        onDispose { ObscuredTouchGuard.release(view) }
    }
}

/** 按视图计数：第一处要求时打开过滤并记下原值，最后一处离开时还原。只在主线程调用。 */
internal object ObscuredTouchGuard {
    private class Hold(val previous: Boolean, var count: Int)

    private val holds = WeakHashMap<View, Hold>()

    fun acquire(view: View) {
        val hold = holds.getOrPut(view) { Hold(previous = view.filterTouchesWhenObscured, count = 0) }
        hold.count++
        view.filterTouchesWhenObscured = true
    }

    fun release(view: View) {
        val hold = holds[view] ?: return
        hold.count--
        if (hold.count <= 0) {
            holds.remove(view)
            view.filterTouchesWhenObscured = hold.previous
        }
    }
}
