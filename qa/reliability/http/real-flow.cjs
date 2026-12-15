if (!Number(process.env.PORT)) throw new Error('Use python qa/reliability/run_local.py');
const fs=require('node:fs'),assert=require('node:assert/strict');
const base='http://127.0.0.1:'+Number(process.env.PORT)+'/api/trips/';
async function api(path,body,method=body?'POST':'GET'){
 const r=await fetch(base+path,{method,body:body?JSON.stringify(body):undefined,headers:{'Content-Type':'application/json'}});
 if(!r.ok) throw Error(r.status+' '+(await r.text()).slice(0,180));
 return r.json();
}
const day='2026-12-17',point={lat:35.1151,lon:129.0403};
const main={city:'부산',arrival:day+'T08:00',departure:day+'T23:50',arrivalMode:'TRAIN',departureMode:'TRAIN',arrivalStation:'부산역',departureStation:'노포역',lodgingName:'부산역',baseKind:'STATION',endName:'노포역',endLat:35.2835,endLon:129.0953, ...point, dayStart:'09:00',dayEnd:'23:00',scenario:'BALANCED',pace:'NORMAL'};
const out={};
async function meal(hours){
 const {id}=await api('booked',main);
 const {candidates:[c]}=await api(id+'/sources',{pastedText:'📍 휴식식당\n영업시간: '+hours+'\n추천 메뉴: 비빔밥'});
 assert(c);
 const t=await api(id+'/places',{name:c.name,category:'FOOD',minutes:30,indoor:true,...point,candidateId:c.id,candidateOnly:true,dayNo:1});
 const item=t.manual.entries[0];
 const {ownPlaces:[p]}=await api(id+'/backup.json');
 const result={hours,servedReason:c.reason,stored:[p.opens,p.closes,p.breakStart,p.breakEnd,p.lastOrder]};
 if(hours.includes('브레이크')){
  await api(id+'/manual',{entries:[{...item,start:'12:00'}],apply:true},'PUT');
  await api(id+'/confirm',{});
  result.next=[];
  for (const now of ['15:30','19:20']){
   const r=await api(id+'/days/1/next?now='+now);
   const {newStart,newEnd,status}=r.remaining[0];
   result.next.push({newStart,newEnd,status,tip:r.tip});
  }
  const {tip,dayFinished,leg,eta}=await api(id+'/days/1/stops/'+item.placeId+'/done',{now:'22:45',skipped:false});
  result.last={tip,dayFinished,leg,eta};
 }
 return result;
}
const planSummary=({plan:p})=>({state:p.status,days:p.days.map(d=>({stops:d.stops.map(s=>s.name+' '+s.start+'–'+s.end),returnMin:d.toLodging?.minutes})),errors:p.errors?.map(e=>e.message),warnings:p.warnings?.map(e=>e.message)});
async function multi(){
 const {id}=await api('booked',{...main,departure:'2026-12-18T15:00',lodgingName:'숙소',baseKind:'LODGING',endName:null,endLat:null,endLon:null,departureStation:'부산역',dayEnd:'13:00',pace:'PACKED'});
 const lengths=[30,150,45,120,90];let t;
 for(let i=0;i<5;i++) t=await api(id+'/places',{name:'P'+i,category:'ATTRACTION',...point,lat:point.lat+(i+1)*0.00015,minutes:lengths[i],indoor:true});
 const auto=planSummary(await api(id+'/plan?engine=baseline',{}));
 const entries=[3,4,0,1,2].map(i=>({placeId:t.candidates[i].placeId,dayNo:i>=3?1:2,minutes:lengths[i]}));
 await api(id+'/manual',{entries,apply:true},'PUT');
 const manual=planSummary(await api(id+'/confirm',{}));
 return {auto,manual};
}
async function night(){
 const {id}=await api('booked',{...main,city:'후쿠오카',destination:{countryCode:'JP',timezone:'Asia/Tokyo',lat:33.5899,lon:130.4201},arrival:day+'T13:30',departure:day+'T18:20',dayStart:'14:00',arrivalStation:'하카타역',departureStation:'하카타역',lodgingName:'하카타역',lat:33.5899,lon:130.4201,endName:null,endLat:null,endLon:null});
 await api(id+'/places',{name:'후쿠오카타워',category:'NIGHTVIEW',lat:33.5933,lon:130.3515,minutes:60,indoor:true});
 return planSummary(await api(id+'/plan?engine=baseline',{}));
}
(async()=>{for(const [name,fn] of Object.entries({meal:()=>meal('11:00 - 21:00 (브레이크타임 15:00-17:00, 라스트오더 19:00)'),break:()=>meal('11:00 - 22:00 (BT15:00-16:30)'),multi,night})){
 try{out[name]=await fn(); console.log(name,JSON.stringify(out[name]));}
 catch(e){console.error(name,e.message);process.exitCode=1;}
}fs.writeFileSync('flow-results.json',JSON.stringify(out,null,2))})();
