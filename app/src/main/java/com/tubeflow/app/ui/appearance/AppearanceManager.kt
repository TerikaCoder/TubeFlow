package com.tubeflow.app.ui.appearance

import android.app.Activity
import androidx.appcompat.app.AppCompatDelegate
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import com.tubeflow.app.R
import com.tubeflow.app.data.settings.AccentMode
import com.tubeflow.app.data.settings.AccentPresets
import com.tubeflow.app.data.settings.AppSettings
import com.tubeflow.app.data.settings.AppThemeMode

/**
 * Applies the user's appearance preferences to every activity before it is created.
 * Material 3 tonal palettes are generated from the selected seed color on Android 12+;
 * bundled static palettes keep presets working on older devices.
 */
object AppearanceManager {

    fun toNightMode(mode: AppThemeMode): Int = when (mode) {
        AppThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        AppThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        AppThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
    }

    @Suppress("DEPRECATION")
    fun applyTheme(activity: Activity, settings: AppSettings) {
        when (settings.accentMode) {
            AccentMode.DEFAULT -> Unit
            AccentMode.SYSTEM -> {
                if (DynamicColors.isDynamicColorAvailable()) {
                    DynamicColors.applyToActivityIfAvailable(activity)
                }
            }
            AccentMode.PRESET, AccentMode.IMAGE -> {
                val preset = AccentPresets.nearest(settings.accentSeed)
                activity.theme.applyStyle(overlayForPreset(preset.id), true)
                if (DynamicColors.isDynamicColorAvailable()) {
                    val options = DynamicColorsOptions.Builder()
                        .setContentBasedSource(settings.accentSeed)
                        .build()
                    DynamicColors.applyToActivityIfAvailable(activity, options)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun overlayForPreset(id: String): Int = when (id) {
        "orange" -> R.style.ThemeOverlay_TubeFlow_Palette_Orange
        "amber" -> R.style.ThemeOverlay_TubeFlow_Palette_Amber
        "green" -> R.style.ThemeOverlay_TubeFlow_Palette_Green
        "teal" -> R.style.ThemeOverlay_TubeFlow_Palette_Teal
        "blue" -> R.style.ThemeOverlay_TubeFlow_Palette_Blue
        "indigo" -> R.style.ThemeOverlay_TubeFlow_Palette_Indigo
        "purple" -> R.style.ThemeOverlay_TubeFlow_Palette_Purple
        "pink" -> R.style.ThemeOverlay_TubeFlow_Palette_Pink
        else -> R.style.ThemeOverlay_TubeFlow_Palette_Red
    }
}
