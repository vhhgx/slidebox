package com.local.slidebox

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.local.slidebox.data.MediaTrashState
import com.local.slidebox.ui.screen.AlbumViewerScreen
import com.local.slidebox.util.PermissionHelper
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Test both Android confirmation paths on an isolated emulator using only a newly inserted image. */
class AlbumTrashUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun onlyOneConfirmationForSinglePhoto() {
        assumeTrue(Build.VERSION.SDK_INT >= 31 && Build.PRODUCT.startsWith("sdk"))
        val app = compose.activity.application as PhotoSorterApp
        assumeTrue(app.packageName.endsWith(".qa") && PermissionHelper.hasPhotoReadPermission(app))
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val managed = PermissionHelper.canManageMedia(app)
        val path = "Pictures/TrashTest-${UUID.randomUUID()}/"
        val name = "Test-photo.png"
        val bytes = ByteArrayOutputStream().apply {
            val bitmap = Bitmap.createBitmap(80, 50, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xff336699.toInt())
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, this))
            bitmap.recycle()
        }.toByteArray()
        val media = app.mediaRepository
        val photo = runBlocking { requireNotNull(media.insertImage(
            path, name, bytes.inputStream(), bytes.size.toLong()).getOrThrow()) }
        check(photo.relativePath == path)
        fun trashState() = runBlocking { media.queryTrashState(photo.uri).getOrThrow() }
        fun waitFor(text: String) {
            compose.waitUntil(12_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }
        fun delete() = compose.onNodeWithContentDescription("删除照片").performClick()
        try {
            compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
            compose.setContent {
                CompositionLocalProvider(LocalAppContainer provides app) {
                    AlbumViewerScreen(path, "测试相册", {}, {}, {}, {})
                }
            }
            compose.waitUntil(12_000) {
                compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription(name).performClick()
            delete()
            if (managed) {
                waitFor("移入回收站？")
                compose.onNodeWithText("取消").performClick()
                compose.waitForIdle()
                assertEquals(MediaTrashState.VISIBLE, trashState())
                delete()
                waitFor("移入回收站？")
                if (InstrumentationRegistry.getArguments().getString("slideboxCapture") == "true") {
                    compose.mainClock.advanceTimeBy(650)
                    compose.waitForIdle()
                    android.os.SystemClock.sleep(350)
                    val screenshot = automation.takeScreenshot()
                    try {
                        java.io.File(app.cacheDir, "test-photo-confirm.png").outputStream().use {
                            check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                    } finally { screenshot.recycle() }
                }
                compose.onNodeWithText("移入回收站").performClick()
                // No interaction with a system dialog is needed after the in-app confirmation.
                compose.waitUntil(15_000) { trashState() == MediaTrashState.TRASHED }
                waitFor("已移入回收站")
            } else {
                val flags = automation.serviceInfo.flags
                try {
                    automation.serviceInfo = automation.serviceInfo.apply {
                        this.flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    }
                    var deny: AccessibilityNodeInfo? = null
                    compose.waitUntil(15_000) {
                        val root = automation.rootInActiveWindow
                        if (root?.packageName?.contains("providers.media") == true) {
                            deny = root.findAccessibilityNodeInfosByViewId("android:id/button2")
                                .singleOrNull { it.isEnabled && it.isVisibleToUser }
                        }
                        deny != null
                    }
                    assertTrue(requireNotNull(deny).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    compose.waitUntil(10_000) { automation.rootInActiveWindow?.packageName?.toString() == app.packageName }
                } finally {
                    automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
                }
                waitFor("已取消")
                compose.onNodeWithText("移入回收站？").assertDoesNotExist()
                assertEquals(MediaTrashState.VISIBLE, trashState())
            }
        } finally {
            if (trashState() == MediaTrashState.TRASHED) {
                val restore = android.content.ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }
                assertEquals(1, app.contentResolver.update(photo.uri, restore, null, null))
            }
            assertEquals(MediaTrashState.VISIBLE, trashState())
            assertArrayEquals(bytes, app.contentResolver.openInputStream(photo.uri)!!.use { it.readBytes() })
            app.contentResolver.delete(photo.uri, null, null)
        }
    }
}
