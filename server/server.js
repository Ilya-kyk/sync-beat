const http = require("http");
const { WebSocketServer, WebSocket } = require("ws");
const PORT = Number(process.env.PORT || 8080);
const rooms = new Map();
const clients = new Map();
const now = () => process.hrtime.bigint();
const send = (ws, obj) => { if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(obj)); };
const peers = room => [...room.members.values()].map(p => ({ id:p.id, nickname:p.nickname }));
function broadcast(code, obj) {
  const r=rooms.get(code); if(!r) return;
  for(const p of r.members.values()) send(p.ws,obj);
}
function detach(ws) {
  const c=clients.get(ws); if(!c || !c.room) return;
  const code=c.room; c.room=null;
  const r=rooms.get(code); if(!r) return;
  r.members.delete(c.id);
  if(!r.members.size) { rooms.delete(code); return; }
  if(r.leaderId===c.id) r.leaderId=r.members.keys().next().value;
  broadcast(code,{type:"members",leaderId:r.leaderId,members:peers(r)});
}
const server=http.createServer((req,res)=>{
  if(req.url==="/health"){res.writeHead(200,{"content-type":"application/json"});return res.end(JSON.stringify({ok:true,rooms:rooms.size,uptime:process.uptime()}));}
  res.writeHead(200,{"content-type":"text/plain; charset=utf-8"});res.end("SYNC BEAT LAN sync server is running.");
});
const wss=new WebSocketServer({server,perMessageDeflate:false});
wss.on("connection",ws=>{
  const id=require("crypto").randomBytes(6).toString("hex");
  clients.set(ws,{id,room:null,nickname:"Музыкант"});
  send(ws,{type:"welcome",id});
  ws.on("message",raw=>{
    let m; try{m=JSON.parse(raw.toString())}catch{return;}
    const c=clients.get(ws); if(!c)return;
    if(m.type==="clock"){
      const t1=now(); const t2=now();
      return send(ws,{type:"clock",t0:String(m.t0),t1:String(t1),t2:String(t2)});
    }
    if(m.type==="create"||m.type==="join"||m.type==="reconnect"){
      const code=String(m.room||"").toUpperCase().trim();
      if(!/^[A-Z0-9_-]{3,16}$/.test(code))return send(ws,{type:"error",message:"Код комнаты должен быть 3–16 символов A-Z, 0-9, _ или -"});
      if(c.room)detach(ws);
      let r=rooms.get(code);
      if(m.type==="create"){
        if(r)return send(ws,{type:"error",message:"Такая комната уже существует"});
        r={members:new Map(),leaderId:id,state:{bpm:120,meter:"4/4",sound:"classic",volume:75,playing:false,startAt:null},library:{songs:[],playlists:[]},selectedSongId:0,transpose:0};
        rooms.set(code,r);
      } else if(m.type==="reconnect"&&!r&&m.wasLeader){
        r={members:new Map(),leaderId:id,state:{bpm:120,meter:"4/4",sound:"classic",volume:75,playing:false,startAt:null},library:{songs:[],playlists:[]},selectedSongId:0,transpose:0};
        rooms.set(code,r);
      } else if(!r)return send(ws,{type:"error",message:"Комната не найдена"});
      c.room=code;c.nickname=String(m.nickname||"Музыкант").slice(0,32);
      r.members.set(id,{id,nickname:c.nickname,ws});
      send(ws,{type:"room",room:code,leaderId:r.leaderId,members:peers(r),state:r.state});
      broadcast(code,{type:"members",leaderId:r.leaderId,members:peers(r)});
      send(ws,{type:"library",data:r.library});
      send(ws,{type:"selectedSong",songId:r.selectedSongId,transpose:r.transpose});
      if(r.state.playing){
        r.state={...r.state,startAt:String(now()+2_500_000_000n)};
        broadcast(code,{type:"state",state:r.state});
      }
      return;
    }
    if(m.type==="leave"){detach(ws);return;}
    if(!c.room)return;
    const r=rooms.get(c.room);if(!r)return;
    if(m.type==="transfer"){
      if(c.id!==r.leaderId)return send(ws,{type:"error",message:"Только лидер может передать управление"});
      const target=m.data?.targetId;if(!r.members.has(target))return;
      r.leaderId=target;broadcast(c.room,{type:"members",leaderId:r.leaderId,members:peers(r)});return;
    }
    if(c.id!==r.leaderId)return send(ws,{type:"error",message:"Команды управления доступны только лидеру"});
    const d=m.data||{};
    if(m.type==="library"){
      r.library=d;
      broadcast(c.room,{type:"library",data:r.library});
      return;
    }
    if(m.type==="selectSong"){
      r.selectedSongId=Number(d.songId)||0;
      r.transpose=Math.max(-11,Math.min(11,Number(d.transpose)||0));
      broadcast(c.room,{type:"selectedSong",songId:r.selectedSongId,transpose:r.transpose});
      return;
    }
    if(m.type==="settings"){
      r.state={...r.state,bpm:Math.max(40,Math.min(300,Math.round(Number(d.bpm)||120))),meter:d.meter||r.state.meter,sound:d.sound||r.state.sound,volume:Math.max(0,Math.min(100,Number(d.volume??75)))};
    } else if(m.type==="start"){
      r.state={...r.state,bpm:Math.max(40,Math.min(300,Math.round(Number(d.bpm)||120))),meter:d.meter||"4/4",sound:d.sound||"classic",volume:Number(d.volume??75),playing:true,startAt:String(now()+2_500_000_000n)};
    } else if(m.type==="stop"){
      r.state={...r.state,playing:false,startAt:null};
    } else return;
    broadcast(c.room,{type:"state",state:r.state});
  });
  ws.on("close",()=>{detach(ws);clients.delete(ws);});
  ws.on("error",()=>detach(ws));
});
server.listen(PORT,"0.0.0.0",()=>console.log(`SYNC BEAT LAN server listening on 0.0.0.0:${PORT}`));
