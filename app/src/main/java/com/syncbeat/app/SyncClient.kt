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
    }
    private val client = OkHttpClient.Builder()
        .pingInterval(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()
    private var socket: WebSocket? = null
    private var myId = ""
    private var room = ""
    @Volatile private var offsetNs = 0L // server monotonic = client monotonic + offset
    private data class Sample(val offset: Long, val rtt: Long)
    private val samples = mutableListOf<Sample>()
    private var syncRunnable: Runnable? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    fun connect(url: String) {
        disconnect()
        listener.onStatus("Подключение…")
        val req = Request.Builder().url(url).build()
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                listener.onStatus("Соединение установлено")
                startClockSync()
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try { handle(JSONObject(text)) } catch (e: Exception) { listener.onError("Ошибка сообщения: ${e.message}") }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                listener.onStatus("Нет соединения: ${t.message}")
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                listener.onStatus("Соединение закрыто")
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
            "welcome" -> { myId = m.optString("id"); listener.onConnected(myId) }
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
                    listener.onClock(offsetNs, medianRtt / 1_000_000.0, quality)
                }
            }
            "room" -> {
                room = m.optString("room")
                listener.onRoom(room, m.optString("leaderId"), peersFrom(m.optJSONArray("members"), m.optString("leaderId")))
                val state = m.optJSONObject("state")
                if (state != null) applyState(state)
            }
            "members" -> listener.onRoom(room, m.optString("leaderId"), peersFrom(m.optJSONArray("members"), m.optString("leaderId")))
            "state" -> m.optJSONObject("state")?.let { applyState(it) }
            "error" -> listener.onError(m.optString("message"))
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
        listener.onSettings(bpm, meter, sound, volume)
        if (s.optBoolean("playing")) {
            val serverTarget = s.optString("startAt").toLongOrNull() ?: return
            val localTarget = serverTarget - offsetNs
            listener.onStart(localTarget, bpm, meter, sound, volume)
        } else listener.onStop()
    }

    fun create(code: String, nickname: String) {
        room = code.uppercase()
        send(JSONObject().put("type", "create").put("room", room).put("nickname", nickname))
    }
    fun join(code: String, nickname: String) {
        room = code.uppercase()
        send(JSONObject().put("type", "join").put("room", room).put("nickname", nickname))
    }
    fun leave() { send(JSONObject().put("type", "leave")); room = "" }
    fun settings(bpm: Int, meter: String, sound: String, volume: Int) {
        send(JSONObject().put("type", "settings").put("data", JSONObject()
            .put("bpm", bpm).put("meter", meter).put("sound", sound).put("volume", volume)))
    }
    fun start(bpm: Int, meter: String, sound: String, volume: Int) {
        send(JSONObject().put("type", "start").put("data", JSONObject()
            .put("bpm", bpm).put("meter", meter).put("sound", sound).put("volume", volume)))
    }
    fun stop() { send(JSONObject().put("type", "stop")) }
    fun transfer(id: String) { send(JSONObject().put("type", "transfer").put("data", JSONObject().put("targetId", id))) }
    private fun send(m: JSONObject) { socket?.send(m.toString()) }
    fun disconnect() {
        syncRunnable?.let { handler.removeCallbacks(it) }
        syncRunnable = null
        socket?.close(1000, "disconnect")
        socket = null
    }
}
