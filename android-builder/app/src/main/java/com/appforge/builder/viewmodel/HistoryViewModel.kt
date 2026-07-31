package com.appforge.builder.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.appforge.builder.data.db.AppDatabase
import com.appforge.builder.data.db.BuildRecord
import com.appforge.builder.data.db.BuildStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SortOrder(val label: String) {
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    SUCCESS_FIRST("Success first"),
    FAILED_FIRST("Failed first")
}

data class HistoryUiState(
    val filter: BuildStatus? = null,   // null = All
    val search: String = "",
    val sortOrder: SortOrder = SortOrder.NEWEST
)

class HistoryViewModel(application: Application) : AndroidViewModel(application) {

    private val buildDao = AppDatabase.getInstance(application).buildDao()

    val allBuilds: StateFlow<List<BuildRecord>> = buildDao.getAllBuilds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(HistoryUiState())
    val uiState: StateFlow<HistoryUiState> = _uiState.asStateFlow()

    val filteredBuilds: StateFlow<List<BuildRecord>> =
        combine(allBuilds, _uiState) { builds, state ->
            builds
                .filter { record ->
                    val matchesFilter = state.filter == null || record.status == state.filter
                    val matchesSearch = state.search.isEmpty() ||
                            record.appName.contains(state.search, ignoreCase = true) ||
                            record.domain.contains(state.search, ignoreCase = true) ||
                            record.repo.contains(state.search, ignoreCase = true)
                    matchesFilter && matchesSearch
                }
                .let { list ->
                    when (state.sortOrder) {
                        SortOrder.NEWEST       -> list.sortedByDescending { it.createdAt }
                        SortOrder.OLDEST       -> list.sortedBy { it.createdAt }
                        SortOrder.SUCCESS_FIRST -> list.sortedWith(
                            compareByDescending<BuildRecord> { it.status == BuildStatus.SUCCESS }
                                .thenByDescending { it.createdAt }
                        )
                        SortOrder.FAILED_FIRST  -> list.sortedWith(
                            compareByDescending<BuildRecord> { it.status == BuildStatus.FAILURE || it.status == BuildStatus.CANCELLED }
                                .thenByDescending { it.createdAt }
                        )
                    }
                }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setFilter(status: BuildStatus?) {
        _uiState.update { it.copy(filter = status) }
    }

    fun setSearch(query: String) {
        _uiState.update { it.copy(search = query) }
    }

    fun setSortOrder(order: SortOrder) {
        _uiState.update { it.copy(sortOrder = order) }
    }

    fun deleteBuild(record: BuildRecord) {
        viewModelScope.launch { buildDao.delete(record) }
    }

    fun deleteAll() {
        viewModelScope.launch { buildDao.deleteAll() }
    }
}
