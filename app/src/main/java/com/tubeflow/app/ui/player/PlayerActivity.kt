package com.tubeflow.app.ui.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.view.WindowInsetsControllerCompat
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.tubeflow.app.R
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.download.DownloadStatus
import com.tubeflow.app.download.DownloadTask
import com.tubeflow.app.playback.PlaybackManager
import com.tubeflow.app.playback.PlaybackState
import com.tubeflow.app.ui.appearance.AppearanceManager
import com.tubeflow.app.ui.channel.ChannelActivity
import com.tubeflow.app.ui.comments.showCommentsSheet
import com.tubeflow.app.ui.util.bindRichText
import com.tubeflow.app.ui.util.formatBytes
import com.tubeflow.app.ui.util.formatCommentsCount
import com.tubeflow.app.ui.util.formatCompactCount
import com.tubeflow.app.ui.util.formatLikes
import com.tubeflow.app.ui.util.formatDurationMs
import com.tubeflow.app.ui.util.formatEta
import com.tubeflow.app.ui.util.formatSubscriberCount
import com.tubeflow.app.ui.util.formatTransferSpeed
import com.tubeflow.app.ui.util.loadAvatar
import com.tubeflow.app.ui.util.qualityLabel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private val viewModel: PlayerViewModel by viewModels()

    private lateinit var playerView: PlayerView
    private lateinit var audioPlaceholder: TextView
    private lateinit var titleView: TextView
    private lateinit var channelRow: View
    private lateinit var channelPill: MaterialCardView
    private lateinit var channelAvatar: ImageView
    private lateinit var channelView: TextView
    private lateinit var channelSubsView: TextView
    private lateinit var statusView: TextView
    private lateinit var errorView: TextView
    private lateinit var retryButton: MaterialButton
    private lateinit var audioButton: MaterialButton
    private lateinit var qualityButton: MaterialButton
    private lateinit var tracksButton: MaterialButton
    private lateinit var nextButton: MaterialButton
    private lateinit var autoPlaySwitch: MaterialSwitch
    private lateinit var switchContainer: View
    private lateinit var detailsView: TextView
    private lateinit var descriptionCard: View
    private lateinit var descriptionPreview: TextView
    private lateinit var descriptionMore: TextView
    private lateinit var commentCard: View
    private lateinit var commentCardCount: TextView
    private lateinit var commentPreviewProgress: View
    private lateinit var commentPreviewStatus: TextView
    private lateinit var commentPreviewAuthor: TextView
    private lateinit var commentPreviewText: TextView
    private lateinit var commentPreviewMetaRow: View
    private lateinit var commentPreviewLikeIcon: ImageView
    private lateinit var commentPreviewLikes: TextView
    private lateinit var commentPreviewTime: TextView
    private lateinit var commentCardMore: TextView
    private lateinit var statsRow: View
    private lateinit var likeCountView: TextView
    private lateinit var commentCountView: TextView
    private lateinit var upNextList: RecyclerView
    private lateinit var upNextEmpty: TextView
    private lateinit var upNextAdapter: UpNextAdapter
    private lateinit var topBar: View
    private lateinit var videoCard: MaterialCardView
    private lateinit var detailsScroll: View
    private lateinit var fullscreenButton: MaterialButton
    private lateinit var fullscreenExitButton: MaterialButton
    private lateinit var downloadButton: MaterialButton
    private lateinit var downloadProgressContainer: LinearLayout
    private lateinit var upNextDivider: View
    private lateinit var upNextTitle: TextView

    private val app: TubeFlowApplication
        get() = application as TubeFlowApplication
    private val downloadRows = HashMap<String, DownloadProgressRow>()
    private val notifiedCompleted = HashSet<String>()
    private var downloadsObserved = false

    private var isFullscreen = false
    private var fullscreenBackCallback: OnBackPressedCallback? = null
    private var lastHandledRequestToken: String? = null
    private var lastEndedToken: String? = null
    private var lastAutoRefreshedToken: String? = null
    private var autoRefreshAttempts: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceManager.applyTheme(this, app.settingsRepository.current())
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        setContentView(R.layout.activity_player)
        if (savedInstanceState != null) {
            lastHandledRequestToken = savedInstanceState.getString(KEY_HANDLED_TOKEN)
        }

        val root: View = findViewById(R.id.player_root)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, root).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (isFullscreen) {
                view.updatePadding(top = 0, bottom = 0, left = 0, right = 0)
            } else {
                view.updatePadding(top = bars.top, bottom = bars.bottom, left = bars.left, right = bars.right)
            }
            insets
        }

        val backButton: MaterialButton = findViewById(R.id.player_back)
        topBar = findViewById(R.id.player_top_bar)
        videoCard = findViewById(R.id.player_video_card)
        detailsScroll = findViewById(R.id.player_details_scroll)
        fullscreenButton = findViewById(R.id.player_fullscreen_button)
        fullscreenExitButton = findViewById(R.id.player_fullscreen_exit)
        playerView = findViewById(R.id.player_view)
        audioPlaceholder = findViewById(R.id.player_audio_placeholder)
        titleView = findViewById(R.id.player_title)
        channelRow = findViewById(R.id.player_channel_row)
        channelPill = findViewById(R.id.player_channel_pill)
        channelAvatar = findViewById(R.id.player_channel_avatar)
        channelView = findViewById(R.id.player_channel)
        channelSubsView = findViewById(R.id.player_channel_subs)
        statusView = findViewById(R.id.player_status)
        errorView = findViewById(R.id.player_error)
        retryButton = findViewById(R.id.player_retry_button)
        audioButton = findViewById(R.id.player_audio_button)
        qualityButton = findViewById(R.id.player_quality_button)
        tracksButton = findViewById(R.id.player_tracks_button)
        nextButton = findViewById(R.id.player_next_button)
        autoPlaySwitch = findViewById(R.id.player_autoplay_switch)
        switchContainer = findViewById(R.id.player_switch_container)
        detailsView = findViewById(R.id.player_details)
        descriptionCard = findViewById(R.id.player_description_card)
        descriptionPreview = findViewById(R.id.player_description_preview)
        descriptionMore = findViewById(R.id.player_description_more)
        commentCard = findViewById(R.id.player_comment_card)
        commentCardCount = findViewById(R.id.player_comment_card_count)
        commentPreviewProgress = findViewById(R.id.player_comment_preview_progress)
        commentPreviewStatus = findViewById(R.id.player_comment_preview_status)
        commentPreviewAuthor = findViewById(R.id.player_comment_preview_author)
        commentPreviewText = findViewById(R.id.player_comment_preview_text)
        commentPreviewMetaRow = findViewById(R.id.player_comment_preview_meta_row)
        commentPreviewLikeIcon = findViewById(R.id.player_comment_preview_like_icon)
        commentPreviewLikes = findViewById(R.id.player_comment_preview_likes)
        commentPreviewTime = findViewById(R.id.player_comment_preview_time)
        commentCardMore = findViewById(R.id.player_comment_card_more)
        statsRow = findViewById(R.id.player_stats_row)
        likeCountView = findViewById(R.id.player_like_count)
        commentCountView = findViewById(R.id.player_comment_count)
        descriptionCard.setOnClickListener { openDescriptionDialog() }
        commentCard.setOnClickListener { openComments() }
        descriptionPreview.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateDescriptionMoreVisibility()
        }
        upNextList = findViewById(R.id.player_up_next_list)
        upNextEmpty = findViewById(R.id.player_up_next_empty)
        downloadButton = findViewById(R.id.player_download_button)
        downloadProgressContainer = findViewById(R.id.player_download_progress_container)
        upNextDivider = findViewById(R.id.player_up_next_divider)
        upNextTitle = findViewById(R.id.player_up_next_title)

        upNextAdapter = UpNextAdapter { position -> viewModel.playAt(position) }
        upNextList.layoutManager = LinearLayoutManager(this)
        upNextList.adapter = upNextAdapter
        upNextList.isNestedScrollingEnabled = false

        backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        fullscreenButton.setOnClickListener { toggleFullscreen() }
        fullscreenExitButton.setOnClickListener { exitFullscreen() }
        val fullscreenBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                exitFullscreen()
            }
        }
        fullscreenBackCallback = fullscreenBack
        onBackPressedDispatcher.addCallback(this, fullscreenBack)
        channelPill.setOnClickListener { openChannel() }
        audioButton.setOnClickListener {
            val current = viewModel.uiState.value
            if (current.payload == null) return@setOnClickListener
            val newMode = if (current.mode == PlaybackMode.AUDIO) PlaybackMode.VIDEO else PlaybackMode.AUDIO
            viewModel.changeMode(newMode, currentPositionForSwitch())
        }
        qualityButton.setOnClickListener { showQualityDialog() }
        tracksButton.setOnClickListener { showTracksDialog() }
        downloadButton.setOnClickListener { showDownloadDialog() }
        nextButton.setOnClickListener { viewModel.playNext() }
        setupSwipeToMinimize(topBar, root)
        autoPlaySwitch.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != viewModel.uiState.value.autoPlay) {
                viewModel.setAutoPlay(isChecked)
            }
        }
        retryButton.setOnClickListener {
            val current = viewModel.uiState.value
            val playback = PlaybackManager.state.value
            val position = if (current.payload != null && playback.token == current.payload?.token) {
                PlaybackManager.currentPositionMs()
            } else {
                0L
            }
            viewModel.retry(position)
        }

        if (savedInstanceState?.getBoolean(KEY_FULLSCREEN) == true) {
            enterFullscreen(requestOrientationChange = false)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    PlaybackManager.controllerFlow.collect { controller ->
                        playerView.player = controller
                    }
                }
                launch {
                    viewModel.uiState.collect { state -> renderUi(state) }
                }
                launch {
                    viewModel.playRequests.collect { request -> handlePlayRequest(request) }
                }
                launch {
                    PlaybackManager.state.collect { playback ->
                        renderPlayback(playback)
                        maybeAutoAdvance(playback)
                        maybeReloadExpiredStream(playback)
                    }
                }
                launch {
                    app.downloadManager.tasks.collect { tasks -> renderDownloadProgress(tasks) }
                }
            }
        }
    }

    override fun onStop() {
        playerView.player = null
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_HANDLED_TOKEN, lastHandledRequestToken)
        outState.putBoolean(KEY_FULLSCREEN, isFullscreen)
    }

    private fun maybeAutoAdvance(playback: PlaybackState) {
        val token = viewModel.uiState.value.payload?.token ?: return
        if (playback.token != token) {
            lastEndedToken = null
            return
        }
        when {
            playback.playbackState == Player.STATE_ENDED -> {
                if (lastEndedToken != token) {
                    lastEndedToken = token
                    viewModel.onPlaybackEnded(token)
                }
            }
            playback.playbackState == Player.STATE_READY && lastEndedToken == token -> {
                lastEndedToken = null
            }
        }
    }

    /**
     * Direct YouTube stream URLs expire after a while. If playback of the current item fails
     * because its URL is rejected/expired, re-extract a fresh stream once or twice and continue
     * from the same position instead of retrying the expired link.
     */
    private fun maybeReloadExpiredStream(playback: PlaybackState) {
        val state = viewModel.uiState.value
        val token = state.payload?.token ?: return
        if (playback.token != token) return
        if (playback.isPlaying && playback.error == null) {
            autoRefreshAttempts = 0
            lastAutoRefreshedToken = null
            return
        }
        val error = playback.error ?: return
        if (state.isSwitching || state.initialLoading) return
        if (lastAutoRefreshedToken == token) return
        if (autoRefreshAttempts >= MAX_AUTO_REFRESH_ATTEMPTS) return
        val retryable = playback.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
            playback.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            playback.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            playback.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        // Only auto-refresh stream/network failures; decoder issues need a mode/quality change.
        if (!retryable && !error.contains("expired", ignoreCase = true)) return
        lastAutoRefreshedToken = token
        autoRefreshAttempts += 1
        val position = playback.positionMs.coerceAtLeast(0L)
        viewModel.retry(position)
    }

    private fun currentPositionForSwitch(): Long {
        val state = viewModel.uiState.value
        val playback = PlaybackManager.state.value
        return if (state.payload != null && playback.token == state.payload?.token) {
            PlaybackManager.currentPositionMs()
        } else {
            0L
        }
    }

    private fun handlePlayRequest(request: PlayRequest) {
        if (lastHandledRequestToken == request.token) return
        if (PlaybackManager.state.value.token == request.token) {
            lastHandledRequestToken = request.token
            return
        }
        lastHandledRequestToken = request.token
        lastEndedToken = null
        PlaybackManager.play(request.payload, request.startPositionMs, autoPlay = true)
    }

    private fun renderUi(state: PlayerUiState) {
        titleView.text = state.title.ifBlank { "Loading video…" }
        val channelName = state.channel?.trim().orEmpty()
        val hasChannel = channelName.isNotBlank() ||
            !state.channelId.isNullOrBlank() || !state.channelUrl.isNullOrBlank()
        val showChannel = channelName.isNotBlank()
        channelRow.visibility = if (showChannel) View.VISIBLE else View.GONE
        channelView.text = channelName
        channelAvatar.loadAvatar(state.channelAvatarUrl)
        val subscriberLabel = subscriberLabel(state)
        channelSubsView.text = if (subscriberLabel.isNullOrBlank()) "" else "· $subscriberLabel"
        channelSubsView.visibility =
            if (showChannel && !subscriberLabel.isNullOrBlank()) View.VISIBLE else View.GONE
        val channelDescription = if (hasChannel) {
            buildString {
                append("Open ")
                append(channelName.ifBlank { "channel" })
                append(" channel")
                if (!subscriberLabel.isNullOrBlank()) {
                    append(", ")
                    append(subscriberLabel)
                }
            }
        } else {
            null
        }
        channelPill.isClickable = hasChannel
        channelPill.contentDescription = channelDescription

        val qualityText = if (state.mode == PlaybackMode.AUDIO) {
            "Audio only (no video)"
        } else {
            "Video + audio · ${qualityLabel(state.selectedHeight)}"
        }
        val heightsText = if (state.mode == PlaybackMode.VIDEO && state.availableHeights.isNotEmpty()) {
            " · Available: " + state.availableHeights.joinToString(", ") { "${it}p" }
        } else {
            ""
        }
        detailsView.text = if (state.offline) {
            "${getString(R.string.player_offline_label)} · $qualityText"
        } else {
            "Mode: $qualityText$heightsText"
        }
        val description = state.description?.trim().orEmpty()
        if (description.isBlank()) {
            descriptionCard.visibility = View.GONE
            descriptionPreview.text = ""
            descriptionMore.visibility = View.GONE
        } else {
            descriptionCard.visibility = View.VISIBLE
            bindRichText(descriptionPreview, description, lifecycleScope) { openDescriptionDialog() }
            descriptionPreview.maxLines = 3
            descriptionPreview.ellipsize = TextUtils.TruncateAt.END
            descriptionPreview.post { updateDescriptionMoreVisibility() }
        }

        val likeText = formatLikes(state.likeCount)
        val commentText = formatCommentsCount(state.commentCount)
        likeCountView.text = likeText
        commentCountView.text = commentText
        likeCountView.visibility = if (likeText.isBlank()) View.GONE else View.VISIBLE
        commentCountView.visibility = if (commentText.isBlank()) View.GONE else View.VISIBLE
        statsRow.visibility = if (likeText.isBlank() && commentText.isBlank()) View.GONE else View.VISIBLE

        val hasPayload = state.payload != null
        renderCommentPreview(state, hasPayload)
        fullscreenButton.isEnabled = hasPayload && state.mode == PlaybackMode.VIDEO
        fullscreenButton.contentDescription = getString(
            if (isFullscreen) R.string.player_fullscreen_exit else R.string.player_fullscreen_enter
        )
        audioButton.text = if (state.mode == PlaybackMode.AUDIO) "Switch to video" else "Audio only"
        audioButton.isEnabled = hasPayload && !state.isSwitching && !state.offline
        audioButton.visibility = if (state.offline) View.GONE else View.VISIBLE
        tracksButton.isEnabled = hasPayload && !state.isSwitching
        qualityButton.isEnabled = hasPayload && state.mode == PlaybackMode.VIDEO &&
            state.availableHeights.isNotEmpty() && !state.isSwitching && !state.offline
        qualityButton.visibility = if (state.offline) View.GONE else View.VISIBLE
        qualityButton.text = when {
            state.mode == PlaybackMode.AUDIO -> "Quality (audio)"
            state.availableHeights.isEmpty() -> "Quality"
            else -> "Quality: ${qualityLabel(state.selectedHeight)}"
        }
        nextButton.isEnabled = hasPayload && state.upNext.isNotEmpty() && !state.isSwitching
        nextButton.visibility = if (state.offline) View.GONE else View.VISIBLE
        autoPlaySwitch.isChecked = state.autoPlay
        autoPlaySwitch.visibility = if (state.offline) View.GONE else View.VISIBLE
        downloadButton.isEnabled = hasPayload && !state.offline && !state.isSwitching &&
            state.downloadOptions.isNotEmpty()
        downloadButton.visibility = if (state.offline) View.GONE else View.VISIBLE
        if (state.offline) {
            downloadRows.values.forEach { downloadProgressContainer.removeView(it.root) }
            downloadRows.clear()
            downloadProgressContainer.visibility = View.GONE
        }
        switchContainer.visibility = if (state.isSwitching) View.VISIBLE else View.GONE
        audioPlaceholder.visibility = if (hasPayload && state.mode == PlaybackMode.AUDIO) {
            View.VISIBLE
        } else {
            View.GONE
        }
        statusView.text = when {
            state.initialLoading -> "Extracting stream with yt-dlp…"
            state.isSwitching -> "Resolving the new stream and preserving your position…"
            state.initialError != null -> "Could not start playback."
            else -> describePlayback(PlaybackManager.state.value, state)
        }

        upNextAdapter.submitList(state.upNext)
        if (state.offline) {
            upNextDivider.visibility = View.GONE
            upNextTitle.visibility = View.GONE
            upNextList.visibility = View.GONE
            upNextEmpty.visibility = View.GONE
        } else {
            upNextDivider.visibility = View.VISIBLE
            upNextTitle.visibility = View.VISIBLE
            upNextList.visibility = if (state.upNext.isNotEmpty()) View.VISIBLE else View.GONE
            upNextEmpty.visibility = when {
                hasPayload && state.upNext.isEmpty() && state.relatedLoading -> View.VISIBLE
                hasPayload && state.upNext.isEmpty() && !state.isSwitching -> View.VISIBLE
                else -> View.GONE
            }
            upNextEmpty.text = if (state.relatedLoading) {
                "Finding more videos to watch next…"
            } else {
                "No more recommendations right now. Pick something from Home or Search."
            }
        }
        updateErrorViews()
    }

    private fun updateDescriptionMoreVisibility() {
        if (!::descriptionPreview.isInitialized || !::descriptionMore.isInitialized) return
        if (descriptionCard.visibility != View.VISIBLE) {
            descriptionMore.visibility = View.GONE
            return
        }
        val layout = descriptionPreview.layout
        val lineCount = layout?.lineCount ?: 0
        val truncated = lineCount > 3 ||
            (lineCount >= 3 && (layout?.getEllipsisCount(2) ?: 0) > 0)
        val target = if (truncated) View.VISIBLE else View.GONE
        if (descriptionMore.visibility != target) {
            descriptionMore.visibility = target
        }
    }

    private fun renderCommentPreview(state: PlayerUiState, hasPayload: Boolean) {
        val showCard = hasPayload && !state.offline && !state.isSwitching &&
            state.videoId.isNotBlank()
        commentCard.visibility = if (showCard) View.VISIBLE else View.GONE
        if (!showCard) {
            commentPreviewText.text = ""
            return
        }
        val countLabel = formatCompactCount(state.commentCount)
        commentCardCount.text = countLabel
        commentCardCount.visibility = if (countLabel.isBlank()) View.GONE else View.VISIBLE

        val preview = state.previewComment
        val loading = state.previewCommentLoading
        commentPreviewProgress.visibility = if (loading) View.VISIBLE else View.GONE
        if (preview != null) {
            commentPreviewStatus.visibility = View.GONE
            commentPreviewAuthor.visibility = View.VISIBLE
            commentPreviewMetaRow.visibility = View.VISIBLE
            val badges = ArrayList<String>(2)
            if (preview.isPinned) badges.add("Pinned")
            if (preview.isUploader) badges.add("Uploader")
            val authorLabel = preview.author.ifBlank { "Unknown" }
            commentPreviewAuthor.text = if (badges.isEmpty()) {
                authorLabel
            } else {
                "$authorLabel · ${badges.joinToString(" · ")}"
            }
            if (preview.text.isBlank()) {
                commentPreviewText.visibility = View.GONE
            } else {
                commentPreviewText.visibility = View.VISIBLE
                bindRichText(commentPreviewText, preview.text, lifecycleScope) { openComments() }
            }
            val likes = preview.likeCount
            if (likes != null && likes > 0L) {
                commentPreviewLikes.text = formatCompactCount(likes)
                commentPreviewLikes.visibility = View.VISIBLE
                commentPreviewLikeIcon.visibility = View.VISIBLE
            } else {
                commentPreviewLikes.visibility = View.GONE
                commentPreviewLikeIcon.visibility = View.GONE
            }
            val published = preview.publishedTime?.trim().orEmpty()
            commentPreviewTime.text = published
            commentPreviewTime.visibility = if (published.isBlank()) View.GONE else View.VISIBLE
            if (commentPreviewLikes.visibility == View.GONE &&
                commentPreviewTime.visibility == View.GONE
            ) {
                commentPreviewMetaRow.visibility = View.GONE
            }
            commentCardMore.visibility = View.VISIBLE
        } else {
            commentPreviewAuthor.visibility = View.GONE
            commentPreviewText.visibility = View.GONE
            commentPreviewText.text = ""
            commentPreviewMetaRow.visibility = View.GONE
            commentPreviewStatus.visibility = View.VISIBLE
            commentPreviewStatus.text = when {
                loading -> getString(R.string.comment_preview_loading)
                state.previewCommentError != null -> getString(R.string.comment_preview_error)
                state.commentCount == 0L -> getString(R.string.comment_preview_empty)
                else -> getString(R.string.comment_preview_tap)
            }
            commentCardMore.visibility = if (loading) View.GONE else View.VISIBLE
        }
    }

    private fun openDescriptionDialog() {
        val description = viewModel.uiState.value.description?.trim().orEmpty()
        if (description.isBlank()) return
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_description, null)
        val textView: TextView = dialogView.findViewById(R.id.description_dialog_text)
        bindRichText(textView, description, lifecycleScope)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.description_title)
            .setView(dialogView)
            .setPositiveButton(R.string.comments_close, null)
            .show()
    }

    private fun openComments() {
        val state = viewModel.uiState.value
        if (state.offline || state.videoId.isBlank()) return
        showCommentsSheet(
            scope = lifecycleScope,
            context = this,
            repository = app.videoRepository,
            videoId = state.videoId,
            commentCount = state.commentCount
        )
    }

    private fun subscriberLabel(state: PlayerUiState): String? {
        val text = state.channelSubscriberText?.trim().orEmpty()
        if (text.isNotBlank()) {
            return if (text.contains("subscriber", ignoreCase = true)) {
                text
            } else {
                "$text subscribers"
            }
        }
        return formatSubscriberCount(state.channelSubscriberCount).takeIf { it.isNotBlank() }
    }

    private fun toggleFullscreen() {
        if (isFullscreen) exitFullscreen() else enterFullscreen()
    }

    private fun enterFullscreen(requestOrientationChange: Boolean = true) {
        if (isFullscreen) return
        isFullscreen = true
        fullscreenBackCallback?.isEnabled = true
        topBar.visibility = View.GONE
        detailsScroll.visibility = View.GONE
        fullscreenExitButton.visibility = View.VISIBLE
        val lp = videoCard.layoutParams as LinearLayout.LayoutParams
        lp.width = LinearLayout.LayoutParams.MATCH_PARENT
        lp.height = 0
        lp.weight = 1f
        lp.setMargins(0, 0, 0, 0)
        videoCard.layoutParams = lp
        videoCard.radius = 0f
        videoCard.setCardBackgroundColor(Color.BLACK)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        if (requestOrientationChange) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        ViewCompat.requestApplyInsets(findViewById(R.id.player_root))
        fullscreenButton.contentDescription = getString(R.string.player_fullscreen_exit)
    }

    private fun exitFullscreen() {
        if (!isFullscreen) return
        isFullscreen = false
        fullscreenBackCallback?.isEnabled = false
        topBar.visibility = View.VISIBLE
        detailsScroll.visibility = View.VISIBLE
        fullscreenExitButton.visibility = View.GONE
        val lp = videoCard.layoutParams as LinearLayout.LayoutParams
        lp.width = LinearLayout.LayoutParams.MATCH_PARENT
        lp.height = dp(216)
        lp.weight = 0f
        val margin = dp(16)
        lp.setMargins(margin, 0, margin, 0)
        videoCard.layoutParams = lp
        videoCard.radius = dp(16).toFloat()
        videoCard.setCardBackgroundColor(Color.BLACK)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.show(WindowInsetsCompat.Type.systemBars())
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        ViewCompat.requestApplyInsets(findViewById(R.id.player_root))
        fullscreenButton.contentDescription = getString(R.string.player_fullscreen_enter)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun openChannel() {
        val state = viewModel.uiState.value
        val name = state.channel?.takeIf { it.isNotBlank() }
        if (state.channelId.isNullOrBlank() && state.channelUrl.isNullOrBlank() && name == null) return
        ChannelActivity.start(
            context = this,
            channelId = state.channelId,
            channelUrl = state.channelUrl,
            channelName = name,
            channelTitle = name
        )
    }

    private fun renderPlayback(playback: PlaybackState) {
        val state = viewModel.uiState.value
        statusView.text = when {
            state.initialLoading -> "Extracting stream with yt-dlp…"
            state.isSwitching -> "Switching stream…"
            else -> describePlayback(playback, state)
        }
        updateErrorViews()
    }

    private fun describePlayback(playback: PlaybackState, state: PlayerUiState): String {
        if (!playback.connected) return "Connecting to playback service…"
        val token = state.payload?.token ?: return "Starting playback…"
        if (playback.token != token) return "Starting playback…"
        return when {
            playback.error != null -> "Playback error"
            playback.playbackState == Player.STATE_BUFFERING -> "Buffering…"
            playback.isPlaying -> "Playing · ${formatDurationMs(playback.positionMs)}"
            playback.playbackState == Player.STATE_READY -> "Paused · ${formatDurationMs(playback.positionMs)}"
            playback.playbackState == Player.STATE_ENDED -> "Finished"
            playback.playbackState == Player.STATE_IDLE -> "Idle"
            else -> "Loading…"
        }
    }

    private fun updateErrorViews() {
        val state = viewModel.uiState.value
        val playback = PlaybackManager.state.value
        val token = state.payload?.token
        val playbackError = if (token != null && playback.token == token) playback.error else null
        val message = state.initialError ?: state.switchError ?: playbackError
        errorView.visibility = if (message != null) View.VISIBLE else View.GONE
        errorView.text = message.orEmpty()
        retryButton.visibility = if (message != null) View.VISIBLE else View.GONE
    }

    private fun showQualityDialog() {
        val state = viewModel.uiState.value
        val heights = state.availableHeights
        if (state.mode != PlaybackMode.VIDEO || heights.isEmpty()) return
        val labels = heights.map { "${it}p" }.toTypedArray()
        val checked = heights.indexOf(state.selectedHeight)
        MaterialAlertDialogBuilder(this)
            .setTitle("Video quality")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                val height = heights.getOrNull(which) ?: return@setSingleChoiceItems
                viewModel.changeQuality(height, currentPositionForSwitch())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showTracksDialog() {
        val controller = PlaybackManager.controllerFlow.value
        if (controller == null) {
            Snackbar.make(playerView, "Playback is not connected yet.", Snackbar.LENGTH_SHORT).show()
            return
        }
        val groups = controller.currentTracks.groups
        val choices = ArrayList<TrackChoice>()
        for (type in listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)) {
            val typeGroups = groups.filter { it.type == type }
            if (typeGroups.isEmpty()) continue
            choices.add(
                TrackChoice(
                    type = type,
                    label = "Auto (${if (type == C.TRACK_TYPE_VIDEO) "video" else "audio"})",
                    group = null,
                    trackIndex = -1
                )
            )
            for (group in typeGroups) {
                for (index in 0 until group.length) {
                    val format = group.getTrackFormat(index)
                    choices.add(
                        TrackChoice(
                            type = type,
                            label = buildTrackLabel(type, format),
                            group = group,
                            trackIndex = index
                        )
                    )
                }
            }
        }
        if (choices.isEmpty()) {
            Snackbar.make(playerView, "Track information is not available yet.", Snackbar.LENGTH_SHORT).show()
            return
        }
        var checked = -1
        for (index in choices.indices) {
            val choice = choices[index]
            val group = choice.group
            if (group != null && group.isTrackSelected(choice.trackIndex)) {
                checked = index
                break
            }
        }
        val labels = choices.map { choice ->
            val prefix = if (choice.type == C.TRACK_TYPE_AUDIO) "Audio: " else "Video: "
            prefix + choice.label
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Audio & video tracks")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val choice = choices.getOrNull(which)
                if (choice != null) {
                    applyTrackChoice(controller, choice)
                }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applyTrackChoice(
        controller: androidx.media3.session.MediaController,
        choice: TrackChoice
    ) {
        val builder = controller.getTrackSelectionParameters().buildUpon()
        val group = choice.group
        if (group == null) {
            builder.clearOverridesOfType(choice.type)
        } else {
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, choice.trackIndex))
        }
        controller.setTrackSelectionParameters(builder.build())
        Snackbar.make(playerView, "Track selection updated.", Snackbar.LENGTH_SHORT).show()
    }

    private fun buildTrackLabel(type: Int, format: Format): String {
        return if (type == C.TRACK_TYPE_VIDEO) {
            val resolution = if (format.width > 0 && format.height > 0) {
                "${format.width}x${format.height}"
            } else {
                null
            }
            val codecs = format.codecs?.takeIf { it.isNotBlank() }
            val frameRate = if (format.frameRate > 0f) {
                String.format(Locale.US, "%.0ffps", format.frameRate)
            } else {
                null
            }
            listOfNotNull(resolution, codecs, frameRate, format.label?.takeIf { it.isNotBlank() })
                .joinToString(" · ")
                .ifBlank { "Video track" }
        } else {
            val language = format.language?.takeIf { it.isNotBlank() && it != "und" }
            val label = format.label?.takeIf { it.isNotBlank() && it != language }
            val codecs = format.codecs?.takeIf { it.isNotBlank() }
            val channels = if (format.channelCount > 0) "${format.channelCount}ch" else null
            val bitrate = if (format.bitrate > 0) "${format.bitrate / 1000} kbps" else null
            listOfNotNull(label, language, codecs, channels, bitrate)
                .joinToString(" · ")
                .ifBlank { "Audio track" }
        }
    }

    private data class TrackChoice(
        val type: Int,
        val label: String,
        val group: Tracks.Group?,
        val trackIndex: Int
    )

    // ---- Downloads ----

    private fun showDownloadDialog() {
        val state = viewModel.uiState.value
        if (state.offline || state.payload == null) return
        val options = state.downloadOptions
        if (options.isEmpty()) {
            Snackbar.make(playerView, R.string.download_unavailable, Snackbar.LENGTH_LONG).show()
            return
        }
        val downloadManager = app.downloadManager
        val existing = downloadManager.tasks.value.associateBy { it.id }
        val labels = options.map { option ->
            val size = if (option.estimatedBytes > 0L) formatBytes(option.estimatedBytes) else "size unknown"
            val base = if (option.audioOnly) {
                getString(R.string.download_audio_option, size)
            } else {
                getString(R.string.download_video_option, option.label, size)
            }
            val saved = existing["${state.videoId}_${option.id}"]?.status == DownloadStatus.COMPLETED
            if (saved) "$base · saved" else base
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.download_dialog_title)
            .setSingleChoiceItems(labels, -1) { dialog, which ->
                dialog.dismiss()
                val option = options.getOrNull(which) ?: return@setSingleChoiceItems
                val taskId = "${state.videoId}_${option.id}"
                if (downloadManager.tasks.value.any {
                        it.id == taskId && it.status == DownloadStatus.COMPLETED
                    }
                ) {
                    Snackbar.make(playerView, R.string.download_already, Snackbar.LENGTH_LONG).show()
                    return@setSingleChoiceItems
                }
                val result = downloadManager.startDownload(buildVideoInfo(state), option)
                Snackbar.make(playerView, result, Snackbar.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildVideoInfo(state: PlayerUiState): VideoInfo {
        val payload = state.payload
        return VideoInfo(
            id = state.videoId,
            title = state.title.ifBlank { "Untitled" },
            channel = state.channel,
            channelId = state.channelId,
            channelUrl = state.channelUrl,
            channelAvatarUrl = state.channelAvatarUrl,
            channelSubscriberText = state.channelSubscriberText,
            channelSubscriberCount = state.channelSubscriberCount,
            description = state.description,
            durationSeconds = payload?.durationSeconds,
            likeCount = state.likeCount,
            commentCount = state.commentCount,
            thumbnailUrl = state.thumbnailUrl,
            webpageUrl = state.videoUrl.ifBlank { payload?.webpageUrl.orEmpty() }
        )
    }

    private fun renderDownloadProgress(tasks: List<DownloadTask>) {
        val completed = tasks.filter { it.status == DownloadStatus.COMPLETED }
        if (!downloadsObserved) {
            downloadsObserved = true
            notifiedCompleted.addAll(completed.map { it.id })
        } else {
            val currentVideoId = viewModel.uiState.value.videoId
            for (task in completed) {
                if (notifiedCompleted.add(task.id) && task.videoId == currentVideoId) {
                    val quality = if (task.audioOnly) "Audio" else task.qualityLabel
                    Snackbar.make(
                        playerView,
                        getString(R.string.download_complete, quality, formatBytes(task.sizeBytes)),
                        Snackbar.LENGTH_LONG
                    ).show()
                }
            }
        }
        val state = viewModel.uiState.value
        if (state.offline) {
            downloadRows.values.forEach { downloadProgressContainer.removeView(it.root) }
            downloadRows.clear()
            downloadProgressContainer.visibility = View.GONE
            return
        }
        val active = tasks.filter {
            it.videoId == state.videoId && it.status != DownloadStatus.COMPLETED
        }
        val activeIds = active.map { it.id }.toSet()
        val iterator = downloadRows.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in activeIds) {
                downloadProgressContainer.removeView(entry.value.root)
                iterator.remove()
            }
        }
        for (task in active) {
            val row = downloadRows[task.id] ?: DownloadProgressRow(
                LayoutInflater.from(this).inflate(
                    R.layout.item_download_progress,
                    downloadProgressContainer,
                    false
                )
            ).also { created ->
                downloadRows[task.id] = created
                downloadProgressContainer.addView(created.root)
                val taskId = task.id
                created.cancel.setOnClickListener { app.downloadManager.cancelDownload(taskId) }
            }
            row.bind(task)
        }
        downloadProgressContainer.visibility = if (active.isEmpty()) View.GONE else View.VISIBLE
    }

    private class DownloadProgressRow(val root: View) {
        private val title: TextView = root.findViewById(R.id.download_progress_title)
        private val detail: TextView = root.findViewById(R.id.download_progress_detail)
        private val progress: LinearProgressIndicator = root.findViewById(R.id.download_progress_bar)
        val cancel: MaterialButton = root.findViewById(R.id.download_progress_cancel)

        fun bind(task: DownloadTask) {
            val quality = if (task.audioOnly) "Audio" else task.qualityLabel
            progress.visibility = View.VISIBLE
            when (task.status) {
                DownloadStatus.DOWNLOADING -> {
                    title.text = if (task.totalBytes > 0L) {
                        "$quality · ${formatBytes(task.bytesDownloaded)} / ${formatBytes(task.totalBytes)}"
                    } else {
                        "$quality · ${formatBytes(task.bytesDownloaded)}"
                    }
                    if (task.totalBytes > 0L) {
                        progress.isIndeterminate = false
                        val percent = ((task.bytesDownloaded * 1000L) / task.totalBytes)
                            .toInt().coerceIn(0, 1000)
                        progress.setProgressCompat(percent, false)
                    } else {
                        progress.isIndeterminate = true
                    }
                    val parts = ArrayList<String>(3)
                    if (task.totalBytes > 0L) {
                        val percent = ((task.bytesDownloaded * 100L) / task.totalBytes).coerceIn(0L, 100L)
                        parts.add("$percent%")
                    }
                    val speed = formatTransferSpeed(task.speedBytesPerSec)
                    if (speed.isNotBlank()) parts.add(speed)
                    val eta = formatEta(task.etaSeconds)
                    if (eta.isNotBlank() && task.speedBytesPerSec > 0.0) parts.add("$eta left")
                    detail.text = if (parts.isEmpty()) {
                        root.context.getString(R.string.download_starting)
                    } else {
                        parts.joinToString(" · ")
                    }
                }
                DownloadStatus.QUEUED -> {
                    title.text = "$quality · Queued"
                    progress.isIndeterminate = true
                    detail.text = root.context.getString(R.string.download_waiting)
                }
                DownloadStatus.FAILED -> {
                    title.text = "$quality · Failed"
                    progress.visibility = View.GONE
                    detail.text = task.error?.takeIf { it.isNotBlank() }
                        ?: root.context.getString(R.string.download_failed)
                }
                DownloadStatus.COMPLETED -> Unit
            }
        }
    }

    // ---- Swipe down on the Now playing bar to shrink the player back to the mini pill ----

    private fun setupSwipeToMinimize(handle: View, root: View) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val dismissThreshold = dp(110)
        var downY = 0f
        var downAt = 0L
        var dragging = false
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    downAt = event.eventTime
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (!dragging && dy > touchSlop) dragging = true
                    if (dragging) {
                        val progress = (dy / (root.height.coerceAtLeast(1) * 0.45f)).coerceIn(0f, 1f)
                        root.pivotX = root.width / 2f
                        root.pivotY = root.height.toFloat()
                        val scale = 1f - 0.42f * progress
                        root.scaleX = scale
                        root.scaleY = scale
                        root.alpha = 1f - 0.3f * progress
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val up = event.actionMasked == MotionEvent.ACTION_UP
                    val dy = if (up) event.rawY - downY else 0f
                    val elapsed = (event.eventTime - downAt).coerceAtLeast(1L) / 1000f
                    val velocity = dy / elapsed
                    if (dragging && up && (dy > dismissThreshold || (dy > dp(48) && velocity > 900f))) {
                        root.animate()
                            .scaleX(0.56f)
                            .scaleY(0.56f)
                            .alpha(0f)
                            .setDuration(160)
                            .withEndAction {
                                finish()
                            }
                            .start()
                    } else if (dragging) {
                        root.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180).start()
                    }
                    dragging = false
                    true
                }
                else -> false
            }
        }
    }

    private fun resetRootTransform(root: View) {
        root.scaleX = 1f
        root.scaleY = 1f
        root.alpha = 1f
        root.translationY = 0f
    }

    companion object {
        private const val MAX_AUTO_REFRESH_ATTEMPTS = 2
        private const val KEY_FULLSCREEN = "player_fullscreen"
        const val EXTRA_VIDEO_URL = "videoUrl"
        const val EXTRA_VIDEO_ID = "videoId"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_CHANNEL_AVATAR = "channelAvatarUrl"
        const val EXTRA_CHANNEL_SUBSCRIBER_TEXT = "channelSubscriberText"
        const val EXTRA_CHANNEL_SUBSCRIBER_COUNT = "channelSubscriberCount"
        const val EXTRA_THUMBNAIL = "thumbnailUrl"
        const val EXTRA_DOWNLOAD_ID = "downloadId"
        const val EXTRA_ATTACH_CURRENT = "attachCurrent"
        private const val KEY_HANDLED_TOKEN = "handled_request_token"

        fun start(
            context: Context,
            url: String,
            videoId: String = "",
            title: String = "",
            channel: String? = null,
            thumbnailUrl: String? = null,
            channelAvatarUrl: String? = null,
            channelSubscriberText: String? = null,
            channelSubscriberCount: Long? = null
        ) {
            val intent = Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_VIDEO_URL, url)
                putExtra(EXTRA_VIDEO_ID, videoId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_CHANNEL, channel)
                putExtra(EXTRA_THUMBNAIL, thumbnailUrl)
                putExtra(EXTRA_CHANNEL_AVATAR, channelAvatarUrl)
                putExtra(EXTRA_CHANNEL_SUBSCRIBER_TEXT, channelSubscriberText)
                putExtra(EXTRA_CHANNEL_SUBSCRIBER_COUNT, channelSubscriberCount)
            }
            context.startActivity(intent)
        }

        fun startOffline(context: Context, downloadId: String) {
            val intent = Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            }
            context.startActivity(intent)
        }

        fun startAttach(context: Context) {
            val intent = Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_ATTACH_CURRENT, true)
            }
            context.startActivity(intent)
        }
    }
}
