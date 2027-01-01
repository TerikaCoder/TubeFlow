package com.tubeflow.app.ui.util

import android.widget.ImageView
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import coil3.request.placeholder
import com.tubeflow.app.R

/**
 * Loads a remote thumbnail with Coil 3. A blank URL simply clears the view so recycled
 * rows never show another video's artwork. The placeholder/error drawable uses a neutral
 * theme-colored play icon; the ImageView itself must not carry a tint or it would tint
 * the loaded bitmap as well.
 */
fun ImageView.loadThumbnail(url: String?) {
    if (url.isNullOrBlank()) {
        setImageResource(R.drawable.ic_play_placeholder)
    } else {
        load(url) {
            crossfade(true)
            placeholder(R.drawable.ic_play_placeholder)
            error(R.drawable.ic_play_placeholder)
        }
    }
}

/**
 * Loads a channel avatar with a neutral account placeholder.
 */
fun ImageView.loadAvatar(url: String?) {
    if (url.isNullOrBlank()) {
        setImageResource(R.drawable.ic_account)
    } else {
        load(url) {
            crossfade(true)
            placeholder(R.drawable.ic_account)
            error(R.drawable.ic_account)
        }
    }
}
