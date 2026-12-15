// A04: 방문지가 0개여도 '동선 가까운 순'은 출발 A → 귀가 B 사이 우회 거리를 쓴다.
// 동쪽 카페(경로 위)가 북쪽 카페(출발점에서 더 가깝지만 우회)보다 먼저다.
const {setup,go}=require('./lib.cjs');
const assert=require('node:assert/strict');
go(async(b,w)=>{
 const {p,click,fill,data}=await setup(b,w,()=>[]);
 await fill('arrivalDate','2026-12-23');await fill('departureDate','2026-12-23');await fill('arrivalTime','08:30');await fill('departureTime','20:00');
 await p.selectOption('#arrivalMode','TRAIN');await p.selectOption('#departureMode','TRAIN');
 await p.check('input[name=baseKind][value=PLACE]');
 await fill('hotel','출발 A');await fill('hotelCoords','35.10, 129.00');await click('#useHotelCoords');
 await click('#endBox summary');await fill('endName','35.10,129.20');await click('#findEnd');
 await click('#save'); await click('#manualMode');
 for (const [name,coords] of [['북쪽 가상카페','35.13,129.00'],['동쪽 가상카페','35.10,129.10'],['서쪽 가상공원','35.10,128.95']]){
  await click('#custom > summary');await fill('placeName',name);await p.selectOption('#category',name.includes('공원')?'NATURE':'CAFE');
  await fill('placeCoords',coords);await click('#usePlaceCoords');await click('#manualForm .primary');
  await click('#picked button[data-act=remove]');
 }
 assert.equal((await data()).manual?.entries?.length||0,0,'방문지 0개');
 const order=async()=>(await p.locator('#candidates [data-card] strong, #candidates [data-card] h3').allInnerTexts()).map(t=>t.trim()).filter(t=>/가상/.test(t));
 await p.selectOption('#sortCandidates','route');
 let o=await order();
 assert.deepEqual(o.slice(0,2),['동쪽 가상카페','북쪽 가상카페'],'경로 위 카페가 먼저: '+o);
 assert.match(await p.innerText('#lookupStatus'),/까지 가는 길에 들를 때/);
 await p.selectOption('#sortCandidates','hotel');
 o=await order();
 assert.equal(o[0],'북쪽 가상카페','숙소(출발) 가까운 순은 직선거리: '+o);
 // 분류 필터에서도 경로 정렬 유지
 await p.selectOption('#sortCandidates','route');
 await click('#filters [data-filter=CAFE]');
 o=await order();
 assert.deepEqual(o,['동쪽 가상카페','북쪽 가상카페'],'카페만 보기: '+o);
 await click('#filters [data-filter=""]');
 // 지역 묶음 정렬도 오류 없이 모든 후보를 보여 준다
 await p.selectOption('#sortCandidates','address');
 assert.equal((await order()).length,3);
 // 기존 방문지가 있을 때: 서쪽 공원을 넣으면 동선은 A→서쪽→B, 동쪽 카페는 여전히 경로 위
 await p.selectOption('#sortCandidates','route');
 await p.locator('[data-card]',{hasText:'서쪽 가상공원'}).locator('button',{hasText:'일차에 넣기'}).first().click();
 await p.locator('#wait').waitFor({state:'hidden'});
 assert.equal((await data()).manual.entries.length,1);
 o=await order();
 assert.equal(o.indexOf('동쪽 가상카페')<o.indexOf('북쪽 가상카페'),true,'방문지가 있어도 우회 거리 기준: '+o);
 assert.match(await p.innerText('#lookupStatus'),/동선에 들를 때/);
 console.log(w,'A04 ok',o.join(' > '));
});
