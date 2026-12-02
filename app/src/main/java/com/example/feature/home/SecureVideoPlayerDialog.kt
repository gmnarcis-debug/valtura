package com.example.feature.home

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Forward10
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
                runCatching { exoPlayer.stop() }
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF06080D))
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("dialog_secure_video_player"),
            color = Color(0xFF06080D)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("video_player_close_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "بستن پخش‌کننده ویدئو")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.summary.metadata.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "پخش جریانی رمزنگاری‌شده در لحظه • ${PersianFormatter.formatByteSize(state.summary.metadata.contentSizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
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
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                            modifier = Modifier.padding(20.dp)
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }

                // Custom Luxury Dark Controls & Item Actions
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val effectiveMax = durationMs.coerceAtLeast(1L)
                        val displayPos = if (isScrubbing) scrubPosMs else currentPosMs.coerceAtMost(effectiveMax)

                        Slider(
                            value = displayPos.toFloat(),
                            onValueChange = {
                                isScrubbing = true
                                scrubPosMs = it.toLong()
                            },
                            onValueChangeFinished = {
                                exoPlayer.seekTo(scrubPosMs)
                                currentPosMs = scrubPosMs
                                isScrubbing = false
                            },
                            valueRange = 0f..effectiveMax.toFloat(),
                            enabled = durationMs > 0L,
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
                                style = MaterialTheme.typography.labelMedium
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                        exoPlayer.seekTo(target)
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("video_replay_10s_button")
                                ) {
                                    Icon(Icons.Filled.Replay10, contentDescription = "۱۰ ثانیه به عقب")
                                }

                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary
                                ) {
                                    IconButton(
                                        onClick = {
                                            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                                exoPlayer.seekTo(0L)
                                                exoPlayer.playWhenReady = true
                                            } else if (exoPlayer.isPlaying) {
                                                exoPlayer.pause()
                                            } else {
                                                exoPlayer.play()
                                            }
                                        },
                                        modifier = Modifier
                                            .size(50.dp)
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
                                        val target = (exoPlayer.currentPosition + 10_000L)
                                            .let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
                                        exoPlayer.seekTo(target)
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("video_forward_10s_button")
                                ) {
                                    Icon(Icons.Filled.Forward10, contentDescription = "۱۰ ثانیه به جلو")
                                }
                            }

                            Text(
                                text = PersianFormatter.formatDurationMs(durationMs),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }

                        integrityReport?.let {
                            IntegrityStatusCard(report = it)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            IconButton(
                                onClick = { showMetadataEditor = true },
                                enabled = !isProcessing,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "ویرایش مشخصات")
                            }
                            IconButton(
                                onClick = onVerifyIntegrity,
                                enabled = !isProcessing,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Filled.VerifiedUser,
                                    contentDescription = "بررسی اصالت",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { onRequestExport(state.summary) },
                                enabled = !isProcessing,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.Download, contentDescription = "خروجی امن")
                            }
                            IconButton(
                                onClick = { onRequestShare(state.summary) },
                                enabled = !isProcessing,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = "اشتراک‌گذاری موقت")
                            }
                            IconButton(
                                onClick = { showDeleteConfirm = true },
                                enabled = !isProcessing,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = "حذف ویدئو",
                                    tint = MaterialTheme.colorScheme.error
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
            title = { Text("حذف ویدئو از گاوصندوق") },
            text = { Text("آیا از حذف دائمی «${state.summary.metadata.title}» اطمینان دارید؟") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteItem(state.summary.itemId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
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
