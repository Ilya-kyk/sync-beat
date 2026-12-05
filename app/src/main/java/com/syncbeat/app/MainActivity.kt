package com.syncbeat.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF090D12)
private val Panel = Color(0xFF151C23)
private val Panel2 = Color(0xFF202A34)
private val Accent = Color(0xFF20D6B0)
private val AccentDark = Color(0xFF08B987)
private val Muted = Color(0xFFAAB5C0)
private val Stroke = Color(0xFF3A4651)

private data class Song(
    val id: Int, var title: String, var bpm: Int, var meter: String,
    var key: String, var lyrics: String
)

class MainActivity : ComponentActivity() {
    private lateinit var audio: AudioEngine
    private lateinit var sync: SyncClient
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audio = AudioEngine()
        setContent { SyncBeatScreen(audio) { created -> sync = created } }
    }
    override fun onDestroy() {
        if (::sync.isInitialized) sync.disconnect()
        if (::audio.isInitialized) audio.release()
        super.onDestroy()
    }
}

@Composable
private fun SyncBeatScreen(audio: AudioEngine, onClientCreated: (SyncClient) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var client by remember { mutableStateOf<SyncClient?>(null) }
    var url by remember { mutableStateOf("ws://192.168.1.10:8080") }
    var nick by remember { mutableStateOf("Ilya") }
    var roomCode by remember { mutableStateOf("SB-48291") }
    var bpm by remember { mutableIntStateOf(92) }
    var meter by remember { mutableStateOf("4/4") }
    var key by remember { mutableStateOf("G") }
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
    var showLyrics by remember { mutableStateOf(true) }
    var search by remember { mutableStateOf("") }
    var editingId by remember { mutableIntStateOf(1) }
    var editorTab by remember { mutableIntStateOf(0) }
    var nextId by remember { mutableIntStateOf(4) }
    val songs = remember {
        mutableStateListOf(
            Song(1, "Твоя любовь", 92, "4/4", "G",
                "G                 D\nТвоя любовь меня нашла\nEm                C\nИ жизнь мою переменила\n\nПрипев:\nG                 D\nСлава Тебе, Господь"),
            Song(2, "Бог благ", 110, "4/4", "D", "D                 A\nБог благ во все времена"),
            Song(3, "Ты достоин", 75, "4/4", "Em", "Em                C\nТы достоин всей хвалы")
        )
    }
    var selectedSongId by remember { mutableIntStateOf(1) }
    val selectedSong = songs.firstOrNull { it.id == selectedSongId } ?: songs.first()
    val editingSong = songs.firstOrNull { it.id == editingId } ?: selectedSong
    val isLeader = peers.any { it.id == myId && it.leader }

    val listener = remember {
        object : SyncClient.Listener {
            override fun onStatus(text: String) { status = text }
            override fun onConnected(id: String) { myId = id }
            override fun onRoom(code: String, leader: String, members: List<Peer>) {
                room = code; leaderId = leader; peers = members
            }
            override fun onClock(offsetNs: Long, rttMs: Double, q: String) {
                offset = offsetNs; rtt = rttMs; quality = q
            }
            override fun onSettings(b: Int, m: String, s: String, v: Int) {
                bpm=b; meter=m; sound=s; volume=v/100f
                audio.update(b,m.substringBefore('/').toIntOrNull() ?: 4,v,s)
            }
            override fun onStart(target: Long, b: Int, m: String, s: String, v: Int) {
                bpm=b; meter=m; sound=s; volume=v/100f
                audio.update(b,m.substringBefore('/').toIntOrNull() ?: 4,v,s)
                audio.startAt(target); playing=true
            }
            override fun onStop() { audio.stop(); playing=false }
            override fun onError(text: String) { error=text }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Bg, surface = Panel, primary = Accent, onPrimary = Color(0xFF06110F),
        onBackground = Color.White, onSurface = Color.White
    )) {
        Column(Modifier.fillMaxSize().background(Bg)) {
            AppHeader(status, room.isNotBlank() && isLeader)
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> MetronomePage(
                        bpm, { bpm=it.coerceIn(40,220); audio.update(bpm,meter.substringBefore('/').toIntOrNull() ?: 4,(volume*100).toInt(),sound); client?.settings(bpm,meter,sound,(volume*100).toInt()) },
                        meter, { meter=it; audio.update(bpm,meter.substringBefore('/').toInt(),(volume*100).toInt(),sound); client?.settings(bpm,meter,sound,(volume*100).toInt()) },
                        key, { key=it }, selectedSong, songs, { selectedSongId=it; val s=songs.first{ song -> song.id==it }; bpm=s.bpm;meter=s.meter;key=s.key },
                        playing, {
                            if (playing) { client?.stop(); audio.stop(); playing=false }
                            else {
                                audio.update(bpm,meter.substringBefore('/').toIntOrNull() ?: 4,(volume*100).toInt(),sound)
                                if (room.isNotBlank()) client?.start(bpm,meter,sound,(volume*100).toInt())
                                else audio.startAt(System.nanoTime()+500_000_000L)
                                playing=true
                            }
                        }, showLyrics, { showLyrics=!showLyrics }
                    )
                    1 -> SongsPage(
                        songs, search, { search=it }, selectedSongId,
                        { id -> selectedSongId=id; val s=songs.first{it.id==id}; bpm=s.bpm; meter=s.meter; key=s.key },
                        editingId, { editingId=it; editorTab=0 },
                        { val s=Song(nextId++,"Новая песня",100,"4/4","C",""); songs.add(s); editingId=s.id; selectedSongId=s.id; editorTab=0 },
                        { id -> songs.removeAll { it.id==id }; if(songs.isNotEmpty()) { selectedSongId=songs.first().id; editingId=selectedSongId } },
                        { id, title, lyrics, songBpm, songMeter, songKey ->
                            val index=songs.indexOfFirst { it.id==id }
                            if(index>=0) songs[index]=songs[index].copy(title=title,bpm=songBpm,meter=songMeter,key=songKey,lyrics=lyrics)
                            if(selectedSongId==id) { bpm=songBpm; meter=songMeter; key=songKey }
                        },
                        { delta -> transposeText(editingSong.lyrics, delta) }
                    )
                    else -> SettingsPage(
                        nick,{nick=it},url,{url=it},roomCode,{roomCode=it.uppercase()},
                        status,room,peers,myId,isLeader,leaderId,
                        { client=SyncClient(listener).also(onClientCreated); client?.connect(url) },
                        { client?.disconnect(); status="Отключено"; room=""; peers=emptyList() },
                        { client?.create(roomCode,nick) ?: run { error="Сначала подключись к серверу" } },
                        { client?.join(roomCode,nick) ?: run { error="Сначала подключись к серверу" } },
                        { id -> client?.transfer(id) },
                        quality,rtt,offset,error
                    )
                }
            }
            BottomNavigation(tab) { tab=it }
        }
    }
}

@Composable
private fun AppHeader(status: String, host: Boolean) {
    Column(Modifier.fillMaxWidth().background(Bg).padding(start=22.dp,end=22.dp,top=12.dp,bottom=10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(13.dp)) {
            Text("▥", color=Accent, fontSize=36.sp, fontWeight=FontWeight.Bold)
            Column(Modifier.weight(1f)) {
                Text("SYNC BEAT", fontSize=23.sp, fontWeight=FontWeight.ExtraBold, letterSpacing=1.sp)
                Text("Синхронный метроном для команды", color=Muted, fontSize=11.sp)
            }
            if(host) Surface(color=Color(0xFF103D36), shape=RoundedCornerShape(12.dp)) {
                Text("♛ HOST", color=Accent, modifier=Modifier.padding(horizontal=12.dp,vertical=9.dp), fontSize=11.sp, fontWeight=FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color=Stroke.copy(alpha=.65f))
    }
}

@Composable
private fun BottomNavigation(selected: Int, onSelect: (Int)->Unit) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF0C1117)).padding(horizontal=12.dp, vertical=7.dp), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf("Metronome" to "♬", "Песни" to "♫", "Настройки" to "⚙").forEachIndexed { index, pair ->
            val active=index==selected
            Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                .background(if(active) Color(0xFF103C36) else Color.Transparent)
                .clickable { onSelect(index) }.padding(vertical=8.dp),
                horizontalAlignment=Alignment.CenterHorizontally) {
                Text(pair.second, color=if(active) Accent else Color.LightGray, fontSize=24.sp)
                Text(if(index==0) "Метроном" else pair.first, color=if(active) Accent else Color.LightGray, fontSize=12.sp)
            }
        }
    }
}

@Composable
private fun PageColumn(content: @Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp), verticalArrangement=Arrangement.spacedBy(12.dp), content=content)
}

@Composable
private fun PanelCard(modifier: Modifier=Modifier, content: @Composable ColumnScope.()->Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel)
        .padding(15.dp), verticalArrangement=Arrangement.spacedBy(10.dp), content=content)
}

@Composable
private fun MetronomePage(
    bpm:Int,onBpm:(Int)->Unit,meter:String,onMeter:(String)->Unit,key:String,onKey:(String)->Unit,
    song:Song,songs:List<Song>,onSong:(Int)->Unit,playing:Boolean,onPlay:()->Unit,
    showLyrics:Boolean,onToggleLyrics:()->Unit
) {
    var meterOpen by remember { mutableStateOf(false) }
    var keyOpen by remember { mutableStateOf(false) }
    var beat by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp).padding(bottom=8.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically, modifier=Modifier.padding(vertical=5.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Текущая песня", color=Muted, fontSize=12.sp)
                Text(song.title, fontSize=22.sp, fontWeight=FontWeight.Bold)
            }
            Text("‹",fontSize=30.sp,modifier=Modifier.clickable { onSong(songs[(songs.indexOfFirst{it.id==song.id}-1+songs.size)%songs.size].id) }.padding(8.dp))
            Text("›",fontSize=30.sp,modifier=Modifier.clickable { onSong(songs[(songs.indexOfFirst{it.id==song.id}+1)%songs.size].id) }.padding(8.dp))
            Text("⋮",fontSize=25.sp,color=Muted)
        }
        Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(10.dp)) {
            PanelCard {
                Text("Темп (BPM)",color=Muted,fontSize=13.sp,modifier=Modifier.align(Alignment.CenterHorizontally))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceEvenly) {
                    RoundControl("−"){onBpm(bpm-1)}
                    Text("$bpm",fontSize=54.sp,fontWeight=FontWeight.ExtraBold)
                    RoundControl("+"){onBpm(bpm+1)}
                }
                Slider(value=bpm.toFloat(),onValueChange={onBpm(it.toInt())},valueRange=40f..220f,colors=SliderDefaults.colors(thumbColor=Accent,activeTrackColor=Accent,inactiveTrackColor=Stroke))
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("40",color=Muted,fontSize=12.sp); Text("220",color=Muted,fontSize=12.sp)
                }
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick={meterOpen=true},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(10.dp)) { Text(meter+"  ⌄") }
                        DropdownMenu(expanded=meterOpen,onDismissRequest={meterOpen=false}) {
                            listOf("2/4","3/4","4/4","5/4","6/8","7/8","9/8","12/8").forEach { DropdownMenuItem(text={Text(it)},onClick={onMeter(it);meterOpen=false}) }
                        }
                    }
                    Box(Modifier.weight(1.3f)) {
                        OutlinedButton(onClick={keyOpen=true},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(10.dp)) { Text("Тональность: $key ⌄") }
                        DropdownMenu(expanded=keyOpen,onDismissRequest={keyOpen=false}) {
                            listOf("C","C#","D","Eb","E","F","F#","G","Ab","A","Bb","B","Am","Em","Dm").forEach { DropdownMenuItem(text={Text(it)},onClick={onKey(it);keyOpen=false}) }
                        }
                    }
                }
            }
            PanelCard {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("Метроном",fontWeight=FontWeight.SemiBold); Text(meter,color=Muted)
                }
                val count=meter.substringBefore('/').toIntOrNull()?:4
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                    (1..count.coerceAtMost(8)).forEach { n ->
                        Box(Modifier.size(58.dp).clip(CircleShape).background(if(n==1) Accent else Panel2)
                            .clickable { beat=n },contentAlignment=Alignment.Center) {
                            Text("$n",color=if(n==1) Color.Black else Color.White,fontSize=22.sp,fontWeight=FontWeight.Bold)
                        }
                    }
                }
                Button(onClick=onPlay,modifier=Modifier.fillMaxWidth().height(52.dp),shape=RoundedCornerShape(13.dp),
                    colors=ButtonDefaults.buttonColors(containerColor=if(playing) Color(0xFFB94B4B) else AccentDark,contentColor=Color.White)) {
                    Text(if(playing) "Ⅱ  СТОП" else "▶  СТАРТ",fontSize=18.sp,fontWeight=FontWeight.Bold)
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick={onSong(songs[(songs.indexOfFirst{it.id==song.id}-1+songs.size)%songs.size].id)},modifier=Modifier.weight(1f)) { Text("◀  Предыдущая",fontSize=12.sp) }
                OutlinedButton(onClick={onSong(songs[(songs.indexOfFirst{it.id==song.id}+1)%songs.size].id)},modifier=Modifier.weight(1f)) { Text("Следующая  ▶",fontSize=12.sp) }
            }
            PanelCard {
                Row(Modifier.fillMaxWidth().clickable { onToggleLyrics() },horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("Текст и аккорды",fontWeight=FontWeight.Bold); Text(if(showLyrics)"⌃" else "⌄",color=Accent)
                }
                if(showLyrics) Text(song.lyrics.ifBlank{"Для этой песни пока нет текста и аккордов"},fontSize=15.sp,lineHeight=22.sp)
            }
        }
    }
}

@Composable
private fun RoundControl(label:String,onClick:()->Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).background(Panel2).clickable { onClick() },contentAlignment=Alignment.Center) {
        Text(label,fontSize=27.sp,fontWeight=FontWeight.Bold)
    }
}

@Composable
private fun SongsPage(
    songs:List<Song>,search:String,onSearch:(String)->Unit,selected:Int,onSelect:(Int)->Unit,
    editing:Int,onEdit:(Int)->Unit,onCreate:()->Unit,onDelete:(Int)->Unit,
    onSave:(Int,String,String,Int,String,String)->Unit,onTranspose:(Int)->String
) {
    val song=songs.firstOrNull{it.id==editing} ?: songs.first()
    var title by remember(song.id) { mutableStateOf(song.title) }
    var lyrics by remember(song.id) { mutableStateOf(song.lyrics) }
    var songBpm by remember(song.id) { mutableIntStateOf(song.bpm) }
    var songMeter by remember(song.id) { mutableStateOf(song.meter) }
    var songKey by remember(song.id) { mutableStateOf(song.key) }
    var details by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Песни",fontSize=27.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
            Text("⌕",fontSize=28.sp,color=Color.White)
            Text("☷",fontSize=25.sp,color=Color.White,modifier=Modifier.padding(start=12.dp))
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick=onCreate,modifier=Modifier.fillMaxWidth().height(46.dp),shape=RoundedCornerShape(13.dp),
            colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Color.Black)) {
            Text("＋  Создать песню",fontWeight=FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            items(songs.filter{it.title.contains(search,true)}) { item ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if(item.id==selected) Color(0xFF25343A) else Panel)
                    .clickable { onSelect(item.id); onEdit(item.id) }.padding(horizontal=14.dp,vertical=10.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text("♫",fontSize=23.sp,color=Color.White,modifier=Modifier.padding(end=14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title,fontWeight=FontWeight.Bold)
                        Text("${item.bpm} BPM · ${item.meter} · ${item.key}",color=Muted,fontSize=12.sp)
                    }
                    Text("⋮",fontSize=22.sp,color=Muted,modifier=Modifier.clickable { onEdit(item.id) })
                }
            }
            item {
                Spacer(Modifier.height(5.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart=14.dp,topEnd=14.dp))
                    .background(Panel2).padding(12.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
                    Text("✎  Редактор",color=if(details==0) Accent else Color.White,modifier=Modifier.clickable { details=0 })
                    Text("ⓘ  Свойства",color=if(details==1) Accent else Color.White,modifier=Modifier.clickable { details=1 })
                }
                if(details==0) {
                    Column(Modifier.fillMaxWidth().background(Panel).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("Название",color=Muted,fontSize=12.sp)
                        OutlinedTextField(title,{title=it},modifier=Modifier.fillMaxWidth(),singleLine=true)
                        Text("Текст и аккорды",color=Muted,fontSize=12.sp)
                        OutlinedTextField(lyrics,{lyrics=it},modifier=Modifier.fillMaxWidth().height(180.dp))
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick={songBpm=(songBpm-1).coerceAtLeast(40)}) { Text("− Полутон") }
                            OutlinedButton(onClick={lyrics=transposeText(lyrics,1)}) { Text("Транспонировать") }
                            OutlinedButton(onClick={songBpm=(songBpm+1).coerceAtMost(220)}) { Text("+ Полутон") }
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={onSave(song.id,title,lyrics,songBpm,songMeter,songKey); onSelect(song.id)},modifier=Modifier.weight(1f),
                                colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Color.Black)) { Text("▣  Сохранить") }
                            OutlinedButton(onClick={lyrics="";title="Новая песня"}) { Text("Очистить") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth().background(Panel).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("Темп: $songBpm BPM")
                        Slider(songBpm.toFloat(),{songBpm=it.toInt()},valueRange=40f..220f)
                        Text("Размер такта")
                        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                            listOf("3/4","4/4","6/8").forEach { FilterChip(selected=songMeter==it,onClick={songMeter=it},label={Text(it)}) }
                        }
                        Text("Тональность")
                        OutlinedTextField(songKey,{songKey=it},singleLine=true)
                        Button(onClick={onDelete(song.id)},colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF9E3C42))) { Text("Удалить песню") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    nick:String,onNick:(String)->Unit,url:String,onUrl:(String)->Unit,roomCode:String,onRoomCode:(String)->Unit,
    status:String,room:String,peers:List<Peer>,myId:String,isLeader:Boolean,leaderId:String,
    connect:()->Unit,disconnect:()->Unit,create:()->Unit,join:()->Unit,transfer:(String)->Unit,
    quality:String,rtt:Double,offset:Long,error:String
) {
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("Настройки",fontSize=27.sp,fontWeight=FontWeight.Bold)
        Column(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            PanelCard {
                Text("♙  Мой профиль",fontSize=18.sp,fontWeight=FontWeight.Bold)
                Text("Никнейм",color=Muted,fontSize=12.sp)
                OutlinedTextField(nick,onNick,modifier=Modifier.fillMaxWidth(),singleLine=true)
            }
            PanelCard {
                Text("♧  Команда",fontSize=18.sp,fontWeight=FontWeight.Bold)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Button(onClick=create,modifier=Modifier.weight(1f).height(66.dp),colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Color.Black)) {
                        Text("＋  Создать команду",textAlign=TextAlign.Center,fontWeight=FontWeight.Bold)
                    }
                    OutlinedButton(onClick=join,modifier=Modifier.weight(1f).height(66.dp)) {
                        Text("🔗  Присоединиться\nк команде",textAlign=TextAlign.Center)
                    }
                }
                Text("Адрес локального сервера",color=Muted,fontSize=12.sp)
                OutlinedTextField(url,onUrl,modifier=Modifier.fillMaxWidth(),singleLine=true)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Button(onClick=connect,modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=AccentDark)) { Text("Подключить") }
                    OutlinedButton(onClick=disconnect,modifier=Modifier.weight(1f)) { Text("Отключить") }
                }
                OutlinedTextField(roomCode,onRoomCode,modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text("ID команды")})
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("ID команды",color=Muted); Text(if(room.isBlank()) roomCode else room,color=Accent,fontWeight=FontWeight.Bold)
                }
                Text("IP для подключения: ${url.removePrefix("ws://").removeSuffix(":8080")}",color=Muted,fontSize=12.sp)
                Text("●  $status",color=if(status.contains("установлено")) Color(0xFF72E58B) else Muted,fontSize=12.sp)
                Text("Синхронизация: $quality · RTT ${"%.1f".format(rtt)} ms",color=Muted,fontSize=11.sp)
                Text("Смещение часов: ${offset/1_000_000} ms",color=Muted,fontSize=11.sp)
                if(error.isNotBlank()) Text(error,color=Color(0xFFFF8585),fontSize=12.sp)
            }
            PanelCard {
                Text("♧  Участники (${peers.size})",fontSize=18.sp,fontWeight=FontWeight.Bold)
                if(peers.isEmpty()) Text("Пока нет подключённых участников",color=Muted,fontSize=13.sp)
                peers.forEach { p ->
                    Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).clip(CircleShape).background(Panel2),contentAlignment=Alignment.Center) { Text("●",color=Muted) }
                        Column(Modifier.weight(1f).padding(start=10.dp)) {
                            Text(p.nickname,fontWeight=FontWeight.Bold)
                            Text(if(p.leader) "Организатор" else "Подключён",color=Muted,fontSize=11.sp)
                        }
                        if(isLeader && !p.leader) OutlinedButton(onClick={transfer(p.id)}) { Text("Передать") }
                    }
                    HorizontalDivider(color=Stroke)
                }
                if(isLeader && peers.any{!it.leader}) {
                    OutlinedButton(onClick={peers.firstOrNull{!it.leader}?.let{transfer(it.id)}},modifier=Modifier.fillMaxWidth()) {
                        Text("⇄  Передать организатора")
                    }
                }
            }
        }
    }
}

private fun transposeText(text:String, semitones:Int):String {
    val notes=listOf("C","C#","D","D#","E","F","F#","G","G#","A","A#","B")
    val aliases=mapOf("Db" to "C#","Eb" to "D#","Gb" to "F#","Ab" to "G#","Bb" to "A#")
    val regex=Regex("""(?<![A-Za-z])([A-G](?:#|b)?)(m?)(?=[\s/]|$)""")
    return regex.replace(text) { match ->
        val root=aliases[match.groupValues[1]] ?: match.groupValues[1]
        val idx=notes.indexOf(root)
        if(idx<0) match.value else notes[(idx+semitones%12+12)%12]+match.groupValues[2]
    }
}
