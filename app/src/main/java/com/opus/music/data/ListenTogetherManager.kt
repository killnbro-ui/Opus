package com.opus.music.data

import android.os.Handler
import android.os.Looper
import com.opus.music.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs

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
    val serverLabel: String = "ntfy.sh",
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
 * Real-time Listen Together (Group Play) manager.
 *
 * Uses ntfy.sh (or any compatible ntfy server) over WebSocket subscribe + HTTP POST publish
 * for zero-setup multi-device room fan-out, while also supporting custom raw ws:// or wss:// relays.
 */
class ListenTogetherManager(http: OkHttpClient) {
    companion object {
        const val DEFAULT_SERVER_URL = "https://ntfy.sh"
        private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val TEXT_PLAIN = "text/plain; charset=utf-8".toMediaType()
    }

    // Dedicated client with infinite readTimeout + 20s WebSocket ping so mobile networks don't drop idle rooms.
    private val wsHttp: OkHttpClient = http.newBuilder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val clientId = UUID.randomUUID().toString().take(8)
    private val random = SecureRandom()

    private var socket: WebSocket? = null
    private var useNtfyPubSub: Boolean = true
    private var publishUrl: String = ""
    private var activeRoomCode: String = ""
    // Guests accept playback/roster packets only from the host identity announced in-room.
    private var remoteHostId: String? = null
    private var reconnectAttempts: Int = 0
    private var pendingReconnect: Runnable? = null

    // Cached host playback state for smart diffing & instant sync when a guest joins
    private var lastHostTrack: Track? = null
    private var lastHostPlaying: Boolean = false
    private var lastHostPosMs: Long = 0L
    private var lastHostSentAtMs: Long = 0L

    private val _state = MutableStateFlow(ListenTogetherState())
    val state: StateFlow<ListenTogetherState> = _state.asStateFlow()

    var onRemoteSync: ((RoomSyncPayload) -> Unit)? = null
    var onToast: ((String) -> Unit)? = null

    fun createRoom(username: String, customServerUrl: String = "") {
        val cleanName = username.trim().ifBlank { "Listener" }
        val code = generateRoomCode()
        reconnectAttempts = 0
        connect(code = code, isHost = true, username = cleanName, customServerUrl = customServerUrl)
    }

    fun joinRoom(rawCode: String, username: String, customServerUrl: String = "") {
        val cleanCode = rawCode.uppercase().filter { it.isLetterOrDigit() }.take(8)
        if (cleanCode.length < 4) {
            onToast?.invoke("Enter a valid room code")
            return
        }
        val cleanName = username.trim().ifBlank { "Listener" }
        reconnectAttempts = 0
        connect(code = cleanCode, isHost = false, username = cleanName, customServerUrl = customServerUrl)
    }

    fun leaveRoom() {
        cancelReconnect()
        val cur = _state.value
        if (cur.roomCode.isNotBlank()) {
            sendPacket(JSONObject().apply {
                put("type", "leave")
                put("room", cur.roomCode)
                put("senderId", clientId)
                put("senderName", cur.username)
            })
        }
        activeRoomCode = ""
        remoteHostId = null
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
        if (track != null) {
            // Always keep latest host state cached so newly joining guests get immediate sync
            val prevTrack = lastHostTrack
            val prevPlaying = lastHostPlaying
            val prevPos = lastHostPosMs
            val prevSentAt = lastHostSentAtMs
            val now = System.currentTimeMillis()

            val cur = _state.value
            if (!cur.inRoom || !cur.isHost || cur.connectionState != RoomConnectionState.CONNECTED) {
                lastHostTrack = track
                lastHostPlaying = isPlaying
                lastHostPosMs = positionMs
                return
            }

            val elapsed = (now - prevSentAt).coerceAtLeast(0L)
            val expectedPos = if (prevPlaying) prevPos + elapsed else prevPos
            val trackChanged = prevTrack?.id != track.id
            val playStateChanged = prevPlaying != isPlaying
            val seeked = abs(positionMs - expectedPos) > 3800L
            val heartbeatDue = isPlaying && elapsed >= 20_000L

            if (!force && !trackChanged && !playStateChanged && !seeked && !heartbeatDue) return

            lastHostTrack = track
            lastHostPlaying = isPlaying
            lastHostPosMs = positionMs
            lastHostSentAtMs = now

            sendPacket(JSONObject().apply {
                put("type", "sync")
                put("room", cur.roomCode)
                put("senderId", clientId)
                put("track", track.toJson())
                put("isPlaying", isPlaying)
                put("positionMs", positionMs)
                put("sentAt", now)
            })
        }
    }

    private fun normalizeServerUrl(customServerUrl: String): String {
        val raw = customServerUrl.trim()
        // Auto-migrate legacy dead ws.ifelse.io echo server to live ntfy.sh pub/sub relay
        if (raw.isBlank() || raw.contains("ws.ifelse.io", ignoreCase = true)) {
            return DEFAULT_SERVER_URL
        }
        return raw.trimEnd('/')
    }

    private fun connect(code: String, isHost: Boolean, username: String, customServerUrl: String) {
        cancelReconnect()
        closeSocket()
        activeRoomCode = code
        remoteHostId = if (isHost) clientId else null

        val baseUrl = normalizeServerUrl(customServerUrl)
        if (baseUrl.startsWith("http://", ignoreCase = true) ||
            baseUrl.startsWith("ws://", ignoreCase = true)
        ) {
            activeRoomCode = ""
            _state.value = ListenTogetherState(
                connectionState = RoomConnectionState.ERROR,
                roomCode = code,
                isHost = isHost,
                username = username,
                statusMessage = "Insecure servers are disabled. Use HTTPS or WSS."
            )
            return
        }
        val isRawWs = baseUrl.startsWith("wss://", ignoreCase = true)
        useNtfyPubSub = !isRawWs

        val topic = "opus-lt-${code.lowercase()}"
        val wsUrl = if (useNtfyPubSub) {
            val wsBase = when {
                baseUrl.startsWith("https://", ignoreCase = true) -> "wss://" + baseUrl.substring(8)
                baseUrl.startsWith("http://", ignoreCase = true) -> "ws://" + baseUrl.substring(7)
                else -> "wss://$baseUrl"
            }
            "$wsBase/$topic/ws"
        } else {
            baseUrl
        }
        publishUrl = if (useNtfyPubSub) {
            val httpBase = when {
                baseUrl.startsWith("https://", ignoreCase = true) || baseUrl.startsWith("http://", ignoreCase = true) -> baseUrl
                else -> "https://$baseUrl"
            }
            "$httpBase/$topic"
        } else {
            ""
        }

        val hostLabel = try {
            URI(baseUrl).host ?: baseUrl
        } catch (_: Exception) {
            baseUrl
        }

        val self = RoomParticipant(id = clientId, name = username, isHost = isHost, isSelf = true)
        val existing = _state.value.participants.filterNot { it.id == clientId }
        _state.value = ListenTogetherState(
            connectionState = RoomConnectionState.CONNECTING,
            roomCode = code,
            isHost = isHost,
            username = username,
            serverUrl = baseUrl,
            serverLabel = hostLabel,
            participants = listOf(self) + existing,
            statusMessage = "Connecting to $hostLabel…"
        )

        val request = try {
            Request.Builder().url(wsUrl).build()
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                connectionState = RoomConnectionState.ERROR,
                statusMessage = "Invalid server URL"
            )
            return
        }

        socket = wsHttp.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (activeRoomCode != code) return
                val wasReconnect = reconnectAttempts > 0
                reconnectAttempts = 0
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
                if (!wasReconnect) {
                    onToast?.invoke(if (isHost) "Room ${cur.formattedCode} created" else "Joined room ${cur.formattedCode}")
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (activeRoomCode != code) return
                if (useNtfyPubSub) {
                    val env = try { JSONObject(text) } catch (_: Exception) { return }
                    if (env.optString("event") != "message") return
                    val inner = env.optString("message", "")
                    if (inner.isNotBlank()) handleIncoming(inner)
                } else {
                    handleIncoming(text)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeRoomCode != code) return
                if (reconnectAttempts < 3) {
                    reconnectAttempts++
                    val delayMs = (1500L * reconnectAttempts)
                    _state.value = _state.value.copy(
                        connectionState = RoomConnectionState.CONNECTING,
                        statusMessage = "Reconnecting to $hostLabel…"
                    )
                    val task = Runnable {
                        if (activeRoomCode == code) {
                            connect(code, isHost, username, customServerUrl)
                        }
                    }
                    pendingReconnect = task
                    mainHandler.postDelayed(task, delayMs)
                } else {
                    _state.value = _state.value.copy(
                        connectionState = RoomConnectionState.ERROR,
                        statusMessage = t.message ?: "Connection failed"
                    )
                }
            }

            override fun onClosed(webSocket: WebSocket, codeStatus: Int, reason: String) {
                if (activeRoomCode != code) return
                val cur = _state.value
                if (cur.connectionState != RoomConnectionState.DISCONNECTED) {
                    activeRoomCode = ""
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
        if (senderId == clientId || senderId.isBlank() || senderId.length > 64) return
        if (!senderId.matches(Regex("[A-Za-z0-9_-]+"))) return

        when (obj.optString("type", "")) {
            "join" -> {
                val senderName = obj.optString("senderName", "Guest").take(40).ifBlank { "Guest" }
                val senderIsHost = obj.optBoolean("isHost", false)
                if (senderIsHost) {
                    // A room has one host. A guest records the first host identity it sees;
                    // a host never accepts another client claiming host privileges.
                    if (cur.isHost) return
                    val knownHost = remoteHostId
                    if (knownHost != null && knownHost != senderId) return
                    remoteHostId = senderId
                } else if (senderId == remoteHostId) {
                    return
                }
                val updated = cur.participants.filterNot { it.id == senderId } +
                    RoomParticipant(id = senderId, name = senderName, isHost = senderIsHost, isSelf = false)
                _state.value = cur.copy(participants = updated)
                if (cur.isHost) {
                    broadcastRoster(updated)
                    // Immediately sync the newly joined guest to the current track & live timestamp
                    val t = lastHostTrack
                    if (t != null) {
                        val elapsed = if (lastHostPlaying && lastHostSentAtMs > 0L) {
                            (System.currentTimeMillis() - lastHostSentAtMs).coerceAtLeast(0L)
                        } else 0L
                        broadcastPlayback(t, lastHostPlaying, lastHostPosMs + elapsed, force = true)
                    }
                }
            }
            "leave" -> {
                val updated = cur.participants.filterNot { it.id == senderId }
                _state.value = cur.copy(participants = updated)
            }
            "roster" -> {
                val arr = obj.optJSONArray("participants") ?: return
                if (!cur.isHost) {
                    if (remoteHostId != null && senderId != remoteHostId) return
                    val senderClaimsHost = (0 until arr.length()).any { index ->
                        val participant = arr.optJSONObject(index)
                        participant != null && participant.optString("id") == senderId &&
                            participant.optBoolean("isHost", false)
                    }
                    if (!senderClaimsHost) return
                    if (remoteHostId == null) remoteHostId = senderId
                }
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
                if (!cur.isHost && senderId == remoteHostId) {
                    val trackObj = obj.optJSONObject("track") ?: return
                    val track = Track.fromJson(trackObj)
                    if (track.id.isNotBlank()) {
                        val isPlaying = obj.optBoolean("isPlaying", true)
                        val rawPos = obj.optLong("positionMs", 0L)
                        val sentAt = obj.optLong("sentAt", 0L)
                        val transitMs = if (isPlaying && sentAt > 0L) {
                            (System.currentTimeMillis() - sentAt).coerceIn(0L, 4000L)
                        } else 0L
                        onRemoteSync?.invoke(RoomSyncPayload(track, isPlaying, rawPos + transitMs))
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
        val payload = json.toString()
        if (useNtfyPubSub) {
            val url = publishUrl
            if (url.isBlank()) return
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Cache", "no")
                    .post(payload.toRequestBody(TEXT_PLAIN))
                    .build()
                wsHttp.newCall(req).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {}
                    override fun onResponse(call: Call, response: Response) {
                        response.close()
                    }
                })
            } catch (_: Exception) {}
        } else {
            try {
                socket?.send(payload)
            } catch (_: Exception) {}
        }
    }

    private fun cancelReconnect() {
        pendingReconnect?.let { mainHandler.removeCallbacks(it) }
        pendingReconnect = null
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
