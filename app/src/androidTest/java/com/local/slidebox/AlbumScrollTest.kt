package com.local.slidebox

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.ui.screen.AlbumScreen
import com.local.slidebox.ui.theme.PhotoSorterTheme
import com.local.slidebox.viewmodel.AlbumUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AlbumScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun smallLibraryScrollsFromLeftGutter() = dragFromGutter(23, false)
    @Test fun largeLibraryScrollsFromRightGutter() = dragFromGutter(60, true)

    private fun dragFromGutter(count: Int, fromRight: Boolean) {
        val state = AlbumUiState(isLoading = false, albums = List(count) {
            AlbumItem("id$it", "Album $it", "Pictures/$it/", 1, null)
        })
        compose.setContent {
            PhotoSorterTheme {
                Box(Modifier.size(340.dp, 500.dp).testTag("album-page")) {
                    AlbumScreen(
                        active = true, state = state, hasPermission = true,
                        onRequestPermission = {}, onRefresh = {},
                        onOpenAlbum = { error("Drag opened an album") }, onOpenSync = {},
                        onCollection = { _, _ -> error("Drag opened a collection") },
                        onCreate = {}, onToggleResident = {}, onTogglePin = {}, onSort = {}
                    )
                }
            }
        }
        // Use the page bounds, since the regression shrank the scroll node itself.
        compose.onNodeWithTag("album-page").performTouchInput {
            val x = if (fromRight) width - 3f else 3f
            swipe(Offset(x, height * .85f), Offset(x, height * .4f), 350L)
        }
        val axis = SemanticsProperties.VerticalScrollAxisRange
        val node = compose.onNode(SemanticsMatcher.keyIsDefined(axis)).fetchSemanticsNode()
        compose.runOnIdle { assertTrue(node.config[axis].value() > 0f) }
    }
}
