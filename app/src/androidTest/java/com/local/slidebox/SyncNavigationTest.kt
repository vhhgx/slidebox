package com.local.slidebox

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

/** Safe with an empty database or existing accounts. Never saves credentials or starts a sync. */
class SyncNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun selectSync() {
        compose.onNode(tab and hasText("同步")).performClick()
        waitForText("同步规则")
    }

    private fun waitForText(text: String) {
        compose.waitUntil(5000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun storageEditorPreservesProtocolSpecificConnectionFields() {
        selectSync()
        compose.onNodeWithText("存储账号").performClick()
        waitForText("添加账号")
        compose.onNodeWithText("添加账号").performClick()
        waitForText("添加存储账号")
        fun field(name: String) = compose.onNodeWithContentDescription(name)
        fun assertPasswordCleared() {
            field("密码").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        }
        field("端口").assert(hasText("445"))
        field("共享名").assertExists()
        field("域名（可选）").assertExists()
        field("服务器地址").performTextReplacement("local-test.invalid")
        field("用户名").performTextReplacement("tester")
        field("密码").performTextReplacement("placeholder")
        compose.onNodeWithText("WebDAV").performScrollTo().performClick()
        field("共享名").assertDoesNotExist()
        field("端口").assert(hasText("443"))
        // A protocol or endpoint change must invalidate the previous password.
        assertPasswordCleared()
        field("密码").performTextReplacement("temporary-dav")
        field("服务器地址").performTextReplacement("https://example.invalid:8443/dav")
        assertPasswordCleared()
        field("密码").performTextReplacement("new-dav")
        field("端口").assert(hasText("8443"))
        field("用户名").assert(hasText("tester"))
        compose.onNodeWithContentDescription("显示密码").performScrollTo().performClick()
        field("密码").assert(hasText("new-dav"))
        field("端口").performTextReplacement("9443")
        assertPasswordCleared()
        field("密码").performTextReplacement("new-port")
        field("用户名").performTextReplacement("tester2")
        assertPasswordCleared()
        compose.onNodeWithText("FTP").performScrollTo().performClick()
        field("端口").assert(hasText("21"))
        compose.onNodeWithText("SMB / CIFS").performScrollTo().assertIsDisplayed().performClick()
        field("共享名").assertExists()
        field("端口").assert(hasText("445"))
        compose.onNodeWithText("测试连接").assertIsDisplayed()
    }

    @Test fun sheetsStackAndHistoryHidesTheMainDock() {
        selectSync()
        compose.onNodeWithContentDescription("同步设置").performClick()
        waitForText("安全与诊断")
        compose.onNodeWithText("安全与诊断").performClick()
        waitForText("同时传输文件数")
        compose.onNodeWithText("访问 PIN 锁").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("同时传输文件数").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("同步记录").performClick()
        compose.waitUntil(5000) { compose.onAllNodes(tab).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("同步记录").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onAllNodes(tab).assertCountEquals(4)
        compose.onNode(tab and hasText("同步")).assertIsSelected()
    }
}
