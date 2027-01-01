package com.tubeflow.app.data.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class AppSettings(
    val defaultQualityHeight: Int? = null,
    val audioOnlyByDefault: Boolean = false,
    val cookieFilePath: String? = null,
    val jsRuntimePath: String = "",
    val homeQuery: String = DEFAULT_HOME_QUERY,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val accentMode: AccentMode = AccentMode.DEFAULT,
    val accentSeed: Int = AccentPresets.DEFAULT_SEED,
    val backgroundImagePath: String? = null,
    val blurBackground: Boolean = false,
    val blurStrength: Int = DEFAULT_BLUR_STRENGTH,
    val liquidGlassEnabled: Boolean = true
) {
    companion object {
        const val DEFAULT_HOME_QUERY = "trending"
        const val DEFAULT_BLUR_STRENGTH = 45
    }
}

interface SettingsRepository {
    val settings: StateFlow<AppSettings>
    fun current(): AppSettings
    fun setDefaultQuality(height: Int?)
    fun setAudioOnlyByDefault(enabled: Boolean)
    fun setCookieFilePath(path: String?)
    fun setJsRuntimePath(path: String)
    fun setHomeQuery(query: String)
    fun setThemeMode(mode: AppThemeMode)
    fun setAccentMode(mode: AccentMode, seed: Int? = null)
    fun setBackgroundImage(path: String?)
    fun setBackgroundBlur(enabled: Boolean)
    fun setBackgroundBlurStrength(strength: Int)
    fun setLiquidGlass(enabled: Boolean)
    fun resetAppearance()
}

class SettingsRepositoryImpl(context: Context) : SettingsRepository {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("tubeflow_settings", Context.MODE_PRIVATE)
    private val backgroundDir: File
        get() = File(appContext.filesDir, "appearance")

    private val _settings = MutableStateFlow(read())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    override fun current(): AppSettings = _settings.value

    override fun setDefaultQuality(height: Int?) {
        prefs.edit().putInt(KEY_QUALITY, height ?: -1).apply()
        _settings.value = _settings.value.copy(defaultQualityHeight = height)
    }

    override fun setAudioOnlyByDefault(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUDIO_ONLY, enabled).apply()
        _settings.value = _settings.value.copy(audioOnlyByDefault = enabled)
    }

    override fun setCookieFilePath(path: String?) {
        prefs.edit().apply {
            if (path == null) remove(KEY_COOKIE_FILE) else putString(KEY_COOKIE_FILE, path)
        }.apply()
        _settings.value = _settings.value.copy(cookieFilePath = path)
    }

    override fun setJsRuntimePath(path: String) {
        prefs.edit().putString(KEY_JS_RUNTIME, path).apply()
        _settings.value = _settings.value.copy(jsRuntimePath = path)
    }

    override fun setHomeQuery(query: String) {
        val normalized = query.trim().ifBlank { AppSettings.DEFAULT_HOME_QUERY }
        prefs.edit().putString(KEY_HOME_QUERY, normalized).apply()
        _settings.value = _settings.value.copy(homeQuery = normalized)
    }

    override fun setThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.key).apply()
        _settings.value = _settings.value.copy(themeMode = mode)
    }

    override fun setAccentMode(mode: AccentMode, seed: Int?) {
        val resolvedSeed = seed ?: _settings.value.accentSeed
        prefs.edit()
            .putString(KEY_ACCENT_MODE, mode.key)
            .putInt(KEY_ACCENT_SEED, resolvedSeed)
            .apply()
        _settings.value = _settings.value.copy(
            accentMode = mode,
            accentSeed = resolvedSeed
        )
    }

    override fun setBackgroundImage(path: String?) {
        val oldPath = _settings.value.backgroundImagePath
        prefs.edit().apply {
            if (path == null) remove(KEY_BACKGROUND_IMAGE) else putString(KEY_BACKGROUND_IMAGE, path)
        }.apply()
        _settings.value = _settings.value.copy(backgroundImagePath = path)
        deleteOwnedBackground(oldPath, path)
    }

    override fun setBackgroundBlur(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BLUR_ENABLED, enabled).apply()
        _settings.value = _settings.value.copy(blurBackground = enabled)
    }

    override fun setBackgroundBlurStrength(strength: Int) {
        val clamped = strength.coerceIn(0, 100)
        prefs.edit().putInt(KEY_BLUR_STRENGTH, clamped).apply()
        _settings.value = _settings.value.copy(blurStrength = clamped)
    }

    override fun setLiquidGlass(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIQUID_GLASS, enabled).apply()
        _settings.value = _settings.value.copy(liquidGlassEnabled = enabled)
    }

    override fun resetAppearance() {
        val oldPath = _settings.value.backgroundImagePath
        prefs.edit()
            .putString(KEY_THEME_MODE, AppThemeMode.SYSTEM.key)
            .remove(KEY_ACCENT_MODE)
            .putInt(KEY_ACCENT_SEED, AccentPresets.DEFAULT_SEED)
            .remove(KEY_BACKGROUND_IMAGE)
            .putBoolean(KEY_BLUR_ENABLED, false)
            .putInt(KEY_BLUR_STRENGTH, AppSettings.DEFAULT_BLUR_STRENGTH)
            .putBoolean(KEY_LIQUID_GLASS, true)
            .apply()
        _settings.value = _settings.value.copy(
            themeMode = AppThemeMode.SYSTEM,
            accentMode = AccentMode.DEFAULT,
            accentSeed = AccentPresets.DEFAULT_SEED,
            backgroundImagePath = null,
            blurBackground = false,
            blurStrength = AppSettings.DEFAULT_BLUR_STRENGTH,
            liquidGlassEnabled = true
        )
        deleteOwnedBackground(oldPath, null)
    }

    private fun deleteOwnedBackground(oldPath: String?, newPath: String?) {
        if (oldPath.isNullOrBlank() || oldPath == newPath) return
        val file = File(oldPath)
        if (file.parentFile?.absolutePath == backgroundDir.absolutePath && file.isFile) {
            runCatching { file.delete() }
        }
    }

    private fun read(): AppSettings {
        val quality = prefs.getInt(KEY_QUALITY, -1)
        val storedBackground = prefs.getString(KEY_BACKGROUND_IMAGE, null)
            ?.takeIf { it.isNotBlank() && File(it).isFile }
        return AppSettings(
            defaultQualityHeight = if (quality > 0) quality else null,
            // v2 key: older builds stored audio-only as the default; video playback with audio
            // is now the default and audio-only is an explicit opt-in mode.
            audioOnlyByDefault = prefs.getBoolean(KEY_AUDIO_ONLY, false),
            cookieFilePath = prefs.getString(KEY_COOKIE_FILE, null),
            jsRuntimePath = prefs.getString(KEY_JS_RUNTIME, "") ?: "",
            homeQuery = prefs.getString(KEY_HOME_QUERY, AppSettings.DEFAULT_HOME_QUERY)
                ?: AppSettings.DEFAULT_HOME_QUERY,
            themeMode = AppThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, null)),
            accentMode = AccentMode.fromKey(prefs.getString(KEY_ACCENT_MODE, null)),
            accentSeed = prefs.getInt(KEY_ACCENT_SEED, AccentPresets.DEFAULT_SEED),
            backgroundImagePath = storedBackground,
            blurBackground = prefs.getBoolean(KEY_BLUR_ENABLED, false),
            blurStrength = prefs.getInt(KEY_BLUR_STRENGTH, AppSettings.DEFAULT_BLUR_STRENGTH)
                .coerceIn(0, 100),
            liquidGlassEnabled = prefs.getBoolean(KEY_LIQUID_GLASS, true)
        )
    }

    companion object {
        private const val KEY_QUALITY = "default_quality_height"
        private const val KEY_AUDIO_ONLY = "audio_only_by_default_v2"
        private const val KEY_COOKIE_FILE = "cookie_file_path"
        private const val KEY_JS_RUNTIME = "js_runtime_path"
        private const val KEY_HOME_QUERY = "home_query"
        private const val KEY_THEME_MODE = "appearance_theme_mode"
        private const val KEY_ACCENT_MODE = "appearance_accent_mode"
        private const val KEY_ACCENT_SEED = "appearance_accent_seed"
        private const val KEY_BACKGROUND_IMAGE = "appearance_background_image"
        private const val KEY_BLUR_ENABLED = "appearance_blur_enabled"
        private const val KEY_BLUR_STRENGTH = "appearance_blur_strength"
        private const val KEY_LIQUID_GLASS = "appearance_liquid_glass"
    }
}
