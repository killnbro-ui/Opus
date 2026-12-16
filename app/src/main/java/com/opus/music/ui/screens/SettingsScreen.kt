package com.opus.music.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opus.music.model.AppSettings
import com.opus.music.model.LibraryData
import com.opus.music.player.AudioEffectsManager
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.colorToHex
import com.opus.music.ui.theme.liquidGlass
import java.io.File
import kotlin.math.roundToInt

private const val RELEASES_URL = "https://github.com/killnbro-ui/Opus/releases"

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalOpusColors.current
    Column(Modifier.fillMaxWidth()) {
        Text(
            title.uppercase(),
            color = colors.muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(RoundedCornerShape(18.dp))
                .padding(vertical = 4.dp),
            content = content
        )
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalOpusColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) {
                Text(subtitle, color = colors.muted, fontSize = 12.sp)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    val colors = LocalOpusColors.current
    SettingRow(
        icon = icon,
        title = title,
        subtitle = subtitle,
        onClick = { onChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = colors.accent
                )
            )
        }
    )
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}

@Composable
fun SettingsContent(
    lib: LibraryData,
    versionName: String,
    versionCode: Int,
    checkingUpdate: Boolean,
    updateMessage: String,
    installAllowed: Boolean,
    onCheckUpdate: () -> Unit,
    onOpenInstallPermission: () -> Unit,
    onSetTheme: (Int) -> Unit,
    onPickProfileAvatar: () -> Unit = {},
    onResetProfileAvatar: () -> Unit = {},
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onLinkYouTube: () -> Unit,
    onUnlinkYouTube: () -> Unit,
    onClearHistory: () -> Unit,
    onClearDownloads: () -> Unit,
    sleepTimerLabel: String = "",
    onSetSleepTimer: (Int) -> Unit = {},
    onOpenSystemEqualizer: () -> Unit = {},
    bottomPadding: Dp
) {
    val colors = LocalOpusColors.current
    val uriHandler = LocalUriHandler.current
    val settings = lib.settings
    var confirm by remember { mutableStateOf<String?>(null) } // "history" | "downloads" | "unlink"
    var showSleepDialog by remember { mutableStateOf(false) }
    val downloadsBytes = remember(lib.downloads) {
        lib.downloads.sumOf { t -> t.localFile?.let { File(it).length() } ?: 0L }
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Text("Settings", color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
        }

        item {
            SettingsSection("Appearance") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Palette, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Theme", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    val themeRows = listOf(
                        listOf(0 to "Dark", 1 to "Light"),
                        listOf(2 to "Baby Pink", 3 to "AMOLED")
                    )
                    themeRows.forEach { rowItems ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            rowItems.forEach { (idx, label) ->
                                val sel = settings.themeMode == idx
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .weight(1f)
                                        .background(
                                            if (sel) colors.glassTop else Color.Transparent,
                                            RoundedCornerShape(999.dp)
                                        )
                                        .clickable { onSetTheme(idx) }
                                        .padding(vertical = 8.dp)
                                ) {
                                    Text(
                                        label,
                                        color = if (sel) colors.accent else colors.text,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
                AccentColorPickerSection(
                    accentHex = settings.accentColorHex,
                    onSelectHex = { hex -> onUpdateSettings { it.copy(accentColorHex = hex) } }
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Now Playing UI style", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("Switch between Classic, M3 Expressive, or Blur Liquid Glass", color = colors.muted, fontSize = 11.sp)
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(
                            0 to "Classic",
                            1 to "M3 Expressive",
                            2 to "Blur Glass"
                        ).forEach { (idx, label) ->
                            val sel = settings.playerStyle == idx
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        if (sel) colors.glassTop else Color.Transparent,
                                        RoundedCornerShape(999.dp)
                                    )
                                    .clickable { onUpdateSettings { it.copy(playerStyle = idx) } }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                            ) {
                                Text(
                                    label,
                                    color = if (sel) colors.accent else colors.text,
                                    fontSize = 11.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                SettingRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Enable Liquid Glass",
                    subtitle = "Real-time glass refraction on Android 13+ · frosted blur on older devices",
                    onClick = { onUpdateSettings { it.copy(liquidGlassEnabled = !it.liquidGlassEnabled) } },
                    trailing = {
                        Switch(
                            checked = settings.liquidGlassEnabled,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(liquidGlassEnabled = v) } },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = colors.accent
                            )
                        )
                    }
                )
                if (settings.liquidGlassEnabled) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Liquid Glass look", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(
                                when {
                                    settings.liquidGlassTint < 0.25f -> "Clear"
                                    settings.liquidGlassTint > 0.65f -> "Tinted"
                                    else -> "Balanced"
                                },
                                color = colors.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Slider(
                            value = settings.liquidGlassTint,
                            onValueChange = { v -> onUpdateSettings { it.copy(liquidGlassTint = v.coerceIn(0f, 1f)) } },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = colors.accent,
                                activeTrackColor = colors.accent,
                                inactiveTrackColor = colors.glassRim
                            )
                        )
                    }
                }
                val hasAvatar = settings.profileAvatarPath.isNotBlank() && File(settings.profileAvatarPath).exists()
                SettingRow(
                    icon = Icons.Rounded.AccountCircle,
                    title = "Home profile picture",
                    subtitle = if (hasAvatar) "Custom photo active · tap to change" else "Replace the Opus logo in the top bar",
                    onClick = onPickProfileAvatar,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (hasAvatar) {
                                AsyncImage(
                                    model = File(settings.profileAvatarPath),
                                    contentDescription = "Profile",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(32.dp).clip(CircleShape)
                                )
                                TextButton(onClick = onResetProfileAvatar, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                                    Text("Reset", color = colors.accent, fontSize = 12.sp)
                                }
                            } else {
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.muted)
                            }
                        }
                    }
                )
                SettingSwitchRow(
                    Icons.Rounded.AutoAwesome, "Artwork glow",
                    "Blurred album-art background (Android 12+)",
                    settings.glowEnabled
                ) { v -> onUpdateSettings { it.copy(glowEnabled = v) } }
            }
        }

        item {
            SettingsSection("Playback & Audio") {
                SettingSwitchRow(
                    Icons.Rounded.AllInclusive, "Gapless playback",
                    "Pre-buffer next track for seamless album transitions",
                    settings.gaplessPlayback
                ) { v -> onUpdateSettings { it.copy(gaplessPlayback = v) } }

                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CompareArrows, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Crossfade", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            if (settings.crossfadeSeconds == 0) "Off" else "${settings.crossfadeSeconds}s",
                            color = colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Slider(
                        value = settings.crossfadeSeconds.toFloat(),
                        onValueChange = { v -> onUpdateSettings { it.copy(crossfadeSeconds = v.roundToInt().coerceIn(0, 12)) } },
                        valueRange = 0f..12f,
                        steps = 5,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.accent,
                            activeTrackColor = colors.accent,
                            inactiveTrackColor = colors.glassRim
                        )
                    )
                }

                SettingSwitchRow(
                    Icons.Rounded.VolumeUp, "Volume normalization",
                    "Keep loudness consistent across quiet and loud tracks",
                    settings.volumeNormalization
                ) { v -> onUpdateSettings { it.copy(volumeNormalization = v) } }

                SettingRow(
                    icon = Icons.Rounded.Bedtime,
                    title = "Sleep timer",
                    subtitle = if (sleepTimerLabel.isNotBlank()) "Active · $sleepTimerLabel remaining" else "Auto-pause playback after a set duration",
                    onClick = { showSleepDialog = true },
                    trailing = {
                        Text(
                            if (sleepTimerLabel.isNotBlank()) sleepTimerLabel else "Off",
                            color = if (sleepTimerLabel.isNotBlank()) colors.accent else colors.muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )

                SettingSwitchRow(
                    Icons.Rounded.Subtitles, "Lyrics",
                    "Fetch synced lyrics for the playing song",
                    settings.lyricsEnabled
                ) { v -> onUpdateSettings { it.copy(lyricsEnabled = v) } }

                SettingSwitchRow(
                    Icons.Rounded.GraphicEq, "Skip non-music segments",
                    "SponsorBlock: skips intros, sponsors and silence",
                    settings.sponsorBlock
                ) { v -> onUpdateSettings { it.copy(sponsorBlock = v) } }
            }
        }

        item {
            SettingsSection("Equalizer") {
                SettingSwitchRow(
                    Icons.Rounded.Equalizer, "Built-in equalizer",
                    run {
                        val st = (androidx.compose.ui.platform.LocalContext.current.applicationContext as? com.opus.music.OpusApp)?.dspStatus.orEmpty()
                        if (settings.eqEnabled && st.isNotBlank()) st else "5-band DSP EQ + bass boost (works on all headphones)"
                    },
                    settings.eqEnabled
                ) { v -> onUpdateSettings { it.copy(eqEnabled = v) } }

                if (settings.eqEnabled) {
                    var localBands by remember(settings.eqBands) {
                        mutableStateOf(List(5) { i -> settings.eqBands.getOrElse(i) { 0 } })
                    }
                    var localBass by remember(settings.bassBoostStrength) {
                        mutableIntStateOf(settings.bassBoostStrength.coerceIn(0, 1000))
                    }
                    var lastCommitMs by remember { mutableLongStateOf(0L) }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize()
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        // Presets horizontal row
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        ) {
                            AudioEffectsManager.PRESETS.forEach { (presetName, presetBands) ->
                                val sel = settings.eqPreset.equals(presetName, ignoreCase = true)
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (sel) colors.accent else colors.glassTop)
                                        .clickable {
                                            localBands = presetBands
                                            onUpdateSettings {
                                                it.copy(eqPreset = presetName, eqBands = presetBands)
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        presetName,
                                        color = if (sel) (if (colors.isDark) Color(0xFF0A0A0E) else Color.White) else colors.text,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }

                        // 5 Band Sliders (local state + throttled commit prevents recomposition storms)
                        AudioEffectsManager.BAND_LABELS.forEachIndexed { idx, freqLabel ->
                            val mb = localBands.getOrElse(idx) { 0 }
                            val db = mb / 100f
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(freqLabel, color = colors.muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(42.dp))
                                Slider(
                                    value = mb.toFloat(),
                                    onValueChange = { v ->
                                        val nextVal = v.roundToInt().coerceIn(-1200, 1200)
                                        val updated = localBands.toMutableList()
                                        while (updated.size < 5) updated.add(0)
                                        updated[idx] = nextVal
                                        localBands = updated
                                        val now = System.currentTimeMillis()
                                        if (now - lastCommitMs >= 80L) {
                                            lastCommitMs = now
                                            val snap = updated.toList()
                                            onUpdateSettings { it.copy(eqPreset = "Custom", eqBands = snap) }
                                        }
                                    },
                                    onValueChangeFinished = {
                                        val snap = localBands.toList()
                                        onUpdateSettings { it.copy(eqPreset = "Custom", eqBands = snap) }
                                    },
                                    valueRange = -1200f..1200f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = colors.accent,
                                        activeTrackColor = colors.accent,
                                        inactiveTrackColor = colors.glassRim
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = String.format("%+.0fdB", db),
                                    color = colors.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.width(40.dp)
                                )
                            }
                        }

                        // Bass Boost Slider
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Bass", color = colors.muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(42.dp))
                            Slider(
                                value = localBass.toFloat(),
                                onValueChange = { v ->
                                    val nextBass = v.roundToInt().coerceIn(0, 1000)
                                    localBass = nextBass
                                    val now = System.currentTimeMillis()
                                    if (now - lastCommitMs >= 80L) {
                                        lastCommitMs = now
                                        onUpdateSettings { it.copy(bassBoostStrength = nextBass) }
                                    }
                                },
                                onValueChangeFinished = {
                                    val finalBass = localBass
                                    onUpdateSettings { it.copy(bassBoostStrength = finalBass) }
                                },
                                valueRange = 0f..1000f,
                                colors = SliderDefaults.colors(
                                    thumbColor = colors.accent,
                                    activeTrackColor = colors.accent,
                                    inactiveTrackColor = colors.glassRim
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${(localBass / 10)}%",
                                color = colors.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(40.dp)
                            )
                        }
                    }
                }

                SettingRow(
                    icon = Icons.Rounded.Tune,
                    title = "Device system equalizer",
                    subtitle = "Open your phone's native Dolby / Dirac / EQ panel",
                    onClick = onOpenSystemEqualizer,
                    trailing = { Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.muted) }
                )
            }
        }

        item {
            SettingsSection("YouTube Music account") {
                val linked = settings.ytCookies.isNotBlank()
                SettingRow(
                    icon = if (linked) Icons.Rounded.Link else Icons.Rounded.LinkOff,
                    title = if (linked) "YouTube linked" else "Link YouTube account",
                    subtitle = if (linked) "Recommendations use your YouTube Music taste" else "Get personalised recommendations",
                    onClick = if (linked) null else onLinkYouTube,
                    trailing = if (linked) {
                        { TextButton(onClick = { confirm = "unlink" }) { Text("Unlink", color = colors.accent) } }
                    } else {
                        { Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.muted) }
                    }
                )
            }
        }

        item {
            SettingsSection("Library & storage") {
                SettingRow(
                    icon = Icons.Rounded.Storage,
                    title = "Offline downloads",
                    subtitle = "${lib.downloads.size} songs · ${formatBytes(downloadsBytes)}",
                    onClick = if (lib.downloads.isNotEmpty()) ({ confirm = "downloads" }) else null,
                    trailing = if (lib.downloads.isNotEmpty()) {
                        { Text("Delete all", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                    } else null
                )
                SettingRow(
                    icon = Icons.Rounded.History,
                    title = "Listening history",
                    subtitle = "${lib.history.size} songs · used for recommendations",
                    onClick = if (lib.history.isNotEmpty()) ({ confirm = "history" }) else null,
                    trailing = if (lib.history.isNotEmpty()) {
                        { Text("Clear", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                    } else null
                )
            }
        }

        item {
            SettingsSection("App updates") {
                SettingRow(
                    icon = Icons.Rounded.Info,
                    title = "Opus for Android",
                    subtitle = "Version $versionName (build $versionCode)"
                )
                SettingRow(
                    icon = Icons.Rounded.SystemUpdate,
                    title = "Check for updates",
                    subtitle = when {
                        checkingUpdate -> "Checking GitHub…"
                        updateMessage.isNotBlank() -> updateMessage
                        else -> "Tap to check for a newer version"
                    },
                    onClick = if (checkingUpdate) null else onCheckUpdate,
                    trailing = {
                        if (checkingUpdate) {
                            CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = colors.muted)
                        }
                    }
                )
                SettingSwitchRow(
                    Icons.Rounded.Download, "Check on launch",
                    "Look for updates every time Opus opens",
                    settings.autoUpdateCheck
                ) { v -> onUpdateSettings { it.copy(autoUpdateCheck = v) } }
                SettingRow(
                    icon = Icons.Rounded.Storage,
                    title = "Allow installing updates",
                    subtitle = if (installAllowed) "Allowed – updates install in one tap" else "Needed once so Opus can install updates (tap to allow)",
                    onClick = if (installAllowed) null else onOpenInstallPermission,
                    trailing = if (installAllowed) null else {
                        { Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.muted) }
                    }
                )
                SettingRow(
                    icon = Icons.Rounded.Link,
                    title = "Release notes & downloads",
                    subtitle = "github.com/killnbro-ui/Opus",
                    onClick = { uriHandler.openUri(RELEASES_URL) },
                    trailing = { Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.muted) }
                )
            }
        }
    }

    confirm?.let { kind ->
        val (title, body, action) = when (kind) {
            "history" -> Triple("Clear history?", "This also resets what recommendations are based on.", onClearHistory)
            "downloads" -> Triple("Delete all downloads?", "Frees ${formatBytes(downloadsBytes)}. You can download songs again anytime.", onClearDownloads)
            else -> Triple("Unlink YouTube?", "Recommendations go back to generic picks.", onUnlinkYouTube)
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = { confirm = null; action() }) { Text("Confirm") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text("Cancel") }
            }
        )
    }

    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("Sleep timer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        0 to "Off",
                        10 to "10 minutes",
                        15 to "15 minutes",
                        30 to "30 minutes",
                        45 to "45 minutes",
                        60 to "60 minutes",
                        -1 to "End of current track"
                    ).forEach { (mins, label) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.glassTop)
                                .clickable {
                                    onSetSleepTimer(mins)
                                    showSleepDialog = false
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp)
                        ) {
                            Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(label, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSleepDialog = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun AccentColorPickerSection(
    accentHex: String,
    onSelectHex: (String) -> Unit
) {
    val colors = LocalOpusColors.current
    var showCustom by remember { mutableStateOf(false) }

    val presets = remember {
        listOf(
            "#7FD1C8" to "Frost",
            "#F5F5F7" to "White",
            "#FF5A5F" to "Coral",
            "#4DA3FF" to "Sky",
            "#A78BFA" to "Violet",
            "#34D399" to "Mint",
            "#FBBF24" to "Amber",
            "#FF4D8D" to "Rose"
        )
    }

    val currentHex = remember(colors.accent) { colorToHex(colors.accent) }
    fun colorToHsv(c: Color): FloatArray {
        val out = FloatArray(3)
        android.graphics.Color.RGBToHSV(
            (c.red * 255f).roundToInt().coerceIn(0, 255),
            (c.green * 255f).roundToInt().coerceIn(0, 255),
            (c.blue * 255f).roundToInt().coerceIn(0, 255),
            out
        )
        return out
    }
    val initialHsv = remember { colorToHsv(colors.accent) }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember { mutableFloatStateOf(initialHsv[1]) }
    var bri by remember { mutableFloatStateOf(initialHsv[2].coerceAtLeast(0.25f)) }

    fun syncSlidersFrom(c: Color) {
        val hsv = colorToHsv(c)
        hue = hsv[0]
        sat = hsv[1]
        bri = hsv[2].coerceAtLeast(0.25f)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.ColorLens, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Accent color", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (accentHex.isBlank()) "Theme default ($currentHex)" else currentHex,
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (accentHex.isNotBlank()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.glassTop)
                        .clickable { onSelectHex(""); showCustom = false }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("Reset", color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(6.dp))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (showCustom) colors.accent.copy(alpha = 0.22f) else colors.glassTop)
                    .clickable { if (!showCustom) syncSlidersFrom(colors.accent); showCustom = !showCustom }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    if (showCustom) "Done" else "Custom",
                    color = if (showCustom) colors.accent else colors.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Quick-pick swatches
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            presets.forEach { (hex, _) ->
                val swatchColor = Color(android.graphics.Color.parseColor(hex))
                val isSelected = currentHex.equals(hex, ignoreCase = true)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(swatchColor)
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) colors.text else Color.White.copy(alpha = 0.22f),
                            shape = CircleShape
                        )
                        .clickable { syncSlidersFrom(swatchColor); onSelectHex(hex) }
                ) {
                    if (isSelected) {
                        val lum = 0.299f * swatchColor.red + 0.587f * swatchColor.green + 0.114f * swatchColor.blue
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            tint = if (lum > 0.65f) Color(0xFF111114) else Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        if (showCustom) {
            val rainbowColors = remember {
                listOf(
                    Color.hsv(0f, 1f, 1f),
                    Color.hsv(60f, 1f, 1f),
                    Color.hsv(120f, 1f, 1f),
                    Color.hsv(180f, 1f, 1f),
                    Color.hsv(240f, 1f, 1f),
                    Color.hsv(300f, 1f, 1f),
                    Color.hsv(360f, 1f, 1f)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Hue", color = colors.muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text("${hue.roundToInt()}°", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Brush.horizontalGradient(rainbowColors))
                    )
                    Slider(
                        value = hue,
                        onValueChange = { h ->
                            hue = h
                            onSelectHex(colorToHex(Color.hsv(hue, sat, bri)))
                        },
                        valueRange = 0f..360f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.Transparent,
                            inactiveTrackColor = Color.Transparent
                        )
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Saturation", color = colors.muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text("${(sat * 100f).roundToInt()}%", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color.hsv(hue, 0f, bri), Color.hsv(hue, 1f, bri))
                                )
                            )
                    )
                    Slider(
                        value = sat,
                        onValueChange = { s ->
                            sat = s
                            onSelectHex(colorToHex(Color.hsv(hue, sat, bri)))
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.Transparent,
                            inactiveTrackColor = Color.Transparent
                        )
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Brightness", color = colors.muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text("${(bri * 100f).roundToInt()}%", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color.hsv(hue, sat, 0.25f), Color.hsv(hue, sat, 1f))
                                )
                            )
                    )
                    Slider(
                        value = bri,
                        onValueChange = { b ->
                            bri = b
                            onSelectHex(colorToHex(Color.hsv(hue, sat, bri)))
                        },
                        valueRange = 0.25f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.Transparent,
                            inactiveTrackColor = Color.Transparent
                        )
                    )
                }
            }
        }
    }
}
