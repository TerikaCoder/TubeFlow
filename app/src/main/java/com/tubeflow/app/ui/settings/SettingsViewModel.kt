package com.tubeflow.app.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.CookieValidationResult
import com.tubeflow.app.domain.model.RuntimeStatus
import com.tubeflow.app.domain.model.toResult
import com.tubeflow.app.ui.util.qualityLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class SettingsUiState(
    val runtime: RuntimeStatus? = null,
    val runtimeLoading: Boolean = false,
    val runtimeError: String? = null,
    val cookieStatus: CookieValidationResult? = null,
    val cookieBusy: Boolean = false,
    val message: String? = null,
    val errorMessage: String? = null
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TubeFlowApplication
    private val settingsRepository = app.settingsRepository
    private val cookieStore = app.cookieStore
    private val client = app.ytDlpClient

    val settings = settingsRepository.settings

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private var runtimeJob: Job? = null
    private var cookieJob: Job? = null

    init {
        refreshRuntime()
        validateStoredCookies()
    }

    fun refreshRuntime() {
        runtimeJob?.cancel()
        _uiState.update { it.copy(runtimeLoading = true, runtimeError = null) }
        runtimeJob = viewModelScope.launch {
            val current = settingsRepository.current()
            val cookieFile = current.cookieFilePath?.takeIf { it.isNotBlank() }
            val jsRuntime = current.jsRuntimePath.takeIf { it.isNotBlank() }
            client.runtimeStatus(jsRuntime, cookieFile).toResult().fold(
                onSuccess = { status ->
                    _uiState.update {
                        it.copy(runtime = status, runtimeLoading = false, runtimeError = null)
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update {
                        it.copy(
                            runtimeLoading = false,
                            runtimeError = throwable.message?.take(300)
                                ?: "Could not read the extraction engine status."
                        )
                    }
                }
            )
        }
    }

    private fun validateStoredCookies() {
        val path = settingsRepository.current().cookieFilePath
        if (path.isNullOrBlank()) {
            _uiState.update { it.copy(cookieStatus = null, cookieBusy = false) }
            return
        }
        val file = File(path)
        if (!file.isFile) {
            _uiState.update { it.copy(cookieStatus = null, cookieBusy = false) }
            return
        }
        cookieJob?.cancel()
        _uiState.update { it.copy(cookieBusy = true) }
        cookieJob = viewModelScope.launch {
            client.validateCookies(path).toResult().fold(
                onSuccess = { result ->
                    _uiState.update {
                        it.copy(
                            cookieBusy = false,
                            cookieStatus = result,
                            errorMessage = if (result.valid) it.errorMessage else result.message
                        )
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update {
                        it.copy(
                            cookieBusy = false,
                            cookieStatus = null,
                            errorMessage = throwable.message?.take(300)
                                ?: "Could not validate the stored cookie file."
                        )
                    }
                }
            )
        }
    }

    /**
     * Validates a temporary cookies.txt copied from the Storage Access Framework. Only a
     * structurally valid, non-expired cookie file is promoted to private app storage.
     */
    fun validateAndCommitCookies(tempFile: File) {
        clearFeedback()
        cookieJob?.cancel()
        _uiState.update { it.copy(cookieBusy = true, errorMessage = null, message = null) }
        cookieJob = viewModelScope.launch {
            try {
                client.validateCookies(tempFile.absolutePath).toResult().fold(
                    onSuccess = { result ->
                        if (!result.valid) {
                            tempFile.delete()
                            _uiState.update {
                                it.copy(
                                    cookieBusy = false,
                                    errorMessage = "Cookie file rejected: ${result.message}"
                                )
                            }
                            return@fold
                        }
                        val committed = cookieStore.commit(tempFile)
                        settingsRepository.setCookieFilePath(committed.absolutePath)
                        _uiState.update {
                            it.copy(
                                cookieBusy = false,
                                cookieStatus = result,
                                message = "Cookies imported: ${result.message}"
                            )
                        }
                        refreshRuntime()
                    },
                    onFailure = { throwable ->
                        if (throwable is CancellationException) throw throwable
                        tempFile.delete()
                        _uiState.update {
                            it.copy(
                                cookieBusy = false,
                                errorMessage = throwable.message?.take(300)
                                    ?: "The cookie file could not be validated."
                            )
                        }
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                tempFile.delete()
                _uiState.update {
                    it.copy(
                        cookieBusy = false,
                        errorMessage = t.message?.take(300) ?: "The cookie file could not be saved."
                    )
                }
            }
        }
    }

    fun reportError(message: String) {
        clearFeedback()
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun removeCookies() {
        clearFeedback()
        cookieJob?.cancel()
        cookieStore.delete()
        settingsRepository.setCookieFilePath(null)
        _uiState.update {
            it.copy(
                cookieBusy = false,
                cookieStatus = null,
                message = "Cookies removed from this device."
            )
        }
        refreshRuntime()
    }

    fun setDefaultQuality(height: Int?) {
        settingsRepository.setDefaultQuality(height)
        _uiState.update {
            it.copy(
                message = "Default quality set to ${qualityLabel(height)}.",
                errorMessage = null
            )
        }
    }

    fun setAudioOnlyByDefault(enabled: Boolean) {
        settingsRepository.setAudioOnlyByDefault(enabled)
        _uiState.update {
            it.copy(
                message = if (enabled) "Audio-only playback is now the default." else "Video playback is now the default.",
                errorMessage = null
            )
        }
    }

    fun setHomeQuery(query: String) {
        val normalized = query.trim()
        if (normalized.isBlank()) {
            clearFeedback()
            _uiState.update { it.copy(errorMessage = "Enter a search query for the Home feed.") }
            return
        }
        settingsRepository.setHomeQuery(normalized)
        _uiState.update {
            it.copy(message = "Home feed query saved.", errorMessage = null)
        }
    }

    fun setThemeMode(mode: com.tubeflow.app.data.settings.AppThemeMode) {
        settingsRepository.setThemeMode(mode)
    }

    fun setAccentMode(mode: com.tubeflow.app.data.settings.AccentMode, seed: Int? = null) {
        settingsRepository.setAccentMode(mode, seed)
    }

    fun setBackgroundImage(path: String?) {
        settingsRepository.setBackgroundImage(path)
    }

    fun setBackgroundBlur(enabled: Boolean) {
        settingsRepository.setBackgroundBlur(enabled)
    }

    fun setBackgroundBlurStrength(strength: Int) {
        settingsRepository.setBackgroundBlurStrength(strength)
    }

    fun setLiquidGlass(enabled: Boolean) {
        settingsRepository.setLiquidGlass(enabled)
    }

    fun resetAppearance() {
        settingsRepository.resetAppearance()
    }

    private fun clearFeedback() {
        _uiState.update { it.copy(message = null, errorMessage = null) }
    }
}
