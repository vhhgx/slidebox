package com.local.slidebox

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.MediaRepository.Companion.PAGE_SIZE
import com.local.slidebox.data.SortHistoryRepository
import com.local.slidebox.data.db.SortActionDao
import com.local.slidebox.data.db.SortActionEntity
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.viewmodel.SortViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SortViewModelPagingTest {
    @Test
    fun switchingAlbumsAfterPageTwoFailsStartsAtZeroAndDiscardsActions() = afterPageFailure { model, provider ->
        model.selectSource(PhotoSourceType.ALBUM, "B")
        val state = model.uiState.first { !it.isLoading }

        assertEquals(listOf("A" to 0, "A" to PAGE_SIZE, "B" to 0), provider.requests)
        assertEquals(PhotoSourceType.ALBUM, state.sourceType)
        assertEquals("B", state.selectedAlbumId)
        assertEquals(listOf(1L, 900L), state.photos.map { it.id })
        assertTrue(state.photos.all { it.relativePath == "B" })
        assertEquals(2, state.totalCount)
        assertEquals(0, state.currentIndex)
        assertTrue(state.queuedActions.isEmpty())
        assertFalse(state.canUndo)
        assertFalse(state.pageFailed)
        assertNull(state.error)
    }

    @Test
    fun retryingPageTwoKeepsOffsetPhotosAndActions() = afterPageFailure { model, provider ->
        val before = model.uiState.value
        model.load()
        val state = model.uiState.first { !it.isLoading && !it.pageFailed }

        assertEquals(listOf("A" to 0, "A" to PAGE_SIZE, "A" to PAGE_SIZE), provider.requests)
        assertEquals(PhotoSourceType.ALBUM, state.sourceType)
        assertEquals("A", state.selectedAlbumId)
        assertEquals(before.photos, state.photos.dropLast(1))
        assertEquals(PAGE_SIZE + 1L, state.photos.last().id)
        assertEquals(PAGE_SIZE + 1, state.totalCount)
        assertEquals(before.currentIndex, state.currentIndex)
        assertEquals(before.queuedActions, state.queuedActions)
        assertNull(state.error)
    }

    private fun afterPageFailure(check: suspend (SortViewModel, AlbumProvider) -> Unit) = runBlocking {
        withTimeout(10_000) {
            withContext(Dispatchers.Main) {
                val app = ApplicationProvider.getApplicationContext<Context>()
                val provider = AlbumProvider()
                provider.attachInfo(app, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
                val resolver = ContentResolver.wrap(provider)
                val context = object : ContextWrapper(app) {
                    override fun getContentResolver() = resolver
                    override fun checkPermission(permission: String, pid: Int, uid: Int) = PackageManager.PERMISSION_GRANTED
                }
                val model = SortViewModel(
                    MediaRepository(context), AlbumRepository(emptyStore, flowOf(emptyList())),
                    SortHistoryRepository(unusedHistory), PhotoSourceType.ALBUM, "A"
                )
                try {
                    val first = model.uiState.first { !it.isLoading }
                    assertEquals(PAGE_SIZE, first.photos.size)
                    model.deleteCurrentPhoto()
                    model.previousPhoto() // Wrap to the last photo to trigger prefetch.
                    val failed = model.uiState.first { it.pageFailed }
                    assertEquals(listOf("A" to 0, "A" to PAGE_SIZE), provider.requests)
                    assertEquals((2L..PAGE_SIZE.toLong()).toList(), failed.photos.map { it.id })
                    assertEquals(1L, failed.queuedActions.single().photo.id)
                    check(model, provider)
                } finally {
                    model.viewModelScope.cancel()
                }
            }
        }
    }

    private val emptyStore = object : DataStore<Preferences> {
        override val data = flowOf(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            error("Unexpected write")
    }

    private val unusedHistory = object : SortActionDao {
        override suspend fun insert(action: SortActionEntity): Unit = error("Unexpected insert")
        override suspend fun insertAll(actions: List<SortActionEntity>): Unit = error("Unexpected insert")
        override fun recent(limit: Int): Flow<List<SortActionEntity>> = error("Unexpected history query")
    }

    private class AlbumProvider : ContentProvider() {
        val requests = mutableListOf<Pair<String, Int>>()
        private var failOnce = true
        // Reuse the queued photo's ID in B to catch a stale deduplication set.
        private val albums = mapOf("A" to (1..(PAGE_SIZE + 1)).toList(), "B" to listOf(1, 900))

        override fun query(
            uri: Uri, projection: Array<out String>?, queryArgs: Bundle?, cancellationSignal: CancellationSignal?
        ): MatrixCursor {
            requireNotNull(projection)
            val album = queryArgs?.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS)?.first()
            if (album == null) {
                val cursor = MatrixCursor(projection)
                for ((path, ids) in albums) {
                    for (id in ids) cursor.addRow(arrayOf(path, path, path, id, 1))
                }
                return cursor
            }
            val offset = requireNotNull(queryArgs).getInt(ContentResolver.QUERY_ARG_OFFSET)
            requests.add(album to offset)
            if (album == "A" && offset == PAGE_SIZE && failOnce) {
                failOnce = false
                error("Page two failed")
            }
            val cursor = MatrixCursor(projection)
            for (id in albums.getValue(album).drop(offset).take(PAGE_SIZE)) {
                cursor.newRow().add(MediaStore.Images.Media._ID, id)
                    .add(MediaStore.Images.Media.RELATIVE_PATH, album)
            }
            return cursor
        }

        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?
        ): MatrixCursor = error("Expected query arguments")
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected insert")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
            error("Unexpected delete")
        override fun update(
            uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
        ): Int = error("Unexpected update")
    }
}
