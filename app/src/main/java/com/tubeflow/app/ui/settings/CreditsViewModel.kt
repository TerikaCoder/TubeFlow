package com.tubeflow.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tubeflow.app.data.github.GitHubProfile
import com.tubeflow.app.data.github.GitHubRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CreditsUiState(
    val loading: Boolean = true,
    val profile: GitHubProfile? = null,
    val error: String? = null
)

class CreditsViewModel : ViewModel() {
    private val repository = GitHubRepository()
    private var loadJob: Job? = null

    private val _uiState = MutableStateFlow(CreditsUiState())
    val uiState: StateFlow<CreditsUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun retry() {
        load()
    }

    private fun load() {
        loadJob?.cancel()
        _uiState.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            repository.fetchUser(GITHUB_USERNAME).fold(
                onSuccess = { profile ->
                    _uiState.update {
                        it.copy(loading = false, profile = profile, error = null)
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update {
                        it.copy(
                            loading = false,
                            error = throwable.message?.take(200)
                                ?: "Could not load the GitHub profile."
                        )
                    }
                }
            )
        }
    }

    companion object {
        const val GITHUB_USERNAME = "terikacoder"
        const val GITHUB_PROFILE_URL = "https://github.com/terikacoder"
    }
}
