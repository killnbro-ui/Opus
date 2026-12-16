package com.opus.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opus.music.model.AppSettings
import com.opus.music.model.LibraryData
import com.opus.music.ui.theme.LocalOpusColors
import com.opus.music.ui.theme.liquidGlass
import java.io.File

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
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onLinkYouTube: () -> Unit,
    onUnlinkYouTube: () -> Unit,
    onClearHistory: () -> Unit,
    onClearDownloads: () -> Unit,
    bottomPadding: Dp
) {
    val colors = LocalOpusColors.current
    val uriHandler = LocalUriHandler.current
    val settings = lib.settings
    var confirm by remember { mutableStateOf<String?>(null) } // "history" | "downloads" | "unlink"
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
                        listOf(2 to "Baby Pink", 3 to "Christmas")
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
                SettingSwitchRow(
                    Icons.Rounded.AutoAwesome, "Artwork glow",
                    "Blurred album-art background (Android 12+)",
                    settings.glowEnabled
                ) { v -> onUpdateSettings { it.copy(glowEnabled = v) } }
            }
        }

        item {
            SettingsSection("Playback") {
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
}
