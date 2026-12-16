package com.opus.music.data

import com.opus.music.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.SecureRandom
import java.util.UUID

enum class RoomConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

data class RoomParticipant(
    val id: String,
    val name: String,
    val isHost: Boolean = false,
    val isSelf: Boolean = false
)

data class RoomSyncPayload(
    val track: Track,
    val isPlaying: Boolean,
    val positionMs: Long
)

data class ListenTogetherState(
    val connectionState: RoomConnectionState = RoomConnectionState.DISCONNECTED,
    val roomCode: String = "",
    val isHost: Boolean = false,
    val username: String = "Listener",
    val serverUrl: String = ListenTogetherManager.DEFAULT_SERVER_URL,
    val serverLabel: String = "Opus Relay",
    val participants: List<RoomParticipant> = emptyList(),
    val statusMessage: String = ""
) {
    val inRoom: Boolean get() = roomCode.isNotBlank() && connectionState != RoomConnectionState.DISCONNECTED
    val formattedCode: String
        get() {
            val clean = roomCode.replace(" ", "").uppercase()
            return if (clean.length == 8) "${clean.substring(0, 4)}  ${clean.substring(4)}" else clean
        }
}

/**
 * Lightweight OkHttp WebSocket Listen Together manager.
 * Uses a clean JSON room-sync protocol (track, play/pause, seek, participant roster)
 * over any configurable WebSocket relay server.
 */
class ListenTogetherManager(private val http: OkHttpClient) {
    companion object {
        const val DEFAULT_SERVER_URL = "wss://ws.ifelse.io"
        private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    }

    private val clientId = UUID.randomUUID().toString().take(8)
    private val random = SecureRandom()
    private var socket: WebSocket? = null
    private var lastBroadcastSig: String = ""
    private var lastBroadcastMs: Long = 0L

    private val _state = MutableStateFlow(ListenTogetherState())
    val state: StateFlow<ListenTogetherState> = _state.asStateFlow()

    var onRemoteSync: ((RoomSyncPayload) -> Unit)? = null
    var onToast: ((String) -> Unit)? = null

    fun createRoom(username: String, customServerUrl: String = "") {
        val cleanName = username.trim().ifBlank { "Listener" }
        val code = generateRoomCode()
        connect(code = code, isHost = true, username = cleanName, customServerUrl = customServerUrl)
    }

    fun joinRoom(rawCode: String, username: String, customServerUrl: String = "") {
        val cleanCode = rawCode.uppercase().filter { it.isLetterOrDigit() }.take(8)
        if (cleanCode.length < 4) {
            onToast?.invoke("Enter a valid room code")
            return
        }
        val cleanName = username.trim().ifBlank { "Listener" }
        connect(code = cleanCode, isHost = false, username = cleanName, customServerUrl = customServerUrl)
    }

    fun leaveRoom() {
        val cur = _state.value
        if (cur.roomCode.isNotBlank()) {
            sendPacket(JSONObject().apply {
                put("type", "leave")
                put("room", cur.roomCode)
                put("senderId", clientId)
                put("senderName", cur.username)
            })
        }
        closeSocket()
        _state.value = cur.copy(
            connectionState = RoomConnectionState.DISCONNECTED,
            roomCode = "",
            isHost = false,
            participants = emptyList(),
            statusMessage = ""
        )
    }

    fun disconnect() = leaveRoom()

    /** Called by host whenever track, play/pause, or seek position changes. */
    fun broadcastPlayback(track: Track?, isPlaying: Boolean, positionMs: Long, force: Boolean = false) {
        val cur = _state.value
        if (!cur.inRoom || !cur.isHost || cur.connectionState != RoomConnectionState.CONNECTED || track == null) return
        val now = System.currentTimeMillis()
        val bucketPos = (positionMs / 2000L) * 2000L
        val sig = "${track.id}|$isPlaying|$bucketPos"
        if (!force && sig == lastBroadcastSig && (now - lastBroadcastMs) < 4000L) return
        lastBroadcastSig = sig
        lastBroadcastMs = now

        sendPacket(JSONObject().apply {
            put("type", "sync")
            put("room", cur.roomCode)
            put("senderId", clientId)
            put("track", track.toJson())
            put("isPlaying", isPlaying)
            put("positionMs", positionMs)
        })
    }

    private fun connect(code: String, isHost: Boolean, username: String, customServerUrl: String) {
        closeSocket()
        val url = customServerUrl.trim().ifBlank { DEFAULT_SERVER_URL }
        val hostLabel = try {
            URI(url).host ?: url
        } catch (_: Exception) {
            url
        }

        val self = RoomParticipant(id = clientId, name = username, isHost = isHost, isSelf = true)
        _state.value = ListenTogetherState(
            connectionState = RoomConnectionState.CONNECTING,
            roomCode = code,
            isHost = isHost,
            username = username,
            serverUrl = url,
            serverLabel = hostLabel,
            participants = listOf(self),
            statusMessage = "Connecting to $hostLabel…"
        )

        val request = try {
            Request.Builder().url(url).build()
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                connectionState = RoomConnectionState.ERROR,
                statusMessage = "Invalid server URL"
            )
            return
        }

        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val cur = _state.value
                _state.value = cur.copy(
                    connectionState = RoomConnectionState.CONNECTED,
                    statusMessage = ""
                )
                sendPacket(JSONObject().apply {
                    put("type", "join")
                    put("room", code)
                    put("senderId", clientId)
                    put("senderName", username)
                    put("isHost", isHost)
                })
                onToast?.invoke(if (isHost) "Room ${cur.formattedCode} created" else "Joined room ${cur.formattedCode}")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncoming(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val cur = _state.value
                if (cur.roomCode == code) {
                    _state.value = cur.copy(
                        connectionState = RoomConnectionState.ERROR,
                        statusMessage = t.message ?: "Connection failed"
                    )
                }
            }

            override fun onClosed(webSocket: WebSocket, codeStatus: Int, reason: String) {
                val cur = _state.value
                if (cur.roomCode == code && cur.connectionState != RoomConnectionState.DISCONNECTED) {
                    _state.value = cur.copy(
                        connectionState = RoomConnectionState.DISCONNECTED,
                        roomCode = "",
                        participants = emptyList(),
                        statusMessage = ""
                    )
                }
            }
        })
    }

    private fun handleIncoming(text: String) {
        val obj = try {
            JSONObject(text)
        } catch (_: Exception) {
            return
        }
        val cur = _state.value
        val room = obj.optString("room", "")
        if (room.isBlank() || room != cur.roomCode) return
        val senderId = obj.optString("senderId", "")
        if (senderId == clientId) return

        when (obj.optString("type", "")) {
            "join" -> {
                val senderName = obj.optString("senderName", "Guest")
                val senderIsHost = obj.optBoolean("isHost", false)
                val updated = cur.participants.filterNot { it.id == senderId } +
                    RoomParticipant(id = senderId, name = senderName, isHost = senderIsHost, isSelf = false)
                _state.value = cur.copy(participants = updated)
                if (cur.isHost) {
                    broadcastRoster(updated)
                }
            }
            "leave" -> {
                val updated = cur.participants.filterNot { it.id == senderId }
                _state.value = cur.copy(participants = updated)
            }
            "roster" -> {
                val arr = obj.optJSONArray("participants") ?: return
                val list = ArrayList<RoomParticipant>()
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    val pid = p.optString("id", "")
                    if (pid.isBlank()) continue
                    list.add(
                        RoomParticipant(
                            id = pid,
                            name = p.optString("name", "Listener"),
                            isHost = p.optBoolean("isHost", false),
                            isSelf = pid == clientId
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    _state.value = cur.copy(participants = list)
                }
            }
            "sync" -> {
                if (!cur.isHost) {
                    val trackObj = obj.optJSONObject("track") ?: return
                    val track = Track.fromJson(trackObj)
                    if (track.id.isNotBlank()) {
                        val isPlaying = obj.optBoolean("isPlaying", true)
                        val positionMs = obj.optLong("positionMs", 0L)
                        onRemoteSync?.invoke(RoomSyncPayload(track, isPlaying, positionMs))
                    }
                }
            }
        }
    }

    private fun broadcastRoster(participants: List<RoomParticipant>) {
        val cur = _state.value
        val arr = JSONArray()
        for (p in participants) {
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("isHost", p.isHost)
            })
        }
        sendPacket(JSONObject().apply {
            put("type", "roster")
            put("room", cur.roomCode)
            put("senderId", clientId)
            put("participants", arr)
        })
    }

    private fun sendPacket(json: JSONObject) {
        try {
            socket?.send(json.toString())
        } catch (_: Exception) {}
    }

    private fun closeSocket() {
        try {
            socket?.close(1000, "Client closed")
        } catch (_: Exception) {}
        socket = null
    }

    private fun generateRoomCode(): String {
        val sb = StringBuilder(8)
        for (i in 0 until 8) {
            sb.append(CODE_CHARS[random.nextInt(CODE_CHARS.length)])
        }
        return sb.toString()
    }
}
