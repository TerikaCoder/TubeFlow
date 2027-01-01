package com.tubeflow.app.domain.repository

import com.tubeflow.app.domain.model.SearchHistoryEntry
import kotlinx.coroutines.flow.Flow

interface SearchHistoryRepository {
    fun observeRecent(limit: Int = 10): Flow<List<SearchHistoryEntry>>
    suspend fun recent(limit: Int = 10): List<SearchHistoryEntry>
    suspend fun record(query: String)
    suspend fun remove(query: String)
    suspend fun clear()
}
