package com.tubeflow.app.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import coil3.load
import coil3.request.crossfade
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.tubeflow.app.BuildConfig
import com.tubeflow.app.R
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.data.settings.AccentMode
import com.tubeflow.app.data.settings.AccentPresets
import com.tubeflow.app.data.settings.AppSettings
import com.tubeflow.app.data.settings.AppThemeMode
import com.tubeflow.app.data.settings.AppearanceImageStore
import com.tubeflow.app.ui.appearance.AppearanceManager
import com.tubeflow.app.ui.util.QUALITY_HEIGHTS
import com.tubeflow.app.ui.util.loadAvatar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SettingsCategoryFragment : Fragment(R.layout.fragment_settings_category) {

    private val settingsViewModel: SettingsViewModel by viewModels()
    private val creditsViewModel: CreditsViewModel by viewModels()

    private var category: String = CATEGORY_PLAYBACK
    private var screenView: View? = null
    private var qualitySpinner: MaterialAutoCompleteTextView? = null
    private var audioOnlySwitch: MaterialSwitch? = null
    private var homeQueryInput: EditText? = null
    private var runtimePython: TextView? = null
    private var runtimeYtdlp: TextView? = null
    private var runtimeEjs: TextView? = null
    private var runtimeState: TextView? = null
    private var refreshRuntimeButton: MaterialButton? = null
    private var cookieStatus: TextView? = null
    private var importCookiesButton: MaterialButton? = null
    private var removeCookiesButton: MaterialButton? = null
    private var creditsAvatar: ImageView? = null
    private var creditsName: TextView? = null
    private var creditsUsername: TextView? = null
    private var creditsBio: TextView? = null
    private var creditsStats: TextView? = null
    private var creditsStatus: TextView? = null
    private var creditsGithubLink: MaterialButton? = null
    private var creditsSocialLink: MaterialButton? = null

    private var lastShownFeedback: String? = null

    private var appearanceContentView: View? = null
    private var bindingAppearance = false
    private var accentImageProcessing = false
    private var backgroundImageProcessing = false
    private var previewedBackgroundPath: String? = null

    private val cookiePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            importCookies(uri)
        }
    }

    private val backgroundPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            importBackgroundImage(uri)
        }
    }

    private val accentImagePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            importAccentImage(uri)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        screenView = view
        category = arguments?.getString(ARG_CATEGORY) ?: CATEGORY_PLAYBACK

        val titleView = view.findViewById<TextView>(R.id.settings_category_title)
        val contentContainer = view.findViewById<FrameLayout>(R.id.settings_category_content)
        val backButton = view.findViewById<MaterialButton>(R.id.settings_category_back)
        backButton.setOnClickListener { findNavController().navigateUp() }

        val inflater = LayoutInflater.from(requireContext())
        when (category) {
            CATEGORY_PLAYBACK -> {
                titleView.setText(R.string.settings_playback_title)
                val content = inflater.inflate(R.layout.view_settings_playback, contentContainer, false)
                contentContainer.addView(content)
                setupPlayback(content)
            }
            CATEGORY_HOME -> {
                titleView.setText(R.string.settings_home_title)
                val content = inflater.inflate(R.layout.view_settings_home, contentContainer, false)
                contentContainer.addView(content)
                setupHome(content)
            }
            CATEGORY_ENGINE -> {
                titleView.setText(R.string.settings_engine_title)
                val content = inflater.inflate(R.layout.view_settings_engine, contentContainer, false)
                contentContainer.addView(content)
                setupEngine(content)
            }
            CATEGORY_COOKIES -> {
                titleView.setText(R.string.settings_cookies_title)
                val content = inflater.inflate(R.layout.view_settings_cookies, contentContainer, false)
                contentContainer.addView(content)
                setupCookies(content)
            }
            CATEGORY_APPEARANCE -> {
                titleView.setText(R.string.settings_appearance_title)
                val content = inflater.inflate(R.layout.view_settings_appearance, contentContainer, false)
                contentContainer.addView(content)
                setupAppearance(content)
            }
            CATEGORY_CREDITS -> {
                titleView.setText(R.string.settings_credits_title)
                val content = inflater.inflate(R.layout.view_settings_credits, contentContainer, false)
                contentContainer.addView(content)
                setupCredits(content)
            }
            else -> findNavController().navigateUp()
        }
    }

    private fun observeSettingsPage(
        onSettings: ((AppSettings) -> Unit)? = null,
        onState: ((SettingsUiState) -> Unit)? = null
    ) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (onSettings != null) {
                    launch { settingsViewModel.settings.collect { onSettings(it) } }
                }
                if (onState != null) {
                    launch { settingsViewModel.uiState.collect { onState(it) } }
                }
            }
        }
    }

    private fun setupPlayback(content: View) {
        qualitySpinner = content.findViewById(R.id.quality_spinner)
        audioOnlySwitch = content.findViewById(R.id.audio_only_switch)

        val labels = qualityLabels()
        val dropdownAdapter = ArrayAdapter(requireContext(), R.layout.spinner_dropdown_item, labels)
        qualitySpinner?.setAdapter(dropdownAdapter)
        val initialIndex = QUALITY_HEIGHTS
            .indexOf(settingsViewModel.settings.value.defaultQualityHeight)
            .coerceAtLeast(0)
        qualitySpinner?.setText(labels.getOrElse(initialIndex) { labels.first() }, false)
        qualitySpinner?.setOnItemClickListener { _, _, position, _ ->
            val height = QUALITY_HEIGHTS.getOrNull(position) ?: return@setOnItemClickListener
            if (height != settingsViewModel.settings.value.defaultQualityHeight) {
                settingsViewModel.setDefaultQuality(height)
            }
            hideKeyboard(qualitySpinner)
        }

        audioOnlySwitch?.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != settingsViewModel.settings.value.audioOnlyByDefault) {
                settingsViewModel.setAudioOnlyByDefault(isChecked)
            }
        }

        observeSettingsPage(
            onSettings = { settings ->
                val index = QUALITY_HEIGHTS.indexOf(settings.defaultQualityHeight).coerceAtLeast(0)
                val label = labels.getOrElse(index) { labels.first() }
                if (qualitySpinner?.text?.toString() != label) {
                    qualitySpinner?.setText(label, false)
                }
                if (audioOnlySwitch?.isChecked != settings.audioOnlyByDefault) {
                    audioOnlySwitch?.isChecked = settings.audioOnlyByDefault
                }
            },
            onState = { state -> showFeedback(state) }
        )
    }

    private fun setupHome(content: View) {
        homeQueryInput = content.findViewById(R.id.home_query_input)
        val saveButton = content.findViewById<MaterialButton>(R.id.save_home_query_button)
        saveButton.setOnClickListener {
            homeQueryInput?.let { hideKeyboard(it) }
            settingsViewModel.setHomeQuery(homeQueryInput?.text?.toString().orEmpty())
        }
        observeSettingsPage(
            onSettings = { settings ->
                val input = homeQueryInput
                if (input != null && !input.hasFocus() && input.text.toString() != settings.homeQuery) {
                    input.setText(settings.homeQuery)
                }
            },
            onState = { state -> showFeedback(state) }
        )
    }

    private fun setupEngine(content: View) {
        runtimePython = content.findViewById(R.id.runtime_python)
        runtimeYtdlp = content.findViewById(R.id.runtime_ytdlp)
        runtimeEjs = content.findViewById(R.id.runtime_ejs)
        runtimeState = content.findViewById(R.id.runtime_state)
        refreshRuntimeButton = content.findViewById(R.id.refresh_runtime_button)
        refreshRuntimeButton?.setOnClickListener { settingsViewModel.refreshRuntime() }
        observeSettingsPage(
            onState = { state ->
                renderRuntime(state)
                showFeedback(state)
            }
        )
    }

    private fun setupCookies(content: View) {
        cookieStatus = content.findViewById(R.id.cookie_status)
        importCookiesButton = content.findViewById(R.id.import_cookies_button)
        removeCookiesButton = content.findViewById(R.id.remove_cookies_button)
        importCookiesButton?.setOnClickListener { cookiePicker.launch(arrayOf("*/*")) }
        removeCookiesButton?.setOnClickListener { settingsViewModel.removeCookies() }
        observeSettingsPage(
            onState = { state ->
                renderCookies(state)
                showFeedback(state)
            }
        )
    }

    private fun setupAppearance(content: View) {
        appearanceContentView = content
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val themeGroup = content.findViewById<MaterialButtonToggleGroup>(R.id.appearance_theme_mode_group)
        val systemRow = content.findViewById<View>(R.id.accent_system_row)
        val systemCheck = content.findViewById<ImageView>(R.id.accent_system_check)
        val systemNote = content.findViewById<TextView>(R.id.accent_system_note)
        val presetsContainer = content.findViewById<LinearLayout>(R.id.accent_presets_container)
        val imageRow = content.findViewById<View>(R.id.accent_image_row)
        val imageSwatch = content.findViewById<MaterialCardView>(R.id.accent_image_swatch)
        val imagePlaceholder = content.findViewById<ImageView>(R.id.accent_image_placeholder)
        val imageStatus = content.findViewById<TextView>(R.id.accent_image_status)
        val imageCheck = content.findViewById<ImageView>(R.id.accent_image_check)
        val backgroundPreview = content.findViewById<ImageView>(R.id.appearance_background_preview)
        val backgroundPlaceholder = content.findViewById<ImageView>(R.id.appearance_background_placeholder)
        val backgroundStatus = content.findViewById<TextView>(R.id.appearance_background_status)
        val backgroundChoose = content.findViewById<MaterialButton>(R.id.appearance_background_choose)
        val backgroundRemove = content.findViewById<MaterialButton>(R.id.appearance_background_remove)
        val blurSwitch = content.findViewById<MaterialSwitch>(R.id.appearance_blur_switch)
        val blurLabel = content.findViewById<TextView>(R.id.appearance_blur_strength_label)
        val blurSlider = content.findViewById<Slider>(R.id.appearance_blur_slider)
        val liquidSwitch = content.findViewById<MaterialSwitch>(R.id.appearance_liquid_glass_switch)
        val resetButton = content.findViewById<MaterialButton>(R.id.appearance_reset_button)

        val dynamicAvailable = DynamicColors.isDynamicColorAvailable()
        systemNote.text = getString(
            if (dynamicAvailable) R.string.appearance_accent_system_note
            else R.string.appearance_accent_system_unavailable
        )
        systemRow.alpha = if (dynamicAvailable) 1f else 0.55f

        val presetChecks = HashMap<String, ImageView>()
        val presetLabels = HashMap<String, TextView>()
        for (preset in AccentPresets.ALL) {
            val item = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                minimumWidth = dp(54)
                setPadding(dp(4), dp(2), dp(4), dp(2))
                val ripple = TypedValue()
                context.theme.resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, ripple, true
                )
                setBackgroundResource(ripple.resourceId)
            }
            val frame = FrameLayout(requireContext())
            val swatch = MaterialCardView(requireContext()).apply {
                radius = 22f * density
                cardElevation = 0f
                strokeWidth = 0
                setCardBackgroundColor(preset.seed)
            }
            frame.addView(
                swatch,
                FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER)
            )
            val check = ImageView(requireContext()).apply {
                setImageResource(R.drawable.ic_check)
                imageTintList = ColorStateList.valueOf(
                    if (ColorUtils.calculateLuminance(preset.seed) > 0.45) Color.BLACK else Color.WHITE
                )
                visibility = View.INVISIBLE
            }
            frame.addView(
                check,
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            )
            item.addView(frame, LinearLayout.LayoutParams(dp(48), dp(48)))
            val label = TextView(requireContext()).apply {
                text = getString(preset.labelRes)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
                gravity = Gravity.CENTER
                maxLines = 1
            }
            item.addView(
                label,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            item.contentDescription = getString(preset.labelRes)
            item.setOnClickListener {
                if (bindingAppearance) return@setOnClickListener
                val current = settingsViewModel.settings.value
                val alreadySelected =
                    (current.accentMode == AccentMode.PRESET && current.accentSeed == preset.seed) ||
                        (current.accentMode == AccentMode.DEFAULT &&
                            preset.seed == AccentPresets.DEFAULT_SEED)
                if (!alreadySelected) {
                    settingsViewModel.setAccentMode(AccentMode.PRESET, preset.seed)
                    requireActivity().recreate()
                }
            }
            presetsContainer.addView(
                item,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            )
            presetChecks[preset.id] = check
            presetLabels[preset.id] = label
        }

        themeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || bindingAppearance) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.appearance_mode_light -> AppThemeMode.LIGHT
                R.id.appearance_mode_dark -> AppThemeMode.DARK
                else -> AppThemeMode.SYSTEM
            }
            selectThemeMode(mode)
        }

        systemRow.setOnClickListener {
            if (bindingAppearance) return@setOnClickListener
            if (!DynamicColors.isDynamicColorAvailable()) {
                Snackbar.make(content, R.string.appearance_accent_system_unavailable, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (settingsViewModel.settings.value.accentMode != AccentMode.SYSTEM) {
                settingsViewModel.setAccentMode(AccentMode.SYSTEM)
                requireActivity().recreate()
            }
        }

        imageRow.setOnClickListener {
            if (bindingAppearance || accentImageProcessing) return@setOnClickListener
            accentImagePicker.launch(arrayOf("image/*"))
        }

        backgroundChoose.setOnClickListener {
            if (bindingAppearance || backgroundImageProcessing) return@setOnClickListener
            backgroundPicker.launch(arrayOf("image/*"))
        }

        backgroundRemove.setOnClickListener {
            if (bindingAppearance) return@setOnClickListener
            settingsViewModel.setBackgroundImage(null)
        }

        blurSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (bindingAppearance) return@setOnCheckedChangeListener
            if (isChecked != settingsViewModel.settings.value.blurBackground) {
                settingsViewModel.setBackgroundBlur(isChecked)
            }
        }

        blurSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !bindingAppearance) {
                settingsViewModel.setBackgroundBlurStrength(value.toInt())
            }
        }

        liquidSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (bindingAppearance) return@setOnCheckedChangeListener
            if (isChecked != settingsViewModel.settings.value.liquidGlassEnabled) {
                settingsViewModel.setLiquidGlass(isChecked)
            }
        }

        resetButton.setOnClickListener {
            if (bindingAppearance) return@setOnClickListener
            val before = settingsViewModel.settings.value
            settingsViewModel.resetAppearance()
            if (before.themeMode != AppThemeMode.SYSTEM) {
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
            } else if (before.accentMode != AccentMode.DEFAULT) {
                requireActivity().recreate()
            }
        }

        val onSurfaceVariant = MaterialColors.getColor(
            content, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        val primary = MaterialColors.getColor(
            content, androidx.appcompat.R.attr.colorPrimary
        )

        observeSettingsPage(
            onSettings = { settings ->
                bindingAppearance = true
                try {
                    val modeButton = when (settings.themeMode) {
                        AppThemeMode.SYSTEM -> R.id.appearance_mode_system
                        AppThemeMode.LIGHT -> R.id.appearance_mode_light
                        AppThemeMode.DARK -> R.id.appearance_mode_dark
                    }
                    if (themeGroup.checkedButtonId != modeButton) {
                        themeGroup.check(modeButton)
                    }

                    systemCheck.visibility =
                        if (settings.accentMode == AccentMode.SYSTEM) View.VISIBLE else View.INVISIBLE
                    for (preset in AccentPresets.ALL) {
                        val selected = when (settings.accentMode) {
                            AccentMode.DEFAULT -> preset.seed == AccentPresets.DEFAULT_SEED
                            AccentMode.PRESET -> preset.seed == settings.accentSeed
                            else -> false
                        }
                        presetChecks[preset.id]?.visibility =
                            if (selected) View.VISIBLE else View.INVISIBLE
                        presetLabels[preset.id]?.setTextColor(if (selected) primary else onSurfaceVariant)
                    }

                    val imageSelected = settings.accentMode == AccentMode.IMAGE
                    imageCheck.visibility = if (imageSelected) View.VISIBLE else View.INVISIBLE
                    imageStatus.text = when {
                        accentImageProcessing -> getString(R.string.appearance_accent_image_processing)
                        imageSelected -> getString(R.string.appearance_accent_image_active)
                        else -> getString(R.string.appearance_accent_image_desc)
                    }
                    if (imageSelected) {
                        imageSwatch.setCardBackgroundColor(settings.accentSeed)
                        imagePlaceholder.visibility = View.GONE
                    } else {
                        imageSwatch.setCardBackgroundColor(
                            MaterialColors.getColor(
                                content,
                                com.google.android.material.R.attr.colorSurfaceContainerHighest
                            )
                        )
                        imagePlaceholder.visibility = View.VISIBLE
                    }
                    imageRow.alpha = if (accentImageProcessing) 0.6f else 1f

                    val backgroundPath = settings.backgroundImagePath
                        ?.takeIf { it.isNotBlank() && File(it).isFile }
                    val hasBackground = backgroundPath != null
                    if (backgroundPath != previewedBackgroundPath) {
                        previewedBackgroundPath = backgroundPath
                        if (backgroundPath == null) {
                            backgroundPreview.setImageDrawable(null)
                        } else {
                            backgroundPreview.load(File(backgroundPath)) { crossfade(false) }
                        }
                    }
                    backgroundPreview.visibility = if (hasBackground) View.VISIBLE else View.GONE
                    backgroundPlaceholder.visibility = if (hasBackground) View.GONE else View.VISIBLE
                    backgroundStatus.text = when {
                        backgroundImageProcessing -> getString(R.string.appearance_background_processing)
                        hasBackground -> getString(R.string.appearance_background_active)
                        else -> getString(R.string.appearance_background_none)
                    }
                    backgroundChoose.text = getString(
                        if (hasBackground) R.string.appearance_background_change
                        else R.string.appearance_background_choose
                    )
                    backgroundChoose.isEnabled = !backgroundImageProcessing
                    backgroundRemove.visibility =
                        if (hasBackground && !backgroundImageProcessing) View.VISIBLE else View.GONE

                    blurSwitch.isEnabled = hasBackground
                    blurSwitch.alpha = if (hasBackground) 1f else 0.5f
                    val blurOn = hasBackground && settings.blurBackground
                    blurSwitch.isChecked = blurOn
                    val roundedStrength = (((settings.blurStrength.coerceIn(0, 100) + 2.5f) / 5f)
                        .toInt() * 5).coerceIn(0, 100)
                    blurLabel.text = getString(
                        R.string.appearance_background_blur_value, roundedStrength
                    )
                    blurLabel.alpha = if (blurOn) 1f else 0.5f
                    blurSlider.value = roundedStrength.toFloat()
                    blurSlider.isEnabled = blurOn
                    liquidSwitch.isChecked = settings.liquidGlassEnabled
                } finally {
                    bindingAppearance = false
                }
            },
            onState = { state -> showFeedback(state) }
        )
    }

    private fun selectThemeMode(mode: AppThemeMode) {
        if (mode == settingsViewModel.settings.value.themeMode) return
        settingsViewModel.setThemeMode(mode)
        AppCompatDelegate.setDefaultNightMode(AppearanceManager.toNightMode(mode))
    }

    private fun refreshAppearanceState() {
        val content = appearanceContentView ?: return
        val settings = settingsViewModel.settings.value
        val imageSelected = settings.accentMode == AccentMode.IMAGE
        content.findViewById<TextView>(R.id.accent_image_status)?.text = when {
            accentImageProcessing -> getString(R.string.appearance_accent_image_processing)
            imageSelected -> getString(R.string.appearance_accent_image_active)
            else -> getString(R.string.appearance_accent_image_desc)
        }
        content.findViewById<View>(R.id.accent_image_row)?.alpha =
            if (accentImageProcessing) 0.6f else 1f
        val backgroundPath = settings.backgroundImagePath
            ?.takeIf { it.isNotBlank() && File(it).isFile }
        val hasBackground = backgroundPath != null
        content.findViewById<TextView>(R.id.appearance_background_status)?.text = when {
            backgroundImageProcessing -> getString(R.string.appearance_background_processing)
            hasBackground -> getString(R.string.appearance_background_active)
            else -> getString(R.string.appearance_background_none)
        }
        content.findViewById<MaterialButton>(R.id.appearance_background_choose)?.isEnabled =
            !backgroundImageProcessing
        content.findViewById<MaterialButton>(R.id.appearance_background_remove)?.visibility =
            if (hasBackground && !backgroundImageProcessing) View.VISIBLE else View.GONE
    }

    private fun importBackgroundImage(uri: Uri) {
        if (backgroundImageProcessing) return
        val appContext = requireContext().applicationContext
        backgroundImageProcessing = true
        refreshAppearanceState()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    AppearanceImageStore.saveBackgroundImage(appContext, uri)
                }
                backgroundImageProcessing = false
                settingsViewModel.setBackgroundImage(file.absolutePath)
                refreshAppearanceState()
            } catch (e: CancellationException) {
                backgroundImageProcessing = false
                throw e
            } catch (t: Throwable) {
                backgroundImageProcessing = false
                refreshAppearanceState()
                if (view != null) {
                    Snackbar.make(requireView(), R.string.appearance_image_error, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun importAccentImage(uri: Uri) {
        if (accentImageProcessing) return
        val appContext = requireContext().applicationContext
        accentImageProcessing = true
        refreshAppearanceState()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val seed = withContext(Dispatchers.IO) {
                    AppearanceImageStore.extractSeedColor(appContext, uri)
                }
                accentImageProcessing = false
                settingsViewModel.setAccentMode(AccentMode.IMAGE, seed)
                requireActivity().recreate()
            } catch (e: CancellationException) {
                accentImageProcessing = false
                throw e
            } catch (t: Throwable) {
                accentImageProcessing = false
                refreshAppearanceState()
                if (view != null) {
                    Snackbar.make(requireView(), R.string.appearance_image_error, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setupCredits(content: View) {
        val appIcon = content.findViewById<ImageView>(R.id.credits_app_icon)
        appIcon.setImageResource(R.drawable.ic_launcher)
        content.findViewById<TextView>(R.id.credits_app_name).text = getString(R.string.app_name)
        content.findViewById<TextView>(R.id.credits_app_version).text =
            getString(R.string.credits_app_version, BuildConfig.VERSION_NAME)

        creditsAvatar = content.findViewById(R.id.credits_github_avatar)
        creditsName = content.findViewById(R.id.credits_github_name)
        creditsUsername = content.findViewById(R.id.credits_github_username)
        creditsBio = content.findViewById(R.id.credits_github_bio)
        creditsStats = content.findViewById(R.id.credits_github_stats)
        creditsStatus = content.findViewById(R.id.credits_github_status)
        creditsGithubLink = content.findViewById(R.id.credits_github_link)
        creditsSocialLink = content.findViewById(R.id.credits_social_link)

        creditsStatus?.setOnClickListener {
            if (creditsViewModel.uiState.value.error != null) creditsViewModel.retry()
        }

        // Show known fallbacks immediately while the public GitHub profile loads.
        bindGithubProfile(CreditsUiState())

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    creditsViewModel.uiState.collect { state -> bindGithubProfile(state) }
                }
            }
        }
    }

    private fun bindGithubProfile(state: CreditsUiState) {
        val profile = state.profile
        val displayName = profile?.name?.takeIf { it.isNotBlank() }
            ?: profile?.login?.takeIf { it.isNotBlank() }
            ?: getString(R.string.credits_fallback_name)
        val login = profile?.login?.takeIf { it.isNotBlank() } ?: "terikacoder"
        creditsAvatar?.loadAvatar(profile?.avatarUrl)
        creditsName?.text = displayName
        creditsUsername?.text = "@${login.removePrefix("@")}"
        val bio = profile?.bio?.trim()?.replace("\r\n", "\n").orEmpty()
        creditsBio?.text = bio
        creditsBio?.visibility = if (bio.isBlank()) View.GONE else View.VISIBLE
        if (profile != null) {
            creditsStats?.text = getString(
                R.string.credits_repos_followers,
                profile.publicRepos,
                profile.followers
            )
            creditsStats?.visibility = View.VISIBLE
        } else {
            creditsStats?.visibility = View.GONE
        }

        val statusText = when {
            state.loading -> getString(R.string.credits_loading_profile)
            state.error != null -> getString(R.string.credits_profile_error)
            else -> ""
        }
        creditsStatus?.text = statusText
        creditsStatus?.visibility = if (statusText.isBlank()) View.GONE else View.VISIBLE

        val githubUrl = profile?.htmlUrl?.takeIf { it.startsWith("http") }
            ?: CreditsViewModel.GITHUB_PROFILE_URL
        creditsGithubLink?.text = displayUrl(githubUrl)
        creditsGithubLink?.setOnClickListener { openExternalUrl(githubUrl) }

        val socialUrl = normalizeUrl(profile?.blog)
        val showSocial = socialUrl != null && !socialUrl.equals(githubUrl, ignoreCase = true)
        creditsSocialLink?.visibility = if (showSocial) View.VISIBLE else View.GONE
        if (socialUrl != null && showSocial) {
            creditsSocialLink?.text = displayUrl(socialUrl)
            creditsSocialLink?.setOnClickListener { openExternalUrl(socialUrl) }
        }
    }

    private fun normalizeUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isBlank()) return null
        return if (value.startsWith("http://") || value.startsWith("https://")) {
            value
        } else {
            "https://$value"
        }
    }

    private fun displayUrl(url: String): String =
        url.removePrefix("https://").removePrefix("http://").trimEnd('/')

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Snackbar.make(requireView(), "No app can open this link.", Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun qualityLabels(): List<String> =
        resources.getStringArray(R.array.quality_options).toList()

    private fun renderRuntime(state: SettingsUiState) {
        val status = state.runtime
        if (status != null) {
            runtimePython?.text = "Python ${status.pythonVersion}"
            runtimeYtdlp?.text = "yt-dlp ${status.ytDlpVersion}"
            runtimeEjs?.text = "yt-dlp-ejs: ${status.ejsVersion ?: "not bundled"}"
        } else {
            runtimePython?.text = "Python: checking…"
            runtimeYtdlp?.text = "yt-dlp: checking…"
            runtimeEjs?.text = "yt-dlp-ejs: checking…"
        }
        runtimeState?.text = when {
            state.runtimeLoading -> "Checking embedded extraction engine…"
            state.runtimeError != null -> state.runtimeError
            status != null -> if (status.cookieFilePresent) {
                "Engine ready. Cookie file present."
            } else {
                "Engine ready. No cookie file imported."
            }
            else -> ""
        }
        val root = screenView ?: return
        runtimeState?.setTextColor(
            MaterialColors.getColor(
                root,
                if (state.runtimeError != null) {
                    androidx.appcompat.R.attr.colorError
                } else {
                    com.google.android.material.R.attr.colorOnSurfaceVariant
                }
            )
        )
        refreshRuntimeButton?.isEnabled = !state.runtimeLoading
    }

    private fun renderCookies(state: SettingsUiState) {
        val status = state.runtime
        cookieStatus?.text = when {
            state.cookieBusy -> "Validating cookie file…"
            state.cookieStatus != null -> state.cookieStatus.message
            status?.cookieFilePresent == true -> "A cookie file is present. Validating…"
            else -> "No cookie file imported."
        }
        val root = screenView ?: return
        val colorAttr = when {
            state.cookieBusy -> com.google.android.material.R.attr.colorOnSurfaceVariant
            state.cookieStatus == null -> com.google.android.material.R.attr.colorOnSurfaceVariant
            state.cookieStatus.valid -> androidx.appcompat.R.attr.colorPrimary
            else -> androidx.appcompat.R.attr.colorError
        }
        cookieStatus?.setTextColor(MaterialColors.getColor(root, colorAttr))
        importCookiesButton?.isEnabled = !state.cookieBusy
        removeCookiesButton?.isEnabled = !state.cookieBusy
    }

    private fun showFeedback(state: SettingsUiState) {
        val feedback = state.errorMessage ?: state.message
        if (feedback == lastShownFeedback) return
        lastShownFeedback = feedback
        if (feedback != null) {
            val root = screenView ?: return
            Snackbar.make(root, feedback, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun importCookies(uri: Uri) {
        val app = requireActivity().application as TubeFlowApplication
        val resolver = requireContext().contentResolver
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val temp = withContext(Dispatchers.IO) {
                    app.cookieStore.copyToTemp(uri) { selected -> resolver.openInputStream(selected) }
                }
                settingsViewModel.validateAndCommitCookies(temp)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Exception) {
                settingsViewModel.reportError(t.message?.take(300) ?: "Could not read the selected file.")
            }
        }
    }

    private fun hideKeyboard(input: EditText?) {
        if (input == null) return
        input.clearFocus()
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    companion object {
        const val ARG_CATEGORY = "category"
        const val CATEGORY_PLAYBACK = "playback"
        const val CATEGORY_HOME = "home"
        const val CATEGORY_ENGINE = "engine"
        const val CATEGORY_COOKIES = "cookies"
        const val CATEGORY_CREDITS = "credits"
        const val CATEGORY_APPEARANCE = "appearance"
    }
}
