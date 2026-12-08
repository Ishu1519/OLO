package com.qux.olo.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qux.olo.data.lyrics.LyricsTrack
import com.qux.olo.ui.LyricFontStyle
import com.qux.olo.ui.OloUiState
import com.qux.olo.ui.OloViewModel
import com.qux.olo.ui.components.DangerText
import com.qux.olo.ui.components.InfoLine
import com.qux.olo.ui.components.LabeledSlider
import com.qux.olo.ui.components.OloChip
import com.qux.olo.ui.components.SectionCard
import com.qux.olo.ui.components.StatusPill
import com.qux.olo.ui.components.TactileButton
import com.qux.olo.ui.components.ToggleRow
import com.qux.olo.ui.render.formatTimeMs
import com.qux.olo.ui.theme.OloAccent
import com.qux.olo.ui.theme.OloBorder
import com.qux.olo.ui.theme.OloDanger
import com.qux.olo.ui.theme.OloSecondary
import com.qux.olo.ui.theme.OloSecondaryDim
import com.qux.olo.ui.theme.OloSuccess
import com.qux.olo.ui.theme.OloSurfaceHigh
import com.qux.olo.ui.theme.OloWhite
import com.qux.olo.ui.theme.OloYellow
import java.util.Locale

@Composable
fun LiveScreen(state: OloUiState, vm: OloViewModel) {
    val track by vm.currentTrack.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    // Storage Access Framework: no storage permission, and the pick survives restarts.
    val audioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            vm.openAudioFile(uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "LIVE CAST",
                        color = OloWhite,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.5.sp,
                    )
                    Text(
                        "Kinetic lyrics • notification mirror • Direct Link",
                        color = OloSecondaryDim,
                        fontSize = 10.sp,
                    )
                }
                StatusPill(
                    if (state.isCasting) "ON AIR" else "STANDBY",
                    if (state.isCasting) OloSuccess else OloSecondaryDim,
                )
            }
        }

        item {
            if (!state.live.notificationAccess) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = OloAccent.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, OloAccent.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Enable YouTube Music & Notification Access",
                                color = OloWhite,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "Allow Notification Access to detect songs and mirror alerts.",
                                color = OloSecondary,
                                fontSize = 9.sp,
                                lineHeight = 13.sp,
                            )
                        }
                        TactileButton(
                            "Enable",
                            vm::openNotificationSettings,
                            modifier = Modifier.padding(start = 8.dp),
                            icon = Icons.Outlined.Notifications,
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Now playing",
                subtitle = when {
                    state.live.localAudioLoaded -> "Local file • phone speaker / Bluetooth"
                    state.live.usingDemoTrack -> "Sample synced track • no network required"
                    else -> "LRCLIB synced lyrics"
                },
                trailing = {
                    when {
                        state.live.localAudioLoaded -> StatusPill("LOCAL", OloSuccess)
                        state.live.usingDemoTrack -> StatusPill("SAMPLE", OloYellow)
                        else -> StatusPill("LRCLIB", OloAccent)
                    }
                },
            ) {
                Text(
                    state.live.trackTitle,
                    color = OloWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(state.live.trackArtist, color = OloSecondary, fontSize = 11.sp)
                Spacer(Modifier.height(7.dp))
                LabeledSlider(
                    label = "Seek",
                    valueText = "${formatTimeMs(state.live.positionMs)} / ${formatTimeMs(state.live.durationMs)}",
                    value = state.live.positionMs.toFloat(),
                    range = 0f..state.live.durationMs.coerceAtLeast(1L).toFloat(),
                    onValueChange = { vm.seekTo(it.toLong()) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        if (state.live.isPlaying) "Pause" else "Play",
                        vm::togglePlayback,
                        modifier = Modifier.weight(1f),
                        icon = if (state.live.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    )
                    TactileButton(
                        "Sample track",
                        vm::useDemoTrack,
                        modifier = Modifier.weight(1f),
                        filled = false,
                        enabled = !state.live.usingDemoTrack,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "LYRIC STYLE",
                    color = OloSecondaryDim,
                    fontSize = 8.sp,
                    letterSpacing = 1.2.sp,
                )
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LyricFontStyle.entries.forEach { style ->
                        OloChip(
                            style.label,
                            selected = state.live.lyricFont == style,
                            onClick = { vm.setLyricFont(style) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                ToggleRow(
                    "Lyric flash",
                    state.live.lyricFlashEnabled,
                    vm::setLyricFlashEnabled,
                    subtitle = "Screen-invert flash on high-energy lines",
                )
            }
        }

        item {
            SectionCard(
                title = "Phone audio",
                subtitle = "Local file • lyrics and rhythm bars stream to OLO",
                trailing = {
                    StatusPill(
                        if (state.live.localAudioLoaded) "LOADED" else "IDLE",
                        if (state.live.localAudioLoaded) OloSuccess else OloSecondaryDim,
                    )
                },
            ) {
                if (!state.live.localAudioLoaded) {
                    Text(
                        "Pick any MP3, M4A or WAV stored on this phone. OLO opens it " +
                            "through the system file picker, so no storage permission is needed.",
                        color = OloSecondary,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    TactileButton(
                        "Open Audio File",
                        { audioLauncher.launch(arrayOf("audio/*")) },
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Outlined.LibraryMusic,
                    )
                } else {
                    Text(
                        state.live.trackTitle,
                        color = OloWhite,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${state.live.trackArtist} • ${state.live.localAudioName}",
                        color = OloSecondary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(7.dp))
                    LabeledSlider(
                        label = "Seek",
                        valueText = "${formatTimeMs(state.live.positionMs)} / ${formatTimeMs(state.live.durationMs)}",
                        value = state.live.positionMs.toFloat(),
                        range = 0f..state.live.durationMs.coerceAtLeast(1L).toFloat(),
                        onValueChange = { vm.seekTo(it.toLong()) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TactileButton(
                            if (state.live.isPlaying) "Pause" else "Play",
                            vm::togglePlayback,
                            modifier = Modifier.weight(1f),
                            icon = if (state.live.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        )
                        TactileButton(
                            "Change file",
                            { audioLauncher.launch(arrayOf("audio/*")) },
                            modifier = Modifier.weight(1f),
                            filled = false,
                            icon = Icons.Outlined.LibraryMusic,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    TactileButton(
                        "Stop and close",
                        vm::closeLocalAudio,
                        modifier = Modifier.fillMaxWidth(),
                        filled = false,
                        icon = Icons.Outlined.Stop,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "Lyric preview",
                subtitle = "Exactly what the 128×64 panel is showing right now",
            ) {
                LyricsPreview(track, state.live.positionMs)
            }
        }

        item {
            SectionCard(
                title = "Search LRCLIB",
                subtitle = "Real lrclib.net API • synced LRC timestamps",
                trailing = {
                    if (state.live.isSearching) StatusPill("SEARCHING", OloYellow)
                    else StatusPill("ONLINE", OloSuccess)
                },
            ) {
                OutlinedTextField(
                    value = state.live.searchQuery,
                    onValueChange = vm::setSearchQuery,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Song title or artist", fontSize = 12.sp, color = OloSecondaryDim) },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, null, tint = OloSecondary)
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.searchLyrics() }),
                    shape = RoundedCornerShape(9.dp),
                )
                Spacer(Modifier.height(7.dp))
                TactileButton(
                    if (state.live.isSearching) "Searching…" else "Search lyrics",
                    vm::searchLyrics,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Outlined.Search,
                    enabled = !state.live.isSearching,
                )
                if (state.live.searchError != null) {
                    Spacer(Modifier.height(6.dp))
                    DangerText(state.live.searchError ?: "")
                }
                if (state.live.searchResults.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    state.live.searchResults.forEach { result ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clickable { vm.loadTrack(result) },
                            color = OloSurfaceHigh,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, OloBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        result.trackName,
                                        color = OloWhite,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        result.artistName,
                                        color = OloSecondaryDim,
                                        fontSize = 9.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    result.duration?.let { formatTimeMs((it * 1000).toLong()) } ?: "—",
                                    color = OloSecondary,
                                    fontSize = 9.sp,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Notification mirror",
                subtitle = "Five-second priority 0x02 overlay above any face",
                trailing = {
                    StatusPill(
                        if (state.live.notificationAccess) "ACCESS ON" else "ACCESS OFF",
                        if (state.live.notificationAccess) OloSuccess else OloSecondaryDim,
                    )
                },
            ) {
                ToggleRow(
                    "WhatsApp",
                    state.live.mirrorWhatsApp,
                    vm::setMirrorWhatsApp,
                    subtitle = "Messages and group replies",
                    icon = Icons.Outlined.Chat,
                )
                ToggleRow(
                    "Instagram",
                    state.live.mirrorInstagram,
                    vm::setMirrorInstagram,
                    subtitle = "DMs and activity",
                    icon = Icons.Outlined.PhotoCamera,
                )
                ToggleRow(
                    "Calls / SMS",
                    state.live.mirrorCalls,
                    vm::setMirrorCalls,
                    subtitle = "Incoming call and message categories",
                    icon = Icons.Outlined.Phone,
                )
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        if (state.live.notificationAccess) "Refresh access" else "Grant access",
                        {
                            if (state.live.notificationAccess) vm.refreshNotificationAccess()
                            else vm.openNotificationSettings()
                        },
                        modifier = Modifier.weight(1f),
                        filled = !state.live.notificationAccess,
                    )
                    TactileButton(
                        "Test overlay",
                        vm::sendTestNotification,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Notifications,
                        filled = false,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    state.live.lastNotification ?: "Last mirrored notification appears here.",
                    color = if (state.live.lastNotification == null) OloSecondaryDim else OloSecondary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        }

        item {
            SectionCard(
                title = "Foreground cast",
                subtitle = "1,025-byte datagrams: 0x01 live frame / 0x02 overlay",
                trailing = {
                    StatusPill(if (state.live.keepCasting) "SERVICE ON" else "SERVICE OFF", if (state.live.keepCasting) OloSuccess else OloSecondaryDim)
                },
            ) {
                InfoLine("Target", "${state.connection.ip}:4210")
                InfoLine("Mode", "Real hardware", OloAccent)
                InfoLine("Transport", "UDP • 25 FPS cap • 1,025 bytes")
                ToggleRow(
                    "Keep cast alive",
                    state.live.keepCasting,
                    vm::setKeepCasting,
                    subtitle = "Starts the dataSync foreground service so UDP survives screen-off",
                    icon = Icons.Outlined.Cast,
                )
                Spacer(Modifier.height(7.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TactileButton(
                        if (state.isCasting) "Stop live cast" else "Go live",
                        vm::toggleCasting,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Cast,
                        color = if (state.isCasting) OloDanger else OloAccent,
                    )
                    TactileButton(
                        "Allow alerts",
                        {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                vm.sendTestNotification()
                            }
                        },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Outlined.Send,
                        filled = false,
                    )
                }
            }
        }

        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun LyricsPreview(track: LyricsTrack, positionMs: Long) {
    val current = track.currentLine(positionMs)
    val next = track.nextLine(positionMs)
    Column {
        if (current == null) {
            Text("Waiting for the first timestamp…", color = OloSecondary, fontSize = 12.sp)
        } else {
            Text(
                current.text,
                color = OloWhite,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 22.sp,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                "NEXT  ${next?.text ?: "— end of track —"}",
                color = OloSecondaryDim,
                fontSize = 10.sp,
                letterSpacing = 0.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "${track.lines.size} synced lines • ${track.source.uppercase(Locale.US)} • ${formatTimeMs(track.durationMs)}",
            color = OloAccent,
            fontSize = 9.sp,
            letterSpacing = 0.7.sp,
        )
    }
}
