// A03: 직접 출발지에 좌표를 먼저 적용하고 처음 이름을 붙여도 좌표가 남아야 한다.
// 이미 이름이 붙은 지점을 다른 이름으로 바꾸면 낡은 좌표로 저장되지 않아야 한다.
const {setup,go}=require('./lib.cjs');
const assert=require('node:assert/strict');
go(async(b,w)=>{
 const {p,click,fill,data}=await setup(b,w,()=>[]);
 const form=async()=>{await fill('arrivalDate','2026-12-23');await fill('departureDate','2026-12-23');await fill('arrivalTime','08:30');await fill('departureTime','20:00');
  await p.selectOption('#arrivalMode','TRAIN');await p.selectOption('#departureMode','TRAIN');
  await p.check('input[name=baseKind][value=PLACE]');};
 await form();
 await fill('hotel','35.1151, 129.0403');await click('#findHotel');
 assert.equal(await p.inputValue('#lat'),'35.1151');
 await p.locator('#hotel').pressSequentially('부산역');await p.locator('#hotel').blur();
 assert.equal(await p.inputValue('#lat'),'35.1151','처음 붙인 이름에서는 좌표 유지');
 assert.equal(await p.inputValue('#lon'),'129.0403');
 // 이름을 확정한 뒤 다른 장소 이름으로 바꾸면 좌표를 비운다
 await fill('hotel','서면역');
 assert.equal(await p.inputValue('#lat'),'','다른 이름으로 바꾸면 좌표 해제');
 await click('#save');
 assert(!(await p.isVisible('#places')),'낡은 좌표로 저장하지 않음');
 // 다시 좌표를 넣고 이름을 붙여 저장하면 그 좌표로 저장된다
 await fill('hotel','35.1151, 129.0403');await click('#findHotel');
 await p.locator('#hotel').pressSequentially('부산역');await p.locator('#hotel').blur();
 await click('#save');
 assert(await p.isVisible('#places'),'저장됨');
 const t=await data();
 assert.equal(t.lodging.name,'부산역');assert.equal(t.lodging.lat,35.1151);assert.equal(t.lodging.lon,129.0403);
 console.log(w,'A03 ok',t.lodging.name,t.lodging.lat,t.lodging.lon);
});
