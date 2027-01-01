package com.tubeflow.app.data.repository

import com.tubeflow.app.data.database.dao.SearchHistoryDao
import com.tubeflow.app.data.database.entity.SearchHistoryEntity
import com.tubeflow.app.domain.model.SearchHistoryEntry
import com.tubeflow.app.domain.repository.SearchHistoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SearchHistoryRepositoryImpl(private val dao: SearchHistoryDao) : SearchHistoryRepository {

    override fun observeRecent(limit: Int): Flow<List<SearchHistoryEntry>> =
        dao.observeRecent(limit.coerceIn(1, 50)).map { rows ->
            rows.map { SearchHistoryEntry(query = it.query, lastSearchedAt = it.lastSearchedAt) }
        }

    override suspend fun recent(limit: Int): List<SearchHistoryEntry> =
        dao.recent(limit.coerceIn(1, 50)).map {
            SearchHistoryEntry(query = it.query, lastSearchedAt = it.lastSearchedAt)
        }

    override suspend fun record(query: String) {
        val normalized = query.trim()
        if (normalized.isBlank()) return
        dao.upsert(SearchHistoryEntity(query = normalized, lastSearchedAt = System.currentTimeMillis()))
        dao.trimTo(MAX_ENTRIES)
    }

    override suspend fun remove(query: String) = dao.delete(query.trim())

    override suspend fun clear() = dao.clear()

    private companion object {
        const val MAX_ENTRIES = 50
    }
}
