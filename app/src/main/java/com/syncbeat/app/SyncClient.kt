package com.syncbeat.app

import android.os.SystemClock
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.max

data class Peer(val id: String, val nickname: String, val leader: Boolean)

class SyncClient(private val listener: Listener) {
    interface Listener {
        fun onStatus(text: String)
        fun onConnected(id: String)
        fun onRoom(code: String, leaderId: String, peers: List<Peer>)
        fun onClock(offsetNs: Long, rttMs: Double, quality: String)
        fun onSettings(bpm: Int, meter: String, sound: String, volume: Int)
        fun onStart(localTargetNs: Long, bpm: Int, meter: String, sound: String, volume: Int)
        fun onStop()
        fun onError(text: String)
        fun onLibrary(library: JSONObject)
        fun onSelectedSong(songId: Long, transpose: Int)
    }
    private val client = OkHttpClient.Builder()
        .pingInterval(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()
    private var socket: WebSocket? = null
    private var myId = ""
    private var room = ""
    @Volatile private var endpoint = ""
    @Volatile private var shouldReconnect = false
    @Volatile private var reconnectAttempt = 0
    @Volatile private var lastNickname = "Музыкант"
    @Volatile private var lastRoomAction = ""
    @Volatile private var lastWasLeader = false
    private var reconnectRunnable: Runnable? = null
    @Volatile private var offsetNs = 0L // server monotonic = client monotonic + offset
    private data class Sample(val offset: Long, val rtt: Long)
    private val samples = mutableListOf<Sample>()
    private var syncRunnable: Runnable? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun onUi(action: () -> Unit) { handler.post(action) }

    fun connect(url: String) {
        disconnect()
        endpoint = url.trim()
        shouldReconnect = true
        reconnectAttempt = 0
        openSocket()
    }

    private fun openSocket() {
        val url = endpoint
        onUi { listener.onStatus(if (reconnectAttempt == 0) "Подключение…" else "Повторное подключение…") }
        val req = try {
            require(url.startsWith("ws://") || url.startsWith("wss://")) { "Адрес должен начинаться с ws:// или wss://" }
            Request.Builder().url(url).build()
        } catch (e: Exception) {
            onUi { listener.onStatus("Ошибка адреса сервера") }
            onUi { listener.onError(e.message ?: "Проверь адрес сервера") }
            return
        }
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                onUi { listener.onStatus("Соединение установлено") }
                startClockSync()
                if (lastRoomAction.isNotBlank() && room.isNotBlank()) {
                    send(JSONObject().put("type", "reconnect").put("room", room)
                        .put("nickname", lastNickname).put("wasLeader", lastWasLeader))
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try { handle(JSONObject(text)) } catch (e: Exception) { onUi { listener.onError("Ошибка сообщения: ${e.message}") } }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                syncRunnable?.let { handler.removeCallbacks(it) }
                syncRunnable = null
                onUi { listener.onStatus("Нет соединения: ${t.message}") }
                scheduleReconnect()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onUi { listener.onStatus("Соединение закрыто") }
                scheduleReconnect()
            }
        })
    }

    private fun nowNs() = System.nanoTime()

    private fun startClockSync() {
        syncRunnable = object : Runnable {
            override fun run() {
                val t0 = nowNs()
                send(JSONObject().put("type", "clock").put("t0", t0.toString()))
                handler.postDelayed(this, 700L)
            }
        }
        handler.post(syncRunnable!!)
    }

    private fun handle(m: JSONObject) {
        when (m.optString("type")) {
            "welcome" -> { myId = m.optString("id"); onUi { listener.onConnected(myId) } }
            "clock" -> {
                val t0 = m.optString("t0").toLongOrNull() ?: return
                val t1 = m.optString("t1").toLongOrNull() ?: return
                val t2 = m.optString("t2").toLongOrNull() ?: return
                val t3 = nowNs()
                val rtt = max(0L, (t3 - t0) - (t2 - t1))
                val offset = ((t1 - t0) + (t2 - t3)) / 2L
                synchronized(samples) {
                    samples.add(Sample(offset, rtt))
                    if (samples.size > 30) samples.removeAt(0)
                    val best = samples.sortedBy { it.rtt }.take(8)
                    offsetNs = if (best.isNotEmpty()) best.map { it.offset }.sorted()[best.size / 2] else offset
                    val medianRtt = if (best.isNotEmpty()) best.map { it.rtt }.sorted()[best.size / 2] else rtt
                    val quality = when {
                        medianRtt < 8_000_000L -> "Отлично"
                        medianRtt < 25_000_000L -> "Хорошо"
                        medianRtt < 60_000_000L -> "Нестабильно"
                        else -> "Плохо"
                    }
                    onUi { listener.onClock(offsetNs, medianRtt / 1_000_000.0, quality) }
                }
            }
            "room" -> {
                room = m.optString("room")
                onUi { listener.onRoom(room, m.optString("leaderId"), peersFrom(m.optJSONArray("members"), m.optString("leaderId"))) }
                val state = m.optJSONObject("state")
                if (state != null) applyState(state)
            }
            "members" -> onUi { listener.onRoom(room, m.optString("leaderId"), peersFrom(m.optJSONArray("members"), m.optString("leaderId"))) }
            "state" -> m.optJSONObject("state")?.let { applyState(it) }
            "library" -> m.optJSONObject("data")?.let { library -> onUi { listener.onLibrary(library) } }
            "selectedSong" -> onUi { listener.onSelectedSong(m.optLong("songId"), m.optInt("transpose")) }
            "error" -> onUi { listener.onError(m.optString("message")) }
        }
    }

    private fun peersFrom(a: org.json.JSONArray?, leader: String): List<Peer> {
        val out = mutableListOf<Peer>()
        if (a != null) for (i in 0 until a.length()) {
            val p = a.optJSONObject(i) ?: continue
            out.add(Peer(p.optString("id"), p.optString("nickname"), p.optString("id") == leader))
        }
        return out
    }

    private fun applyState(s: JSONObject) {
        val bpm = s.optInt("bpm", 120)
        val meter = s.optString("meter", "4/4")
        val sound = s.optString("sound", "classic")
        val volume = s.optInt("volume", 75)
        onUi { listener.onSettings(bpm, meter, sound, volume) }
        if (s.optBoolean("playing")) {
            var serverTarget = s.optString("startAt").toLongOrNull() ?: return
            val periodNs = 60_000_000_000L / bpm.coerceIn(40, 300)
            val serverNow = nowNs() + offsetNs
            if (serverTarget <= serverNow) {
                val missed = serverNow - serverTarget
                serverTarget += ((missed / periodNs) + 1L) * periodNs
            }
            val localTarget = serverTarget - offsetNs
            onUi { listener.onStart(localTarget, bpm, meter, sound, volume) }
        } else onUi { listener.onStop() }
    }

    private fun scheduleReconnect() {
        if (!shouldReconnect || endpoint.isBlank()) return
        reconnectRunnable?.let { handler.removeCallbacks(it) }
        reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(8)
        val delayMs = minOf(15_000L, 700L * (1L shl (reconnectAttempt - 1)))
        reconnectRunnable = Runnable { if (shouldReconnect) openSocket() }
        handler.postDelayed(reconnectRunnable!!, delayMs)
    }

    fun create(code: String, nickname: String) {
        room = code.uppercase()
        lastNickname = nickname
        lastRoomAction = "create"
        lastWasLeader = true
        send(JSONObject().put("type", "create").put("room", room).put("nickname", nickname))
    }
    fun join(code: String, nickname: String) {
        room = code.uppercase()
        lastNickname = nickname
        lastRoomAction = "join"
        lastWasLeader = false
        send(JSONObject().put("type", "join").put("room", room).put("nickname", nickname))
    }
    fun leave() {
        send(JSONObject().put("type", "leave"))
        room = ""
        lastRoomAction = ""
        lastWasLeader = false
    }
    fun settings(bpm: Int, meter: String, sound: String, volume: Int) {
        send(JSONObject().put("type", "settings").put("data", JSONObject()
            .put("bpm", bpm).put("meter", meter).put("sound", sound).put("volume", volume)))
    }
    fun start(bpm: Int, meter: String, sound: String, volume: Int) {
        send(JSONObject().put("type", "start").put("data", JSONObject()
            .put("bpm", bpm).put("meter", meter).put("sound", sound).put("volume", volume)))
    }
    fun stop() { send(JSONObject().put("type", "stop")) }
    fun sendLibrary(library: JSONObject) {
        send(JSONObject().put("type", "library").put("data", library))
    }
    fun selectSong(songId: Long, transpose: Int) {
        send(JSONObject().put("type", "selectSong").put("data", JSONObject()
            .put("songId", songId).put("transpose", transpose)))
    }
    fun transfer(id: String) { send(JSONObject().put("type", "transfer").put("data", JSONObject().put("targetId", id))) }
    private fun send(m: JSONObject) {
        val current = socket
        if (current == null || !current.send(m.toString())) {
            onUi { listener.onError("Нет активного соединения с сервером. Сначала подключись и дождись статуса «Соединение установлено».") }
        }
    }
    fun disconnect() {
        shouldReconnect = false
        reconnectRunnable?.let { handler.removeCallbacks(it) }
        reconnectRunnable = null
        syncRunnable?.let { handler.removeCallbacks(it) }
        syncRunnable = null
        socket?.close(1000, "disconnect")
        socket = null
        room = ""
        lastRoomAction = ""
    }
}
