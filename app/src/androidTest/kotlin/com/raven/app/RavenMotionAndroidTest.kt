package com.raven.app

import android.Manifest
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.raven.app.core.designsystem.component.RavenAnimatedCounter
import com.raven.app.core.designsystem.component.RavenAnimatedLabel
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.component.RavenExpandableSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RavenMotionAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun stageChangesImmediatelyRetireOldActionsDuringAnimation() {
        val stage = mutableStateOf("加载")
        compose.setContent {
            MaterialTheme {
                RavenContentCrossfade(stage.value) { Text(it) }
            }
        }
        compose.mainClock.autoAdvance = false
        for (next in listOf("重试", "作品", "加载")) {
            val previous = stage.value
            compose.runOnIdle { stage.value = next }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText(previous).assertDoesNotExist()
            compose.onNodeWithText(next).assertExists()
        }
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun compactErrorKeepsRecoveryActionsReachableAtDoubleFontSize() {
        var recovered = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                MaterialTheme {
                    RavenErrorState(
                        message = "连接站点超时，请稍后重试。",
                        onRetry = {},
                        secondaryActionLabel = "离线下载",
                        onSecondaryActionClick = { recovered = true },
                        modifier = Modifier.width(280.dp).height(172.dp),
                    )
                }
            }
        }
        compose.onNodeWithText("离线下载").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(true, recovered) }
    }

    @Test
    fun narrowRtlTabsStaySelectableAtLargeFontSize() {
        val labels = listOf("全部 210", "进行中 12", "已完成 195", "需处理 3")
        val selected = mutableStateOf(labels.first())
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                MaterialTheme {
                    RavenSegmentedTabs(labels, selected.value, { it }, { selected.value = it }, Modifier.width(250.dp))
                }
            }
        }

        compose.onNodeWithText(labels.first()).assertIsSelected()
        compose.onNodeWithText(labels.last()).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(labels.last()).assertIsSelected()
    }

    @Test
    fun switchingTabsDoesNotRecomposeLabelsDuringMotion() {
        val labels = listOf("全部", "等待", "完成")
        val selected = mutableStateOf(labels.first())
        var labelReads = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    // 302px / 3 used to round up to 101px and create a one-pixel scroll.
                    RavenSegmentedTabs(labels, selected.value, { label -> labelReads++; label },
                        { selected.value = it }, Modifier.width(302.dp))
                }
            }
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(labels.last()).performClick()
        compose.runOnIdle { assertEquals(labels.last(), selected.value) }
        compose.mainClock.advanceTimeBy(48)
        val before = compose.runOnIdle { labelReads }
        compose.mainClock.advanceTimeBy(112)
        compose.runOnIdle { assertEquals("标签内容应在动画帧之间保持稳定", before, labelReads) }
        compose.onNodeWithText(labels[1]).performClick()
        compose.runOnIdle { assertEquals(labels[1], selected.value) }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(labels[1]).assertIsSelected()
    }

    @Test
    fun accordionCanReverseMidTransitionAndSettlesClosed() {
        val expanded = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                RavenExpandableSection(
                    expanded = expanded.value,
                    onExpandedChange = { expanded.value = it },
                    title = "管理站点账号",
                    modifier = Modifier.testTag("accountToggle"),
                ) { Text("站点账号") }
            }
        }

        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("accountToggle").performClick()
        compose.mainClock.advanceTimeBy(80)
        compose.onNodeWithTag("accountToggle").performClick()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("站点账号").assertDoesNotExist()
        compose.onNodeWithTag("accountToggle").performClick()
        compose.onNodeWithText("站点账号").assertIsDisplayed()
    }

    @Test
    fun counterExposesOnlyTheLatestValueAndSnapsInReducedMotion() {
        val count = mutableIntStateOf(9)
        val reduced = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMotionReduced provides reduced.value) {
                    RavenAnimatedCounter(count.intValue)
                }
            }
        }

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { count.intValue = 10 }
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithText("10").assertExists()
        compose.onNodeWithText("9").assertDoesNotExist()
        compose.runOnIdle {
            count.intValue = 8
            reduced.value = true
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("8").assertIsDisplayed()
        compose.onNodeWithText("10").assertDoesNotExist()
    }

    @Test
    fun statusLabelExposesTheLatestTextWhileAnimating() {
        val status = mutableStateOf("排队中")
        val reduced = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalMotionReduced provides reduced.value) {
                RavenAnimatedLabel(status.value) { Text(it) }
            }
        }

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { status.value = "下载中" }
        compose.mainClock.advanceTimeBy(48)
        compose.onNodeWithText("下载中").assertExists()
        compose.onNodeWithText("排队中").assertDoesNotExist()

        compose.runOnIdle {
            status.value = "已完成"
            reduced.value = true
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("已完成").assertIsDisplayed()
        compose.onNodeWithText("下载中").assertDoesNotExist()
    }

    @Test
    fun buttonLabelHoldsItsPositionAcrossLoadingAndResults() {
        val stage = mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                RavenPrimaryButton(
                    text = "导出",
                    onClick = {},
                    leadingIcon = RavenIcons.Outlined.Download,
                    loading = stage.intValue == 1,
                    success = stage.intValue == 2,
                    failure = stage.intValue == 3,
                )
            }
        }

        val label = compose.onNodeWithText("导出", useUnmergedTree = true)
        val restingBounds = label.getUnclippedBoundsInRoot()
        compose.mainClock.autoAdvance = false
        for (nextStage in 1..3) {
            compose.runOnUiThread { stage.intValue = nextStage }
            compose.mainClock.advanceTimeBy(400)
            val bounds = label.getUnclippedBoundsInRoot()
            assertEquals(restingBounds.left.value, bounds.left.value, 0.5f)
            assertEquals(restingBounds.top.value, bounds.top.value, 0.5f)
        }
    }
}

@RunWith(AndroidJUnit4::class)
class RavenMotionNavigationAndroidTest {
    private val notificationPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
    val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain
        .outerRule(notificationPermissionRule)
        .around(compose)

    @Test
    fun switchDownloadFiltersAndToggleTheAccountsSection() {
        waitForTag("browse_home_screen")
        compose.onNodeWithTag("nav_library").performClick()
        waitForTag("library_hub_tabs")
        val localTab = hasAnyAncestor(hasTestTag("library_hub_tabs")) and hasText("本地", substring = true)
        compose.onNode(localTab).performClick()
        // CI 模拟器上库页后台同步会挤压主线程，5s 偶发不够；
        // 与本文件 waitForTag 的 15s 惯例对齐。
        compose.waitUntil(timeoutMillis = 15_000L) {
            compose.onAllNodes(localTab and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("离线下载", useUnmergedTree = true).performClick()
        waitForTag("downloads_screen")
        val inDownloads = hasAnyAncestor(hasTestTag("downloads_status_tabs"))
        val attentionTab = inDownloads and hasText("需处理", substring = true)
        compose.onNode(attentionTab).performClick()
        compose.waitUntil(timeoutMillis = 15_000L) {
            compose.onAllNodes(attentionTab and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        val allTab = inDownloads and hasText("全部", substring = true)
        compose.onNode(allTab).performClick()
        compose.waitUntil(timeoutMillis = 15_000L) {
            compose.onAllNodes(allTab and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithTag("nav_profile").performClick()
        waitForTag("profile_settings_button")
        compose.onNodeWithTag("profile_settings_button").performClick()
        waitForTag("settings_list")
        compose.openSettingsCategory("sites")
        val accountToggle = compose.onNodeWithTag("settings_manage_accounts_toggle")
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_manage_accounts_toggle"))
        accountToggle.performClick()
        compose.onNodeWithTag("settings_account_site_r34v").assertExists()
        accountToggle.performClick()
        compose.onNodeWithTag("settings_account_site_r34v").assertDoesNotExist()
    }

    @Test
    fun feedbackValidationAppearsBesideSendButton() {
        waitForTag("browse_home_screen")
        compose.onNodeWithTag("nav_profile").performClick()
        waitForTag("profile_settings_button")
        compose.onNodeWithTag("profile_settings_button").performClick()
        waitForTag("settings_list")
        compose.openSettingsCategory("about")
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_feedback_row"))
        compose.onNodeWithTag("settings_feedback_row").performClick()
        waitForTag("feedback_screen")
        compose.onNodeWithTag("feedback_submit").performScrollTo().performClick()
        compose.onNodeWithText("标题至少写 4 字，描述至少写 8 字。").performScrollTo().assertIsDisplayed()
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(timeoutMillis = 15_000L) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
