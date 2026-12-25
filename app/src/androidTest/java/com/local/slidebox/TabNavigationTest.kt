package com.local.slidebox

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test

class TabNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun select(label: String) {
        compose.onNode(tab and hasText(label)).performClick()
        compose.onNode(tab and hasText(label)).assertIsSelected()
        compose.onAllNodes(tab).assertCountEquals(4)
    }

    @Test
    fun switchingAcrossAllTabsKeepsAlbumModeAndOnlyOneVisibleNavigationBar() {
        select("相册")
        compose.onNodeWithContentDescription("切换网格视图").performClick()
        select("同步")
        compose.onNodeWithContentDescription("切换列表视图").assertDoesNotExist()
        select("设置")
        compose.onNodeWithText("照片权限").assertIsDisplayed()
        select("整理")
        compose.onNodeWithText("照片权限").assertDoesNotExist()
        select("相册")
        compose.onNodeWithContentDescription("切换列表视图").assertIsDisplayed()
    }
}
