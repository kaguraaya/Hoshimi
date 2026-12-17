package com.acgcompass.feature.diagnostics

import android.app.Application
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.acgcompass.core.designsystem.AcgCompassTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 设置 → 数据安全 → 导出诊断信息：浅色 / 深色各出一张图，只供人工检查。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h1500dp-420dpi")
class DiagnosticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val text = """
        Hoshimi 诊断信息（2026-12-17）

        【版本与设备】
        应用：0.54.0（100，release）
        Android：15（API 35）
        设备：Google Pixel 8，arm64-v8a
        语言：zh-CN

        【后台任务】
        同步 Bangumi 收藏：正常；上次成功 2026-12-17；结果：共 75 部，新增 0、更新 2
        补作品资料：正常；上次成功 2026-12-16
        最近被系统停下（新的在前，最多 20 条）：
          2026-12-17 补作品资料：超过了系统给后台任务的运行时限

        【口味画像统计】
        算法版本：6；分支：常规
        回测：78 部；平均差 0.85；排序相关 0.55；匹配度与评分的关联 0.41
        这次打开后第一次准备画像：画像从存档读取 42 毫秒；回测从存档读取
    """.trimIndent()

    @Test
    fun light() = capture(dark = false, name = "diagnostics-light")

    @Test
    fun dark() = capture(dark = true, name = "diagnostics-dark")

    private fun capture(dark: Boolean, name: String) {
        compose.setContent {
            AcgCompassTheme(darkTheme = dark, dynamicColor = false) {
                DiagnosticsScreen(
                    state = DiagnosticsUiState(
                        sections = DiagnosticsSection.entries.toSet() - DiagnosticsSection.CRASHES,
                        text = text,
                    ),
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onToggle = {},
                    onCopy = {},
                    onShare = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
}
