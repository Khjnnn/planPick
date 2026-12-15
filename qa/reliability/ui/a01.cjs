// A01: 위치 수정이 열린 채로 위쪽 검색 결과의 '＋ N일차에 넣기'를 누르면 새 장소가 따로 들어가야 한다.
// 기존 후보의 위치 교체는 '위치를 여기로 바꾸기'를 눌렀을 때만 일어난다.
const {setup,go,results}=require('./lib.cjs');
const assert=require('node:assert/strict');
const near=(a,b)=>Math.abs(a-b)<1e-6;
go(async(b,w)=>{
 const {p,click,fill,data,msgs}=await setup(b,w,q=>q?.includes('광안')?[{name:'광안 예시카페',address:'부산 수영구 광안동 1',lat:35.153,lon:129.118,source:'지도 검색',category:'CAFE'}]:results);
 await click('#demo');await click('#save');await click('#manualMode');
 const byName=(t,n)=>t.candidates.filter(c=>c.name===n);

 // 1) 지도 직접 입력으로 넣은 카페
 await click('#custom > summary');await fill('placeName','남포 예시카페');await p.selectOption('#category','CAFE');
 await fill('placeCoords','35.097,129.030');await click('#usePlaceCoords');await click('#manualForm .primary');
 let t=await data();
 const cafe=byName(t,'남포 예시카페')[0];
 assert(cafe&&cafe.placeId,'직접 입력 카페 저장');
 const resolveCafe=async()=>{await p.locator(`[data-resolve="${cafe.id}"]`).first().click();await p.locator('#wait').waitFor({state:'hidden'});};

 // 2) 위치 수정을 연 채로 위쪽 관광지 검색의 '넣기'
 await resolveCafe();
 await fill('query','해운대');await click('#searchForm button');
 const pick='[data-pick=busan-haeundae]';
 await p.locator(pick).waitFor({state:'visible'});
 assert.match(await p.innerText(pick),/일차에 넣기/);
 await click(pick);
 t=await data();
 const cafeNow=t.candidates.find(c=>c.id===cafe.id);
 assert(cafeNow,'카페 후보 유지');
 assert.equal(cafeNow.category,'CAFE');assert(near(cafeNow.lat,35.097)&&near(cafeNow.lon,129.030),'카페 좌표 유지');
 // 관광지 목록의 장소는 후보 카드 없이 일정에 바로 들어간다.
 assert.deepEqual(t.manual.entries.map(e=>e.placeId),[cafe.placeId,'busan-haeundae'],'일정에 카페와 해수욕장 두 곳: '+JSON.stringify(t.manual.entries));
 const beachStop=t.manual.preview?.days?.flatMap(d=>d.stops).find(s=>s.placeId==='busan-haeundae');
 if(beachStop) assert.notEqual(beachStop.category,'CAFE');
 assert.notEqual(t.manual.entries[0].placeId,t.manual.entries[1].placeId);

 // 3) 위치 수정을 연 채로 위쪽 지도 검색 결과의 '넣기'
 await resolveCafe();
 await fill('query','해운대 예시카페');await click('#searchForm button');
 const row=p.locator('#worldResults .mapResult',{hasText:'해운대 예시카페'}).first();
 await row.waitFor({state:'visible'});
 assert.match(await row.locator('.quickPlace').innerText(),/일차에 넣기/);
 assert.equal(await row.locator('.mapReplace').count(),1,'교체는 따로 된 버튼');
 await row.locator('.quickPlace').click();await p.locator('#wait').waitFor({state:'hidden'});
 t=await data();
 const second=byName(t,'해운대 예시카페')[0];
 assert(second&&second.id!==cafe.id,'지도 검색 결과는 새 후보');
 const cafe2=t.candidates.find(c=>c.id===cafe.id);
 assert(near(cafe2.lat,35.097)&&cafe2.category==='CAFE','지도 검색 뒤에도 카페 그대로');
 assert.equal(t.manual.entries.length,3);

 // 4) 링크 후보: 위치가 없는 후보의 위치 선택을 연 채로 위쪽에서 넣어도 후보에 붙지 않는다
 await fill('pasted','📍 바다마루 식당\n메뉴: 전복죽');await click('#extract');
 t=await data();
 const linked=byName(t,'바다마루 식당')[0];
 assert(linked,'링크 후보 생성');
 if(!linked.placeId){
  await p.locator(`[data-resolve="${linked.id}"]`).first().click();await p.locator('#wait').waitFor({state:'hidden'});
  await fill('query','해운대');await click('#searchForm button');
  await p.locator(pick).waitFor({state:'visible'});
  await click(pick);
  t=await data();
  const l2=t.candidates.find(c=>c.id===linked.id);
  assert(l2&&!l2.placeId,'링크 후보 위치는 그대로 비어 있음');
 }

 // 5) 명시적 교체: 이미 다른 장소로 넣은 지점으로는 바꾸지 않고, 새 지점으로는 카페를 옮긴다 (확인 창은 수락)
 await resolveCafe();
 await fill('query','해운대 예시카페');await click('#searchForm button');
 const dup=p.locator('#worldResults .mapResult',{hasText:'해운대 예시카페'}).first();
 await dup.waitFor({state:'visible'});
 await dup.locator('.mapReplace').click();await p.locator('#wait').waitFor({state:'hidden'});
 assert.match(await p.innerText('#error'),/이미 같은 지점/);
 t=await data();
 assert(near(t.candidates.find(c=>c.id===cafe.id).lat,35.097),'중복 지점으로는 바뀌지 않음');
 await resolveCafe();
 await fill('query','광안 예시카페');await click('#searchForm button');
 const row2=p.locator('#worldResults .mapResult',{hasText:'광안 예시카페'}).first();
 await row2.waitFor({state:'visible'});
 const before=(await data()).candidates.length;
 await row2.locator('.mapReplace').click();await p.locator('#wait').waitFor({state:'hidden'});
 t=await data();
 assert.equal(t.candidates.length,before,'교체는 후보 수를 늘리지 않음');
 const moved=t.candidates.find(c=>c.id===cafe.id);
 assert(moved&&near(moved.lat,35.153)&&near(moved.lon,129.118),'명시적 교체로 카페 위치가 바뀜');
 assert.equal(moved.category,'CAFE');
 assert(msgs.some(m=>m.includes('위치를')&&m.includes('바꿀까요')),'교체 전 확인');
 console.log(w,'A01 ok',t.candidates.map(c=>c.name).join(', '));
});
