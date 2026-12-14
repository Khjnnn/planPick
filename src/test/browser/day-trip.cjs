// 당일치기 기준점 화면 검증 (2026-12-14). 위치 검색은 모의 결과로 대신한다. PORT, CHROME_PATH, SHOTS 환경 변수 사용.
// 1) 같은 날 도착·출발이면 숙소 대신 도착역에서 시작하고 다른 역에서 귀가할 수 있다.
// 2) 이름만 적고 위치를 고르지 않으면 저장하지 않고 검색 결과에서 고르게 한다.
// 3) 일정표, 지도 경로, 약도 PNG, 요약표가 같은 출발·귀가 지점을 쓴다.
// 4) 하룻밤 이상 여행은 예전처럼 숙소를 쓴다.
// 5) 역 출발 당일치기를 하룻밤 여행으로 고치면 역 이름과 좌표를 비우고 숙소를 새로 받는다(검토 지적 P1).
const { chromium } = require('playwright');
const assert = require('node:assert/strict');

const base = 'http://127.0.0.1:' + (Number(process.env.PORT) || 18790);
const shots = process.env.SHOTS || '';
const seoulDate = days => new Date(Date.now() + 9 * 3600e3 + days * 864e5).toISOString().slice(0, 10);
const MOCK = {
  start: [{ name: '부산역(모의)', address: '모의 주소 · 부산 동구', lat: 35.1151, lon: 129.0403, source: '모의 데이터' },
    { name: '부산진역(모의)', address: '모의 주소 · 부산 동구', lat: 35.1280, lon: 129.0480, source: '모의 데이터' }],
  end: [{ name: '센텀역(모의)', address: '모의 주소 · 부산 해운대구', lat: 35.1690, lon: 129.1300, source: '모의 데이터' }]
};

async function open(browser, viewport) {
  const mobile = viewport.width < 600;
  const p = await browser.newPage({ viewport, locale: 'ko-KR', isMobile: mobile, hasTouch: mobile, acceptDownloads: true });
  const errors = [], geo = [];
  p.on('pageerror', e => errors.push(e.message));
  p.on('dialog', d => d.accept());
  p.setDefaultTimeout(15000);
  await p.route('**/*', r => {
    const u = new URL(r.request().url());
    if (['blob:', 'data:'].includes(u.protocol)) return r.continue();
    if (u.origin !== base) return r.abort();
    if (u.pathname === '/api/maps/config') return r.fulfill({ json: { kakaoJsKey: '', googleJsKey: '', kakaoSearch: false, googleSearch: false } });
    if (u.pathname.startsWith('/api/geo/')) {
      const q = u.searchParams.get('q') || '';
      geo.push(q);
      return r.fulfill({ json: q.includes('센텀') ? MOCK.end : MOCK.start });
    }
    return r.continue();
  });
  const ready = async () => {
    await p.locator('#wait').waitFor({ state: 'hidden', timeout: 40000 });
    assert(!await p.isVisible('#error'), await p.innerText('#error').catch(() => ''));
  };
  const click = async s => { await p.click(s === '#generate' && mobile ? '#phoneGenerate' : s); await ready(); };
  await p.goto(base + '/');
  await ready();
  await click('#shortcuts button:text("부산")');
  return { p, errors, geo, ready, click, mobile };
}

async function addCatalog(p, ready) {
  const id = await p.evaluate(() => sessionStorage.getItem('planpick.trip'));
  for (const place of ['busan-haeundae', 'busan-dongbaek']) {
    const res = await p.request.post(`${base}/api/trips/${id}/places/${place}`);
    assert(res.ok(), place + ' ' + res.status());
  }
  await p.reload();
  await ready();
  return id;
}

async function dayTrip(browser, viewport) {
  const { p, errors, geo, ready, click, mobile } = await open(browser, viewport);
  const tag = mobile ? '모바일' : '데스크톱';
  const day = seoulDate(3);
  assert(await p.isHidden('#baseChoice'), '숙박 여행에 기준점 선택이 보임');
  await p.fill('#arrivalDate', day);
  await p.fill('#departureDate', day);
  await p.fill('#arrivalTime', '08:00');
  await p.fill('#departureTime', '20:00');
  await p.selectOption('#arrivalMode', 'TRAIN');
  await p.selectOption('#departureMode', 'TRAIN');
  await p.evaluate(() => { document.getElementById('stations').open = true; });
  await p.fill('#arrivalStation', '부산역');
  await p.fill('#departureStation', '센텀역');
  assert(await p.isVisible('#baseChoice'), '당일치기인데 기준점 선택이 안 보임');
  await p.check('input[name=baseKind][value=STATION]');
  assert.equal(await p.inputValue('#hotel'), '부산역');
  assert(await p.isDisabled('#checkIn'), '역 출발인데 체크인 칸이 켜져 있음');
  assert.match(await p.innerText('#preview'), /도착역/);
  // 이름만 있고 위치를 고르지 않았으면 저장하지 않고 검색 결과를 보여 준다.
  await click('#save');
  assert.match(await p.innerText('#formError'), /정확한 위치/);
  assert(await p.isVisible('#reservations'), '위치 없이 저장됨');
  assert(geo.includes('부산역'), '위치 검색을 시작하지 않음');
  await p.locator('#hotelResults button').first().click();
  assert.equal(await p.inputValue('#lat'), '35.1151');
  // 다른 역에서 귀가
  await p.evaluate(() => { document.getElementById('endBox').open = true; });
  await p.fill('#endName', '센텀');
  await click('#findEnd');
  await p.locator('#endResults button').first().click();
  assert.match(await p.innerText('#endChosen'), /센텀역\(모의\)/);
  assert.match(await p.innerText('#preview'), /귀가 지점/);
  if (shots) await p.screenshot({ path: `${shots}/daytrip-form-${mobile ? 'mobile' : 'desktop'}.png`, fullPage: true });
  await click('#save');
  assert(await p.isVisible('#places'), '장소 화면으로 넘어가지 않음');
  const id = await addCatalog(p, ready);
  const picked = await p.innerText('#picked');
  assert.match(picked, /도착역·공항 부산역\(모의\)에서 출발/);
  assert.match(picked, /센텀역\(모의\)에서 귀가/);
  assert.match(picked, /숙소 없음/);
  assert.equal(await p.locator('#sortCandidates option').first().textContent(), '출발 지점 가까운 순');
  await click('#generate');
  const line = await p.locator('.timeline').first().innerText();
  assert.match(line, /부산역\(모의\) 출발/);
  assert.match(line, /센텀역\(모의\) 도착/);
  assert.doesNotMatch(line, /숙소/);
  const route = await p.evaluate(() => routeStops(trip.plan.days[0].stops).map(s => (s.badge || '') + (s.finish ? '!' : '')));
  assert.equal(route[0], '출');
  assert.equal(route.at(-1), '끝!');
  if (shots) await p.screenshot({ path: `${shots}/daytrip-plan-${mobile ? 'mobile' : 'desktop'}.png`, fullPage: true });
  // 약도 PNG: 캔버스에 쓴 글자를 모은다.
  await click('#saveDayImage');
  await p.evaluate(() => {
    window.sketchText = [];
    const fill = CanvasRenderingContext2D.prototype.fillText;
    CanvasRenderingContext2D.prototype.fillText = function (t, ...rest) { window.sketchText.push(String(t)); return fill.call(this, t, ...rest); };
  });
  const [d] = await Promise.all([p.waitForEvent('download', { timeout: 45000 }), p.click('#saveSketchPng')]);
  await ready();
  assert((await d.suggestedFilename()).endsWith('.png'));
  const sketch = (await p.evaluate(() => window.sketchText)).join(' | ');
  assert.match(sketch, /부산역\(모의\) 출발 {2}· {2}\d곳 방문 {2}· {2}센텀역\(모의\) 도착/, sketch.slice(0, 300));
  assert.doesNotMatch(sketch, /숙소 복귀/);
  if (await p.isVisible('#imageDialog')) await p.keyboard.press('Escape');
  await click('#confirm');
  const summary = await (await p.request.get(`${base}/api/trips/${id}/summary`)).json();
  const rows = summary.days[0].rows.map(r => `${r.place}|${r.kind || r.type || ''}`);
  assert(rows.some(r => r.includes('부산역')), rows.join(','));
  assert(rows.some(r => r.includes('센텀역')), rows.join(','));
  assert(!rows.some(r => r.includes('숙소')), rows.join(','));
  assert(await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth), tag + ' 가로 넘침');
  // 5) 역 출발 당일치기를 수정해서 하룻밤 여행으로 바꾸면 역을 숙소로 넘기지 않는다.
  if (await p.isVisible('#edit')) await p.click('#edit');
  else await p.evaluate(() => { screen('booking'); loadForm(); });
  assert.equal(await p.inputValue('#hotel'), '부산역(모의)');
  assert.equal(await p.getAttribute('legend [data-icon]:has(+ #baseLegend)', 'data-icon'), 'pin');
  await p.fill('#departureDate', seoulDate(4));
  await p.locator('#departureDate').dispatchEvent('change');
  assert.equal(await p.inputValue('#hotel'), '', '역 이름이 숙소 칸에 남음');
  assert.equal(await p.inputValue('#lat'), '', '역 좌표가 숙소 좌표로 남음');
  assert.equal(await p.innerText('#baseLegend'), '숙소');
  assert.equal(await p.getAttribute('legend [data-icon]:has(+ #baseLegend)', 'data-icon'), 'bed');
  assert.match(await p.innerText('#chosenAddress'), /숙소로 쓰지 않아요/);
  await p.click('#save');
  assert(await p.isVisible('#reservations'), '숙소 없이 하룻밤 여행이 저장됨');
  const after = await (await p.request.get(`${base}/api/trips/${id}`)).json();
  assert(!after.bookings.some(b => b.kind === 'HOTEL'), '역이 숙소 예약으로 저장됨');
  assert.deepEqual(errors, []);
  console.log(`PASS ${tag} 당일치기: 역 출발, 위치 확인 요구, 다른 역 귀가가 일정표·지도 경로·약도·요약표에 반영, 하룻밤으로 고치면 역 정보를 숙소로 넘기지 않음`);
  await p.close();
}

async function overnight(browser, viewport) {
  const { p, errors, ready, click, mobile } = await open(browser, viewport);
  await click('#demo');
  assert(await p.isHidden('#baseChoice'), '숙박 여행에 기준점 선택이 보임');
  assert(await p.isEnabled('#checkIn'));
  await click('#save');
  await addCatalog(p, ready);
  const picked = await p.innerText('#picked');
  assert.match(picked, /예시 호텔/);
  assert.equal(await p.locator('#sortCandidates option').first().textContent(), '숙소 가까운 순');
  await click('#generate');
  const line = await p.locator('.timeline').first().innerText();
  assert.match(line, /예시 호텔 출발/);
  assert.match(line, /예시 호텔 복귀/);
  const route = await p.evaluate(() => routeStops(trip.plan.days[0].stops).map(s => s.badge || ''));
  assert.equal(route[0], '숙');
  assert.notEqual(route.at(-1), '끝');
  assert.deepEqual(errors, []);
  console.log(`PASS ${mobile ? '모바일' : '데스크톱'} 숙박 여행: 기준점 선택 숨김, 숙소 출발·복귀 유지`);
  await p.close();
}

(async () => {
  const browser = await chromium.launch(process.env.CHROME_PATH
    ? { executablePath: process.env.CHROME_PATH, headless: true } : { channel: 'chrome', headless: true });
  try {
    for (const viewport of [{ width: 1320, height: 965 }, { width: 390, height: 844 }]) {
      await dayTrip(browser, viewport);
      await overnight(browser, viewport);
    }
  } finally {
    await browser.close();
  }
})().catch(e => { console.error(e); process.exit(1); });
