// A02: 후보 위치를 바꿀 때 핀만 옮긴 경우와 더 짧은 새 주소를 직접 고른 경우를 나눠,
// 후보·초안·일정·요약·재조회가 모두 같은 이름·주소·좌표를 쓰는지 확인한다.
const {setup,go,base}=require('./lib.cjs');
const assert=require('node:assert/strict');
const nampo={name:'남포 예시카페',address:'부산 중구 남포동 1234 3층',lat:35.097,lon:129.030,source:'지도 검색',category:'CAFE'};
const haeundae={name:'해운대 예시카페',address:'부산 해운대구 우동 1',lat:35.158,lon:129.161,source:'지도 검색',category:'CAFE'};
const near=(a,b)=>Math.abs(a-b)<1e-6;
go(async(b,w)=>{
 const {p,click,fill,data}=await setup(b,w,q=>q?.includes('해운대')?[haeundae]:[nampo]);
 await click('#demo');await click('#save');await click('#manualMode');
 await fill('query','남포 예시카페');await click('#searchForm button');await click('.quickPlace');
 let t=await data();
 const cafe=t.candidates.find(c=>c.name==='남포 예시카페');
 assert.equal(cafe.areaHint,nampo.address);
 const edit=async()=>{await p.locator(`[data-resolve="${cafe.id}"]`).first().click();await p.locator('#wait').waitFor({state:'hidden'});};
 const pin=async(lat,lon)=>{await fill('placeCoords',`${lat},${lon}`);await click('#usePlaceCoords');await click('#manualForm .primary');};

 // 1) 같은 건물 안에서 20m 정도 핀 조정: 층까지 적힌 주소 유지
 await edit();await pin(35.09715,129.03005);
 t=await data();let c=t.candidates.find(x=>x.id===cafe.id);
 assert.equal(c.areaHint,nampo.address,'같은 건물은 층 정보까지 유지');
 assert.notEqual(t.locations[c.id]?.status,'CHECK');

 // 2) 핀만 해운대로 옮기기: 예전 남포 주소를 쓰지 않고 확인 필요로 남긴다
 await edit();await pin(35.1585,129.1615);
 t=await data();c=t.candidates.find(x=>x.id===cafe.id);
 assert(near(c.lat,35.1585)&&near(c.lon,129.1615));
 assert.equal(c.areaHint,'','멀리 옮긴 핀에 예전 주소를 붙이지 않음');
 assert.equal(t.locations[c.id]?.status,'CHECK','새 주소가 없으면 확인 필요');
 const card=await p.locator(`[data-card="${cafe.id}"]`).first().innerText();
 assert(!card.includes('남포동 1234'),'후보 카드에 예전 주소 없음: '+card);
 assert.match(card,/확인 필요/);
 assert(!(await p.innerText('#picked')).includes('남포동 1234'),'초안에 예전 주소 없음');

 // 3) 더 짧은 새 주소를 직접 고르기
 await edit();await fill('refineQuery','해운대 예시카페');await click('#refineButton');
 await p.locator('#resolveMatches button',{hasText:'해운대 예시카페'}).first().click();
 await click('#manualForm .primary');
 t=await data();c=t.candidates.find(x=>x.id===cafe.id);
 assert.equal(c.areaHint,haeundae.address,'직접 고른 새 주소를 그대로 씀: '+c.areaHint);
 assert(near(c.lat,haeundae.lat)&&near(c.lon,haeundae.lon));
 assert.equal(c.name,haeundae.name,'직접 고른 지점의 이름');
 assert.notEqual(t.locations[c.id]?.status,'CHECK');
 const draftStop=t.manual.plan?.days.flatMap(d=>d.stops).find(s=>s.placeId===c.placeId);
 assert(draftStop,'초안에 남아 있음');assert.equal(draftStop.name,c.name);

 // 일정 만들기 → 확정 → 요약·재조회
 await click(w<800?'#phoneGenerate':'#generate');
 t=await data();
 const stop=t.plan.days.flatMap(d=>d.stops).find(s=>s.placeId===c.placeId);
 assert(stop,'일정에 포함');assert.equal(stop.name,c.name);
 await click('#confirm');
 const summary=await (await p.request.get(base+'/api/trips/'+t.id+'/summary')).json();
 const row=summary.days.flatMap(d=>d.rows).find(r=>r.place===c.name||r.label===c.name||JSON.stringify(r).includes(c.name));
 assert(row,'요약에 장소 행');
 const rowText=JSON.stringify(row);
 assert(rowText.includes('우동 1'),'요약 주소는 새 주소: '+rowText);
 assert(!rowText.includes('남포동'),'요약에 예전 주소 없음');
 const md=await (await p.request.get(base+'/api/trips/'+t.id+'/summary.md')).text();
 assert(md.includes('부산 해운대구 우동 1')&&!md.includes('남포동 1234'),'마크다운 요약 일치');
 await p.reload();await p.locator('#wait').waitFor({state:'hidden'});
 const again=await data();
 const c2=again.candidates.find(x=>x.id===cafe.id);
 assert.deepEqual([c2.name,c2.areaHint,c2.lat,c2.lon],[c.name,c.areaHint,c.lat,c.lon],'재조회 일치');
 console.log(w,'A02 ok',c.name,c.areaHint);
});
