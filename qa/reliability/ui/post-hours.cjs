// 게시물 기준 시간은 실제와 다를 수 있어, 사용자가 확인한 경우에만 수동 예외를 허용한다.
const {setup,go}=require('./lib.cjs');
const assert=require('node:assert/strict');
go(async(b,w)=>{
  const {p,click,fill,data,ready}=await setup(b,w);
  await click('#demo');await click('#save');await click('#manualMode');
  await fill('pasted','📍 달빛식당\n주소: 부산 중구 남포동 5\n영업시간: 11:30 ~ 21:30\n\n☕ 커피는 아침카페\n부산 중구 남포동 1\n영업시간: 08:00 ~ 16:00');
  await click('#extract');
  const card=p.locator('.candidate').filter({hasText:'아침카페'}).first();
  assert.match(await card.innerText(),/08:00/);
  assert.doesNotMatch(await card.innerText(),/21:30/);
  await card.locator('[data-resolve]').first().click();await ready();
  await click('#manualForm .primary');
  const setTime=async value=>{
    await click('#picked details.changeStop summary');
    await p.locator('#picked input[name=start]').fill(value);
    await click('#picked form.timing button.outline');
  };
  await setTime('18:00');
  assert.match(await p.innerText('#hoursConflict'),/08:00~16:00/);
  for(const id of ['#phoneGenerate','#generate']) assert(await p.isDisabled(id));
  await p.check('#acknowledgeHours');
  assert(await p.isEnabled('#generate'));
  await setTime('18:30');
  assert(await p.isDisabled('#generate'),'편집 후에는 다시 확인');
  await setTime('13:30');
  assert.equal(await p.locator('#hoursConflict').count(),0);
  await click(w<800?'#phoneGenerate':'#generate');
  assert.equal((await data()).plan.days[0].stops[0].start,'13:30');
  await p.close();
  console.log(w,'장소별 영업시간과 방문 확인 통과');
});
