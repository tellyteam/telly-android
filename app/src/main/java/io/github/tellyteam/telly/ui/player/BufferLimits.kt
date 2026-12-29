package io.github.tellyteam.telly.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl

/**
 * How much video is held in memory. ExoPlayer's own limit is about 138 MB, most of the 192 MB a
 * Fire TV Stick allows a whole app, so a high-bitrate film could run telly out of memory by itself.
 * It still buffers 50 seconds ahead where that fits: these limits only bite above about 5 Mbps.
 */
@OptIn(UnstableApi::class)
object BufferLimits {
    /** About ten seconds of a 25 Mbps 4K film. */
    const val PLAYER_BYTES = 32 * 1024 * 1024
    const val PREVIEW_BYTES = 8 * 1024 * 1024

    fun player(): DefaultLoadControl = DefaultLoadControl.Builder().setTargetBufferBytes(PLAYER_BYTES).build()

    /** Live TV's small preview: a few seconds only. */
    fun preview(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(2_000, 8_000, 1_000, 1_000)
        .setTargetBufferBytes(PREVIEW_BYTES)
        .build()
}
