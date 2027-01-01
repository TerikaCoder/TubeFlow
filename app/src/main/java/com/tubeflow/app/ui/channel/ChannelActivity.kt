package com.tubeflow.app.ui.channel

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.R
import com.tubeflow.app.ui.appearance.AppBackgroundController
import com.tubeflow.app.ui.appearance.AppearanceManager
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class ChannelActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        val app = application as TubeFlowApplication
        AppearanceManager.applyTheme(this, app.settingsRepository.current())
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        setContentView(R.layout.activity_channel)
        val root = findViewById<android.view.ViewGroup>(R.id.channel_activity_root)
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
        if (savedInstanceState == null) {
            val fragment = ChannelFragment().apply {
                arguments = Bundle().apply {
                    putString(ChannelFragment.ARG_CHANNEL_ID, intent.getStringExtra(EXTRA_CHANNEL_ID))
                    putString(ChannelFragment.ARG_CHANNEL_URL, intent.getStringExtra(EXTRA_CHANNEL_URL))
                    putString(ChannelFragment.ARG_CHANNEL_NAME, intent.getStringExtra(EXTRA_CHANNEL_NAME))
                    putString(ChannelFragment.ARG_CHANNEL_TITLE, intent.getStringExtra(EXTRA_CHANNEL_TITLE))
                }
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.channel_fragment_container, fragment)
                .commit()
        }
    }

    companion object {
        private const val EXTRA_CHANNEL_ID = "channelId"
        private const val EXTRA_CHANNEL_URL = "channelUrl"
        private const val EXTRA_CHANNEL_NAME = "channelName"
        private const val EXTRA_CHANNEL_TITLE = "channelTitle"

        fun start(
            context: Context,
            channelId: String?,
            channelUrl: String?,
            channelName: String?,
            channelTitle: String? = null
        ) {
            val intent = Intent(context, ChannelActivity::class.java).apply {
                putExtra(EXTRA_CHANNEL_ID, channelId)
                putExtra(EXTRA_CHANNEL_URL, channelUrl)
                putExtra(EXTRA_CHANNEL_NAME, channelName)
                putExtra(EXTRA_CHANNEL_TITLE, channelTitle)
            }
            context.startActivity(intent)
        }
    }
}
