package com.syncbeat.app

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoWSD
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

/**
 * WebSocket room coordinator hosted directly by this Android phone.
 * Other phones connect to ws://PHONE_WIFI_IP:8080.
 */
class EmbeddedSyncServer(port: Int = 8080) : NanoWSD(port) {
    private data class Client(
        val id: String,
        var nickname: String = "Музыкант",
        var room: String? = null,
        var ws: NanoWSD.WebSocket? = null
    )
    private data class Room(
        val members: LinkedHashMap<String, Client> = LinkedHashMap(),
        var leaderId: String,
        var state: JSONObject = JSONObject(),
        var library: JSONObject = JSONObject().put("songs", org.json.JSONArray()).put("playlists", org.json.JSONArray()),
        var selectedSongId: Long = 0L,
        var transpose: Int = 0
    )
    private val lock = Any()
    private val clients = ConcurrentHashMap<NanoWSD.WebSocket, Client>()
    private val rooms = LinkedHashMap<String, Room>()

    override fun openWebSocket(handshake: NanoHTTPD.IHTTPSession): NanoWSD.WebSocket {
        return object : NanoWSD.WebSocket(handshake) {
            private lateinit var client: Client
            override fun onOpen() {
                val id = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                client = Client(id, ws = this)
                clients[this] = client
                this.send(JSONObject().put("type", "welcome").put("id", id).toString())
            }
            override fun onClose(code: NanoWSD.WebSocketFrame.CloseCode, reason: String, initiatedByRemote: Boolean) {
                detach(this)
                clients.remove(this)
            }
            override fun onMessage(message: NanoWSD.WebSocketFrame) {
                try { handle(this, JSONObject(message.textPayload)) }
                catch (e: Exception) { sendError(this, "Некорректное сообщение: ${e.message}") }
            }
            override fun onPong(pong: NanoWSD.WebSocketFrame) {}
            override fun onException(exception: IOException) {
                detach(this)
                clients.remove(this)
            }
        }
    }

    private fun sendError(ws: NanoWSD.WebSocket, message: String) {
        try { ws.send(JSONObject().put("type", "error").put("message", message).toString()) } catch (_: Exception) {}
    }
    private fun send(ws: NanoWSD.WebSocket?, obj: JSONObject) {
        if (ws == null) return
        try { ws.send(obj.toString()) } catch (_: Exception) {}
    }
    private fun peers(r: Room): org.json.JSONArray {
        val a = org.json.JSONArray()
        r.members.values.forEach { a.put(JSONObject().put("id", it.id).put("nickname", it.nickname)) }
        return a
    }
    private fun broadcast(code: String, obj: JSONObject) {
        val room = rooms[code] ?: return
        room.members.values.toList().forEach { send(it.ws, obj) }
    }
    private fun membersMessage(code: String, r: Room) =
        JSONObject().put("type", "members").put("leaderId", r.leaderId).put("members", peers(r))

    private fun detach(ws: NanoWSD.WebSocket) = synchronized(lock) {
        val c = clients[ws] ?: return@synchronized
        val code = c.room ?: return@synchronized
        c.room = null
        val r = rooms[code] ?: return@synchronized
        r.members.remove(c.id)
        if (r.members.isEmpty()) rooms.remove(code)
        else {
            if (r.leaderId == c.id) r.leaderId = r.members.keys.first()
            broadcast(code, membersMessage(code, r))
        }
    }

    private fun handle(ws: NanoWSD.WebSocket, m: JSONObject) = synchronized(lock) {
        val c = clients[ws] ?: return@synchronized
        when (m.optString("type")) {
            "clock" -> {
                val t1 = System.nanoTime()
                val t2 = System.nanoTime()
                send(ws, JSONObject().put("type", "clock").put("t0", m.optString("t0"))
                    .put("t1", t1.toString()).put("t2", t2.toString()))
                return@synchronized
            }
            "create", "join", "reconnect" -> {
                val code = m.optString("room").uppercase().trim()
                if (!code.matches(Regex("[A-Z0-9_-]{3,16}"))) {
                    sendError(ws, "Код комнаты должен быть 3–16 символов A-Z, 0-9, _ или -")
                    return@synchronized
                }
                val previousRoom = c.room
                c.room = null
                previousRoom?.let { old ->
                    rooms[old]?.let { oldRoom ->
                        oldRoom.members.remove(c.id)
                        if (oldRoom.members.isEmpty()) rooms.remove(old)
                        else {
                            if (oldRoom.leaderId == c.id) oldRoom.leaderId = oldRoom.members.keys.first()
                            broadcast(old, membersMessage(old, oldRoom))
                        }
                    }
                }
                var r = rooms[code]
                val action = m.optString("type")
                if (action == "create") {
                    if (r != null) { sendError(ws, "Такая комната уже существует"); return@synchronized }
                    r = newRoom(c.id)
                    rooms[code] = r
                } else if (action == "reconnect" && r == null && m.optBoolean("wasLeader")) {
                    r = newRoom(c.id)
                    rooms[code] = r
                } else if (r == null) {
                    sendError(ws, "Комната не найдена. Попроси лидера создать её заново.")
                    return@synchronized
                }
                c.room = code
                c.nickname = m.optString("nickname", "Музыкант").take(32)
                if (action == "reconnect" && m.optBoolean("wasLeader")) r!!.leaderId = c.id
                r!!.members[c.id] = c
                send(ws, JSONObject().put("type", "room").put("room", code)
                    .put("leaderId", r.leaderId).put("members", peers(r)).put("state", r.state))
                broadcast(code, membersMessage(code, r))
                send(ws, JSONObject().put("type", "library").put("data", r.library))
                send(ws, JSONObject().put("type", "selectedSong")
                    .put("songId", r.selectedSongId).put("transpose", r.transpose))
                if (r.state.optBoolean("playing")) {
                    val newStart = System.nanoTime() + 2_500_000_000L
                    r.state = JSONObject(r.state.toString()).put("startAt", newStart.toString())
                    broadcast(code, JSONObject().put("type", "state").put("state", r.state))
                }
            }
            "leave" -> detach(ws)
            else -> {
                val code = c.room ?: return@synchronized
                val r = rooms[code] ?: return@synchronized
                if (m.optString("type") == "transfer") {
                    if (c.id != r.leaderId) { sendError(ws, "Только лидер может передать управление"); return@synchronized }
                    val target = m.optJSONObject("data")?.optString("targetId") ?: ""
                    if (!r.members.containsKey(target)) return@synchronized
                    r.leaderId = target
                    broadcast(code, membersMessage(code, r))
                    return@synchronized
                }
                val action = m.optString("type")
                val d = m.optJSONObject("data") ?: JSONObject()
                if (action == "library") {
                    r.library = mergeLibraries(r.library, d)
                    broadcast(code, JSONObject().put("type", "library").put("data", r.library))
                    return@synchronized
                }
                if (c.id != r.leaderId) { sendError(ws, "Управление метрономом и плейлистом доступно только ведущему"); return@synchronized }
                when (action) {
                    "selectSong" -> {
                        r.selectedSongId = d.optLong("songId")
                        r.transpose = d.optInt("transpose").coerceIn(-11, 11)
                        broadcast(code, JSONObject().put("type", "selectedSong")
                            .put("songId", r.selectedSongId).put("transpose", r.transpose))
                        return@synchronized
                    }
                    "settings" -> r.state = JSONObject(r.state.toString())
                        .put("bpm", d.optInt("bpm", 120).coerceIn(40, 300))
                        .put("meter", d.optString("meter", r.state.optString("meter", "4/4")))
                        .put("sound", d.optString("sound", r.state.optString("sound", "classic")))
                        .put("volume", d.optInt("volume", 75).coerceIn(0, 100))
                    "start" -> r.state = JSONObject()
                        .put("bpm", d.optInt("bpm", 120).coerceIn(40, 300))
                        .put("meter", d.optString("meter", "4/4"))
                        .put("sound", d.optString("sound", "classic"))
                        .put("volume", d.optInt("volume", 75).coerceIn(0, 100))
                        .put("playing", true).put("startAt", (System.nanoTime() + 2_500_000_000L).toString())
                    "stop" -> r.state = JSONObject(r.state.toString()).put("playing", false).put("startAt", JSONObject.NULL)
                    else -> return@synchronized
                }
                broadcast(code, JSONObject().put("type", "state").put("state", r.state))
            }
        }
    }


    private fun mergeLibraries(current: JSONObject, incoming: JSONObject): JSONObject {
        val songs = LinkedHashMap<String, JSONObject>()
        fun collectSongs(array: org.json.JSONArray?) {
            if (array == null) return
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id")
                if (id.isNotBlank() && id != "0") songs[id] = JSONObject(item.toString())
            }
        }
        collectSongs(current.optJSONArray("songs"))
        collectSongs(incoming.optJSONArray("songs"))

        val playlists = LinkedHashMap<String, JSONObject>()
        fun collectPlaylists(array: org.json.JSONArray?) {
            if (array == null) return
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id")
                if (id.isBlank() || id == "0") continue
                val previous = playlists[id]
                val merged = if (previous == null) JSONObject(item.toString()) else JSONObject(previous.toString())
                val ids = LinkedHashSet<String>()
                val oldIds = merged.optJSONArray("songIds")
                if (oldIds != null) for (j in 0 until oldIds.length()) ids.add(oldIds.optString(j))
                val newIds = item.optJSONArray("songIds")
                if (newIds != null) for (j in 0 until newIds.length()) ids.add(newIds.optString(j))
                val result = org.json.JSONArray()
                ids.forEach { result.put(it.toLongOrNull() ?: it) }
                merged.put("songIds", result)
                if (item.has("name")) merged.put("name", item.optString("name"))
                playlists[id] = merged
            }
        }
        collectPlaylists(current.optJSONArray("playlists"))
        collectPlaylists(incoming.optJSONArray("playlists"))
        val songArray = org.json.JSONArray(); songs.values.forEach { songArray.put(it) }
        val playlistArray = org.json.JSONArray(); playlists.values.forEach { playlistArray.put(it) }
        return JSONObject().put("songs", songArray).put("playlists", playlistArray)
    }

    private fun newRoom(leaderId: String) = Room(
        leaderId = leaderId,
        state = JSONObject().put("bpm", 120).put("meter", "4/4").put("sound", "classic")
            .put("volume", 75).put("playing", false).put("startAt", JSONObject.NULL)
    )

    fun startServer() {
        start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
    }

    fun stopServer() {
        try { stop() } catch (_: Exception) {}
    }

    fun wifiIpv4Address(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            val ordered = interfaces.sortedBy { if (it.name.lowercase().startsWith("wlan") || it.name.lowercase().startsWith("wifi")) 0 else 1 }
            ordered.flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { addr ->
                    !addr.isLoopbackAddress && (
                        addr.hostAddress.startsWith("192.") ||
                        addr.hostAddress.startsWith("10.") ||
                        addr.hostAddress.startsWith("172.")
                    )
                }?.hostAddress
        } catch (_: Exception) { null }
    }
}
