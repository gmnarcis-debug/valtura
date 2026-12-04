package com.example.feature.home

import android.graphics.BitmapFactory
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.AudioFile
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.example.core.common.PersianFormatter
import com.example.data.storage.VaultEncryptedVideoDataSource
import com.example.domain.model.ItemIntegrityReport
import com.example.domain.model.VaultFolder
import com.example.domain.model.VaultItemSummary
import com.example.domain.model.VaultMediaMetadataKeys
import com.example.feature.common.SecureDialogWindowFlagEffect
import com.example.feature.common.VaultBadgePill
import com.example.ui.theme.VaultTheme
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun SecureAudioPlayerDialog(
    state: OpenedAudioPlayerState,
    coverBitmapBytes: ByteArray?,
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

    val metadataDurationMs = remember(state.summary) {
        state.summary.metadata.extraAttributes[VaultMediaMetadataKeys.DURATION_MS]
            ?.toLongOrNull() ?: 0L
    }
    var isPlaying by remember(lease) { mutableStateOf(false) }
    var currentPosMs by remember(lease) { mutableLongStateOf(0L) }
    var durationMs by remember(lease) { mutableLongStateOf(metadataDurationMs) }
    var playbackError by remember(lease) { mutableStateOf<String?>(null) }
    var isScrubbing by remember(lease) { mutableStateOf(false) }
    var scrubPosMs by remember(lease) { mutableLongStateOf(0L) }
    var showMetadataEditor by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val coverImage = remember(coverBitmapBytes) {
        coverBitmapBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }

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
                playbackError = "خطا در پخش جریانی فایل صوتی؛ فرمت یا اصالت داده ممکن است معتبر نباشد."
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

    DisposableEffect(view, isPlaying) {
        val prevKeep = view.keepScreenOn
        if (isPlaying) {
            view.keepScreenOn = true
        }
        onDispose {
            view.keepScreenOn = prevKeep
        }
    }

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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        SecureDialogWindowFlagEffect()
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("dialog_secure_audio_player"),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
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
                                .testTag("audio_player_close_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "بستن پخش‌کننده صوت")
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = state.summary.metadata.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = PersianFormatter.toPersianDigits(
                                    "پخش مستقیم رمزنگاری‌شده • ${PersianFormatter.formatByteSize(state.summary.metadata.contentSizeBytes)}"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        VaultBadgePill(
                            text = if (isPlaying) "در حال پخش" else "پخش امن",
                            icon = Icons.Filled.Lock,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // Center Emblem & Artwork Studio
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.09f),
                                    MaterialTheme.colorScheme.background
                                )
                            )
                        )
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(32.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.5.dp,
                                if (isPlaying) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            shadowElevation = if (VaultTheme.extra.isDark) 0.dp else 4.dp,
                            modifier = Modifier.size(184.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                if (coverImage != null) {
                                    Image(
                                        bitmap = coverImage,
                                        contentDescription = state.summary.metadata.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(32.dp))
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(92.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.AudioFile,
                                            contentDescription = "فایل صوتی",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(46.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = state.summary.metadata.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        val artist = state.summary.metadata.extraAttributes[VaultMediaMetadataKeys.AUDIO_ARTIST]
                        val subInfo = listOfNotNull(
                            artist,
                            state.summary.metadata.originalFileName
                        ).joinToString(" • ")
                        if (subInfo.isNotEmpty()) {
                            Text(
                                text = subInfo,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        playbackError?.let { msg ->
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.errorContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                // Bottom Studio Console
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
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
                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("audio_timeline_slider")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = PersianFormatter.formatDurationMs(displayPos),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                                        .testTag("audio_replay_10s_button")
                                ) {
                                    Icon(Icons.Filled.Replay10, contentDescription = "۱۰ ثانیه به عقب")
                                }

                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    shadowElevation = 3.dp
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
                                            .size(56.dp)
                                            .minimumInteractiveComponentSize()
                                            .testTag("audio_play_pause_button")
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
                                        .testTag("audio_forward_10s_button")
                                ) {
                                    Icon(Icons.Filled.Forward10, contentDescription = "۱۰ ثانیه به جلو")
                                }
                            }

                            Text(
                                text = PersianFormatter.formatDurationMs(durationMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        integrityReport?.let {
                            IntegrityStatusCard(report = it)
                        }

                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                AudioConsoleActionIcon(
                                    icon = Icons.Filled.Edit,
                                    contentDescription = "ویرایش مشخصات",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    enabled = !isProcessing,
                                    testTag = "audio_player_edit_button",
                                    onClick = { showMetadataEditor = true }
                                )
                                AudioConsoleActionIcon(
                                    icon = Icons.Filled.VerifiedUser,
                                    contentDescription = "بررسی اصالت",
                                    tint = MaterialTheme.colorScheme.primary,
                                    enabled = !isProcessing,
                                    testTag = "audio_player_verify_button",
                                    onClick = onVerifyIntegrity
                                )
                                AudioConsoleActionIcon(
                                    icon = Icons.Filled.Download,
                                    contentDescription = "خروجی امن",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    enabled = !isProcessing,
                                    testTag = "audio_player_export_button",
                                    onClick = { onRequestExport(state.summary) }
                                )
                                AudioConsoleActionIcon(
                                    icon = Icons.Filled.Share,
                                    contentDescription = "اشتراک‌گذاری موقت",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    enabled = !isProcessing,
                                    testTag = "audio_player_share_button",
                                    onClick = { onRequestShare(state.summary) }
                                )
                                AudioConsoleActionIcon(
                                    icon = Icons.Filled.Delete,
                                    contentDescription = "حذف صوت",
                                    tint = MaterialTheme.colorScheme.error,
                                    enabled = !isProcessing,
                                    testTag = "audio_player_delete_button",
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
            title = { Text("حذف فایل صوتی از گاوصندوق", style = MaterialTheme.typography.titleLarge) },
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

@Composable
private fun AudioConsoleActionIcon(
    icon: ImageVector,
    contentDescription: String,
    tint: androidx.compose.ui.graphics.Color,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.38f)
        )
    }
}
