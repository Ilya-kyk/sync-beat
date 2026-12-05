package com.syncbeat.app

import android.os.Bundle
import android.content.Intent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF080D12)
private val Panel = Color(0xFF121B23)
private val Panel2 = Color(0xFF1A2630)
private val Accent = Color(0xFF18D6B2)
private val AccentDark = Color(0xFF0A9E84)
private val Muted = Color(0xFF9BAAB5)
private val White = Color(0xFFF4F7F8)
private val Danger = Color(0xFFFF6B78)

private enum class AppTab(val title: String, val glyph: String) {
    METRONOME("Метроном", "♫"), SONGS("Песни", "♪"), PLAYLISTS("Плейлисты", "☷"),
    ROOM("Комната", "⌁"), SETTINGS("Настройки", "⚙")
}

class MainActivity : ComponentActivity() {
    private lateinit var audio: AudioEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Bg.toArgb()
        window.navigationBarColor = Bg.toArgb()
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = false
        audio = AudioEngine()
        setContent { SyncBeatScreen(audio) }
    }

    override fun onDestroy() {
        if (::audio.isInitialized) audio.release()
        super.onDestroy()
    }
}

@Composable
private fun SyncBeatScreen(audio: AudioEngine) {
    val context = LocalContext.current
    val store = remember { SongStore(context) }
    val scope = rememberCoroutineScope()

    var tab by remember { mutableStateOf(AppTab.METRONOME) }
    var client by remember { mutableStateOf<SyncClient?>(null) }
    var myId by remember { mutableStateOf("") }
    var leaderId by remember { mutableStateOf("") }
    var room by remember { mutableStateOf("") }
    var peers by remember { mutableStateOf(emptyList<Peer>()) }
    var status by remember { mutableStateOf("Не подключено") }
    var offsetNs by remember { mutableLongStateOf(0L) }
    var rttMs by remember { mutableDoubleStateOf(0.0) }
    var syncQuality by remember { mutableStateOf("Нет измерений") }
    var error by remember { mutableStateOf("") }

    var serverRunning by remember { mutableStateOf(SyncServerService.runningServer != null) }
    var serverIp by remember { mutableStateOf(SyncServerService.ipAddress) }
    var serverStatus by remember { mutableStateOf(if (SyncServerService.runningServer != null) "Сервер работает на этом телефоне" else "Сервер выключен") }
    var url by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("Музыкант") }
    var roomCode by remember { mutableStateOf("BAND01") }

    var bpm by remember { mutableIntStateOf(92) }
    var meter by remember { mutableStateOf("4/4") }
    var sound by remember { mutableStateOf("classic") }
    var volume by remember { mutableFloatStateOf(.8f) }
    var playing by remember { mutableStateOf(false) }
    var activeBeat by remember { mutableIntStateOf(0) }

    var songs by remember { mutableStateOf(store.allSongs()) }
    var playlists by remember { mutableStateOf(store.allPlaylists()) }
    var selectedSong by remember { mutableStateOf<Song?>(null) }
    var selectedPlaylist by remember { mutableStateOf<SongPlaylist?>(null) }
    var playlistSongs by remember { mutableStateOf(emptyList<Song>()) }
    var activePlaylistQueue by remember { mutableStateOf(emptyList<Song>()) }
    var activePlaylistIndex by remember { mutableIntStateOf(0) }
    var transpose by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var editorOpen by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf("") }
    var songKey by remember { mutableStateOf("C") }
    var songBpm by remember { mutableStateOf("92") }
    var songMeter by remember { mutableStateOf("4/4") }
    var content by remember { mutableStateOf("") }
    var playlistName by remember { mutableStateOf("") }
    var holyUrl by remember { mutableStateOf("") }
    var holyBusy by remember { mutableStateOf(false) }
    var holyMessage by remember { mutableStateOf("") }

    val isLeader = myId.isNotBlank() && leaderId == myId
    LaunchedEffect(playing, bpm, meter) {
        if (playing) {
            val count = meter.substringBefore('/').toIntOrNull()?.coerceIn(1, 12) ?: 4
            var beat = 0
            while (playing) {
                activeBeat = beat
                beat = (beat + 1) % count
                delay((60_000L / bpm.coerceIn(40, 300)).coerceAtLeast(1L))
            }
        } else activeBeat = 0
    }
    val inRoom = room.isNotBlank()

    LaunchedEffect(Unit) {
        while (true) {
            val active = SyncServerService.runningServer != null
            if (active != serverRunning) serverRunning = active
            if (active) {
                val ip = SyncServerService.ipAddress
                serverStatus = if (ip.isBlank()) "Сервер запущен, IP не найден" else "Сервер работает на этом телефоне"
                if (ip.isNotBlank() && ip != serverIp) {
                    serverIp = ip
                    if (url.isBlank()) url = "ws://$ip:8080"
                }
            } else {
                serverRunning = false
                if (SyncServerService.lastError.isNotBlank()) error = SyncServerService.lastError
                serverStatus = "Сервер выключен"
                serverIp = ""
            }
            delay(500L)
        }
    }

    fun refreshLibrary() {
        val selectedId = selectedSong?.id
        val playlistId = selectedPlaylist?.id
        songs = store.allSongs()
        playlists = store.allPlaylists()
        selectedSong = selectedId?.let { id -> songs.firstOrNull { it.id == id } }
        selectedPlaylist = playlistId?.let { id -> playlists.firstOrNull { it.id == id } }
        playlistSongs = selectedPlaylist?.let { store.songsInPlaylist(it.id) } ?: emptyList()
    }
    fun publishLibrary() {
        if (inRoom) client?.sendLibrary(store.exportLibrary())
    }
    fun chooseSong(song: Song, publish: Boolean = true, keepPlaylistQueue: Boolean = false) {
        if (!keepPlaylistQueue) { activePlaylistQueue = emptyList(); activePlaylistIndex = 0 }
        selectedSong = song
        transpose = 0
        bpm = song.bpm
        meter = song.meter
        audio.update(bpm, meter.substringBefore('/').toIntOrNull() ?: 4, (volume * 100).toInt(), sound)
        if (publish && isLeader) client?.selectSong(song.id, 0)
        tab = AppTab.METRONOME
    }
    fun updateTempo() {
        audio.update(bpm, meter.substringBefore('/').toIntOrNull() ?: 4, (volume * 100).toInt(), sound)
        if (isLeader && inRoom) client?.settings(bpm, meter, sound, (volume * 100).toInt())
    }
    fun openEditor(song: Song? = null) {
        title = song?.title ?: ""
        artist = song?.artist ?: ""
        songKey = song?.key ?: "C"
        songBpm = song?.bpm?.toString() ?: bpm.toString()
        songMeter = song?.meter ?: meter
        content = song?.content ?: ""
        selectedSong = song
        editorOpen = true
    }

    val listener = remember {
        object : SyncClient.Listener {
            override fun onStatus(text: String) {
                status = text
                if (text.startsWith("Нет соединения") || text == "Соединение закрыто") {
                    room = ""
                    leaderId = ""
                    peers = emptyList()
                }
            }
            override fun onConnected(id: String) { myId = id }
            override fun onRoom(code: String, leader: String, members: List<Peer>) {
                room = code
                leaderId = leader
                peers = members
                client?.sendLibrary(store.exportLibrary())
            }
            override fun onClock(offset: Long, rtt: Double, quality: String) {
                offsetNs = offset; rttMs = rtt; syncQuality = quality
            }
            override fun onSettings(b: Int, m: String, s: String, v: Int) {
                bpm = b; meter = m; sound = s; volume = v / 100f
                audio.update(b, m.substringBefore('/').toIntOrNull() ?: 4, v, s)
            }
            override fun onStart(target: Long, b: Int, m: String, s: String, v: Int) {
                bpm = b; meter = m; sound = s; volume = v / 100f
                audio.update(b, m.substringBefore('/').toIntOrNull() ?: 4, v, s)
                playing = audio.startAt(target)
                if (!playing) error = "Не удалось запустить аудио. Проверь громкость и перезапусти приложение."
            }
            override fun onStop() { audio.stop(); playing = false }
            override fun onError(text: String) { error = text }
            override fun onLibrary(library: org.json.JSONObject) {
                store.importLibrary(library)
                refreshLibrary()
            }
            override fun onSelectedSong(songId: Long, semitones: Int) {
                transpose = semitones
                val song = songs.firstOrNull { it.id == songId }
                if (songId == 0L) selectedSong = null
                else if (song != null) {
                    selectedSong = song
                    bpm = song.bpm
                    meter = song.meter
                    audio.update(bpm, meter.substringBefore('/').toIntOrNull() ?: 4, (volume * 100).toInt(), sound)
                }
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Accent, onPrimary = Color(0xFF06110F), background = Bg, surface = Panel,
        onBackground = White, onSurface = White, secondary = Accent, outline = Color(0xFF45535E),
        surfaceVariant = Panel2, onSurfaceVariant = Muted
    )) {
        Column(
            Modifier.fillMaxSize().background(Bg).windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            HeaderBar(status = status, room = room, isLeader = isLeader)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    AppTab.METRONOME -> MetronomePage(
                        bpm, { bpm = it; updateTempo() }, meter, { meter = it; updateTempo() },
                        sound, volume, playing, selectedSong, transpose, activeBeat, (!inRoom || isLeader),
                        onStart = {
                            error = ""
                            if (inRoom && !isLeader) error = "Запускать общий метроном может только лидер"
                            else if (inRoom) {
                                updateTempo()
                                client?.start(bpm, meter, sound, (volume * 100).toInt())
                            } else {
                                audio.update(bpm, meter.substringBefore('/').toIntOrNull() ?: 4, (volume * 100).toInt(), sound)
                                playing = audio.startAt(System.nanoTime() + 1_000_000_000L)
                                if (!playing) error = "Не удалось запустить аудио на этом устройстве"
                            }
                        },
                        onStop = {
                            if (inRoom && !isLeader) error = "Остановить общий метроном может только лидер"
                            else {
                                if (inRoom) client?.stop()
                                audio.stop(); playing = false
                            }
                        },
                        onPrevious = {
                            if (activePlaylistQueue.isNotEmpty()) {
                                activePlaylistIndex = (activePlaylistIndex - 1).coerceAtLeast(0)
                                chooseSong(activePlaylistQueue[activePlaylistIndex], keepPlaylistQueue = true)
                            } else {
                                val i = songs.indexOfFirst { it.id == selectedSong?.id }
                                if (songs.isNotEmpty()) chooseSong(songs[(i - 1).coerceAtLeast(0)])
                            }
                        },
                        onNext = {
                            if (activePlaylistQueue.isNotEmpty()) {
                                if (activePlaylistIndex < activePlaylistQueue.lastIndex) {
                                    activePlaylistIndex++
                                    chooseSong(activePlaylistQueue[activePlaylistIndex], keepPlaylistQueue = true)
                                } else {
                                    if (inRoom) client?.stop() else audio.stop()
                                    playing = false
                                    activePlaylistQueue = emptyList(); activePlaylistIndex = 0
                                }
                            } else {
                                val i = songs.indexOfFirst { it.id == selectedSong?.id }
                                if (songs.isNotEmpty()) chooseSong(songs[(i + 1).coerceAtMost(songs.lastIndex)])
                            }
                        },
                        onTranspose = { transpose = (transpose + it).coerceIn(-11, 11); if (isLeader) selectedSong?.let { s -> client?.selectSong(s.id, transpose) } },
                        onVolume = { volume = it; updateTempo() },
                        error = error
                    )
                    AppTab.SONGS -> SongsPage(
                        songs, search, { search = it }, selectedSong, transpose, true,
                        onSelect = { chooseSong(it) },
                        onEdit = { openEditor(it) },
                        onNew = { openEditor(null) },
                        onTranspose = { transpose = (transpose + it).coerceIn(-11, 11); if (isLeader) selectedSong?.let { s -> client?.selectSong(s.id, transpose) } },
                        onResetTranspose = { transpose = 0; if (isLeader) selectedSong?.let { s -> client?.selectSong(s.id, 0) } },
                        editorOpen = editorOpen, onCloseEditor = { editorOpen = false },
                        title = title, onTitle = { title = it }, artist = artist, onArtist = { artist = it },
                        key = songKey, onKey = { songKey = it }, songBpm = songBpm, onSongBpm = { songBpm = it.filter(Char::isDigit) },
                        songMeter = songMeter, onSongMeter = { songMeter = it }, content = content, onContent = { content = it },
                        onSave = {
                            if (title.isBlank()) error = "Укажи название песни"
                            else {
                                val id = store.saveSong(Song(selectedSong?.id ?: 0L, title.trim(), artist.trim(), songKey.trim().ifBlank { "C" },
                                    songBpm.toIntOrNull()?.coerceIn(40, 300) ?: 120, songMeter, content))
                                refreshLibrary()
                                selectedSong = songs.firstOrNull { it.id == id }
                                editorOpen = false
                                publishLibrary()
                            }
                        },
                        onDelete = {
                            selectedSong?.let { store.deleteSong(it.id) }
                            selectedSong = null; editorOpen = false
                            refreshLibrary(); publishLibrary()
                            if (isLeader) client?.selectSong(0L, 0)
                        },
                        holyUrl = holyUrl, onHolyUrl = { holyUrl = it; holyMessage = "" },
                        holyBusy = holyBusy, holyMessage = holyMessage,
                        onHolyImport = {
                            if (holyUrl.isBlank()) holyMessage = "Вставь ссылку на страницу песни"
                            else {
                                holyBusy = true; holyMessage = "Загружаю страницу…"
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) { runCatching { HolyChordsImporter.import(holyUrl) } }
                                    result.onSuccess { imported ->
                                        val id = store.saveSong(Song(0L, imported.title, imported.artist, imported.key, imported.bpm, imported.meter, imported.content))
                                        refreshLibrary()
                                        selectedSong = songs.firstOrNull { it.id == id }
                                        holyMessage = "Импортировано: ${imported.title}"
                                        holyUrl = ""
                                        publishLibrary()
                                        if (isLeader) client?.selectSong(id, 0)
                                        editorOpen = false
                                    }.onFailure { holyMessage = it.message ?: "Не удалось импортировать песню" }
                                    holyBusy = false
                                }
                            }
                        }
                    )
                    AppTab.PLAYLISTS -> PlaylistsPage(
                        playlists, playlistName, { playlistName = it }, selectedPlaylist, playlistSongs, selectedSong,
                        true, (!inRoom || isLeader),
                        onCreate = {
                            if (playlistName.isNotBlank()) {
                                store.createPlaylist(playlistName.trim()); playlistName = ""; refreshLibrary(); publishLibrary()
                            }
                        },
                        onOpen = { selectedPlaylist = it; playlistSongs = store.songsInPlaylist(it.id) },
                        onAddSelected = {
                            selectedPlaylist?.let { p -> selectedSong?.let { store.addSongToPlaylist(p.id, it.id) } }
                            refreshLibrary(); publishLibrary()
                        },
                        onOpenSong = { chooseSong(it) },
                        onStartPlaylist = { queue ->
                            if (queue.isNotEmpty()) {
                                if (inRoom && !isLeader) error = "В команде запускать плейлист может только ведущее устройство"
                                else {
                                    activePlaylistQueue = queue
                                    activePlaylistIndex = 0
                                    val first = queue.first()
                                    chooseSong(first, keepPlaylistQueue = true)
                                    if (inRoom) client?.start(first.bpm, first.meter, sound, (volume * 100).toInt())
                                    else {
                                        audio.update(first.bpm, first.meter.substringBefore('/').toIntOrNull() ?: 4, (volume * 100).toInt(), sound)
                                        playing = audio.startAt(System.nanoTime() + 1_000_000_000L)
                                        if (!playing) error = "Не удалось запустить аудио на этом устройстве"
                                    }
                                }
                            }
                        }
                    )
                    AppTab.ROOM -> RoomPage(
                        serverRunning, serverIp, serverStatus, url, { url = it }, nickname, { nickname = it },
                        roomCode, { roomCode = it.uppercase() }, status, room, isLeader, peers,
                        syncQuality, rttMs, offsetNs, error,
                        onToggleServer = {
                            if (!serverRunning) {
                                try {
                                    context.startForegroundService(Intent(context, SyncServerService::class.java).setAction(SyncServerService.ACTION_START))
                                    serverStatus = "Запускаю сервер…"
                                    error = ""
                                } catch (e: Exception) { error = e.message ?: "Не удалось запустить сервер" }
                            } else {
                                context.startService(Intent(context, SyncServerService::class.java).setAction(SyncServerService.ACTION_STOP))
                                serverRunning = false
                                serverIp = ""
                                serverStatus = "Сервер выключен"
                            }
                        },
                        onConnect = {
                            if (url.isBlank()) error = "Укажи WebSocket адрес"
                            else {
                                error = ""
                                client?.disconnect()
                                client = SyncClient(listener).also { it.connect(url.trim()) }
                            }
                        },
                        onDisconnect = { client?.disconnect(); client = null; room = ""; peers = emptyList(); status = "Отключено" },
                        onCreate = { if (client == null) error = "Сначала подключись" else client?.create(roomCode, nickname) },
                        onJoin = { if (client == null) error = "Сначала подключись" else client?.join(roomCode, nickname) },
                        onLeave = { client?.leave(); room = ""; peers = emptyList() }
                    )
                    AppTab.SETTINGS -> SettingsPage(sound, { sound = it; updateTempo() }, volume, { volume = it; updateTempo() }, syncQuality)
                }
            }
            BottomBar(tab) { tab = it }
        }
    }
}

@Composable
private fun HeaderBar(status: String, room: String, isLeader: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(Bg).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("▥", color = Accent, fontSize = 30.sp, fontWeight = FontWeight.Black)
            Column {
                Text("SYNC BEAT", color = White, fontSize = 19.sp, fontWeight = FontWeight.Black, letterSpacing = 1.5.sp)
                Text("Музыкальная синхронизация", color = Muted, fontSize = 10.sp)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (status.contains("установлено")) "● ONLINE" else "● OFFLINE", color = if (status.contains("установлено")) Accent else Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            if (room.isNotBlank()) Text(if (isLeader) "ЛИДЕР · $room" else "УЧАСТНИК · $room", color = Accent, fontSize = 9.sp)
        }
    }
    HorizontalDivider(color = Color(0xFF28343D))
}

@Composable
private fun BottomBar(selected: AppTab, onSelect: (AppTab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF0D141B)).padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically
    ) {
        AppTab.values().forEach { tab ->
            val active = selected == tab
            Column(
                Modifier.weight(1f).padding(horizontal = 2.dp).background(if (active) Color(0xFF103B35) else Color.Transparent, RoundedCornerShape(16.dp))
                    .clickable { onSelect(tab) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(tab.glyph, color = if (active) Accent else Muted, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(tab.title, color = if (active) Accent else Muted, fontSize = 9.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PageColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp)) {
            androidx.compose.foundation.rememberScrollState()
            Column(Modifier.fillMaxSize().padding(bottom = 4.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable
private fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Panel),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
}

@Composable
private fun SectionTitle(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        if (subtitle != null) Text(subtitle, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun TealButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(30.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF06110F), disabledContainerColor = Color(0xFF34434A))
    ) { Text(text, fontWeight = FontWeight.Bold) }
}

@Composable
private fun OutlinePill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 42.dp), shape = RoundedCornerShape(28.dp)) {
        Text(text, color = Accent, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MetronomePage(
    bpm: Int, onBpm: (Int) -> Unit, meter: String, onMeter: (String) -> Unit,
    sound: String, volume: Float, playing: Boolean, song: Song?, transpose: Int, activeBeat: Int, canControl: Boolean,
    onStart: () -> Unit, onStop: () -> Unit, onPrevious: () -> Unit, onNext: () -> Unit,
    onTranspose: (Int) -> Unit, onVolume: (Float) -> Unit, error: String
) {
    PageColumn {
        if (song != null) {
            PanelCard {
                Text("ТЕКУЩАЯ ПЕСНЯ", color = Muted, fontSize = 11.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(song.title, color = White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("${song.artist} · ${ChordTransposer.transpose(song.key, transpose)} · ${song.bpm} BPM", color = Muted, fontSize = 12.sp)
                    }
                    Text("♫", color = Accent, fontSize = 26.sp)
                }
                if (song.content.isNotBlank()) Text(ChordTransposer.transpose(song.content, transpose).take(300), color = White, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
        PanelCard {
            Text("Темп (BPM)", color = Muted, fontSize = 15.sp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                RoundControl("−", enabled = canControl) { onBpm((bpm - 1).coerceAtLeast(40)) }
                Text("$bpm", color = White, fontSize = 58.sp, fontWeight = FontWeight.Black)
                RoundControl("+", enabled = canControl) { onBpm((bpm + 1).coerceAtMost(300)) }
            }
            Slider(value = bpm.toFloat(), onValueChange = { onBpm(it.toInt()) }, enabled = canControl, valueRange = 40f..220f,
                colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color(0xFF4C4558)))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("40", color = Muted, fontSize = 11.sp); Text("220", color = Muted, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                var expanded by remember { mutableStateOf(false) }
                Box(Modifier.weight(1f)) {
                    OutlinePill(meter, { if (canControl) expanded = true }, Modifier.fillMaxWidth())
                    DropdownMenu(expanded, { expanded = false }) {
                        listOf("2/4","3/4","4/4","5/4","6/8","7/8","9/8","12/8").forEach {
                            DropdownMenuItem(text = { Text(it) }, onClick = { onMeter(it); expanded = false })
                        }
                    }
                }
                OutlinePill("Тональность: ${song?.let { ChordTransposer.transpose(it.key, transpose) } ?: "—"}", { if (song != null) onTranspose(1) }, Modifier.weight(1.3f))
            }
        }
        PanelCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Метроном", color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(meter, color = Muted, fontSize = 17.sp)
            }
            val beats = meter.substringBefore('/').toIntOrNull()?.coerceIn(1, 12) ?: 4
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                repeat(beats.coerceAtMost(8)) { i ->
                    val lit = playing && i == activeBeat
                    Box(Modifier.size(58.dp).background(if (lit || (!playing && i == 0)) Accent else Panel2, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", color = if (lit || (!playing && i == 0)) Color(0xFF06110F) else White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            TealButton(if (playing) "Ⅱ  ПАУЗА / СТОП" else "▶  СТАРТ", { if (playing) onStop() else onStart() }, Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinePill("◂ Предыдущая", onPrevious, Modifier.weight(1f))
                OutlinePill("Следующая ▸", onNext, Modifier.weight(1f))
            }
            if (error.isNotBlank()) Text(error, color = Danger, fontSize = 12.sp)
        }
    }
}

@Composable
private fun RoundControl(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.size(54.dp).background(Panel2, CircleShape).clickable(enabled = enabled) { onClick() }, contentAlignment = Alignment.Center) {
        Text(label, color = if (enabled) White else Muted, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SongsPage(
    songs: List<Song>, search: String, onSearch: (String) -> Unit, selected: Song?, transpose: Int, isLeader: Boolean,
    onSelect: (Song) -> Unit, onEdit: (Song) -> Unit, onNew: () -> Unit, onTranspose: (Int) -> Unit, onResetTranspose: () -> Unit,
    editorOpen: Boolean, onCloseEditor: () -> Unit, title: String, onTitle: (String) -> Unit,
    artist: String, onArtist: (String) -> Unit, key: String, onKey: (String) -> Unit,
    songBpm: String, onSongBpm: (String) -> Unit, songMeter: String, onSongMeter: (String) -> Unit,
    content: String, onContent: (String) -> Unit, onSave: () -> Unit, onDelete: () -> Unit,
    holyUrl: String, onHolyUrl: (String) -> Unit, holyBusy: Boolean, holyMessage: String, onHolyImport: () -> Unit
) {
    PageColumn {
        SectionTitle("Песни", "${songs.size} песен в библиотеке")
        OutlinedTextField(search, onSearch, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Поиск песен…") }, shape = RoundedCornerShape(24.dp))
        if (selected != null && !editorOpen) {
            PanelCard {
                Text(selected.title, color = White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("${selected.artist} · ${selected.bpm} BPM · ${selected.meter}", color = Muted, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinePill("−", { onTranspose(-1) })
                    Text("Тональность ${ChordTransposer.transpose(selected.key, transpose)}", color = Accent, fontWeight = FontWeight.Bold)
                    OutlinePill("+", { onTranspose(1) })
                    TextButton(onClick = onResetTranspose) { Text("Сброс", color = Muted) }
                }
                Text(ChordTransposer.transpose(selected.content, transpose), color = White, fontSize = 15.sp)
                if (isLeader) OutlinePill("✎ Редактировать", { onEdit(selected) }, Modifier.fillMaxWidth())
            }
        }
        if (isLeader) TealButton("+ Добавить песню", onNew, Modifier.fillMaxWidth())
        if (editorOpen && isLeader) {
            PanelCard {
                SectionTitle("Новая песня / редактирование")
                Text("Импорт с HolyChords", color = Accent, fontWeight = FontWeight.Bold)
                OutlinedTextField(holyUrl, onHolyUrl, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Ссылка на holychords.pro") })
                TealButton(if (holyBusy) "Импортирую…" else "↓ Импортировать", onHolyImport, Modifier.fillMaxWidth(), !holyBusy)
                if (holyMessage.isNotBlank()) Text(holyMessage, color = if (holyMessage.startsWith("Импортировано")) Accent else Muted, fontSize = 12.sp)
                HorizontalDivider(color = Color(0xFF34414A))
                OutlinedTextField(title, onTitle, Modifier.fillMaxWidth(), label = { Text("Название") }, singleLine = true)
                OutlinedTextField(artist, onArtist, Modifier.fillMaxWidth(), label = { Text("Исполнитель") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(key, onKey, Modifier.weight(1f), label = { Text("Тональность") }, singleLine = true)
                    OutlinedTextField(songBpm, onSongBpm, Modifier.weight(1f), label = { Text("BPM") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                OutlinedTextField(songMeter, onSongMeter, Modifier.fillMaxWidth(), label = { Text("Размер") }, singleLine = true)
                OutlinedTextField(content, onContent, Modifier.fillMaxWidth(), label = { Text("Текст и аккорды") }, minLines = 6)
                TealButton("Сохранить песню", onSave, Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinePill("Отмена", onCloseEditor, Modifier.weight(1f))
                    OutlinePill("Удалить", onDelete, Modifier.weight(1f))
                }
            }
        }
        val filtered = songs.filter { it.title.contains(search, true) || it.artist.contains(search, true) }
        if (filtered.isEmpty()) Text("Песен пока нет. Добавь первую песню или импортируй её по ссылке.", color = Muted)
        filtered.forEach { song ->
            Row(
                Modifier.fillMaxWidth().background(if (selected?.id == song.id) Color(0xFF103A35) else Panel, RoundedCornerShape(15.dp))
                    .clickable { onSelect(song) }.padding(13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(song.title, color = White, fontWeight = FontWeight.SemiBold)
                    Text("${song.artist} · ${song.key} · ${song.bpm} BPM", color = Muted, fontSize = 11.sp)
                }
                Text("›", color = Accent, fontSize = 25.sp)
            }
        }
        Text("Добавлять и редактировать песни можно с любого устройства. В подключённой команде плейлист запускает ведущий.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun PlaylistsPage(
    playlists: List<SongPlaylist>, playlistName: String, onName: (String) -> Unit,
    selected: SongPlaylist?, playlistSongs: List<Song>, selectedSong: Song?, isLeader: Boolean, canStartPlaylist: Boolean,
    onCreate: () -> Unit, onOpen: (SongPlaylist) -> Unit, onAddSelected: () -> Unit, onOpenSong: (Song) -> Unit,
    onStartPlaylist: (List<Song>) -> Unit
) {
    PageColumn {
        SectionTitle("Плейлисты", "Подготовь порядок песен для служения")
        if (isLeader) {
            PanelCard {
                OutlinedTextField(playlistName, onName, Modifier.fillMaxWidth(), label = { Text("Название плейлиста") }, singleLine = true)
                TealButton("+ Создать плейлист", onCreate, Modifier.fillMaxWidth())
            }
        }
        playlists.forEach { playlist ->
            Row(
                Modifier.fillMaxWidth().background(if (selected?.id == playlist.id) Color(0xFF103A35) else Panel, RoundedCornerShape(15.dp))
                    .clickable { onOpen(playlist) }.padding(15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("☷", color = Accent, fontSize = 23.sp)
                Spacer(Modifier.width(12.dp))
                Text(playlist.name, color = White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("›", color = Accent, fontSize = 24.sp)
            }
        }
        if (selected != null) {
            PanelCard {
                SectionTitle(selected.name, "${playlistSongs.size} песен")
                if (isLeader) OutlinePill("+ Добавить выбранную песню", onAddSelected, Modifier.fillMaxWidth())
                TealButton("▶  Запустить плейлист", { onStartPlaylist(playlistSongs) }, Modifier.fillMaxWidth(), playlistSongs.isNotEmpty() && canStartPlaylist)
                if (!canStartPlaylist) Text("В подключённой команде запуск плейлиста доступен только ведущему.", color = Muted, fontSize = 11.sp)
                playlistSongs.forEachIndexed { index, song ->
                    Row(Modifier.fillMaxWidth().clickable { onOpenSong(song) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${index + 1}", color = Accent, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(12.dp))
                        Text(song.title, color = White, modifier = Modifier.weight(1f))
                        Text("›", color = Muted)
                    }
                }
            }
        }
        if (playlists.isEmpty()) Text("Создай первый плейлист, например «Воскресное служение».", color = Muted)
    }
}

@Composable
private fun RoomPage(
    serverRunning: Boolean, serverIp: String, serverStatus: String, url: String, onUrl: (String) -> Unit,
    nickname: String, onNickname: (String) -> Unit, roomCode: String, onRoomCode: (String) -> Unit,
    status: String, room: String, isLeader: Boolean, peers: List<Peer>, quality: String, rtt: Double, offset: Long, error: String,
    onToggleServer: () -> Unit, onConnect: () -> Unit, onDisconnect: () -> Unit,
    onCreate: () -> Unit, onJoin: () -> Unit, onLeave: () -> Unit
) {
    PageColumn {
        SectionTitle("Комната", "Синхронизация устройств по локальной сети")
        PanelCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(if (serverRunning) "Сервер запущен" else "Сервер выключен", color = if (serverRunning) Accent else White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(serverStatus, color = Muted, fontSize = 11.sp)
                }
                Text("⌁", color = Accent, fontSize = 30.sp)
            }
            if (serverIp.isNotBlank()) {
                Text("IP-адрес для команды", color = Muted, fontSize = 11.sp)
                Text("ws://$serverIp:8080", color = White, fontWeight = FontWeight.Bold)
            }
            TealButton(if (serverRunning) "■ Остановить сервер" else "▶ Запустить сервер на телефоне", onToggleServer, Modifier.fillMaxWidth())
            Text("Телефоны должны быть в одной Wi‑Fi сети. Компьютер не нужен.", color = Muted, fontSize = 11.sp)
        }
        PanelCard {
            SectionTitle("Подключение")
            OutlinedTextField(url, onUrl, Modifier.fillMaxWidth(), label = { Text("Адрес WebSocket") }, placeholder = { Text("ws://192.168.1.10:8080") }, singleLine = true)
            OutlinedTextField(nickname, onNickname, Modifier.fillMaxWidth(), label = { Text("Имя участника") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TealButton("Подключиться", onConnect, Modifier.weight(1f))
                OutlinePill("Отключить", onDisconnect, Modifier.weight(1f))
            }
            OutlinedTextField(roomCode, onRoomCode, Modifier.fillMaxWidth(), label = { Text("Код комнаты") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TealButton("Создать", onCreate, Modifier.weight(1f))
                OutlinePill("Войти", onJoin, Modifier.weight(1f))
                if (room.isNotBlank()) OutlinePill("Выйти", onLeave)
            }
            Text("Статус: $status", color = Muted, fontSize = 11.sp)
            if (room.isNotBlank()) Text("Комната $room · ${if (isLeader) "Лидер" else "Участник"}", color = Accent, fontWeight = FontWeight.Bold)
            Text("Синхронизация: $quality · RTT ${"%.1f".format(rtt)} мс · смещение ${offset / 1_000_000} мс", color = Muted, fontSize = 11.sp)
            if (error.isNotBlank()) Text(error, color = Danger, fontSize = 12.sp)
        }
        PanelCard {
            SectionTitle("Участники", "${peers.size} подключено")
            peers.forEach { peer ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(peer.nickname, color = White)
                    Text(if (peer.leader) "ЛИДЕР" else "ONLINE", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                HorizontalDivider(color = Color(0xFF2A3640))
            }
        }
    }
}

@Composable
private fun SettingsPage(sound: String, onSound: (String) -> Unit, volume: Float, onVolume: (Float) -> Unit, syncQuality: String) {
    PageColumn {
        SectionTitle("Настройки", "Звук и работа приложения")
        PanelCard {
            Text("Звук метронома", color = White, fontWeight = FontWeight.Bold)
            listOf("classic" to "Классический", "wood" to "Деревянный", "soft" to "Мягкий", "digital" to "Цифровой").forEach { (id, label) ->
                Row(Modifier.fillMaxWidth().clickable { onSound(id) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (sound == id) "●" else "○", color = Accent)
                    Spacer(Modifier.width(12.dp))
                    Text(label, color = White)
                }
            }
            Text("Громкость ${(volume * 100).toInt()}%", color = Muted)
            Slider(volume, onVolume, colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent))
        }
        PanelCard {
            Text("Состояние синхронизации", color = White, fontWeight = FontWeight.Bold)
            Text(syncQuality, color = Accent)
            Text("Для наилучшего результата подключи все устройства к одной точке Wi‑Fi и отключи энергосбережение для приложения.", color = Muted, fontSize = 12.sp)
        }
    }
}
