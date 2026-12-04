package com.example.feature.home

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.example.core.common.PersianFormatter
import com.example.data.storage.VaultEncryptedVideoDataSource
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemSummary
import com.example.feature.common.SecureDialogWindowFlagEffect
import com.example.feature.common.VaultBadgePill
import com.example.ui.theme.VaultSoftGray
import com.example.ui.theme.VaultTextWhite
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun SecureVideoPlayerDialog(
    state: OpenedVideoViewerState,
    integrityReport: ItemIntegrityReport?,
    folders: List<VaultFolder>,
    isProcessing: Boolean,
    onDismiss: () -> Unit,
    onUpdateMetadata: (title: String, description: String, folderId: String?) -> Unit,
    onVerifyIntegrity: () -> Unit,
    onRequestExport: (VaultItemSummary) -> Unit,
    onRequestShare: (VaultItemSummary) -> Unit,
    onDeleteItem: (String) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lease = state.lease

    var isPlaying by remember(lease) { mutableStateOf(false) }
    var currentPosMs by remember(lease) { mutableLongStateOf(0L) }
    var durationMs by remember(lease) { mutableLongStateOf(0L) }
    var playbackError by remember(lease) { mutableStateOf<String?>(null) }
    var isScrubbing by remember(lease) { mutableStateOf(false) }
    var scrubPosMs by remember(lease) { mutableLongStateOf(0L) }
    var showMetadataEditor by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val exoPlayer = remember(lease) {
        val dataSourceFactory = VaultEncryptedVideoDataSource.Factory(lease)
        val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory)
            .createMediaSource(
                MediaItem.fromUri(VaultEncryptedVideoDataSource.buildItemUri(state.summary.itemId))
            )
        ExoPlayer.Builder(context).build().apply {
            setMediaSource(mediaSource)
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer, lease) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val d = exoPlayer.duration
                if (d > 0L) durationMs = d
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = "خطا در پخش جریانی ویدئو؛ امکان ناسازگاری کانتینر یا نقص اصالت داده وجود دارد."
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            runCatching { exoPlayer.stop() }
            runCatching { exoPlayer.clearMediaItems() }
            runCatching { exoPlayer.release() }
            lease.invalidate()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                runCatching { exoPlayer.pause() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Keep screen awake during playback
    DisposableEffect(view, isPlaying) {
        val prevKeep = view.keepScreenOn
        if (isPlaying) {
            view.keepScreenOn = true
        }
        onDispose {
            view.keepScreenOn = prevKeep
        }
    }

    // Poll player position and enforce lease liveness
    LaunchedEffect(exoPlayer, lease) {
        while (true) {
            if (!lease.isActive()) {
                runCatching {
                    exoPlayer.playWhenReady = false
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                }
                onDismiss()
                break
            }
            if (!isScrubbing) {
                currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            }
            val dur = exoPlayer.duration
            if (dur > 0L) durationMs = dur
            delay(250L)
        }
    }

    val theaterBg = VaultTheme.extra.mediaTheaterBg
    val theaterSurface = VaultTheme.extra.mediaTheaterSurface

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        SecureDialogWindowFlagEffect()
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(theaterBg)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("dialog_secure_video_player"),
            color = theaterBg
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Sleek Theater Header
                Surface(
                    color = theaterSurface.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, VaultTextWhite.copy(alpha = 0.08f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("video_player_close_button")
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "بستن پخش‌کننده ویدئو",
                                tint = VaultTextWhite
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = state.summary.metadata.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = VaultTextWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = PersianFormatter.toPersianDigits(
                                    "پخش جریانی رمزنگاری‌شده در لحظه • ${PersianFormatter.formatByteSize(state.summary.metadata.contentSizeBytes)}"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = VaultSoftGray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        VaultBadgePill(
                            text = "جریان امن",
                            icon = Icons.Filled.Lock,
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // Video Surface
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                player = exoPlayer
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                        },
                        update = { pv ->
                            if (pv.player !== exoPlayer) {
                                pv.player = exoPlayer
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("video_player_surface")
                    )

                    playbackError?.let { msg ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.94f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                            modifier = Modifier.padding(20.dp)
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }

                // Custom Theater Controls & Item Actions
                Surface(
                    color = theaterSurface.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    border = BorderStroke(1.dp, VaultTextWhite.copy(alpha = 0.08f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val effectiveMax = durationMs.coerceAtLeast(1L)
                        val displayPos = if (isScrubbing) scrubPosMs else currentPosMs.coerceAtMost(effectiveMax)
                        val canControlPlayback = lease.isActive() && playbackError == null

                        Slider(
                            value = displayPos.toFloat(),
                            onValueChange = {
                                if (canControlPlayback) {
                                    isScrubbing = true
                                    scrubPosMs = it.toLong()
                                }
                            },
                            onValueChangeFinished = {
                                if (canControlPlayback) {
                                    exoPlayer.seekTo(scrubPosMs)
                                    currentPosMs = scrubPosMs
                                }
                                isScrubbing = false
                            },
                            valueRange = 0f..effectiveMax.toFloat(),
                            enabled = canControlPlayback && durationMs > 0L,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = VaultTextWhite.copy(alpha = 0.16f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("video_timeline_slider")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = PersianFormatter.formatDurationMs(displayPos),
                                style = MaterialTheme.typography.labelMedium,
                                color = VaultSoftGray
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        if (!canControlPlayback) return@IconButton
                                        val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                        exoPlayer.seekTo(target)
                                    },
                                    enabled = canControlPlayback,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("video_replay_10s_button")
                                ) {
                                    Icon(
                                        Icons.Filled.Replay10,
                                        contentDescription = "۱۰ ثانیه به عقب",
                                        tint = VaultTextWhite
                                    )
                                }

                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    shadowElevation = 4.dp
                                ) {
                                    IconButton(
                                        onClick = {
                                            if (!canControlPlayback) return@IconButton
                                            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                                exoPlayer.seekTo(0L)
                                                exoPlayer.playWhenReady = true
                                            } else if (exoPlayer.isPlaying) {
                                                exoPlayer.pause()
                                            } else {
                                                exoPlayer.play()
                                            }
                                        },
                                        enabled = canControlPlayback,
                                        modifier = Modifier
                                            .size(54.dp)
                                            .minimumInteractiveComponentSize()
                                            .testTag("video_play_pause_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                            contentDescription = if (isPlaying) "توقف" else "پخش",
                                            tint = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        if (!canControlPlayback) return@IconButton
                                        val target = (exoPlayer.currentPosition + 10_000L)
                                            .let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
                                        exoPlayer.seekTo(target)
                                    },
                                    enabled = canControlPlayback,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("video_forward_10s_button")
                                ) {
                                    Icon(
                                        Icons.Filled.Forward10,
                                        contentDescription = "۱۰ ثانیه به جلو",
                                        tint = VaultTextWhite
                                    )
                                }
                            }

                            Text(
                                text = PersianFormatter.formatDurationMs(durationMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = VaultSoftGray
                            )
                        }

                        integrityReport?.let {
                            IntegrityStatusCard(report = it)
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = theaterBg.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, VaultTextWhite.copy(alpha = 0.07f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                TheaterActionIcon(
                                    icon = Icons.Filled.Edit,
                                    contentDescription = "ویرایش مشخصات",
                                    tint = VaultTextWhite,
                                    enabled = !isProcessing,
                                    onClick = { showMetadataEditor = true }
                                )
                                TheaterActionIcon(
                                    icon = Icons.Filled.VerifiedUser,
                                    contentDescription = "بررسی اصالت",
                                    tint = MaterialTheme.colorScheme.primary,
                                    enabled = !isProcessing,
                                    onClick = onVerifyIntegrity
                                )
                                TheaterActionIcon(
                                    icon = Icons.Filled.Download,
                                    contentDescription = "خروجی امن",
                                    tint = VaultTextWhite,
                                    enabled = !isProcessing,
                                    onClick = { onRequestExport(state.summary) }
                                )
                                TheaterActionIcon(
                                    icon = Icons.Filled.Share,
                                    contentDescription = "اشتراک‌گذاری موقت",
                                    tint = VaultTextWhite,
                                    enabled = !isProcessing,
                                    onClick = { onRequestShare(state.summary) }
                                )
                                TheaterActionIcon(
                                    icon = Icons.Filled.Delete,
                                    contentDescription = "حذف ویدئو",
                                    tint = MaterialTheme.colorScheme.error,
                                    enabled = !isProcessing,
                                    onClick = { showDeleteConfirm = true }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMetadataEditor) {
        MediaMetadataEditorDialog(
            summary = state.summary,
            folders = folders,
            isProcessing = isProcessing,
            onDismiss = { showMetadataEditor = false },
            onConfirm = { title, desc, folderId ->
                showMetadataEditor = false
                onUpdateMetadata(title, desc, folderId)
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            title = { Text("حذف ویدئو از گاوصندوق", style = MaterialTheme.typography.titleLarge) },
            text = {
                SecureDialogWindowFlagEffect()
                Text(
                    "آیا از حذف دائمی «${state.summary.metadata.title}» اطمینان دارید؟",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteItem(state.summary.itemId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("حذف دائمی")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirm = false },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("انصراف")
                }
            }
        )
    }
}
