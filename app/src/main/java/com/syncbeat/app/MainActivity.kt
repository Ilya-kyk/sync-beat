package com.syncbeat.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Black = Color(0xFF090E13)
private val Card = Color(0xFF151D25)
private val CardLight = Color(0xFF25313B)
private val Green = Color(0xFF20D6B0)
private val GreenDark = Color(0xFF0DB98C)
private val Gray = Color(0xFFADB8C3)

private data class Song(
    val id: Int,
    val name: String,
    val bpm: Int,
    val meter: String,
    val key: String,
    val lyrics: String
)

class MainActivity : ComponentActivity() {
    private lateinit var audio: AudioEngine
    private var syncClient: SyncClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audio = AudioEngine()
        setContent {
            SyncBeatRoot(audio) { syncClient = it }
        }
    }

    override fun onDestroy() {
        syncClient?.disconnect()
        if (::audio.isInitialized) audio.release()
        super.onDestroy()
    }
}

@Composable
private fun SyncBeatRoot(audio: AudioEngine, onClient: (SyncClient) -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    var bpm by remember { mutableIntStateOf(92) }
    var meter by remember { mutableStateOf("4/4") }
    var key by remember { mutableStateOf("G") }
    var playing by remember { mutableStateOf(false) }
    var lyricsExpanded by remember { mutableStateOf(true) }
    var nickname by remember { mutableStateOf("Ilya") }
    var server by remember { mutableStateOf("ws://192.168.1.10:8080") }
    var roomCode by remember { mutableStateOf("SB-48291") }
    var status by remember { mutableStateOf("Не подключено") }
    var room by remember { mutableStateOf("") }
    var myId by remember { mutableStateOf("") }
    var peers by remember { mutableStateOf(emptyList<Peer>()) }
    var error by remember { mutableStateOf("") }
    var sync by remember { mutableStateOf<SyncClient?>(null) }
    var quality by remember { mutableStateOf("—") }
    var rtt by remember { mutableStateOf(0.0) }
    var selectedId by remember { mutableIntStateOf(1) }
    var editingId by remember { mutableIntStateOf(1) }
    var nextId by remember { mutableIntStateOf(4) }

    val songs = remember {
        mutableStateListOf(
            Song(1, "Твоя любовь", 92, "4/4", "G",
                "G                 D\nТвоя любовь меня нашла\nEm                C\nИ жизнь мою переменила\n\nПрипев:\nG                 D\nСлава Тебе, Господь"),
            Song(2, "Бог благ", 110, "4/4", "D", "D                 A\nБог благ во все времена"),
            Song(3, "Ты достоин", 75, "4/4", "Em", "Em                C\nТы достоин всей хвалы")
        )
    }
    val current = songs.firstOrNull { it.id == selectedId } ?: songs.first()
    val isHost = peers.any { it.id == myId && it.leader }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Green,
        background = Black,
        surface = Card,
        onBackground = Color.White,
        onSurface = Color.White,
        onPrimary = Color.Black
    )) {
        Column(Modifier.fillMaxSize().background(Black)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("▥", color = Green, fontSize = 35.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("SYNC BEAT", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Синхронный метроном для команды", fontSize = 11.sp, color = Gray)
                }
                if (isHost) Text("♛ HOST", color = Green, fontSize = 12.sp)
            }
            Divider(color = Color(0xFF35424D))
            Box(Modifier.weight(1f)) {
                when (page) {
                    0 -> MetronomeTab(
                        bpm, { bpm = it.coerceIn(40, 220); audio.update(bpm, meter.substringBefore("/").toIntOrNull() ?: 4, 75, "classic"); sync?.settings(bpm, meter, "classic", 75) },
                        meter, { meter = it; audio.update(bpm, meter.substringBefore("/").toIntOrNull() ?: 4, 75, "classic"); sync?.settings(bpm, meter, "classic", 75) },
                        key, { key = it }, current, songs,
                        { id ->
                            selectedId = id
                            val song = songs.firstOrNull { it.id == id }
                            if (song != null) { bpm = song.bpm; meter = song.meter; key = song.key }
                        },
                        playing,
                        {
                            if (playing) {
                                sync?.stop()
                                audio.stop()
                                playing = false
                            } else {
                                audio.update(bpm, meter.substringBefore("/").toIntOrNull() ?: 4, 75, "classic")
                                if (room.isNotBlank()) sync?.start(bpm, meter, "classic", 75)
                                else audio.startAt(System.nanoTime() + 500_000_000L)
                                playing = true
                            }
                        },
                        lyricsExpanded, { lyricsExpanded = !lyricsExpanded }
                    )
                    1 -> SongsTab(
                        songs = songs,
                        selectedId = selectedId,
                        editingId = editingId,
                        onSelect = { selectedId = it; editingId = it },
                        onCreate = {
                            val newSong = Song(nextId, "Новая песня", 100, "4/4", "C", "")
                            nextId += 1
                            songs.add(newSong)
                            selectedId = newSong.id
                            editingId = newSong.id
                        },
                        onSave = { id, name, text, songBpm, songMeter, songKey ->
                            val index = songs.indexOfFirst { it.id == id }
                            if (index >= 0) songs[index] = Song(id, name, songBpm, songMeter, songKey, text)
                            if (selectedId == id) { bpm = songBpm; meter = songMeter; key = songKey }
                        },
                        onDelete = { id ->
                            if (songs.size > 1) {
                                songs.removeAll { it.id == id }
                                selectedId = songs.first().id
                                editingId = selectedId
                            }
                        }
                    )
                    else -> SettingsTab(
                        nickname, { nickname = it },
                        server, { server = it },
                        roomCode, { roomCode = it.uppercase() },
                        status, room, peers, isHost, quality, rtt, error,
                        onConnect = {
                            val listener = object : SyncClient.Listener {
                                override fun onStatus(text: String) { status = text }
                                override fun onConnected(id: String) { myId = id }
                                override fun onRoom(code: String, leaderId: String, members: List<Peer>) { room = code; peers = members }
                                override fun onClock(offsetNs: Long, rttMs: Double, qualityText: String) { rtt = rttMs; quality = qualityText }
                                override fun onSettings(b: Int, m: String, sound: String, volume: Int) {
                                    bpm = b; meter = m
                                    audio.update(b, m.substringBefore("/").toIntOrNull() ?: 4, volume, sound)
                                }
                                override fun onStart(localTargetNs: Long, b: Int, m: String, sound: String, volume: Int) {
                                    bpm = b; meter = m
                                    audio.update(b, m.substringBefore("/").toIntOrNull() ?: 4, volume, sound)
                                    audio.startAt(localTargetNs); playing = true
                                }
                                override fun onStop() { audio.stop(); playing = false }
                                override fun onError(text: String) { error = text }
                            }
                            val client = SyncClient(listener)
                            sync?.disconnect()
                            sync = client
                            onClient(client)
                            client.connect(server)
                        },
                        onDisconnect = {
                            sync?.disconnect()
                            sync = null
                            room = ""
                            peers = emptyList()
                            status = "Отключено"
                        },
                        onCreate = { sync?.create(roomCode, nickname) },
                        onJoin = { sync?.join(roomCode, nickname) },
                        onTransfer = { sync?.transfer(it) }
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF0C1218)).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                listOf("Метроном" to "♬", "Песни" to "♫", "Настройки" to "⚙").forEachIndexed { index, pair ->
                    val active = page == index
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(15.dp))
                            .background(if (active) Color(0xFF103D36) else Color.Transparent)
                            .clickable { page = index }.padding(vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(pair.second, color = if (active) Green else Gray, fontSize = 23.sp)
                        Text(pair.first, color = if (active) Green else Gray, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
        content = content
    )
}

@Composable
private fun MetronomeTab(
    bpm: Int, onBpm: (Int) -> Unit,
    meter: String, onMeter: (String) -> Unit,
    key: String, onKey: (String) -> Unit,
    song: Song, songs: List<Song>, onSong: (Int) -> Unit,
    playing: Boolean, onPlay: () -> Unit,
    lyricsExpanded: Boolean, onLyricsToggle: () -> Unit
) {
    var meterMenu by remember { mutableStateOf(false) }
    var keyMenu by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 17.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Текущая песня", color = Gray, fontSize = 12.sp)
                Text(song.name, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
            Text("‹", fontSize = 29.sp, modifier = Modifier.clickable {
                val i = songs.indexOfFirst { it.id == song.id }
                onSong(songs[(i - 1 + songs.size) % songs.size].id)
            }.padding(6.dp))
            Text("›", fontSize = 29.sp, modifier = Modifier.clickable {
                val i = songs.indexOfFirst { it.id == song.id }
                onSong(songs[(i + 1) % songs.size].id)
            }.padding(6.dp))
        }
        Panel {
            Text("Темп (BPM)", color = Gray, modifier = Modifier.align(Alignment.CenterHorizontally))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                CircleButton("−") { onBpm(bpm - 1) }
                Text("$bpm", fontSize = 51.sp, fontWeight = FontWeight.ExtraBold)
                CircleButton("+") { onBpm(bpm + 1) }
            }
            Slider(value = bpm.toFloat(), onValueChange = { onBpm(it.toInt()) }, valueRange = 40f..220f,
                colors = SliderDefaults.colors(thumbColor = Green, activeTrackColor = Green))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("40", color = Gray, fontSize = 12.sp)
                Text("220", color = Gray, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { meterMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(meter) }
                    DropdownMenu(expanded = meterMenu, onDismissRequest = { meterMenu = false }) {
                        listOf("2/4", "3/4", "4/4", "5/4", "6/8", "7/8").forEach {
                            DropdownMenuItem(text = { Text(it) }, onClick = { onMeter(it); meterMenu = false })
                        }
                    }
                }
                Box(Modifier.weight(1.3f)) {
                    OutlinedButton(onClick = { keyMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Тональность: $key") }
                    DropdownMenu(expanded = keyMenu, onDismissRequest = { keyMenu = false }) {
                        listOf("C", "D", "E", "F", "G", "A", "B", "Am", "Em", "Dm").forEach {
                            DropdownMenuItem(text = { Text(it) }, onClick = { onKey(it); keyMenu = false })
                        }
                    }
                }
            }
        }
        Panel {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Метроном", fontWeight = FontWeight.SemiBold)
                Text(meter, color = Gray)
            }
            val count = (meter.substringBefore("/").toIntOrNull() ?: 4).coerceIn(1, 8)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                (1..count).forEach { beat ->
                    Box(Modifier.size(51.dp).clip(CircleShape).background(if (beat == 1) Green else CardLight), contentAlignment = Alignment.Center) {
                        Text("$beat", color = if (beat == 1) Color.Black else Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Button(
                onClick = onPlay,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (playing) Color(0xFFB64D50) else GreenDark)
            ) { Text(if (playing) "Ⅱ  СТОП" else "▶  СТАРТ", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val i = songs.indexOfFirst { it.id == song.id }
                onSong(songs[(i - 1 + songs.size) % songs.size].id)
            }, modifier = Modifier.weight(1f)) { Text("◀ Предыдущая", fontSize = 11.sp) }
            OutlinedButton(onClick = {
                val i = songs.indexOfFirst { it.id == song.id }
                onSong(songs[(i + 1) % songs.size].id)
            }, modifier = Modifier.weight(1f)) { Text("Следующая ▶", fontSize = 11.sp) }
        }
        Panel {
            Row(Modifier.fillMaxWidth().clickable { onLyricsToggle() }, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Текст и аккорды", fontWeight = FontWeight.Bold)
                Text(if (lyricsExpanded) "⌃" else "⌄", color = Green)
            }
            if (lyricsExpanded) Text(song.lyrics.ifBlank { "Добавь текст песни во вкладке «Песни»." }, lineHeight = 22.sp)
        }
    }
}

@Composable
private fun CircleButton(label: String, onClick: () -> Unit) {
    Box(Modifier.size(47.dp).clip(CircleShape).background(CardLight).clickable { onClick() }, contentAlignment = Alignment.Center) {
        Text(label, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SongsTab(
    songs: List<Song>,
    selectedId: Int,
    editingId: Int,
    onSelect: (Int) -> Unit,
    onCreate: () -> Unit,
    onSave: (Int, String, String, Int, String, String) -> Unit,
    onDelete: (Int) -> Unit
) {
    val item = songs.firstOrNull { it.id == editingId } ?: songs.first()
    var title by remember(editingId) { mutableStateOf(item.name) }
    var lyrics by remember(editingId) { mutableStateOf(item.lyrics) }
    var bpm by remember(editingId) { mutableIntStateOf(item.bpm) }
    var meter by remember(editingId) { mutableStateOf(item.meter) }
    var key by remember(editingId) { mutableStateOf(item.key) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Песни", fontSize = 27.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
        Button(onClick = onCreate, modifier = Modifier.fillMaxWidth().height(46.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black)) {
            Text("＋  Создать песню", fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            songs.forEach { song ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                        .background(if (song.id == selectedId) Color(0xFF24343A) else Card)
                        .clickable { onSelect(song.id) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("♫", fontSize = 22.sp, modifier = Modifier.padding(end = 12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.name, fontWeight = FontWeight.Bold)
                        Text("${song.bpm} BPM · ${song.meter} · ${song.key}", color = Gray, fontSize = 12.sp)
                    }
                    Text("⋮", color = Gray)
                }
            }
            Surface(color = CardLight, shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)) {
                Text("✎  Редактор", modifier = Modifier.fillMaxWidth().padding(12.dp), color = Green, fontWeight = FontWeight.Bold)
            }
            Panel {
                Text("Название", color = Gray, fontSize = 12.sp)
                OutlinedTextField(value = title, onValueChange = { title = it }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Text("Текст и аккорды", color = Gray, fontSize = 12.sp)
                OutlinedTextField(value = lyrics, onValueChange = { lyrics = it }, modifier = Modifier.fillMaxWidth().height(150.dp))
                Text("Темп: $bpm BPM", color = Gray, fontSize = 12.sp)
                Slider(value = bpm.toFloat(), onValueChange = { bpm = it.toInt() }, valueRange = 40f..220f)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("3/4", "4/4", "6/8").forEach { value ->
                        FilterChip(selected = meter == value, onClick = { meter = value }, label = { Text(value) })
                    }
                }
                OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("Тональность") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onSave(item.id, title, lyrics, bpm, meter, key) }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black)) {
                        Text("▣ Сохранить")
                    }
                    OutlinedButton(onClick = { onDelete(item.id) }) { Text("Удалить") }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    nickname: String, onNickname: (String) -> Unit,
    server: String, onServer: (String) -> Unit,
    roomCode: String, onRoomCode: (String) -> Unit,
    status: String, room: String, peers: List<Peer>, isHost: Boolean,
    quality: String, rtt: Double, error: String,
    onConnect: () -> Unit, onDisconnect: () -> Unit,
    onCreate: () -> Unit, onJoin: () -> Unit, onTransfer: (String) -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 17.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Настройки", fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Panel {
            Text("♙  Мой профиль", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Никнейм", color = Gray, fontSize = 12.sp)
            OutlinedTextField(value = nickname, onValueChange = onNickname, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        Panel {
            Text("♧  Команда", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Button(onClick = onCreate, modifier = Modifier.weight(1f).height(60.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black)) {
                    Text("＋ Создать команду", textAlign = TextAlign.Center)
                }
                OutlinedButton(onClick = onJoin, modifier = Modifier.weight(1f).height(60.dp)) {
                    Text("↗ Присоединиться", textAlign = TextAlign.Center)
                }
            }
            Text("IP для подключения", color = Gray, fontSize = 12.sp)
            OutlinedTextField(value = server, onValueChange = onServer, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Button(onClick = onConnect, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = GreenDark)) {
                    Text("Подключить")
                }
                OutlinedButton(onClick = onDisconnect, modifier = Modifier.weight(1f)) { Text("Отключить") }
            }
            OutlinedTextField(value = roomCode, onValueChange = onRoomCode, modifier = Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("ID команды") })
            Text("Команда: ${if (room.isBlank()) roomCode else room}", color = Green, fontWeight = FontWeight.Bold)
            Text("Статус: $status", color = Gray, fontSize = 12.sp)
            Text("Синхронизация: $quality · RTT ${"%.1f".format(rtt)} ms", color = Gray, fontSize = 11.sp)
            if (error.isNotBlank()) Text(error, color = Color(0xFFFF8888), fontSize = 12.sp)
        }
        Panel {
            Text("♧  Участники (${peers.size})", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (peers.isEmpty()) Text("Пока нет подключённых участников", color = Gray, fontSize = 12.sp)
            peers.forEach { peer ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("●", color = Gray, fontSize = 23.sp)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(peer.nickname, fontWeight = FontWeight.Bold)
                        Text(if (peer.leader) "Организатор" else "Подключён", color = Gray, fontSize = 11.sp)
                    }
                    if (isHost && !peer.leader) {
                        OutlinedButton(onClick = { onTransfer(peer.id) }) { Text("Передать") }
                    }
                }
                Divider(color = Color(0xFF35424D))
            }
        }
    }
}
