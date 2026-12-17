package com.acgcompass.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.acgcompass.core.designsystem.AcgCompassTheme
import com.acgcompass.core.network.CapabilityStatus
import com.acgcompass.core.network.NetworkCapability
import com.acgcompass.core.network.NetworkOutcome
import com.acgcompass.domain.connectivity.NetworkCheckItem
import com.acgcompass.domain.connectivity.NetworkCheckResult
import com.acgcompass.domain.connectivity.NetworkCheckState
import com.acgcompass.domain.onboarding.FirstRunDestination
import com.acgcompass.domain.onboarding.FirstRunStep
import com.acgcompass.domain.onboarding.FirstRunTasks
import com.acgcompass.domain.onboarding.firstRunTasksOf
import com.acgcompass.feature.home.FirstRunCardActions
import com.acgcompass.feature.home.FirstRunTasksCard
import com.acgcompass.feature.network.NetworkStatusScreen
import com.acgcompass.feature.network.NetworkStatusUiState
import com.acgcompass.feature.taste.TasteProfileEmpty
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 新手体验与网络状况的界面走查：网络状况逐项结果、首页新手任务卡、还没有画像时的口味画像页。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class FirstRunWalkthroughTest {

    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    @Test
    @Config(qualifiers = "w411dp-h2200dp-420dpi")
    fun networkStatusResults() {
        val now = 1_700_000_000_000L
        val state = NetworkStatusUiState(
            items = NetworkCheckItem.entries.take(7),
            results = mapOf(
                NetworkCheckItem.PUBLIC to timeout(NetworkCheckItem.PUBLIC),
                NetworkCheckItem.STAFF to timeout(NetworkCheckItem.STAFF),
                NetworkCheckItem.COMMENTS to result(
                    NetworkCheckItem.COMMENTS,
                    NetworkCheckState.OK,
                    "能连上（320 毫秒）",
                    "next.bgm.tv",
                    "Bangumi 官方（固定直连，不跟随 API 地址设置）",
                ),
                NetworkCheckItem.LOGIN to result(
                    NetworkCheckItem.LOGIN,
                    NetworkCheckState.OK,
                    "能连上（410 毫秒）",
                    "login.example",
                    "登录中转服务",
                ),
                NetworkCheckItem.ACCOUNT to result(
                    NetworkCheckItem.ACCOUNT,
                    NetworkCheckState.SKIPPED,
                    "还没登录 Bangumi，跳过。不登录也能搜索、评分、生成口味画像和看推荐。",
                ),
                NetworkCheckItem.ALTERNATE to result(
                    NetworkCheckItem.ALTERNATE,
                    NetworkCheckState.OK,
                    "能连上（1180 毫秒）",
                    "bgmapi.anibt.net",
                    "社区反代（第三方）",
                ),
                NetworkCheckItem.ANILIST to result(NetworkCheckItem.ANILIST, NetworkCheckState.RUNNING, "正在检测…"),
            ),
            lastCheckedAt = now - 60_000L,
            recent = mapOf(
                NetworkCapability.BANGUMI_PUBLIC to CapabilityStatus(
                    lastSuccessAt = now - 3 * 3_600_000L,
                    lastFailureAt = now - 120_000L,
                    lastFailure = NetworkOutcome.TIMEOUT,
                ),
            ),
        )
        compose.setContent {
            AcgCompassTheme(darkTheme = false, dynamicColor = false) {
                NetworkStatusScreen(state = state, now = now, onBack = {}, onRunChecks = {})
            }
        }
        compose.onNodeWithText("社区反代（第三方）能连上", substring = true).assertIsDisplayed()
        compose.onNodeWithText("平时：", substring = true).assertIsDisplayed()
        shot("network-status")
    }

    @Test
    fun firstRunTaskCard() {
        val tasks =
            firstRunTasksOf(
                FirstRunTasks.MODE_AUTO,
                setOf(FirstRunStep.PROFILE.key),
                ratedAnime = 3,
                aiConfigured = false,
            )
        var opened: FirstRunDestination? = null
        var collapsed: Boolean? = null
        compose.setContent {
            AcgCompassTheme(darkTheme = false, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        FirstRunTasksCard(
                            tasks = tasks,
                            actions = FirstRunCardActions(
                                onOpen = { opened = it },
                                onCollapsedChange = { collapsed = it },
                            ),
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("新手任务 1/4").assertIsDisplayed()
        // 只展开下一步（评分）的说明，其它步骤只有一行标题。
        compose.onNodeWithText("已评 3 部", substring = true).assertIsDisplayed()
        compose.onNodeWithText("不开也能用", substring = true).assertDoesNotExist()
        compose.onNodeWithText(FirstRunStep.AI_TAGS.title).performClick()
        assertEquals(FirstRunDestination.AI_SETTINGS, opened)
        compose.onNodeWithText(FirstRunStep.RECOMMEND.title).performClick()
        assertEquals(FirstRunDestination.DISCOVER_RANKING, opened)
        shot("first-run-tasks")
        compose.onNodeWithText("收起").performClick()
        assertEquals(true, collapsed)
    }

    @Test
    fun collapsedFirstRunTaskCardIsOneLine() {
        val tasks =
            firstRunTasksOf(
                FirstRunTasks.MODE_AUTO,
                setOf(FirstRunStep.PROFILE.key),
                ratedAnime = 3,
                aiConfigured = false,
                collapsed = true,
            )
        var collapsed: Boolean? = null
        compose.setContent {
            AcgCompassTheme(darkTheme = false, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        FirstRunTasksCard(
                            tasks = tasks,
                            actions = FirstRunCardActions(onCollapsedChange = { collapsed = it }),
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("下一步：评几部看过的动画", substring = true).assertIsDisplayed()
        compose.onNodeWithText(FirstRunStep.BACKUP.title).assertDoesNotExist()
        shot("first-run-tasks-collapsed")
        compose.onNodeWithText("下一步", substring = true).performClick()
        assertEquals(false, collapsed)
    }

    @Test
    @Config(qualifiers = "w411dp-h2000dp-420dpi")
    fun tasteProfileEmptyExplains() {
        compose.setContent {
            AcgCompassTheme(darkTheme = false, dynamicColor = false) {
                Surface { TasteProfileEmpty(onRateWorks = {}, onImportData = {}) }
            }
        }
        compose.onNodeWithText("快速给看过的动画打分").assertIsDisplayed()
        compose.onNodeWithText("每一项是什么意思").performScrollTo().performClick()
        compose.onNodeWithText("AI 标签分类（建议用）").performScrollTo().assertIsDisplayed()
        shot("taste-profile-empty")
    }

    private fun timeout(item: NetworkCheckItem) =
        result(item, NetworkCheckState.FAILED, "超时", "api.bgm.tv", "Bangumi 官方")

    private fun result(
        item: NetworkCheckItem,
        state: NetworkCheckState,
        detail: String,
        host: String? = null,
        route: String? = null,
    ) = NetworkCheckResult(item, state, detail, host, route)
}
