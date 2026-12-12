package com.instalogger.app.ui.components

import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.TimeUnit

private val SharedStreamingHttpClient: OkHttpClient by lazy {
    com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.MEDIA_DOWNLOAD,
        connectTimeoutSeconds = 12,
        readTimeoutSeconds = 25,
        followRedirects = true
    ).build()
}

/**
 * Fast-start progressive video player backed by Media3 ExoPlayer + OkHttpDataSource.
 * - Starts playback as soon as ~500ms of media is buffered over slow networks.
 * - Renders inline Compose controls strictly within the video viewport so controls
 *   never overlap external captions or action bars.
 * - Handles playback failures inline with optional stream URL refresh (never triggers
 *   the legacy platform VideoView error dialog).
 */
@OptIn(UnstableApi::class)
@Composable
fun StreamingVideoPlayer(
    mediaUri: Uri,
    modifier: Modifier = Modifier,
    showControls: Boolean = true,
    loopPlayback: Boolean = true,
    externalPaused: Boolean = false,
    onDurationReady: ((Long) -> Unit)? = null,
    onProgressFraction: ((Float) -> Unit)? = null,
    onCompleted: (() -> Unit)? = null,
    onFirstFrameRendered: (() -> Unit)? = null,
    onRequestFreshUrl: (suspend () -> Uri?)? = null,
    allowSessionCookie: Boolean = true
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val app = context.applicationContext as? InstaLoggerApp

    var activeUri by remember(mediaUri) { mutableStateOf(mediaUri) }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(false) }
    var hasRenderedFirstFrame by remember(mediaUri) { mutableStateOf(false) }
    var playbackError by remember(mediaUri) { mutableStateOf<String?>(null) }
    var attemptedUrlRefresh by remember(mediaUri) { mutableStateOf(false) }
    var retryCounter by remember(mediaUri) { mutableIntStateOf(0) }

    var durationMs by remember(mediaUri) { mutableLongStateOf(0L) }
    var positionMs by remember(mediaUri) { mutableLongStateOf(0L) }
    var bufferedFraction by remember(mediaUri) { mutableFloatStateOf(0f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }

    val latestOnDuration by rememberUpdatedState(onDurationReady)
    val latestOnProgress by rememberUpdatedState(onProgressFraction)
    val latestOnCompleted by rememberUpdatedState(onCompleted)
    val latestOnFirstFrame by rememberUpdatedState(onFirstFrameRendered)
    val latestOnRefreshUrl by rememberUpdatedState(onRequestFreshUrl)

    val cookieHeader = remember(activeUri, allowSessionCookie) {
        if (!allowSessionCookie) {
            ""
        } else {
            val scheme = activeUri.scheme?.lowercase(Locale.US)
            val host = activeUri.host?.lowercase(Locale.US).orEmpty()
            val isInstagramHost = host == "instagram.com" ||
                host.endsWith(".instagram.com") ||
                host == "cdninstagram.com" ||
                host.endsWith(".cdninstagram.com")
            if (scheme == "https" && isInstagramHost) {
                runCatching { app?.sessionManager?.getCookieString() }.getOrNull().orEmpty()
            } else {
                ""
            }
        }
    }

    val exoPlayer = remember(context) {
        val headers = mutableMapOf(
            "Referer" to "https://www.instagram.com/",
            "Origin" to "https://www.instagram.com"
        )
        val okHttpFactory = OkHttpDataSource.Factory(SharedStreamingHttpClient)
            .setUserAgent(
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .setDefaultRequestProperties(headers)

        val dataSourceFactory = DefaultDataSource.Factory(context, okHttpFactory)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                1_500,
                15_000,
                500,
                1_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .build()
    }

    LaunchedEffect(exoPlayer, activeUri, cookieHeader, loopPlayback, retryCounter) {
        playbackError = null
        isBuffering = true
        val headers = mutableMapOf(
            "Referer" to "https://www.instagram.com/",
            "Origin" to "https://www.instagram.com"
        )
        if (cookieHeader.isNotBlank()) {
            headers["Cookie"] = cookieHeader
        }
        val okHttpFactory = OkHttpDataSource.Factory(SharedStreamingHttpClient)
            .setUserAgent(
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
            .setDefaultRequestProperties(headers)
        val mediaSource = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, okHttpFactory))
            .createMediaSource(MediaItem.fromUri(activeUri))

        exoPlayer.repeatMode = if (loopPlayback) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        exoPlayer.setMediaSource(mediaSource)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = !externalPaused
    }

    LaunchedEffect(exoPlayer, externalPaused) {
        if (externalPaused) {
            exoPlayer.pause()
        } else if (playbackError == null && exoPlayer.playbackState != Player.STATE_ENDED) {
            exoPlayer.play()
        }
    }

    LaunchedEffect(exoPlayer, isMuted) {
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    // Attempt one automatic silent URL refresh on stream error before surfacing inline retry UI
    LaunchedEffect(playbackError, attemptedUrlRefresh) {
        val err = playbackError ?: return@LaunchedEffect
        val refresher = latestOnRefreshUrl
        if (!attemptedUrlRefresh && refresher != null && err.isNotBlank()) {
            attemptedUrlRefresh = true
            isBuffering = true
            val refreshed = runCatching { refresher() }.getOrNull()
            if (refreshed != null && refreshed.toString().isNotBlank()) {
                activeUri = refreshed
                playbackError = null
                retryCounter++
            } else {
                isBuffering = false
            }
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    val dur = exoPlayer.duration
                    if (dur > 0L) {
                        durationMs = dur
                        latestOnDuration?.invoke(dur)
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    latestOnCompleted?.invoke()
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
                isBuffering = false
                latestOnFirstFrame?.invoke()
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                isPlaying = false
                playbackError = error.errorCodeName
            }
        }
        exoPlayer.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> exoPlayer.pause()
                Lifecycle.Event.ON_RESUME -> {
                    if (!externalPaused && playbackError == null) {
                        exoPlayer.play()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Poll playback position smoothly for seekbar and story progress callbacks
    LaunchedEffect(exoPlayer, isScrubbing) {
        while (true) {
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            if (dur > 0L) {
                durationMs = dur
                val cur = exoPlayer.currentPosition.coerceIn(0L, dur)
                if (!isScrubbing) {
                    positionMs = cur
                }
                val buf = exoPlayer.bufferedPosition.coerceIn(0L, dur)
                bufferedFraction = buf.toFloat() / dur.toFloat()
                latestOnProgress?.invoke(cur.toFloat() / dur.toFloat())
            }
            delay(80L)
        }
    }

    // Auto-hide interactive controls while playing
    LaunchedEffect(showControls, controlsVisible, isPlaying, isScrubbing) {
        if (showControls && controlsVisible && isPlaying && !isScrubbing) {
            delay(3_200L)
            controlsVisible = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(
                if (showControls) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        controlsVisible = !controlsVisible
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                    keepScreenOn = true
                    player = exoPlayer
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (isBuffering && playbackError == null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.56f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = AccentBlue,
                        strokeWidth = 2.2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    if (!hasRenderedFirstFrame && showControls) {
                        Text(
                            text = stringResource(R.string.video_player_buffering),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.9f),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        if (playbackError != null) {
            Surface(
                modifier = Modifier.padding(horizontal = 28.dp),
                shape = ShapeTokens.LargeShape,
                color = Color(0xFF161A22).copy(alpha = 0.94f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.82f),
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = stringResource(R.string.video_player_error_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    FilledTonalButton(
                        onClick = {
                            attemptedUrlRefresh = false
                            playbackError = null
                            isBuffering = true
                            retryCounter++
                        },
                        shape = ShapeTokens.PillShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = AccentBlue,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.testTag("video_retry_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.video_player_retry),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (showControls && playbackError == null) {
            AnimatedVisibility(
                visible = controlsVisible || !isPlaying,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f))
                            .clickable {
                                if (exoPlayer.isPlaying) {
                                    exoPlayer.pause()
                                } else {
                                    if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                        exoPlayer.seekTo(0L)
                                    }
                                    exoPlayer.play()
                                }
                                controlsVisible = true
                            }
                            .testTag("video_play_pause_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(
                                if (isPlaying) R.string.video_player_pause else R.string.video_player_play
                            ),
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                                )
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        val effectiveDuration = durationMs.coerceAtLeast(1L)
                        val displayPos = if (isScrubbing) scrubPositionMs else positionMs
                        val progressFraction = (displayPos.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(26.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            LinearProgressIndicator(
                                progress = { bufferedFraction.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp)
                                    .height(3.dp)
                                    .clip(CircleShape),
                                color = Color.White.copy(alpha = 0.38f),
                                trackColor = Color.White.copy(alpha = 0.16f)
                            )

                            Slider(
                                value = progressFraction,
                                onValueChange = { frac ->
                                    isScrubbing = true
                                    scrubPositionMs = (frac * effectiveDuration).toLong()
                                    controlsVisible = true
                                },
                                onValueChangeFinished = {
                                    exoPlayer.seekTo(scrubPositionMs)
                                    positionMs = scrubPositionMs
                                    isScrubbing = false
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = AccentBlue,
                                    inactiveTrackColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("video_seek_slider")
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${formatVideoMillis(displayPos)} / ${formatVideoMillis(durationMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )

                            IconButton(
                                onClick = {
                                    isMuted = !isMuted
                                    controlsVisible = true
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("video_mute_button")
                            ) {
                                Icon(
                                    imageVector = if (isMuted) {
                                        com.instalogger.app.ui.icons.InstagramIcons.AudioOff
                                    } else {
                                        com.instalogger.app.ui.icons.InstagramIcons.AudioOn
                                    },
                                    contentDescription = stringResource(
                                        if (isMuted) R.string.video_player_unmute else R.string.video_player_mute
                                    ),
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatVideoMillis(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}
