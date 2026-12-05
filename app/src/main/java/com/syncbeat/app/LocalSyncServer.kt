package com.syncbeat.app

import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/** Native Kotlin WebSocket server. Uses the same JSON protocol as the former Node.js server. */
class LocalSyncServer(port: Int = DEFAULT_PORT) : WebSocketServer(InetSocketAddress("0.0.0.0", port)) {
    companion object { const val DEFAULT_PORT = 8080 }
    private data class Client(val id: String, var room: String? = null, var nickname: String = "Музыкант")
    private data class Member(val client: Client, val socket: WebSocket)
    private data class Room(val members: LinkedHashMap<String, Member> = linkedMapOf(), var leaderId: String, var state: JSONObject)
    private val clients = ConcurrentHashMap<WebSocket, Client>()
    private val rooms = ConcurrentHashMap<String, Room>()
    private val random = SecureRandom()
    init { isReuseAddr = true }

    override fun onStart() { println("SYNC BEAT local server started on ${address}") }
    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        val id = ByteArray(6).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        clients[conn] = Client(id)
        send(conn, JSONObject().put("type", "welcome").put("id", id))
    }
    override fun onMessage(conn: WebSocket, message: String) {
        val m = try { JSONObject(message) } catch (_: Exception) { return }
        val c = clients[conn] ?: return
        when (m.optString("type")) {
            "clock" -> {
                val t1 = System.nanoTime(); val t2 = System.nanoTime()
                send(conn, JSONObject().put("type", "clock").put("t0", m.optString("t0")).put("t1", t1.toString()).put("t2", t2.toString()))
            }
            "create", "join" -> joinRoom(conn, c, m)
            "leave" -> detach(conn)
            "transfer" -> {
                val r = c.room?.let { rooms[it] } ?: return
                if (c.id != r.leaderId) { sendError(conn, "Только лидер может передать управление"); return }
                val target = m.optJSONObject("data")?.optString("targetId") ?: return
                if (!r.members.containsKey(target)) return
                r.leaderId = target; broadcast(c.room!!, membersMessage(r))
            }
            "settings", "start", "stop" -> updateState(conn, c, m)
        }
    }
    private fun joinRoom(conn: WebSocket, c: Client, m: JSONObject) {
        val code = m.optString("room").trim().uppercase()
        if (!code.matches(Regex("^[A-Z0-9_-]{3,16}$"))) { sendError(conn, "Код комнаты должен быть 3–16 символов A-Z, 0-9, _ или -"); return }
        if (c.room != null) detach(conn)
        var r = rooms[code]
        if (m.optString("type") == "create") {
            if (r != null) { sendError(conn, "Такая комната уже существует"); return }
            r = Room(leaderId = c.id, state = JSONObject().put("bpm",120).put("meter","4/4").put("sound","classic").put("volume",75).put("playing",false).put("startAt",JSONObject.NULL))
            rooms[code] = r
        } else if (r == null) { sendError(conn, "Комната не найдена"); return }
        c.room = code; c.nickname = m.optString("nickname", "Музыкант").take(32)
        r!!.members[c.id] = Member(c, conn)
        send(conn, JSONObject().put("type","room").put("room",code).put("leaderId",r.leaderId).put("members",peers(r)).put("state",JSONObject(r.state.toString())))
        broadcast(code, membersMessage(r))
    }
    private fun updateState(conn: WebSocket, c: Client, m: JSONObject) {
        val code = c.room ?: return; val r = rooms[code] ?: return
        if (c.id != r.leaderId) { sendError(conn, "Команды управления доступны только лидеру"); return }
        val d = m.optJSONObject("data") ?: JSONObject()
        when (m.optString("type")) {
            "settings" -> r.state = JSONObject(r.state.toString()).put("bpm",d.optInt("bpm",120).coerceIn(40,300)).put("meter",d.optString("meter",r.state.optString("meter","4/4"))).put("sound",d.optString("sound",r.state.optString("sound","classic"))).put("volume",d.optInt("volume",75).coerceIn(0,100))
            "start" -> r.state = JSONObject().put("bpm",d.optInt("bpm",120).coerceIn(40,300)).put("meter",d.optString("meter","4/4")).put("sound",d.optString("sound","classic")).put("volume",d.optInt("volume",75).coerceIn(0,100)).put("playing",true).put("startAt",(System.nanoTime()+2_500_000_000L).toString())
            "stop" -> r.state = JSONObject(r.state.toString()).put("playing",false).put("startAt",JSONObject.NULL)
        }
        broadcast(code, JSONObject().put("type","state").put("state",JSONObject(r.state.toString())))
    }
    private fun detach(conn: WebSocket) {
        val c = clients[conn] ?: return; val code = c.room ?: return; c.room = null
        val r = rooms[code] ?: return; r.members.remove(c.id)
        if (r.members.isEmpty()) { rooms.remove(code); return }
        if (r.leaderId == c.id) r.leaderId = r.members.keys.first()
        broadcast(code, membersMessage(r))
    }
    private fun peers(r: Room) = JSONArray().also { a -> r.members.values.forEach { a.put(JSONObject().put("id",it.client.id).put("nickname",it.client.nickname)) } }
    private fun membersMessage(r: Room) = JSONObject().put("type","members").put("leaderId",r.leaderId).put("members",peers(r))
    private fun broadcast(code: String, message: JSONObject) { rooms[code]?.members?.values?.forEach { send(it.socket,message) } }
    private fun sendError(conn: WebSocket, text: String) = send(conn,JSONObject().put("type","error").put("message",text))
    private fun send(conn: WebSocket, message: JSONObject) { if (conn.isOpen) try { conn.send(message.toString()) } catch (_: Exception) {} }
    override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) { detach(conn); clients.remove(conn) }
    override fun onError(conn: WebSocket?, ex: Exception) { ex.printStackTrace() }
}
