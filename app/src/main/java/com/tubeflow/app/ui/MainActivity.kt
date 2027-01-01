package com.tubeflow.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import com.google.android.material.card.MaterialCardView
import com.tubeflow.app.R
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.playback.PlaybackManager
import com.tubeflow.app.playback.PlaybackState
import com.tubeflow.app.ui.appearance.AppBackgroundController
import com.tubeflow.app.ui.appearance.AppearanceManager
import com.tubeflow.app.ui.player.PlayerActivity
import com.tubeflow.app.ui.util.loadThumbnail
import com.tubeflow.app.ui.widget.GlassCardView
import com.tubeflow.app.ui.widget.LiquidGlassHost
import com.tubeflow.app.ui.widget.LiquidNavBar
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private var miniThumbnailUrl: String? = null
    private var liquidGlassHost: LiquidGlassHost? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val app = application as TubeFlowApplication
        AppearanceManager.applyTheme(this, app.settingsRepository.current())
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        setContentView(R.layout.activity_main)

        val root = findViewById<ViewGroup>(R.id.main_root)
        val backgroundController = AppBackgroundController(
            root,
            findViewById(R.id.app_background_image),
            findViewById(R.id.app_background_scrim)
        )
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.settingsRepository.settings.collect { settings ->
                    backgroundController.render(settings)
                }
            }
        }
        liquidGlassHost = LiquidGlassHost(root).also { it.attach() }
        val bottomNavCard = findViewById<GlassCardView>(R.id.bottom_nav_card).apply {
            alwaysGlass = true
            fallbackColorAttr = com.google.android.material.R.attr.colorSurfaceContainerHigh
        }
        val miniCard = findViewById<GlassCardView>(R.id.mini_player_card).apply {
            fallbackColorAttr = com.google.android.material.R.attr.colorSurfaceContainerHigh
        }
        val baseNavMargin = dp(10)

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, root).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }

        // Edge-to-edge: content scrolls behind the floating pill navigation, the top inset keeps
        // titles clear of the status bar/cutout, and the pills float above the gesture bar.
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            root.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            val navLp = bottomNavCard.layoutParams as FrameLayout.LayoutParams
            navLp.bottomMargin = baseNavMargin + bars.bottom
            bottomNavCard.layoutParams = navLp
            val miniLp = miniCard.layoutParams as FrameLayout.LayoutParams
            miniLp.bottomMargin = baseNavMargin + bars.bottom + dp(52) + dp(6)
            miniCard.layoutParams = miniLp
            insets
        }
        ViewCompat.requestApplyInsets(root)

        val navHost = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        setupPillNavigation(root, navHost.navController)
        setupMiniPlayer(miniCard, root)

        if (savedInstanceState == null) {
            requestNotificationPermissionIfNeeded()
        }
    }

    override fun onDestroy() {
        liquidGlassHost?.detach()
        liquidGlassHost = null
        super.onDestroy()
    }

    private fun setupPillNavigation(root: View, navController: NavController) {
        val destinations = listOf(
            R.id.nav_home_button to R.id.nav_home,
            R.id.nav_search_button to R.id.nav_search,
            R.id.nav_shorts_button to R.id.nav_shorts,
            R.id.nav_downloads_button to R.id.nav_downloads,
            R.id.nav_history_button to R.id.nav_history,
            R.id.nav_settings_button to R.id.nav_settings
        )
        val buttons = destinations.map { (buttonId, destinationId) ->
            root.findViewById<ImageButton>(buttonId) to destinationId
        }
        val navBar = root.findViewById<LiquidNavBar>(R.id.bottom_navigation_bar)
        val indicator = root.findViewById<GlassCardView>(R.id.nav_indicator).apply {
            alwaysGlass = true
            fallbackColorAttr = com.google.android.material.R.attr.colorSurfaceContainerHighest
            // The small lens stays clearer so the live refraction is visible.
            glassTintScale = 0.45f
        }
        navBar.bind(indicator, buttons.map { it.first })
        val options = NavOptions.Builder()
            .setLaunchSingleTop(true)
            .setRestoreState(true)
            .setPopUpTo(navController.graph.findStartDestination().id, false, true)
            .build()
        fun navigateToTab(index: Int) {
            val destinationId = buttons.getOrNull(index)?.second ?: return
            if (navController.currentDestination?.id != destinationId) {
                navController.navigate(destinationId, null, options)
            }
        }
        buttons.forEachIndexed { index, (button, _) ->
            button.setOnClickListener { navigateToTab(index) }
        }
        navBar.onTabPicked = { index -> navigateToTab(index) }
        fun updateSelection(destinationId: Int?) {
            val selectedId = if (destinationId == R.id.nav_settings_category) {
                R.id.nav_settings
            } else {
                destinationId
            }
            var selectedIndex = -1
            buttons.forEachIndexed { index, (button, id) ->
                val selected = id == selectedId
                button.isSelected = selected
                if (selected) selectedIndex = index
            }
            if (selectedIndex >= 0) {
                navBar.setSelectedIndex(selectedIndex, animate = true)
            }
        }
        updateSelection(navController.currentDestination?.id)
        navController.addOnDestinationChangedListener { _, destination, _ ->
            updateSelection(destination.id)
        }
    }

    private fun setupMiniPlayer(miniCard: MaterialCardView, root: View) {
        val thumbnail = miniCard.findViewById<ImageView>(R.id.mini_player_thumbnail)
        val title = miniCard.findViewById<TextView>(R.id.mini_player_title)
        val channel = miniCard.findViewById<TextView>(R.id.mini_player_channel)
        val toggle = miniCard.findViewById<ImageButton>(R.id.mini_player_toggle)

        miniCard.setOnClickListener {
            val current = PlaybackManager.state.value
            if (current.token != null && !current.isShort) {
                PlayerActivity.startAttach(this)
            }
        }
        toggle.setOnClickListener { PlaybackManager.togglePlayPause() }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val dismissDistance = dp(64)
        var downY = 0f
        var downTime = 0L
        var dragging = false

        miniCard.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    downTime = event.downTime
                    dragging = false
                    view.animate().cancel()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (!dragging && dy > touchSlop) dragging = true
                    if (dragging) {
                        val offset = dy.coerceAtLeast(0f)
                        view.translationY = offset
                        view.alpha = 1f - (offset / view.height.coerceAtLeast(1) * 0.6f).coerceIn(0f, 0.6f)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dy = event.rawY - downY
                    val elapsed = (event.eventTime - downTime).coerceAtLeast(1L) / 1000f
                    val velocity = dy / elapsed
                    if (dragging && (dy > dismissDistance || (dy > dp(24) && velocity > 900f))) {
                        view.animate()
                            .translationY(view.height + dp(120).toFloat())
                            .alpha(0f)
                            .setDuration(170)
                            .withEndAction {
                                PlaybackManager.stop()
                                view.translationY = 0f
                                view.alpha = 1f
                            }
                            .start()
                    } else if (dragging) {
                        view.animate().translationY(0f).alpha(1f).setDuration(160).start()
                    } else {
                        view.performClick()
                    }
                    dragging = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        view.animate().translationY(0f).alpha(1f).setDuration(160).start()
                    }
                    dragging = false
                    true
                }
                else -> false
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PlaybackManager.state.collect { state ->
                    renderMiniPlayer(state, miniCard, thumbnail, title, channel, toggle)
                }
            }
        }
    }

    private fun renderMiniPlayer(
        state: PlaybackState,
        miniCard: MaterialCardView,
        thumbnail: ImageView,
        title: TextView,
        channel: TextView,
        toggle: ImageButton
    ) {
        val visible = state.token != null && !state.isShort
        if (!visible) {
            if (miniCard.visibility == View.VISIBLE) {
                miniCard.animate().cancel()
                miniCard.visibility = View.GONE
                miniCard.translationY = 0f
                miniCard.alpha = 1f
            }
            miniThumbnailUrl = null
            return
        }
        if (miniCard.visibility != View.VISIBLE) {
            miniCard.visibility = View.VISIBLE
            miniCard.translationY = dp(20).toFloat()
            miniCard.alpha = 0f
            miniCard.animate().translationY(0f).alpha(1f).setDuration(180).start()
            miniThumbnailUrl = null
        }
        title.text = state.title?.takeIf { it.isNotBlank() } ?: "Now playing"
        channel.text = state.channel?.takeIf { it.isNotBlank() }
            ?: if (state.offline) "Offline" else "YouTube"
        if (state.thumbnailUrl != miniThumbnailUrl) {
            miniThumbnailUrl = state.thumbnailUrl
            thumbnail.loadThumbnail(state.thumbnailUrl)
        }
        toggle.setImageResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        toggle.contentDescription = getString(
            if (state.isPlaying) R.string.mini_player_pause else R.string.mini_player_play
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_NOTIFICATIONS
                )
            }
        }
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 1001
    }
}
