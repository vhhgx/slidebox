package com.local.slidebox

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.local.slidebox.data.*
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import com.local.slidebox.ui.screen.albumColumns
import com.local.slidebox.ui.screen.albumDragSlop
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test

class AlbumLibraryTest {
    @get:Rule val files = TemporaryFolder()

    private fun album(path: String, count: Int = 0) =
        AlbumItem(path, path.trimEnd('/').substringAfterLast('/'), path, count, null)

    private fun rule(path: String, direction: SyncMode = SyncMode.PHONE_TO_REMOTE_MOVE) = SyncRule(
        path, "server", "album:$path", SyncTargetType.ALBUM, "旅行", path, path, null, "inbox",
        direction, enabled = true, lastSyncAt = null
    )

    @Test fun browsingStartsEarlierWithoutIncreasingSmallSystemThresholds() {
        assertEquals(18f, albumDragSlop(24f, 18f), 0.001f)
        assertEquals(18f, albumDragSlop(20f, 18f), 0.001f)
        assertEquals(12f, albumDragSlop(12f, 18f), 0.001f)
        assertEquals(30f, albumDragSlop(40f, 18f), 0.001f)
    }

    @Test fun gridReservesRoomForLargeFontsAndNarrowScreens() {
        assertEquals(3, albumColumns(476f, 1.22f))
        assertEquals(3, albumColumns(336f, 1.22f))
        assertEquals(2, albumColumns(336f, 1.52f))
        assertEquals(2, albumColumns(276f, 1f))
    }

    @Test fun moveRuleSurvivesEmptyAndFoldsBackIntoRealAlbum() {
        val path = "Pictures/家人/旅行/"
        val book = AlbumLibrary(rules = listOf(rule(path)))
        assertEquals(path, book.merge(emptyList()).single().relativePath)
        val visible = book.merge(listOf(album(path, 6))).single()
        assertEquals(6, visible.photoCount)
        assertTrue(visible.resident)
        assertFalse(visible.pinned)
        assertEquals(0, book.merge(emptyList()).single().photoCount)
    }

    @Test fun pinAndResidentAreIndependentAndDuplicateNamesPreserveDirectories() {
        val a = "Pictures/A/旅行/"
        val b = "Pictures/B/旅行/"
        val library = AlbumLibrary(residents = setOf(a), pins = setOf(b))
        assertEquals(a, library.merge(emptyList()).single().relativePath)
        val albums = library.merge(listOf(album(a, 88), album(b, 1)))
        assertEquals(b, albums.first().relativePath)
        assertFalse(albums.first().resident)
        assertTrue(albums.last().resident)
    }

    @Test fun compactAlbumLabelsShowParentOnlyWhenNeeded() {
        val entries = listOf(album("Pictures/甲/照片/"), album("Pictures/乙/照片/"),
            album("DCIM/乙/照片/"), album("Pictures/其他/"))
        assertEquals(mapOf(
            "Pictures/甲/照片/" to "甲/照片",
            "Pictures/乙/照片/" to "Pictures/乙/照片",
            "DCIM/乙/照片/" to "DCIM/乙/照片"
        ), entries.duplicateAlbumLabels())
    }

    @Test fun optOutHidesOnlyEmptyAndInwardIsOptIn() {
        val path = "Pictures/旅行/"
        val library = AlbumLibrary(excluded = setOf(path), rules = listOf(rule(path)))
        assertTrue(library.merge(emptyList()).isEmpty())
        assertEquals(1, library.merge(listOf(album(path, 3))).size)
        assertTrue(AlbumLibrary(rules = listOf(rule(path, SyncMode.REMOTE_TO_PHONE_BACKUP))).merge(emptyList()).isEmpty())
    }

    @Test fun creationRejectsInvisibleFoldersSeparatorsAndDuplicateNames() {
        val existing = listOf(album("Pictures/Family/"))
        for (name in listOf("", " ", " .nomedia", "../new", "a/b", "a\nb", "family  ", "ABC:XYZ")) {
            assertNotNull(name, albumNameError(name, existing))
        }
        assertNull(albumNameError("旅行 · 2026", existing))
        assertNull(albumNameError("旅行", listOf(album("Pictures/其他/旅行/"), album("DCIM/旅行/"))))
        assertNotNull(albumNameError("旅行", listOf(album("Pictures/旅行/"))))
    }

    @Test fun creatingAHiddenEmptyAlbumAgainReusesItsSavedDirectory() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            files.root.resolve("albums.preferences_pb")
        }
        val repository = AlbumRepository(store, flowOf(emptyList()))
        val original = repository.createAlbum("Family").getOrThrow()
        assertTrue(repository.createAlbum("FAMILY").isFailure)
        repository.setResident(original.relativePath, false)
        assertTrue(repository.library.first().merge(emptyList()).isEmpty())
        val reopened = AlbumRepository(store, flowOf(emptyList()))
        assertEquals(original, reopened.createAlbum("family").getOrThrow())
        assertEquals(listOf(original), reopened.targetAlbums.first())
        assertEquals("Pictures/Family/", reopened.library.first().merge(emptyList()).single().relativePath)
        assertTrue(reopened.createAlbum("Family").isFailure)
    }

    @Test fun uncategorizedCountUsesNormalizedPathsAndDoesNotMergeDifferentParents() {
        val rows = listOf(album("Pictures/A/旅行/", 20), album("Pictures/B/旅行/", 3))
        assertEquals(3, rows.uncategorizedCount(setOf("pictures/a/旅行")))
    }

    @Test fun mediaPathsKeepNestedLocationAndRejectEscapes() {
        assertEquals("Pictures/家人/旅行/", mediaDestinationPath("Pictures/家人/旅行"))
        assertEquals("DCIM/Camera/", mediaDestinationPath("DCIM/Camera/"))
        for (bad in listOf("Pictures/../A/", "/Pictures/AAA/", "Pictures/a\\b", "Pictures/a//b", "Pictures/./B", "Android/data/app/", "1234", "")) {
            assertNull(bad, mediaDestinationPath(bad))
        }
    }
}
