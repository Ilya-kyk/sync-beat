package com.syncbeat.app

import android.os.Bundle
import android.content.Intent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF0D0F12)
private val Panel = Color(0xFF191D24)
private val Accent = Color(0xFFD8FF55)
private val Muted = Color(0xFF9AA2AF)

class MainActivity : ComponentActivity() {
    private lateinit var audio: AudioEngine
    private lateinit var sync: SyncClient
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audio = AudioEngine()
        setContent { SyncBeatScreen(audio) { created -> sync = created } }
    }
    override fun onDestroy() { if (::sync.isInitialized) sync.disconnect(); if (::audio.isInitialized) audio.release(); super.onDestroy() }
}

@Composable
private fun SyncBeatScreen(audio: AudioEngine, onClientCreated: (SyncClient) -> Unit) {
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var client by remember { mutableStateOf<SyncClient?>(null) }
    var url by remember { mutableStateOf("ws://192.168.1.10:8080") }
    var nick by remember { mutableStateOf("Музыкант") }
    var roomCode by remember { mutableStateOf("BAND01") }
    var bpm by remember { mutableIntStateOf(120) }
    var meter by remember { mutableStateOf("4/4") }
    var sound by remember { mutableStateOf("classic") }
    var volume by remember { mutableFloatStateOf(.75f) }
    var status by remember { mutableStateOf("Не подключено") }
    var room by remember { mutableStateOf("") }
    var peers by remember { mutableStateOf(listOf<Peer>()) }
    var leaderId by remember { mutableStateOf("") }
    var myId by remember { mutableStateOf("") }
    var offset by remember { mutableLongStateOf(0L) }
    var rtt by remember { mutableDoubleStateOf(0.0) }
    var quality by remember { mutableStateOf("Нет измерений") }
    var playing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var localServerRunning by remember { mutableStateOf(LocalServerService.running) }
    var localServerIp by remember { mutableStateOf(LocalServerService.localIpv4() ?: "") }
    val listener = remember {
        object : SyncClient.Listener {
            override fun onStatus(text: String) { status = text }
            override fun onConnected(id: String) { myId = id }
            override fun onRoom(code: String, leader: String, members: List<Peer>) { room = code; leaderId = leader; peers = members }
            override fun onClock(offsetNs: Long, rttMs: Double, q: String) { offset = offsetNs; rtt = rttMs; quality = q }
            override fun onSettings(b: Int, m: String, s: String, v: Int) { bpm = b; meter = m; sound = s; volume = v / 100f; audio.update(b, m.substringBefore('/').toIntOrNull() ?: 4, v, s) }
            override fun onStart(target: Long, b: Int, m: String, s: String, v: Int) {
                bpm=b;meter=m;sound=s;volume=v/100f;audio.update(b,m.substringBefore('/').toIntOrNull()?:4,v,s);audio.startAt(target);playing=true
            }
            override fun onStop() { audio.stop(); playing=false }
            override fun onError(text: String) { error=text }
        }
    }
    val isLeader = peers.any { it.id == myId && it.leader }
    MaterialTheme(colorScheme = darkColorScheme(background = Bg, surface = Panel, primary = Accent, onPrimary = Color.Black)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal=18.dp), verticalArrangement=Arrangement.spacedBy(13.dp), contentPadding=PaddingValues(top=24.dp,bottom=30.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.SpaceBetween) {
                        Column { Text("SYNC BEAT", fontSize=23.sp, fontWeight=FontWeight.Black, letterSpacing=3.sp); Text("LOCAL WI-FI · PRECISION ENGINE", color=Muted, fontSize=10.sp) }
                        Text(if (status.contains("установлено")) "ONLINE" else "OFFLINE", color=Accent, fontSize=11.sp)
                    }
                }
                item {
                    Card(colors=CardDefaults.cardColors(containerColor=Panel), shape=RoundedCornerShape(22.dp)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment=Alignment.CenterHorizontally) {
                            Text("TEMPO", color=Muted, fontSize=11.sp, letterSpacing=2.sp)
                            Text("$bpm", fontSize=86.sp, fontWeight=FontWeight.Black, color=Color.White)
                            Text("BPM", color=Muted, fontSize=12.sp)
                            Slider(value=bpm.toFloat(), onValueChange={bpm=it.toInt();audio.update(bpm,meter.substringBefore('/').toIntOrNull()?:4,(volume*100).toInt(),sound)}, valueRange=40f..300f, colors=SliderDefaults.colors(thumbColor=Accent,activeTrackColor=Accent))
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) {
                                OutlinedButton(onClick={bpm=(bpm-5).coerceAtLeast(40);audio.update(bpm,meter.substringBefore('/').toIntOrNull()?:4,(volume*100).toInt(),sound)}) { Text("-5") }
                                OutlinedButton(onClick={bpm=(bpm-1).coerceAtLeast(40);audio.update(bpm,meter.substringBefore('/').toIntOrNull()?:4,(volume*100).toInt(),sound)}) { Text("-1") }
                                Button(onClick={
                                    if (playing) { client?.stop();audio.stop();playing=false }
                                    else if (room.isNotEmpty()) { audio.update(bpm,meter.substringBefore('/').toIntOrNull()?:4,(volume*100).toInt(),sound);client?.start(bpm,meter,sound,(volume*100).toInt()) }
                                    else { audio.update(bpm,meter.substringBefore('/').toIntOrNull()?:4,(volume*100).toInt(),sound);audio.startAt(System.nanoTime()+1_000_000_000L);playing=true }
                                }, colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Color.Black), modifier=Modifier.size(66.dp), shape=RoundedCornerShape(50)) { Text(if(playing) "Ⅱ" else "▶",fontSize=24.sp) }
                                OutlinedButton(onClick={bpm=(bpm+1).coerceAtMost(300);audio.update(bpm,meter.substringBefore('/').toIntOrNull()?:4,(volume*100).toInt(),sound)}) { Text("+1") }
                                OutlinedButton(onClick={bpm=(bpm+5).coerceAtMost(300);audio.update(bpm,meter.substringBefore('/').toIntOrNull()?:4,(volume*100).toInt(),sound)}) { Text("+5") }
                            }
                        }
                    }
                }
                item {
                    Card(colors=CardDefaults.cardColors(containerColor=Panel)) {
                        Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            Text("НАСТРОЙКИ МЕТРОНОМА", fontWeight=FontWeight.Bold)
                            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text("Размер", color=Muted, fontSize=12.sp)
                                    var expanded by remember { mutableStateOf(false) }
                                    Box {
                                        OutlinedButton(onClick={expanded=true}, modifier=Modifier.fillMaxWidth()) { Text(meter) }
                                        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
                                            listOf("2/4","3/4","4/4","5/4","6/8","7/8","9/8","12/8").forEach { DropdownMenuItem(text={Text(it)},onClick={meter=it;expanded=false;audio.update(bpm,meter.substringBefore('/').toInt(),(volume*100).toInt(),sound);client?.settings(bpm,meter,sound,(volume*100).toInt())}) }
                                        }
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("Звук", color=Muted, fontSize=12.sp)
                                    var expanded by remember { mutableStateOf(false) }
                                    Box {
                                        OutlinedButton(onClick={expanded=true}, modifier=Modifier.fillMaxWidth()) { Text(sound) }
                                        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
                                            listOf("classic","wood","soft","digital").forEach { DropdownMenuItem(text={Text(it)},onClick={sound=it;expanded=false;audio.update(bpm,meter.substringBefore('/').toInt(),(volume*100).toInt(),sound);client?.settings(bpm,meter,sound,(volume*100).toInt())}) }
                                        }
                                    }
                                }
                            }
                            Text("Громкость ${(volume*100).toInt()}%", color=Muted, fontSize=12.sp)
                            Slider(value=volume,onValueChange={volume=it;audio.update(bpm,meter.substringBefore('/').toIntOrNull()?:4,(volume*100).toInt(),sound)},colors=SliderDefaults.colors(thumbColor=Accent,activeTrackColor=Accent))
                            Button(onClick={client?.settings(bpm,meter,sound,(volume*100).toInt())},modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF303640))) { Text("Передать настройки участникам") }
                        }
                    }
                }
                item {
                    Card(colors=CardDefaults.cardColors(containerColor=Panel), shape=RoundedCornerShape(18.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement=Arrangement.spacedBy(9.dp)) {
                            Text("ВСТРОЕННЫЙ ЛОКАЛЬНЫЙ СЕРВЕР", fontWeight=FontWeight.Bold)
                            Text("Телефон становится сервером. Node.js и интернет не нужны — достаточно общей Wi-Fi сети.", color=Muted, fontSize=12.sp)
                            Text(if (localServerRunning) "Сервер работает" else "Сервер остановлен", color=if(localServerRunning) Accent else Muted)
                            if (localServerRunning) {
                                Text("Адрес: ${localServerIp.ifBlank { "IP не определён" }}:8080", color=Color.White)
                                Text("WebSocket: ws://${localServerIp.ifBlank { "IP_ТЕЛЕФОНА" }}:8080", color=Accent, fontSize=12.sp)
                                Button(onClick={
                                    localServerIp = LocalServerService.localIpv4() ?: ""
                                    if (localServerIp.isNotBlank()) url = "ws://$localServerIp:8080"
                                    status = "Локальный сервер готов к подключению"
                                }, modifier=Modifier.fillMaxWidth()) { Text("Использовать этот сервер") }
                                OutlinedButton(onClick={
                                    appContext.startService(Intent(appContext, LocalServerService::class.java).setAction(LocalServerService.ACTION_STOP))
                                    localServerRunning = false
                                }, modifier=Modifier.fillMaxWidth()) { Text("Остановить сервер") }
                            } else {
                                Button(onClick={
                                    appContext.startForegroundService(Intent(appContext, LocalServerService::class.java).setAction(LocalServerService.ACTION_START))
                                    localServerRunning = true
                                    localServerIp = LocalServerService.localIpv4() ?: ""
                                    if (localServerIp.isNotBlank()) url = "ws://$localServerIp:8080"
                                }, modifier=Modifier.fillMaxWidth(), colors=ButtonDefaults.buttonColors(containerColor=Accent, contentColor=Color.Black)) { Text("Запустить локальный сервер") }
                            }
                        }
                    }
                }
                item {
                    Card(colors=CardDefaults.cardColors(containerColor=Panel)) {
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                            Text("ЛОКАЛЬНАЯ WI-FI КОМНАТА",fontWeight=FontWeight.Bold)
                            OutlinedTextField(value=url,onValueChange={url=it},label={Text("WebSocket адрес сервера")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                            OutlinedTextField(value=nick,onValueChange={nick=it},label={Text("Никнейм")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Button(onClick={client=SyncClient(listener).also(onClientCreated);client?.connect(url)},modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Color.Black)) { Text("Подключиться") }
                                OutlinedButton(onClick={client?.disconnect();status="Отключено";room=""},modifier=Modifier.weight(1f)) { Text("Отключить") }
                            }
                            OutlinedTextField(value=roomCode,onValueChange={roomCode=it.uppercase()},label={Text("Код комнаты")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Button(onClick={client?.create(roomCode,nick) ?: run { error="Сначала подключись к серверу" }},modifier=Modifier.weight(1f)) { Text("Создать") }
                                OutlinedButton(onClick={client?.join(roomCode,nick) ?: run { error="Сначала подключись к серверу" }},modifier=Modifier.weight(1f)) { Text("Войти") }
                            }
                            Text("Статус: $status",color=Muted,fontSize=12.sp)
                            Text(if(room.isBlank()) "Комната не выбрана" else "Комната $room · ${if(isLeader)"ТЫ ЛИДЕР" else "УЧАСТНИК"}",color=Accent)
                            Text("Синхронизация часов: $quality · RTT ${"%.1f".format(rtt)} ms",color=Muted,fontSize=12.sp)
                            Text("Смещение часов: ${offset/1_000_000} ms",color=Muted,fontSize=11.sp)
                            if(error.isNotBlank()) Text(error,color=Color(0xFFFF8585),fontSize=12.sp)
                        }
                    }
                }
                item { Text("УЧАСТНИКИ",fontWeight=FontWeight.Bold) }
                items(peers) { p ->
                    Row(Modifier.fillMaxWidth().background(Panel,RoundedCornerShape(12.dp)).padding(13.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                        Text(p.nickname)
                        Text(if(p.leader)"ЛИДЕР" else "ONLINE",color=if(p.leader)Accent else Muted,fontSize=11.sp)
                    }
                }
                item {
                    Text("Важно: лучший результат — при подключении к одному Wi-Fi роутеру без гостевой сети и без Bluetooth-аудио. Приложение использует планирование звука по кадрам AudioTrack и измерение часов через NTP-подобный алгоритм.",color=Muted,fontSize=11.sp)
                }
            }
        }
    }
}
