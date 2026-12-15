// E04: 한 사람이 처음부터 끝까지 쓰는 흐름을 390·1366에서 조작하고 단계마다 서버 상태로 판정한다.
// 예약 → 붙여넣기 → 위치 선택·수정 → 후보 넣기 → 순서·시각 수정 → 수동·자동 일정 → 확정 → 다음 장소 → 이미지·백업 내려받기 → 새로고침·백업 복원.
// 위치 검색은 모의 결과(가상 상호)로 대신하고 외부 주소는 모두 막는다. 실행: python qa/reliability/run_local.py flow
if (!Number(process.env.PORT)) throw new Error('Use python qa/reliability/run_local.py');
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const base = 'http://127.0.0.1:' + Number(process.env.PORT);
const MOCK = {
  '해운대': [{ name: '해운대 모의카페', address: '모의 주소 · 부산 해운대구 우동 1', lat: 35.1585, lon: 129.1610, source: '모의 데이터', category: 'CAFE' }],
  '남포': [{ name: '남포 모의카페', address: '모의 주소 · 부산 중구 남포동 2', lat: 35.0975, lon: 129.0305, source: '모의 데이터', category: 'CAFE' }]
};
const near = (a, b) => Math.abs(a - b) < 1e-6;

async function flow(browser, width) {
  const mobile = width < 800;
  const p = await browser.newPage({ viewport: { width, height: mobile ? 844 : 900 }, locale: 'ko-KR', isMobile: mobile, hasTouch: mobile, acceptDownloads: true });
  const errors = [];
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
      return r.fulfill({ json: Object.entries(MOCK).find(([k]) => q.includes(k))?.[1] || [] });
    }
    return r.continue();
  });
  const ready = async () => {
    await p.locator('#wait').waitFor({ state: 'hidden', timeout: 40000 });
    assert(!await p.isVisible('#error'), width + ' 오류 표시: ' + await p.innerText('#error').catch(() => ''));
  };
  const click = async s => { await p.click(s === '#generate' && mobile ? '#phoneGenerate' : s); await ready(); };
  const id = () => p.evaluate(() => sessionStorage.getItem('planpick.trip'));
  const data = async () => (await p.request.get(base + '/api/trips/' + await id())).json();
  const download = async (selector, dir) => {
    const [d] = await Promise.all([p.waitForEvent('download', { timeout: 45000 }), p.click(selector)]);
    const file = path.join(dir, d.suggestedFilename());
    await d.saveAs(file);
    return file;
  };
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pp-flow-'));
  try {
    // 1) 예약 저장
    await p.goto(base + '/');
    await ready();
    await click('#shortcuts button:text("부산")');
    await click('#demo');
    await click('#save');
    assert(await p.isVisible('#places'), '후보 화면');
    const tripId = await id();
    let t = await data();
    assert.equal(t.request.city, '부산');
    const days = t.windows.filter(w => w.start).length;
    assert(days >= 2, '방문 가능한 날 ' + days);

    // 2) 링크 대신 글 붙여넣기 (가상 상호)
    await p.fill('#pasted', '📍 가상물결식당\n메뉴: 전복죽\n\n📍 가상노을카페\n팁: 해질녘 창가');
    await click('#extract');
    t = await data();
    const food = t.candidates.find(c => c.name === '가상물결식당');
    const cafe = t.candidates.find(c => c.name === '가상노을카페');
    assert(food && cafe, '붙여넣은 두 곳이 후보가 됨: ' + t.candidates.map(c => c.name).join(','));
    assert.equal(t.sources.length, 1);

    // 3) 위치 선택 → 다른 곳으로 수정
    await click('#manualMode');
    const resolve = async (candidate, query) => {
      await p.locator(`[data-resolve="${candidate.id}"]`).first().click();
      await ready();
      await p.fill('#query', query);
      await click('#searchForm button');
      const row = p.locator('#worldResults .mapResult', { hasText: MOCK[query][0].name }).first();
      await row.locator('.mapReplace').click();
      await ready();
      return (await data()).candidates.find(c => c.id === candidate.id);
    };
    let cafeNow = await resolve(cafe, '해운대');
    assert(cafeNow && near(cafeNow.lat, 35.1585) && near(cafeNow.lon, 129.1610), '위치 선택: ' + JSON.stringify(cafeNow));
    assert.equal(cafeNow.name, '가상노을카페', '이름은 사용자가 넣은 그대로');
    cafeNow = await resolve(cafeNow, '남포');
    assert(cafeNow && near(cafeNow.lat, 35.0975) && near(cafeNow.lon, 129.0305), '위치 수정: ' + JSON.stringify(cafeNow));
    const foodNow = await resolve(food, '해운대');
    assert(near(foodNow.lat, 35.1585), '식당 위치 선택');
    t = await data();
    assert.equal(t.candidates.filter(c => c.name === '가상노을카페').length, 1, '위치 수정이 후보를 늘리지 않음');

    // 4) 1일차에 후보 두 곳과 관광지 한 곳 넣기
    await click('[data-editday="1"]');
    await click(`[data-add="${cafeNow.id}"]`);
    await click(`[data-add="${foodNow.id}"]`);
    await p.fill('#query', '해운대');
    await click('#searchForm button');
    await click('[data-pick=busan-haeundae]');
    t = await data();
    const placeIds = t.manual.entries.map(e => e.placeId);
    assert.deepEqual(placeIds, [cafeNow.placeId, foodNow.placeId, 'busan-haeundae'], '넣은 순서: ' + JSON.stringify(placeIds));
    assert(t.manual.entries.every(e => e.dayNo === 1));
    const pickedIds = new Set(placeIds);

    // 5) 순서 바꾸기: 첫 장소를 아래로
    await click('#picked [data-entry="0"] [data-act="down"]');
    t = await data();
    assert.deepEqual(t.manual.entries.map(e => e.placeId), [foodNow.placeId, cafeNow.placeId, 'busan-haeundae'], '순서 변경');

    // 6) 시각·체류 바꾸기: 첫 장소를 그날 시작 1시간 뒤로, 60분
    const hm = m => String(Math.floor(m / 60)).padStart(2, '0') + ':' + String(m % 60).padStart(2, '0');
    const [wh, wm] = t.windows[0].start.split(':').map(Number);
    const startAt = hm(wh * 60 + wm + 60), nowAt = hm(wh * 60 + wm);
    await p.click('#picked [data-entry="0"] .changeStop summary');
    await p.fill('#picked [data-entry="0"] input[name=start]', startAt);
    await p.fill('#picked [data-entry="0"] input[name=minutes]', '60');
    await click('#picked [data-entry="0"] form.timing button.outline');
    t = await data();
    const first = t.manual.entries.find(e => e.placeId === foodNow.placeId);
    assert.equal(first.start?.slice(0, 5), startAt, '시작 시각 저장: ' + JSON.stringify(first));
    assert.equal(first.minutes, 60);

    // 7) 수동 일정: 넣은 순서와 시각을 그대로 쓴다
    assert.deepEqual(t.manual.plan?.errors || [], [], '수동 초안 오류');
    await click('#generate');
    t = await data();
    assert(t.plan, '수동 일정 생성');
    const day1 = t.plan.days.find(d => d.dayNo === 1);
    assert.deepEqual(day1.stops.map(s => s.placeId), [foodNow.placeId, cafeNow.placeId, 'busan-haeundae'], '수동 일정 순서');
    assert.equal(day1.stops[0].start, startAt, '수동 일정 첫 시각');
    assert(t.plan.days.flatMap(d => d.stops).every(s => pickedIds.has(s.placeId)), '고르지 않은 장소가 들어감');

    // 8) '장소·예약 수정'으로 돌아가 자동 일정을 만든 뒤 다시 수동 일정으로 돌아와 확정
    await click('#modify');
    await click('#autoMode');
    await click('#generate');
    t = await data();
    assert(t.plan && t.plan.days.flatMap(d => d.stops).length > 0, '자동 일정 생성');
    await click('#modify');
    await click('#manualMode');
    assert.equal((await data()).manual.entries.length, 3, '자동 일정을 만들어도 수동 초안 유지');
    await click('#generate');
    // 이미지 내려받기(확정 전 일정 화면)
    await click('#saveDayImage');
    const png = await download('#saveSketchPng', dir);
    const head = fs.readFileSync(png).subarray(0, 8).toString('hex');
    assert.equal(head, '89504e470d0a1a0a', 'PNG 파일');
    assert(fs.statSync(png).size > 20000, 'PNG 크기 ' + fs.statSync(png).size);
    if (await p.isVisible('#closeImage')) await click('#closeImage');
    await click('#confirm');
    t = await data();
    assert.equal(t.status, 'CONFIRMED');
    assert.deepEqual(t.plan.days.find(d => d.dayNo === 1).stops.map(s => s.placeId), [foodNow.placeId, cafeNow.placeId, 'busan-haeundae'], '확정된 일정이 수동 초안과 같음');

    // 9) 다음 장소: 1일차 시작 시각 기준 첫 장소 → 방문 완료 → 다음 장소
    await click('[data-tab="next"]');
    await p.selectOption('#nDay', '1');
    await p.check('#previewDay');
    await p.fill('#now', nowAt);
    await click('#go');
    assert.equal(await p.innerText('#nextResult h2'), '가상물결식당');
    assert.equal(await p.locator('#done,#skip,#resetDay').count(), 0, '미리보기에서는 방문 기록 변경 불가');
    await p.uncheck('#previewDay');
    await p.fill('#now', nowAt);
    await click('#go');
    assert.equal(await p.innerText('#nextResult h2'), '가상물결식당', '다음 장소 안내');
    await click('#done');
    assert.equal(await p.innerText('#nextResult h2'), '가상노을카페', '방문 완료 뒤 다음 장소');

    // 10) 백업 내려받기
    await click('[data-tab="summary"]');
    const backupRes = await p.request.get(base + '/api/trips/' + tripId + '/backup.json');
    assert(backupRes.ok());
    const backup = await backupRes.text();
    assert(!/apiKey|kakaoJsKey|googleJsKey/.test(backup), '백업에 키 이름 없음');
    const backupFile = path.join(dir, 'backup.json');
    fs.writeFileSync(backupFile, backup);

    // 11) 새로고침: 같은 확정 여행과 다음 장소 탭
    await p.reload();
    await ready();
    assert.equal(await id(), tripId, '새로고침 뒤 같은 여행');
    assert.equal(await p.locator('#tabs [data-tab]').count(), 3, '확정 화면 복원');
    t = await data();
    assert.equal(t.status, 'CONFIRMED');
    assert.equal(t.manual.entries.length, 3);

    // 12) 백업 복원: 새 여행으로 열리고 원래 여행은 그대로
    await click('#restart');
    await p.locator('#importTrip').setInputFiles(backupFile);
    await ready();
    const restoredId = await id();
    assert(restoredId && restoredId !== tripId, '백업은 새 여행으로 열림');
    const restored = await data();
    assert.equal(restored.status, 'CONFIRMED', '확정 상태 복원');
    assert.deepEqual(restored.candidates.map(c => c.name).sort(), t.candidates.map(c => c.name).sort(), '후보 복원');
    assert.deepEqual(restored.manual.entries.map(e => e.placeId), t.manual.entries.map(e => e.placeId), '수동 초안 복원');
    const original = await (await p.request.get(base + '/api/trips/' + tripId)).json();
    assert.equal(original.status, 'CONFIRMED', '원래 여행 유지');
    assert.deepEqual(errors, [], '페이지 오류');
    console.log(width, 'PASS 예약→붙여넣기→위치 선택·수정→후보 넣기→순서·시각→수동·자동 일정→PNG→확정→다음 장소→백업→새로고침·복원');
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
    await p.close();
  }
}

(async () => {
  const b = await chromium.launch(process.env.CHROME_PATH ? { executablePath: process.env.CHROME_PATH, headless: true } : { channel: 'chrome', headless: true });
  try {
    for (const w of [1366, 390]) {
      try { await flow(b, w); } catch (e) { console.error(w, 'FAIL', e.message.slice(-800)); process.exitCode = 1; }
    }
  } finally { await b.close(); }
})();
