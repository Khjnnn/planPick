'use strict';

// 타일 없이 숙소와 방문지의 상대 위치를 그린다. 표시 거리는 도로 길이가 아닌 구간별 대권 거리의 합이다.
// end 가 있으면 출발점으로 돌아오지 않고 그곳(다른 귀가 역 등)에서 끝난다.
function routeSketch(lodging,stops,width=960,height=440,end=null){
  const canvas=document.createElement('canvas');
  canvas.width=width*2;
  canvas.height=height*2;
  const ctx=canvas.getContext('2d');
  ctx.scale(2,2);
  const ink='#122340',blue='#2057de',muted='#475e7f';
  const font=(size,weight=600)=>{ctx.font=weight+' '+size+'px "Apple SD Gothic Neo","Malgun Gothic","Noto Sans KR",sans-serif';};
  const text=(s,x,y,color,align='left')=>{
    ctx.textAlign=align;
    ctx.textBaseline='middle';
    ctx.fillStyle=color;
    ctx.fillText(s,x,y);
  };
  const line=(a,b,color,size)=>{
    ctx.beginPath();
    ctx.moveTo(a.x,a.y);
    ctx.lineTo(b.x,b.y);
    ctx.lineWidth=size;
    ctx.strokeStyle=color;
    ctx.stroke();
  };
  const dot=(x,y,r,color)=>{
    ctx.beginPath();
    ctx.arc(x,y,r,0,Math.PI*2);
    ctx.fillStyle=color;
    ctx.fill();
  };
  const dist=m=>m<1000?Math.round(m)+' m':Number((m/1000).toFixed(1))+' km';
  const rad=Math.PI/180,R=6371008.8;
  function distance(a,b){
    const h=Math.sin((b.lat-a.lat)*rad/2)**2+
      Math.cos(a.lat*rad)*Math.cos(b.lat*rad)*Math.sin((b.lon-a.lon)*rad/2)**2;
    return 2*R*Math.asin(Math.sqrt(Math.min(1,h)));
  }
  const startLabel=lodging?.kind&&lodging.kind!=='LODGING'?'출':'숙';
  // 역·공항에서 시작하면 그 이름을 쓴다. 이름이 없을 때만 '출발 위치'로 적는다.
  const startName=startLabel==='숙'?'숙소':String(lodging?.name||'출발 위치').replace(/\s+/g,' ').trim();
  const places=[lodging,...stops].map((p,i)=>({
    lat:p?.lat,lon:p?.lon,label:i?String(p?.order??i):startLabel,
    name:String(p?.name||(i?'방문지':startName)).replace(/\s+/g,' ').trim(),color:i?blue:ink
  }));
  if(end&&stops.length) places.push({lat:end.lat,lon:end.lon,label:'끝',finish:true,
    name:String(end.name||'도착 지점').replace(/\s+/g,' ').trim(),color:ink});
  ctx.fillStyle='#f1f6fe';
  ctx.fillRect(0,0,width,height);
  for(let y=55;y<height-48;y+=20) for(let x=20;x<width;x+=20) dot(x,y,1,'#d7e4f7');
  font(17,700);
  if(!places.every(p=>Number.isFinite(p.lat)&&Math.abs(p.lat)<=90&&Number.isFinite(p.lon)&&Math.abs(p.lon)<=180)){
    text('좌표가 없는 장소가 있어 동선을 표시할 수 없어요.',width/2,height/2,muted,'center');
    return canvas;
  }
  const open=places.at(-1).finish;
  const route=open?places:places.concat(places[0]);
  const total=route.slice(0,-1).reduce((sum,p,i)=>sum+distance(p,route[i+1]),0);
  const headline=!stops.length?startName+' 위치':open?startName+' 출발  ·  '+stops.length+'곳 방문  ·  '+places.at(-1).name+' 도착'
    :startName+' 출발  ·  '+stops.length+'곳 방문  ·  '+startName+' 복귀';
  text(headline,24,29,ink);
  if(stops.length) text('직선거리 합계  '+dist(total),width-24,29,blue,'right');

  // 짧은 이동 구간의 등거리 원통 도법. 경도는 숙소를 기준으로 날짜변경선을 넘을 수 있다.
  const home=places[0],kmPerDegree=R*rad/1000;
  const along=kmPerDegree*Math.cos(home.lat*rad);
  for(const p of places){
    p.x=((p.lon-home.lon+540)%360-180)*along;
    p.y=(home.lat-p.lat)*kmPerDegree;
  }
  const xs=places.map(p=>p.x),ys=places.map(p=>p.y);
  const left=Math.min(...xs),top=Math.min(...ys),dx=Math.max(...xs)-left,dy=Math.max(...ys)-top;
  const scale=Math.min((width-168)/Math.max(dx,0.25),(height-176)/Math.max(dy,0.1));
  for(const p of places){
    p.x=width/2+(p.x-left-dx/2)*scale;
    p.y=height/2+(p.y-top-dy/2)*scale;
  }
  ctx.lineCap='round';
  const segments=route.slice(0,-1).map((p,i)=>[p,route[i+1]]);
  if(places.length===2&&!open) segments.pop();
  for(const [a,b] of segments) line(a,b,'white',8);
  for(const [a,b] of segments){
    const back=b===home||b.finish;
    if(back)ctx.setLineDash([7,7]);
    line(a,b,back?'#6b86af':'#5883e9',4);
    ctx.setLineDash([]);
    const length=Math.hypot(b.x-a.x,b.y-a.y);
    if(length<85||places.length===2)continue;
    ctx.save();
    ctx.translate((a.x+b.x)/2,(a.y+b.y)/2);
    ctx.rotate(Math.atan2(b.y-a.y,b.x-a.x));
    ctx.beginPath();
    ctx.moveTo(-5,-6);
    ctx.lineTo(2,0);
    ctx.lineTo(-5,6);
    ctx.strokeStyle=back?muted:blue;
    ctx.lineWidth=4;
    ctx.stroke();
    ctx.restore();
  }

  // 실제 좌표와 분리된 이름표에 연결선을 붙인다. 같은 건물의 방문지도 순번을 각각 남긴다.
  const taken=places.map(p=>({x:p.x-5,y:p.y-5,w:10,h:10}));
  const overlap=(a,b)=>a.x<b.x+b.w+4&&a.x+a.w+4>b.x&&a.y<b.y+b.h+4&&a.y+a.h+4>b.y;
  function labelBox(p){
    font(16,700);
    const chars=Array.from(p.name).slice(0,60);
    let label=chars.join('');
    while(chars.length&&ctx.measureText(label).width>Math.min(width*0.25,200)){
      chars.pop();
      label=chars.join('')+'…';
    }
    for(const name of [label,'']){
      const w=name?Math.ceil(ctx.measureText(name).width)+57:36,h=36;
      let best,score=Infinity;
      for(let y=54;y<=height-47-h;y+=5){
        if(Math.abs(y+h/2-p.y)>score+h/2)continue;
        for(const side of [1,-1]){
          for(let offset=16;offset<width;offset+=45){
            const x=Math.min(width-15-w,Math.max(15,side>0?p.x+offset:p.x-offset-w));
            const box={x,y,w,h,name};
            const end={x:Math.max(x,Math.min(p.x,x+w)),y:Math.max(y,Math.min(p.y,y+h))};
            const cost=Math.hypot(end.x-p.x,end.y-p.y)+Math.abs(y+h/2-p.y)*0.55;
            if(cost>=score)break;
            if(taken.some(other=>overlap(box,other)))continue;
            best={...box,end};
            score=cost;
            break;
          }
        }
      }
      if(best)return best;
    }
    return null;
  }
  const labels=places.map(p=>{
    const box=labelBox(p);
    if(box){
      taken.push(box);
      line(p,box.end,'#708dbb',1.5);
    }
    return {p,box};
  });
  for(const {p,box} of labels){
    dot(p.x,p.y,7,'white');
    dot(p.x,p.y,5,p.color);
    if(!box)continue;
    const {x,y,w,h,name}=box;
    ctx.beginPath();
    ctx.roundRect(x,y,w,h,18);
    ctx.fillStyle='white';
    ctx.fill();
    ctx.strokeStyle='#cddcf0';
    ctx.lineWidth=1;
    ctx.stroke();
    dot(x+18,y+18,15,p.color);
    font(15,750);
    text(p.label,x+18,y+18,'white','center');
    font(16,700);
    if(name)text(name,x+40,y+18,ink);
  }

  font(14);
  if(!stops.length)text('이날은 등록한 방문지가 없어요.',width/2,height-25,muted,'center');
  else if(total<1)text('같은 위치에서 방문하는 일정이에요.',width/2,height-25,muted,'center');
  else {
    const maxMeters=100000/scale,unit=10**Math.floor(Math.log10(maxMeters));
    const meters=[5,2,1].find(k=>k*unit<=maxMeters)*unit;
    const end=24+meters*scale/1000,y=height-24;
    line({x:24,y},{x:end,y},muted,2);
    for(const x of [24,end])line({x,y:y-4},{x,y:y+4},muted,2);
    text(dist(meters),end+10,y,muted);
  }
  const x=width-34,y=height-24;
  ctx.beginPath();
  ctx.moveTo(x,y-12);
  ctx.lineTo(x+7,y+8);
  ctx.lineTo(x,y+4);
  ctx.lineTo(x-7,y+8);
  ctx.closePath();
  ctx.fillStyle=ink;
  ctx.fill();
  text('북',x-14,y,muted,'right');
  return canvas;
}
