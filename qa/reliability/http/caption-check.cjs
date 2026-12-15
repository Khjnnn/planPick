if (!Number(process.env.PORT)) throw new Error('Use python qa/reliability/run_local.py');
const fs=require('node:fs');
const base='http://127.0.0.1:'+Number(process.env.PORT)+'/api/trips/';
const samples=[
 ['QA-1','1. 은빛해녀촌\n2. 카페 파도정원',2],
 ['QA-2','카페 파도정원 – 일몰 맛집',1],
 ['QA-3','카페 파도정원\n📍부산 수영구 광안해변로 219',1],
 ['QA-4','1. 파도정원카페\n📍부산 수영구 광안해변로',1],
 ['QA-control','1. 파도정원카페\n📍부산 수영구 광안해변로 219',1],
 ['new-1','00:00 달빛식당 본점\n00:44 양념갈비\n02:12 포구카페\n03:02 아인슈페너',2],
 ['new-2','📍 호시카페 (星珈琲) | 福岡市中央区天神2-3-4 | 900엔\n팁: 창가석 예약',1],
 ['new-3','1) 바다빛식당 — 고등어구이 12,000원\n2) 파도정원카페 — 해질녘 창가 추천',2],
 ['new-4','📍 은빛해녀촌\n주소: 부산 해운대구 해운대해변로 99\n추천 메뉴: 전복죽\n📍 카페 파도정원\n주소: 부산 수영구 광안해변로 219\n팁: 일몰 맛집',2],
 ['new-5','[영상 제목]\n후쿠오카 정보\n\n[설명]\n00:00 히노데 하카타점(카이센동)\nhttps://goo.gl/maps/wczqxDJcZSj8zgmK6\n01:00 츠케멘 토마토야',2]
];
async function post(s,b){
 let r=await fetch(base+s,{method:'POST',body:JSON.stringify(b),headers:{'content-type':'application/json'}});
 if(!r.ok)throw Error('status '+r.status); return r.json();
}
(async()=>{const out=[];
for(const [name,pastedText,expected] of samples){
 const intl=['new-2','new-5'].includes(name);
 const [city,lat,lon,countryCode,timezone]=intl?['후쿠오카',33.5899,130.4201,'JP','Asia/Tokyo']:['부산',35.159,129.16,'KR','Asia/Seoul'];
 let t=await post('booked',{city,arrival:"2026-12-19T10:00",departure:"2026-12-21T20:00",lodgingName:'테스트',lat,lon,destination:{countryCode,timezone,lat,lon}});
 let a=await post(t.id+'/sources',{pastedText});
 const actual=a.candidates.map(c=>({name:c.name,area:c.areaHint,kind:c.category,feature:c.feature,tip:c.tip}));
 console.log(name,expected,JSON.stringify(actual));
 out.push({name,pastedText,expected,actual});
}
fs.writeFileSync('caption-results.json',JSON.stringify(out,null,2));
// 개수가 맞지 않으면 실패로 끝낸다. 이름·분류의 정확도는 caption-results.json 을 보고 따로 판정한다.
const wrong=out.filter(x=>x.actual.length!==x.expected);
if(wrong.length){console.error('후보 수 불일치',wrong.map(x=>`${x.name} 기대 ${x.expected} 실제 ${x.actual.length}`).join(', '));process.exitCode=1;}
else console.log('PASS 후보 수',out.length+'건 일치');})().catch(e=>{console.error(e.message);process.exitCode=1})
