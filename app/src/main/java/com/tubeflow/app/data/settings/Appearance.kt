package com.tubeflow.app.data.settings

import androidx.annotation.StringRes
import com.tubeflow.app.R
import kotlin.math.sqrt

enum class AppThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(key: String?): AppThemeMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class AccentMode(val key: String) {
    DEFAULT("default"),
    SYSTEM("system"),
    PRESET("preset"),
    IMAGE("image");

    companion object {
        fun fromKey(key: String?): AccentMode =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

data class AccentPreset(
    val id: String,
    @StringRes val labelRes: Int,
    val seed: Int
)

object AccentPresets {
    const val DEFAULT_SEED: Int = 0xFFB3261E.toInt()

    // Material 3 tonal palettes are generated from these seed colors at runtime on
    // Android 12+; matching static palettes are bundled for older devices.
    val ALL: List<AccentPreset> = listOf(
        AccentPreset("red", R.string.appearance_color_red, DEFAULT_SEED),
        AccentPreset("orange", R.string.appearance_color_orange, 0xFFC2410C.toInt()),
        AccentPreset("amber", R.string.appearance_color_amber, 0xFFB26A00.toInt()),
        AccentPreset("green", R.string.appearance_color_green, 0xFF2E7D32.toInt()),
        AccentPreset("teal", R.string.appearance_color_teal, 0xFF00796B.toInt()),
        AccentPreset("blue", R.string.appearance_color_blue, 0xFF0B57D0.toInt()),
        AccentPreset("indigo", R.string.appearance_color_indigo, 0xFF3F51B5.toInt()),
        AccentPreset("purple", R.string.appearance_color_purple, 0xFF6750A4.toInt()),
        AccentPreset("pink", R.string.appearance_color_pink, 0xFFC2185B.toInt())
    )

    val DEFAULT: AccentPreset get() = ALL.first()

    fun nearest(seed: Int): AccentPreset {
        val r = (seed shr 16) and 0xFF
        val g = (seed shr 8) and 0xFF
        val b = seed and 0xFF
        return ALL.minByOrNull { preset ->
            val pr = (preset.seed shr 16) and 0xFF
            val pg = (preset.seed shr 8) and 0xFF
            val pb = preset.seed and 0xFF
            val dr = (r - pr).toDouble()
            val dg = (g - pg).toDouble()
            val db = (b - pb).toDouble()
            // Weighted RGB distance roughly follows perceived hue differences.
            sqrt(2.0 * dr * dr + 4.0 * dg * dg + 3.0 * db * db)
        } ?: DEFAULT
    }
}
