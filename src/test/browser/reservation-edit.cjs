// 예약 변경 확인 창 검증 (2026-12-14). 부산 3일 여행에 직접 짠 일정 3곳을 적용한 뒤 도착 시각을 10:00에서 10:15로 바꾼다.
// 취소: 예약 PUT 0회, 일정 유지 / 승인: 예약 PUT 1회, 일정 초기화 / 두 경우 모두 후보와 초안 3곳 유지.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');

const base = 'http://127.0.0.1:' + (Number(process.env.PORT) || 18790);
(async () => {
  const browser = await chromium.launch(process.env.CHROME_PATH
    ? { executablePath: process.env.CHROME_PATH, headless: true } : { channel: 'chrome', headless: true });
  const width = Number(process.env.WIDTH) || 1320;
  const p = await browser.newPage({ viewport: { width, height: 900 }, locale: 'ko-KR' });
  const errors = [], dialogs = [];
  let answer = true;
  p.on('pageerror', e => errors.push(e.message));
  p.on('dialog', d => {
    dialogs.push(d.message());
    // 예약 저장 확인 창만 answer로 답하고, 나머지는 승인한다.
    return d.message().includes('일정과 확인 결과가 지워지고') ? (answer ? d.accept() : d.dismiss()) : d.accept();
  });
  const puts = [];
  p.on('request', r => { if (r.method() === 'PUT' && r.url().endsWith('/reservations')) puts.push(r.url()); });
  p.setDefaultTimeout(15000);
  await p.route('**/*', r => {
    const u = new URL(r.request().url());
    if (u.origin !== base) return r.abort();
    if (u.pathname === '/api/maps/config') return r.fulfill({ json: { kakaoJsKey: '', googleJsKey: '', kakaoSearch: false, googleSearch: false } });
    if (u.pathname.startsWith('/api/geo/')) return r.fulfill({ json: [] });
    return r.continue();
  });
  const ready = async () => {
    await p.locator('#wait').waitFor({ state: 'hidden', timeout: 40000 });
    assert(!await p.isVisible('#error'), await p.innerText('#error').catch(() => ''));
  };
  const click = async s => { await p.click(s); await ready(); };
  try {
    await p.goto(base + '/');
    await ready();
    await click('#shortcuts button:text("부산")');
    await click('#demo');
    assert.equal(await p.inputValue('#arrivalTime'), '10:00');
    await click('#save');
    await click('#manualMode');
    const id = await p.evaluate(() => sessionStorage.getItem('planpick.trip'));
    const api = base + '/api/trips/' + id;
    for (const [name, lat, lon, dayNo] of [['여름식당', 35.1601, 129.1634, 1], ['푸른바다미술관', 35.1582, 129.1551, 1], ['새봄카페', 35.1557, 129.1497, 2]]) {
      const res = await p.request.post(api + '/places', { data: { name, category: 'FOOD', lat, lon, address: '부산 해운대구 예시길', minutes: 45, indoor: true, candidateOnly: true, dayNo } });
      assert(res.ok(), name + ' ' + res.status());
    }
    await p.reload();
    await ready();
    await click('[data-editday="1"]');
    await click(width < 600 ? '#phoneGenerate' : '#generate');
    const state = async () => {
      const t = await (await p.request.get(api)).json();
      return { plan: !!t.plan, candidates: t.candidates.length, entries: t.manual?.entries?.length || 0, arrival: t.constraints.arrival.slice(11, 16) };
    };
    const before = await state();
    assert(before.plan, '직접 짠 일정이 적용되지 않음');
    assert.equal(before.entries, 3);
    for (const accept of [false, true]) {
      answer = accept;
      puts.length = 0;
      if (await p.isVisible('#modify')) await click('#modify');
      await click('#edit');
      await p.fill('#arrivalTime', '10:15');
      await click('#save');
      const after = await state();
      const label = accept ? '승인' : '취소';
      console.log(label, JSON.stringify({ puts: puts.length, ...after }));
      assert.equal(puts.length, accept ? 1 : 0, label + ' PUT 횟수');
      assert.equal(after.plan, !accept, label + ' 일정 상태');
      assert.equal(after.arrival, accept ? '10:15' : '10:00');
      assert.equal(after.candidates, before.candidates, label + ' 후보 수');
      assert.equal(after.entries, 3, label + ' 초안 수');
      if (!accept) await click('#cancelEdit');
    }
    assert(dialogs.filter(m => m.includes('일정과 확인 결과가 지워지고')).length === 2, dialogs.join(' / '));
    assert.deepEqual(errors, []);
    console.log('PASS 예약 변경 확인: 취소 시 PUT 0회·일정 유지, 승인 시 PUT 1회·일정 초기화, 후보와 초안 3곳 유지');
  } catch (e) {
    console.error(e, errors);
    process.exitCode = 1;
  } finally {
    await browser.close();
  }
})();
