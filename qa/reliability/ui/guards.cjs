// E03: 잘못된 순서 입력과 확정된 여행 변경이 서버와 화면에서 모두 막히는지 단언한다.
const { go, setup, base } = require('./lib.cjs');
const assert = require('node:assert/strict');

go(async (b, width) => {
  const { p, ready, click, data, msgs } = await setup(b, width);
  await click('#demo'); await click('#save');
  const id = await p.evaluate(() => sessionStorage.getItem('planpick.trip'));
  const api = base + '/api/trips/' + id;
  for (const place of ['busan-haeundae', 'busan-dongbaek']) assert((await p.request.post(`${api}/places/${place}`)).ok(), place);
  const order = (await data()).selectionOrder;
  assert.equal(order.length, 2);
  const placeOf = Object.fromEntries((await data()).candidates.map(c => [c.id, c.placeId]));
  const places = order.map(c => placeOf[c]);

  // 1. 우선순위: 빠진 항목, 중복, 모르는 장소는 400이고 순서가 바뀌지 않는다.
  for (const bad of [[order[0]], [order[0], order[0]], [order[0], 'no-such-place'], [...order, 'busan-gamcheon']]) {
    const res = await p.request.put(api + '/priority', { data: { order: bad } });
    assert.equal(res.status(), 400, 'priority ' + JSON.stringify(bad));
    assert.match((await res.json()).error || '', /\S/);
  }
  assert.deepEqual((await data()).selectionOrder, order);

  // 2. 직접 일정: 두 번째 장소 시각이 첫 장소보다 앞서면 문제로 알리고 확정할 수 없다.
  const entries = [{ dayNo: 1, placeId: places[0], start: '15:00', minutes: 60 }, { dayNo: 1, placeId: places[1], start: '14:30', minutes: 60 }];
  let res = await p.request.put(api + '/manual', { data: { entries, apply: false } });
  assert(res.ok(), 'manual ' + res.status() + ' ' + await res.text());
  const manual = (await res.json()).manual;
  assert(manual.plan.errors.length > 0, '겹친 시각을 문제로 보지 않음');
  res = await p.request.put(api + '/manual', { data: { entries: [...entries, entries[0]], apply: false } });
  assert.equal(res.status(), 400, '같은 장소 두 번');
  res = await p.request.put(api + '/manual', { data: { entries: [{ dayNo: 9, placeId: places[0], minutes: 60 }], apply: false } });
  assert.equal(res.status(), 400, '없는 날짜');
  res = await p.request.post(api + '/confirm');
  assert.notEqual(res.status(), 200, '일정 없이 확정됨');

  // 3. 확정된 여행: 서버가 변경을 409로 막고, 화면에는 확정 풀기만 보인다. 취소하면 확정이 유지된다.
  await p.reload(); await ready();
  // 화면도 겹친 시각을 알리고 일정표 적용 버튼을 막는다.
  if (!await p.isVisible('#generate')) await click('#manualMode');
  assert(await p.locator('#picked [role=alert]').count() > 0, '직접 일정 문제를 화면에 보이지 않음');
  assert(await p.isDisabled(width < 800 ? '#phoneGenerate' : '#generate'), '겹친 시각인데 적용 버튼이 켜짐');
  await click('#autoMode');
  await click(width < 800 ? '#phoneGenerate' : '#generate');
  if (!await p.isEnabled('#confirm')) throw new Error('자동 일정 확정 불가: ' + await p.innerText('#planNotice'));
  await click('#confirm');
  assert.equal((await data()).status, 'CONFIRMED');
  const before = await data();
  for (const [method, path, body] of [['put', '/priority', { order: [...order].reverse() }], ['post', '/places/busan-gamcheon'],
    ['put', '/manual', { entries: entries.slice(0, 1), apply: true }], ['post', '/plan', {}]]) {
    const r = await p.request[method](api + path, body ? { data: body } : undefined);
    assert.equal(r.status(), 409, method + ' ' + path + ' ' + r.status());
    assert.match((await r.json()).error, /확정을 풀어/);
  }
  const after = await data();
  assert.deepEqual(after.selectionOrder, before.selectionOrder);
  assert.equal(after.status, 'CONFIRMED');
  assert.equal(JSON.stringify(after.plan), JSON.stringify(before.plan));
  assert(await p.isVisible('#unlock'));
  assert.equal(await p.locator('#modify, #confirm').count(), 0);
  p.removeAllListeners('dialog');
  let answer = false;
  p.on('dialog', d => { msgs.push(d.message()); return answer ? d.accept() : d.dismiss(); });
  await click('#unlock');
  assert.equal((await data()).status, 'CONFIRMED', '취소했는데 확정이 풀림');
  answer = true;
  await click('#unlock');
  assert.equal((await data()).status, 'PLANNED');
  assert(await p.isVisible('#modify'));
  console.log(width, 'PASS 잘못된 우선순위·직접 일정 거절, 확정 여행 변경 409, 확정 풀기 취소·승인');
});
