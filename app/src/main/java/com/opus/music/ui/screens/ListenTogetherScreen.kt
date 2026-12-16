package com.opus.music.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opus.music.data.ListenTogetherManager
import com.opus.music.data.ListenTogetherState
import com.opus.music.data.RoomConnectionState
import com.opus.music.data.RoomParticipant

@Composable
fun ListenTogetherScreen(
    state: ListenTogetherState,
    savedUsername: String,
    savedServerUrl: String,
    onCreateRoom: (username: String, serverUrl: String) -> Unit,
    onJoinRoom: (code: String, username: String, serverUrl: String) -> Unit,
    onLeaveRoom: () -> Unit,
    onSaveSettings: (username: String, serverUrl: String) -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var joinCode by remember { mutableStateOf("") }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var editUsername by remember(savedUsername) { mutableStateOf(savedUsername.ifBlank { "Opus User" }) }
    var editServerUrl by remember(savedServerUrl) { mutableStateOf(savedServerUrl) }

    val cyanAccent = Color(0xFF72C6E0)
    val softSurface = Color(0xFF141D21)
    val warmLeaveBg = Color(0xFF231819)
    val warmLeaveText = Color(0xFFF3B8B8)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0E2329),
                        Color(0xFF070C0E),
                        Color(0xFF040607)
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                            .clickable(onClick = onBack)
                    ) {
                        Icon(
                            Icons.Rounded.ChevronLeft,
                            contentDescription = "Back",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable { showSettingsDialog = true }
                    ) {
                        Icon(
                            Icons.Rounded.Settings,
                            contentDescription = "Room settings",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Listen Together",
                        color = Color.White,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (!state.inRoom) {
                        Text(
                            text = "Shared listening rooms that keep everyone on the same track at the same position.",
                            color = Color.White.copy(alpha = 0.68f),
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )
                    }
                }
            }

            if (state.inRoom) {
                // Connected Status Row (matching SimpMusic)
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val dotColor = when (state.connectionState) {
                            RoomConnectionState.CONNECTED -> cyanAccent
                            RoomConnectionState.CONNECTING -> Color(0xFFFFD166)
                            else -> Color(0xFFFF6B6B)
                        }
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = when (state.connectionState) {
                                    RoomConnectionState.CONNECTED -> "Connected"
                                    RoomConnectionState.CONNECTING -> "Connecting…"
                                    RoomConnectionState.ERROR -> "Connection issue"
                                    RoomConnectionState.DISCONNECTED -> "Disconnected"
                                },
                                color = dotColor,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = state.statusMessage.ifBlank { state.serverLabel },
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = onLeaveRoom) {
                            Text(
                                text = "Disconnect",
                                color = Color.White.copy(alpha = 0.88f),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                // Giant 8-character Room Code + Copy/Share
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Room code",
                            color = cyanAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = state.formattedCode,
                            color = Color.White,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp
                        )
                        val roleText = if (state.isHost) {
                            "You are the host · ${state.participants.size} listening"
                        } else {
                            "Synced with host · ${state.participants.size} listening"
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(cyanAccent)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = roleText,
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 13.sp
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .clickable {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("Room Code", state.roomCode))
                                        onShowToast("Room code copied")
                                    }
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy code", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .clickable {
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, "Join my Opus Listen Together room: ${state.formattedCode}")
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Share room code"))
                                    }
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = "Share code", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }

                // In the room (N)
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "In the room",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(cyanAccent.copy(alpha = 0.22f))
                                .padding(horizontal = 9.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = state.participants.size.toString(),
                                color = cyanAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                items(state.participants, key = { it.id }) { member ->
                    ParticipantRow(member = member, accent = cyanAccent)
                }

                // Leave room + Settings buttons
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(22.dp))
                                .background(warmLeaveBg)
                                .clickable(onClick = onLeaveRoom)
                                .padding(vertical = 14.dp, horizontal = 14.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ExitToApp,
                                contentDescription = null,
                                tint = warmLeaveText,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Leave room", color = warmLeaveText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(22.dp))
                                .background(Color.White.copy(alpha = 0.09f))
                                .clickable { showSettingsDialog = true }
                                .padding(vertical = 14.dp, horizontal = 14.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Settings,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Settings", color = Color.White.copy(alpha = 0.90f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                }
            } else {
                // Disconnected state: Create Room + Join Room cards
                item {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(softSurface)
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(22.dp))
                            .padding(18.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(cyanAccent.copy(alpha = 0.18f))
                            ) {
                                Icon(Icons.Rounded.Groups, contentDescription = null, tint = cyanAccent, modifier = Modifier.size(22.dp))
                            }
                            Column {
                                Text("Start a listening room", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text("Host playback and share your 8-character room code", color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
                            }
                        }
                        Button(
                            onClick = { onCreateRoom(editUsername, editServerUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = cyanAccent, contentColor = Color(0xFF041418)),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Create Room", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                }

                item {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(softSurface)
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(22.dp))
                            .padding(18.dp)
                    ) {
                        Text("Join a room", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        OutlinedTextField(
                            value = joinCode,
                            onValueChange = { joinCode = it.uppercase().filter { ch -> ch.isLetterOrDigit() || ch == ' ' }.take(10) },
                            singleLine = true,
                            placeholder = { Text("e.g. R9YT YNHS", color = Color.White.copy(alpha = 0.4f)) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = cyanAccent,
                                unfocusedBorderColor = Color.White.copy(alpha = 0.18f)
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { onJoinRoom(joinCode, editUsername, editServerUrl) },
                            enabled = joinCode.filter { it.isLetterOrDigit() }.length >= 4,
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.14f), contentColor = Color.White),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.fillMaxWidth().height(46.dp)
                        ) {
                            Text("Join Room", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Opus Listen Together WebSocket sync\nConfigure a custom relay server anytime in Settings.",
                    color = Color.White.copy(alpha = 0.42f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }

    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            title = { Text("Listen Together Settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = editUsername,
                        onValueChange = { editUsername = it.take(24) },
                        label = { Text("Display name") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = editServerUrl,
                        onValueChange = { editServerUrl = it },
                        label = { Text("WebSocket relay URL (optional)") },
                        placeholder = { Text(ListenTogetherManager.DEFAULT_SERVER_URL) },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSaveSettings(editUsername.trim(), editServerUrl.trim())
                    showSettingsDialog = false
                    onShowToast("Listen Together settings saved")
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSettingsDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ParticipantRow(member: RoomParticipant, accent: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (member.isHost) accent else Color(0xFF2B3B42))
        ) {
            Text(
                text = member.name.firstOrNull()?.uppercaseChar()?.toString() ?: "L",
                color = if (member.isHost) Color(0xFF041418) else Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = member.name,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (member.isHost) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accent.copy(alpha = 0.22f))
                            .padding(horizontal = 9.dp, vertical = 2.dp)
                    ) {
                        Text("Host", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (member.isSelf) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
                    Spacer(Modifier.width(6.dp))
                    Text("you", color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp)
                }
            }
        }
    }
}
