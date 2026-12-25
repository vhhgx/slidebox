package com.local.slidebox.data

import com.local.slidebox.data.db.SortActionDao
import com.local.slidebox.data.db.toEntity
import com.local.slidebox.data.db.toModel
import com.local.slidebox.data.model.SortAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SortHistoryRepository(
    private val dao: SortActionDao
) {
    suspend fun record(action: SortAction) {
        dao.insert(action.toEntity())
    }

    suspend fun recordBatch(actions: List<SortAction>) {
        dao.insertAll(actions.map { it.toEntity() })
    }

    fun recentActions(limit: Int = 100): Flow<List<SortAction>> =
        dao.recent(limit).map { rows -> rows.map { it.toModel() } }
}
