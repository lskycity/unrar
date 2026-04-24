package com.lskycity.unrar

import android.media.MediaPlayer
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerBottomSheet(
    file: File,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var player by remember(file.absolutePath) { mutableStateOf<MediaPlayer?>(null) }
    var isPrepared by remember(file.absolutePath) { mutableStateOf(false) }
    var isPlaying by remember(file.absolutePath) { mutableStateOf(false) }
    var durationMs by remember(file.absolutePath) { mutableIntStateOf(0) }
    var positionMs by remember(file.absolutePath) { mutableIntStateOf(0) }

    DisposableEffect(file.absolutePath) {
        val mediaPlayer = MediaPlayer()
        val prepared = runCatching {
            mediaPlayer.setDataSource(file.absolutePath)
            mediaPlayer.setOnPreparedListener {
                isPrepared = true
                durationMs = it.duration.coerceAtLeast(0)
                it.start()
                isPlaying = true
            }
            mediaPlayer.setOnCompletionListener {
                isPlaying = false
                positionMs = durationMs
            }
            mediaPlayer.prepareAsync()
            true
        }.getOrElse {
            Toast.makeText(context, "Unable to play this audio file.", Toast.LENGTH_LONG).show()
            false
        }
        if (prepared) {
            player = mediaPlayer
        } else {
            mediaPlayer.release()
        }

        onDispose {
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
        }
    }

    LaunchedEffect(player, isPlaying) {
        val mediaPlayer = player ?: return@LaunchedEffect
        while (isPlaying) {
            if (!mediaPlayer.isPlaying) {
                isPlaying = false
                break
            }
            positionMs = mediaPlayer.currentPosition.coerceAtLeast(0)
            delay(300)
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            isPlaying = false
            runCatching { player?.pause() }
            onDismiss()
        },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text = file.name.ifBlank { "Audio Player" })
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Button(
                    enabled = isPrepared,
                    onClick = {
                        val mediaPlayer = player ?: return@Button
                        if (mediaPlayer.isPlaying) {
                            mediaPlayer.pause()
                            isPlaying = false
                        } else {
                            mediaPlayer.start()
                            isPlaying = true
                        }
                    }
                ) {
                    Text(if (isPlaying) "Pause" else "Play")
                }
                TextButton(
                    onClick = {
                        isPlaying = false
                        runCatching { player?.pause() }
                        openFileWithExternalApp(context, file)
                    }
                ) {
                    Text("Open with")
                }
            }

            val progress = if (durationMs > 0) {
                positionMs.toFloat() / durationMs.toFloat()
            } else {
                0f
            }.coerceIn(0f, 1f)

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatPlaybackTime(positionMs))
                Text(formatPlaybackTime(durationMs))
            }
        }
    }
}

private fun formatPlaybackTime(millis: Int): String {
    val totalSeconds = (millis.coerceAtLeast(0) / 1000)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}
