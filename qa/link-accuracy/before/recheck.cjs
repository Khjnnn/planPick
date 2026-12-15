const fs=require('node:fs');
const port=Number(process.argv[3]);
if(process.argv[2]!=='--live'||!Number.isInteger(port)||port<1024||port>65535)throw Error('전용 로컬 시험 서버의 포트를 명시해야 합니다. README를 확인하세요.');
const base='http://127.0.0.1:'+port+'/api/';
async function call(path,body){
 const r=await fetch(base+path,{redirect:'error',...(body?{method:'POST',body:JSON.stringify(body),headers:{'content-type':'application/json'}}:{}),signal:AbortSignal.timeout(105000)});
 const o=await r.json();if(!r.ok)throw Error('HTTP '+r.status+' '+String(o.error||'').slice(0,105));return o;
}
const wait=ms=>new Promise(r=>setTimeout(r,ms));
const centers={'부산':[35.1573,129.06],'서울':[37.539,127.002],'제주':[33.357,126.493],'후쿠오카':[33.5899,130.4201],'오사카':[34.666,135.50]};
async function run(item){
 const {city,id,url}=item;
 const [lat,lon]=centers[city], jp=['오사카','후쿠오카'].includes(city);
 let t=await call('trips/booked',{city,arrival:'2026-12-26T08:30',departure:'2026-12-29T19:30',arrivalMode:'TRAIN',departureMode:'TRAIN',lat,lon,lodgingName:'검증용 '+city+' 숙소',destination:{countryCode:jp?'JP':'KR',timezone:jp?'Asia/Tokyo':'Asia/Seoul',lat,lon}});
 const u='trips/'+t.id;
 const start=Date.now();
 t=await call(u+'/sources',{url});
 const s=t.sources.at(-1)||{};
 const log={id,ms:Date.now()-start,source:s.platform,found:s.found,title:s.title?.slice(0,68),note:s.note?.slice(0,180),error:s.error?.slice(0,170),extractor:s.extractor};
 console.log(id,log.found,log.error||log.note||'ok');
 for(let i=0;i<65;i++){
  let o=await call(u+'/locations'); if(!Object.values(o).some(v=>v.status==='SEARCHING'))break;if(i===64)throw Error('location lookup timeout');await wait(1100);
 }
 t=await call(u);
 const rows=t.candidates.map(c=>{
  let loc=t.locations[c.id],best=loc?.matches?.[0];
  return {name:c.name,cat:c.category,hint:c.areaHint,reason:c.reason,feature:c.feature,tip:c.tip,status:loc?.status,results:loc?.matches?.length,source:best?.source,actual:best?.name,address:best?.address,lat:best?.lat,lon:best?.lon,alternatives:loc?.matches?.map(p=>[p.name,p.address,p.approximate])};
 });
 return {...log,totalMs:Date.now()-start,rows};
}
const samples=require('./cases.json');
(async()=>{
 const ids=process.argv.slice(4);
 const cfg=await call('maps/config');
 if(!cfg.googleSearch||!cfg.kakaoSearch||cfg.offline)throw Error('live map providers disabled');
 const output=fs.mkdtempSync(require('node:path').join(__dirname,'new-run-'));
 const trials=samples.filter(x=>!ids.length||ids.includes(x.id));
 if(!trials.length)throw Error('unknown link ID');
 for(const item of trials){
   try{
     const report=await run(item);
     fs.writeFileSync(output+'/'+item.id+'.json',JSON.stringify(report,null,2));
   }catch(e){console.error(item.id,e.name); process.exitCode=1}
   await wait(1100);
 }
})().catch(e=>{console.error(e.message.slice(0,100));process.exitCode=1})
