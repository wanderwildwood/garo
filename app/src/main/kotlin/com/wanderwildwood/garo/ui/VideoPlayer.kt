package com.wanderwildwood.garo.ui

import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.text.TextMMD
import com.wanderwildwood.garo.R
import com.wanderwildwood.garo.media.Clock
import kotlinx.coroutines.delay

/**
 * A video, played here rather than handed to another app.
 *
 * Android's own VideoView, which needs no library and plays whatever the phone can. Below it,
 * one bar: back ten seconds, play or pause, on ten seconds, and where it is. The clock moves
 * once a second while playing — the picture above it is repainting anyway — and stands still
 * when paused, so a paused video costs the panel nothing.
 */
@Composable
fun VideoPlayer(uri: Uri, onClose: () -> Unit, headers: Map<String, String>? = null) {
    BackHandler(onBack = onClose)
    var view by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableIntStateOf(0) }
    var length by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    // The picture's own shape, once the player knows it. Without it the view took the full width
    // and was cut short in height, and VideoView, told only that its height may not exceed what
    // is left, shortens the picture without narrowing it: an upright video played squashed.
    var aspect by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(playing) {
        // The end is said by the completion listener. Asking the view whether it is playing here
        // would ask in the instant after start(), when it does not yet say so, and stop the clock.
        while (playing) {
            view?.let { position = it.currentPosition }
            delay(1_000)
        }
        view?.let { position = it.currentPosition }
    }
    DisposableEffect(Unit) { onDispose { view?.stopPlayback() } }
    // The volume keys turn the video's sound while it is open. Left to itself the phone takes
    // them for the ringer whenever it does not see this sound as playing, which on the Kompakt
    // was all the time.
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        val before = activity?.volumeControlStream
        activity?.volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        onDispose { if (before != null) activity?.volumeControlStream = before }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { context ->
                    VideoView(context).apply {
                        setOnPreparedListener { player ->
                            // The size the player reports is the one it shows: turned as the
                            // video asks to be turned, and with its pixels' own shape.
                            aspect = videoAspect(player.videoWidth, player.videoHeight)
                            length = duration
                            start()
                            playing = true
                        }
                        setOnCompletionListener {
                            playing = false
                            position = length
                        }
                        setOnErrorListener { _, _, _ ->
                            failed = true
                            playing = false
                            true
                        }
                        // A video on a server: its sign-in goes with every request, in the headers.
                        if (headers != null) setVideoURI(uri, headers) else setVideoURI(uri)
                        view = this
                    }
                },
                modifier = aspect?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxWidth(),
            )
            if (failed) Explain(text = stringResource(R.string.video_failed))
        }

        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            TextMMD(
                text = "${Clock.format(position.toLong())} / ${Clock.format(length.toLong())}",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedButtonMMD(onClick = onClose, modifier = Modifier.height(48.dp)) {
                    TextMMD(text = stringResource(R.string.video_close), style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButtonMMD(
                    onClick = { view?.let { it.seekTo((it.currentPosition - 10_000).coerceAtLeast(0)); position = it.currentPosition } },
                    modifier = Modifier.height(48.dp),
                ) { TextMMD(text = stringResource(R.string.video_back_ten), style = MaterialTheme.typography.bodySmall) }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        .clickable {
                            view?.let {
                                if (it.isPlaying) {
                                    it.pause()
                                    playing = false
                                } else {
                                    if (position >= length && length > 0) it.seekTo(0)
                                    it.start()
                                    playing = true
                                }
                            }
                        },
                ) {
                    Icon(
                        if (playing) Icons.Pause else Icons.Play,
                        stringResource(if (playing) R.string.video_cd_pause else R.string.video_cd_play),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(28.dp),
                    )
                }
                OutlinedButtonMMD(
                    onClick = { view?.let { it.seekTo((it.currentPosition + 10_000).coerceAtMost(it.duration)); position = it.currentPosition } },
                    modifier = Modifier.height(48.dp),
                ) { TextMMD(text = stringResource(R.string.video_on_ten), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/** Width over height, or null while the player does not yet know the picture's size. */
internal fun videoAspect(width: Int, height: Int): Float? =
    if (width > 0 && height > 0) width.toFloat() / height else null

/** The activity under a Compose context, through any wrappers. */
private fun android.content.Context.findActivity(): android.app.Activity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}
