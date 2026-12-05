package com.syncbeat.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val key: String,
    val bpm: Int,
    val meter: String,
    val content: String
)
data class SongPlaylist(val id: Long, val name: String)

class SongStore(context: Context) : SQLiteOpenHelper(context, "syncbeat_songs.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE songs(
            id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, artist TEXT NOT NULL DEFAULT '',
            song_key TEXT NOT NULL DEFAULT 'C', bpm INTEGER NOT NULL DEFAULT 120,
            meter TEXT NOT NULL DEFAULT '4/4', content TEXT NOT NULL DEFAULT '')""")
        db.execSQL("CREATE TABLE playlists(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE)")
        db.execSQL("""CREATE TABLE playlist_songs(
            playlist_id INTEGER NOT NULL, song_id INTEGER NOT NULL,
            position INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(playlist_id,song_id))""")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            fun remapIds(table: String, linkTable: String?, linkColumn: String?) {
                val oldIds = mutableListOf<Long>()
                db.rawQuery("SELECT id FROM $table", null).use { c -> while (c.moveToNext()) oldIds.add(c.getLong(0)) }
                oldIds.forEach { oldId ->
                    val newId = (UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE).coerceAtLeast(1L)
                    val values = ContentValues().apply { put("id", newId) }
                    db.update(table, values, "id=?", arrayOf(oldId.toString()))
                    if (linkTable != null && linkColumn != null) {
                        val linkValues = ContentValues().apply { put(linkColumn, newId) }
                        db.update(linkTable, linkValues, "$linkColumn=?", arrayOf(oldId.toString()))
                    }
                }
            }
            remapIds("songs", "playlist_songs", "song_id")
            remapIds("playlists", "playlist_songs", "playlist_id")
        }
    }

    fun allSongs(): List<Song> {
        val out = mutableListOf<Song>()
        readableDatabase.rawQuery("SELECT id,title,artist,song_key,bpm,meter,content FROM songs ORDER BY title COLLATE NOCASE", null).use { c ->
            while (c.moveToNext()) out.add(Song(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getString(5), c.getString(6)))
        }
        return out
    }
    private fun newStableId(): Long = (UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE).coerceAtLeast(1L)

    fun saveSong(song: Song): Long {
        val id = if (song.id == 0L) newStableId() else song.id
        val v = ContentValues().apply {
            put("id", id)
            put("title", song.title); put("artist", song.artist); put("song_key", song.key)
            put("bpm", song.bpm.coerceIn(40,300)); put("meter", song.meter); put("content", song.content)
        }
        writableDatabase.insertWithOnConflict("songs", null, v, SQLiteDatabase.CONFLICT_REPLACE)
        return id
    }
    fun deleteSong(id: Long) {
        writableDatabase.beginTransaction()
        try {
            writableDatabase.delete("playlist_songs", "song_id=?", arrayOf(id.toString()))
            writableDatabase.delete("songs", "id=?", arrayOf(id.toString()))
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
    }
    fun allPlaylists(): List<SongPlaylist> {
        val out = mutableListOf<SongPlaylist>()
        readableDatabase.rawQuery("SELECT id,name FROM playlists ORDER BY name COLLATE NOCASE", null).use { c ->
            while (c.moveToNext()) out.add(SongPlaylist(c.getLong(0), c.getString(1)))
        }
        return out
    }
    fun createPlaylist(name: String): Long {
        val clean = name.trim()
        if (clean.isBlank()) return -1L
        val existing = readableDatabase.rawQuery("SELECT id FROM playlists WHERE name=? COLLATE NOCASE LIMIT 1", arrayOf(clean)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }
        if (existing != 0L) return existing
        val id = newStableId()
        val v = ContentValues().apply { put("id", id); put("name", clean) }
        val result = writableDatabase.insertWithOnConflict("playlists", null, v, SQLiteDatabase.CONFLICT_IGNORE)
        return if (result == -1L) {
            readableDatabase.rawQuery("SELECT id FROM playlists WHERE name=? COLLATE NOCASE LIMIT 1", arrayOf(clean)).use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
        } else id
    }
    fun addSongToPlaylist(playlistId: Long, songId: Long) {
        var nextPosition = 0
        readableDatabase.rawQuery(
            "SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_songs WHERE playlist_id=?",
            arrayOf(playlistId.toString())
        ).use { c -> if (c.moveToFirst()) nextPosition = c.getInt(0) }
        val v = ContentValues().apply {
            put("playlist_id", playlistId); put("song_id", songId); put("position", nextPosition)
        }
        writableDatabase.insertWithOnConflict("playlist_songs", null, v, SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun songsInPlaylist(playlistId: Long): List<Song> {
        val out = mutableListOf<Song>()
        readableDatabase.rawQuery("""SELECT s.id,s.title,s.artist,s.song_key,s.bpm,s.meter,s.content
            FROM songs s JOIN playlist_songs p ON p.song_id=s.id
            WHERE p.playlist_id=? ORDER BY p.position,s.title COLLATE NOCASE""", arrayOf(playlistId.toString())).use { c ->
            while (c.moveToNext()) out.add(Song(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getString(5), c.getString(6)))
        }
        return out
    }

    fun exportLibrary(): JSONObject {
        val root = JSONObject()
        val songArray = JSONArray()
        allSongs().forEach { s -> songArray.put(JSONObject()
            .put("id", s.id).put("title", s.title).put("artist", s.artist).put("key", s.key)
            .put("bpm", s.bpm).put("meter", s.meter).put("content", s.content)) }
        val playlistArray = JSONArray()
        allPlaylists().forEach { p ->
            val ids = JSONArray()
            songsInPlaylist(p.id).forEach { ids.put(it.id) }
            playlistArray.put(JSONObject().put("id", p.id).put("name", p.name).put("songIds", ids))
        }
        return root.put("songs", songArray).put("playlists", playlistArray)
    }

    fun importLibrary(root: JSONObject) {
        // Merge by stable IDs. A device receiving another member's library must not
        // delete songs/playlists it created while offline.
        val db = writableDatabase
        db.beginTransaction()
        try {
            val songs = root.optJSONArray("songs") ?: JSONArray()
            val idMap = mutableMapOf<Long, Long>()
            for (i in 0 until songs.length()) {
                val song = songs.optJSONObject(i) ?: continue
                val remoteId = song.optLong("id")
                if (remoteId <= 0L) continue
                val values = ContentValues().apply {
                    put("id", remoteId)
                    put("title", song.optString("title")); put("artist", song.optString("artist"))
                    put("song_key", song.optString("key", "C")); put("bpm", song.optInt("bpm", 120).coerceIn(40,300))
                    put("meter", song.optString("meter", "4/4")); put("content", song.optString("content"))
                }
                db.insertWithOnConflict("songs", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                idMap[remoteId] = remoteId
            }
            val playlists = root.optJSONArray("playlists") ?: JSONArray()
            for (i in 0 until playlists.length()) {
                val playlist = playlists.optJSONObject(i) ?: continue
                val remotePlaylistId = playlist.optLong("id")
                val name = playlist.optString("name").trim()
                if (name.isBlank()) continue
                var localPlaylistId = if (remotePlaylistId > 0L) remotePlaylistId else 0L
                val byName = db.rawQuery("SELECT id FROM playlists WHERE name=? COLLATE NOCASE LIMIT 1", arrayOf(name)).use { c ->
                    if (c.moveToFirst()) c.getLong(0) else 0L
                }
                if (byName != 0L) localPlaylistId = byName
                else if (localPlaylistId > 0L) {
                    val values = ContentValues().apply { put("id", localPlaylistId); put("name", name) }
                    val inserted = db.insertWithOnConflict("playlists", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                    if (inserted == -1L) {
                        localPlaylistId = db.rawQuery("SELECT id FROM playlists WHERE name=? COLLATE NOCASE LIMIT 1", arrayOf(name)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                    }
                } else {
                    val values = ContentValues().apply { put("name", name) }
                    localPlaylistId = db.insertWithOnConflict("playlists", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                }
                if (localPlaylistId <= 0L) continue
                val ids = playlist.optJSONArray("songIds") ?: JSONArray()
                for (j in 0 until ids.length()) {
                    val remoteSongId = ids.optLong(j)
                    val localSongId = idMap[remoteSongId] ?: remoteSongId
                    val exists = db.rawQuery("SELECT 1 FROM songs WHERE id=?", arrayOf(localSongId.toString())).use { it.moveToFirst() }
                    if (!exists) continue
                    val link = ContentValues().apply {
                        put("playlist_id", localPlaylistId); put("song_id", localSongId); put("position", j)
                    }
                    db.insertWithOnConflict("playlist_songs", null, link, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}

object ChordTransposer {
    private val sharp = listOf("C","C#","D","D#","E","F","F#","G","G#","A","A#","B")
    private val flat = listOf("C","Db","D","Eb","E","F","Gb","G","Ab","A","Bb","B")
    private val chord = Regex("(?<![A-Za-zА-Яа-я0-9])([A-G](?:#|b)?)(maj7|maj|m7b5|min7|min|m7|m|dim7|dim|aug|sus2|sus4|sus|add9|13|11|9|7sus[24]?|7|6|5)?(?:/([A-G](?:#|b)?))?(?![A-Za-zА-Яа-я0-9])")
    fun transpose(text: String, semitones: Int): String {
        if (semitones == 0) return text
        return chord.replace(text) { match ->
            val token = match.value
            val rootMatch = Regex("^[A-G](?:#|b)?").find(token) ?: return@replace token
            val root = rootMatch.value
            val rootNew = shift(root, semitones)
            val suffix = match.groupValues[2]
            val bass = match.groupValues[3]
            rootNew + suffix + if (bass.isNotEmpty()) "/${shift(bass, semitones)}" else ""
        }
    }
    private fun shift(note: String, by: Int): String {
        val normalized = note.replace("Db","C#").replace("Eb","D#").replace("Gb","F#")
            .replace("Ab","G#").replace("Bb","A#")
        val index = sharp.indexOf(normalized).let { if (it < 0) 0 else it }
        val target = (index + by % 12 + 12) % 12
        return if (note.contains("b")) flat[target] else sharp[target]
    }
}
