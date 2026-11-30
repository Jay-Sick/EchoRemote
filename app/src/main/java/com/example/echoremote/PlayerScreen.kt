package com.example.echoremote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Date
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    media: MediaConnector,
    volume: VolumeState,
    darkMode: Boolean,
    onDarkModeChange: (Boolean) -> Unit,
    showArt: Boolean,
    onShowArtChange: (Boolean) -> Unit,
    brightness: Float,
    usingSystemBrightness: Boolean,
    onBrightnessChange: (Float) -> Unit,
    onUseSystemBrightness: () -> Unit,
    launchOnBoot: Boolean,
    onChooseHome: () -> Unit,
    onOpenOtherApps: () -> Unit,
    onGrantAccess: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dim = colors.onSurfaceVariant
    var showSettings by remember { mutableStateOf(false) }

    // With album art hidden, everything is centered and drawn larger.
    val big = !showArt
    val skipButton = if (big) 100.dp else 80.dp
    val skipIcon = if (big) 76.dp else 60.dp
    val playButton = if (big) 100.dp else 76.dp
    val playIcon = if (big) 60.dp else 44.dp
    val buttonGap = if (big) 48.dp else 28.dp
    val volButton = if (big) 60.dp else 52.dp
    val volIcon = if (big) 38.dp else 32.dp

    // Ticks twice a second so the clock and the song position stay current.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            now = SystemClock.elapsedRealtime()
        }
    }

    val meta = media.metadata
    val state = media.playbackState
    val connected = media.controller != null

    val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
        ?: if (connected) "Nothing playing" else "No phone connected"
    val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
        ?: if (connected) "Start music on your phone" else "Pair your phone with this Echo over Bluetooth, then play music"
    val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()

    // Album art can arrive as a bitmap or as a link to an image; try both.
    val bitmapArt: Bitmap? = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
        ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    val artUri: String? = listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
        MediaMetadata.METADATA_KEY_ART_URI,
        MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
    ).firstNotNullOfOrNull { key -> meta?.getString(key)?.takeIf { it.isNotBlank() } }
    val uriArt by produceState<Bitmap?>(initialValue = null, artUri) {
        value = if (artUri == null) null else withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(artUri))
                    ?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }
    // Fallback: look the cover up online by song + artist.
    val titleKey = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
    val artistKey = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
    val onlineArt by produceState<ArtworkLookup.Result?>(initialValue = null, titleKey, artistKey, showArt) {
        value = null
        if (showArt && titleKey != null && bitmapArt == null && artUri == null) {
            value = withContext(Dispatchers.IO) { ArtworkLookup.find(titleKey, artistKey) }
        }
    }
    val art = bitmapArt ?: uriArt ?: onlineArt?.bitmap
    val artSource: String? = when {
        bitmapArt != null || uriArt != null -> "Bluetooth"
        else -> onlineArt?.source
    }

    val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
    val position = currentPosition(state, now).coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)

    // `now` is read above, so this refreshes with the ticker.
    val clock = android.text.format.DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis()))

    // Surface sets the default text/icon color for the whole screen from the theme.
    Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {

                if (showArt) {
                    // Album art
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        if (art != null) {
                            Image(
                                bitmap = art.asImageBitmap(),
                                contentDescription = "Album art",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            // Where the cover came from, bottom-left corner
                            if (artSource != null) {
                                Text(
                                    artSource,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(8.dp)
                                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        } else {
                            Icon(
                                painterResource(R.drawable.ic_music_note),
                                contentDescription = null,
                                tint = dim,
                                modifier = Modifier.size(96.dp)
                            )
                        }
                    }

                    Spacer(Modifier.width(24.dp))
                }

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = if (big) Alignment.CenterHorizontally else Alignment.Start
                ) {
                    // Header: source, clock, settings
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = sourceLabel(media),
                            color = dim,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f)
                        )
                        if (!connected && !media.hasNotificationAccess) {
                            TextButton(onClick = onGrantAccess) { Text("Not detecting music?") }
                        }
                        Text(clock, style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { showSettings = true }, modifier = Modifier.size(44.dp)) {
                            Icon(painterResource(R.drawable.ic_settings), "Settings", Modifier.size(24.dp), tint = dim)
                        }
                    }

                    // Song info
                    Column(
                        horizontalAlignment = if (big) Alignment.CenterHorizontally else Alignment.Start
                    ) {
                        Text(
                            title,
                            style = if (big) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = if (big) TextAlign.Center else TextAlign.Start,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            artist,
                            color = dim,
                            style = if (big) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                            textAlign = if (big) TextAlign.Center else TextAlign.Start,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (album.isNotBlank()) {
                            Text(
                                album,
                                color = dim,
                                style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Previous / play-pause / next
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = media::previous, enabled = connected, modifier = Modifier.size(skipButton)) {
                            Icon(painterResource(R.drawable.ic_skip_previous), "Previous", Modifier.size(skipIcon))
                        }
                        Spacer(Modifier.width(buttonGap))
                        FilledIconButton(onClick = media::playPause, enabled = connected, modifier = Modifier.size(playButton)) {
                            Icon(
                                painterResource(if (media.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                                if (media.isPlaying) "Pause" else "Play",
                                Modifier.size(playIcon)
                            )
                        }
                        Spacer(Modifier.width(buttonGap))
                        IconButton(onClick = media::next, enabled = connected, modifier = Modifier.size(skipButton)) {
                            Icon(painterResource(R.drawable.ic_skip_next), "Next", Modifier.size(skipIcon))
                        }
                    }

                    // Volume, under the buttons
                    Row(
                        Modifier
                            .fillMaxWidth(if (big) 0.85f else 1f)
                            .padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = volume::down, modifier = Modifier.size(volButton)) {
                            Icon(painterResource(R.drawable.ic_volume_down), "Volume down", Modifier.size(volIcon))
                        }
                        Slider(
                            value = volume.level.toFloat(),
                            onValueChange = { volume.set(it.roundToInt()) },
                            valueRange = 0f..volume.max.toFloat().coerceAtLeast(1f),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                            // Thicker bar than the default
                            track = { sliderState ->
                                SliderDefaults.Track(
                                    sliderState = sliderState,
                                    modifier = Modifier.height(18.dp),
                                    drawStopIndicator = null
                                )
                            }
                        )
                        IconButton(onClick = volume::up, modifier = Modifier.size(volButton)) {
                            Icon(painterResource(R.drawable.ic_volume_up), "Volume up", Modifier.size(volIcon))
                        }
                        Text(
                            "${volume.level}",
                            color = dim,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.width(30.dp)
                        )
                    }
                }
            }

            // Song progress, full width along the bottom (read only)
            Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                LinearProgressIndicator(
                    progress = { if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    trackColor = colors.surfaceVariant,
                    gapSize = 0.dp,
                    drawStopIndicator = {}
                )
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(
                        if (duration > 0) formatTime(position) else "--:--",
                        color = dim,
                        style = MaterialTheme.typography.labelMedium
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (duration > 0) formatTime(duration) else "--:--",
                        color = dim,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }

    if (showSettings) {
        val settingsScroll = rememberScrollState()
        AlertDialog(
            onDismissRequest = { showSettings = false },
            modifier = Modifier.fillMaxWidth(0.85f),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("Settings") },
            text = {
                // Scrolls when the settings don't all fit; the bar on the right shows there's more.
                Column(
                    Modifier
                        .verticalScrollbar(settingsScroll, thumb = colors.primary, track = colors.surfaceVariant)
                        .verticalScroll(settingsScroll)
                        .padding(end = 18.dp)
                ) {
                    // Brightness (applies while Echo Remote is on screen)
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Brightness",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            if (usingSystemBrightness) {
                                Text("System", style = MaterialTheme.typography.bodySmall, color = dim)
                            } else {
                                TextButton(onClick = onUseSystemBrightness) { Text("Use system") }
                            }
                        }
                        Slider(
                            value = brightness,
                            onValueChange = onBrightnessChange,
                            valueRange = 0.02f..1f,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onDarkModeChange(!darkMode) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Dark mode", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Switch(checked = darkMode, onCheckedChange = onDarkModeChange)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onShowArtChange(!showArt) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Show album art", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "When off, song info and controls are centered and larger",
                                style = MaterialTheme.typography.bodySmall,
                                color = dim
                            )
                        }
                        Switch(checked = showArt, onCheckedChange = onShowArtChange)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Launch on startup", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (launchOnBoot) "On: Echo Remote is the home screen, so it opens when the Echo turns on"
                                else "Off: pick Echo Remote as the home app to open it when the Echo turns on",
                                style = MaterialTheme.typography.bodySmall,
                                color = dim
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Button(onClick = { showSettings = false; onChooseHome() }) { Text("Change") }
                    }
                    if (launchOnBoot) {
                        TextButton(onClick = { showSettings = false; onOpenOtherApps() }) {
                            Text("Open other apps")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettings = false }) { Text("Done") }
            }
        )
    }
}

private fun sourceLabel(media: MediaConnector): String {
    val c = media.controller ?: return "Waiting for Bluetooth audio"
    return if (c.packageName == MediaConnector.BT_PACKAGE) "Bluetooth audio" else c.packageName
}

/** PlaybackState only reports position at its last update, so extrapolate while playing. */
private fun currentPosition(state: PlaybackState?, nowElapsed: Long): Long {
    if (state == null || state.position < 0) return 0L
    if (state.state != PlaybackState.STATE_PLAYING) return state.position
    val elapsed = nowElapsed - state.lastPositionUpdateTime
    return state.position + (elapsed * state.playbackSpeed).toLong()
}

private fun formatTime(ms: Long): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
