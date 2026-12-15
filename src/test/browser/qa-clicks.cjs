// E03: 저장·추출 5연타, 연결 끊김 뒤 잠금 해제, 새로고침 복원을 모바일 화면에서 단언한다. PORT, CHROME_PATH 사용.
// 하나라도 어긋나면 0이 아닌 코드로 끝난다.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');

const base = 'http://127.0.0.1:' + (Number(process.env.PORT) || 18790);
(async () => {
  const browser = await chromium.launch(process.env.CHROME_PATH
    ? { executablePath: process.env.CHROME_PATH, headless: true } : { channel: 'chrome', headless: true });
  const p = await browser.newPage({ viewport: { width: 390, height: 844 }, locale: 'ko-KR', isMobile: true, hasTouch: true });
  const errors = [];
  p.on('pageerror', e => errors.push(e.message));
  p.on('dialog', d => d.accept());
  p.setDefaultTimeout(15000);
  await p.route('**/*', r => {
    const u = new URL(r.request().url());
    if (['blob:', 'data:'].includes(u.protocol)) return r.continue();
    if (u.origin !== base) return r.abort();
    if (u.pathname === '/api/maps/config') return r.fulfill({ json: { kakaoJsKey: '', googleJsKey: '', kakaoSearch: false, googleSearch: false } });
    if (u.pathname.startsWith('/api/geo/')) return r.fulfill({ json: [] });
    return r.continue();
  });
  const counts = {};
  p.on('request', r => {
    const u = new URL(r.url());
    if (u.pathname.startsWith('/api/') && r.method() !== 'GET') {
      const k = r.method() + ' ' + u.pathname.replace(/[0-9a-f-]{36}/, ':id');
      counts[k] = (counts[k] || 0) + 1;
    }
  });
  const reset = () => { for (const k in counts) delete counts[k]; };
  const idle = async () => p.locator('#wait').waitFor({ state: 'hidden', timeout: 40000 });
  const trips = async () => (await (await p.request.get(base + '/api/trips')).json()).length;
  const burst = selector => Promise.all([1, 2, 3, 4, 5].map(() => p.click(selector, { force: true, noWaitAfter: true }).catch(() => {})));
  try {
    await p.goto(base + '/');
    await idle();
    await p.click('#shortcuts button:text("부산")');
    await idle();
    await p.click('#demo');
    await idle();
    const before = await trips();

    // 저장 5연타: 여행 생성 요청(POST /api/trips/booked) 1건, 서버의 여행도 1건만 는다.
    reset();
    await burst('#save');
    await p.locator('#places').waitFor({ state: 'visible', timeout: 20000 });
    await idle();
    await p.waitForTimeout(1000);
    assert.deepEqual(Object.keys(counts).filter(k => k.startsWith('POST /api/trips')), ['POST /api/trips/booked'], JSON.stringify(counts));
    assert.equal(counts['POST /api/trips/booked'], 1, '저장 요청 ' + JSON.stringify(counts));
    assert.equal(await trips(), before + 1, '여행이 중복 생성됨');
    const tripId = await p.evaluate(() => sessionStorage.getItem('planpick.trip'));
    assert(tripId);

    // 추출 5연타: 추출 요청 1건, 후보도 한 번만 들어간다.
    reset();
    await p.fill('#pasted', '부산 여행: 가상돼지국밥 맛집, 가상전망대 야경이 좋아요.');
    await burst('#extract');
    await idle();
    await p.waitForTimeout(1000);
    assert.equal(counts['POST /api/trips/:id/sources'], 1, '추출 요청 ' + JSON.stringify(counts));
    const sources = (await (await p.request.get(base + '/api/trips/' + tripId)).json()).sources;
    assert.equal(sources.length, 1, '추출 기록 수');

    // 연결 끊김: 오류를 보여 주고 잠금을 풀며, 입력을 지우지 않는다. 다시 연결하면 같은 버튼이 동작한다.
    await p.route('**/api/**', r => r.abort('internetdisconnected'));
    await p.fill('#pasted', '네트워크 끊김 시험 가상카페');
    await p.click('#extract');
    await idle();
    assert(await p.isVisible('#error'), '연결 끊김 오류가 보이지 않음');
    assert.match(await p.innerText('#error'), /연결|네트워크|서버/);
    assert.equal(await p.evaluate(() => !!document.querySelector('main')?.inert), false, '화면이 잠긴 채로 남음');
    assert(await p.isEnabled('#extract'), '추출 버튼이 잠긴 채로 남음');
    assert.equal(await p.inputValue('#pasted'), '네트워크 끊김 시험 가상카페', '입력이 지워짐');
    await p.unroute('**/api/**');
    reset();
    const retried = p.waitForResponse(r => r.request().method() === 'POST' && r.url().endsWith('/sources'));
    await p.click('#extract');
    assert.equal((await retried).status(), 200, '재시도 응답');
    await idle();
    assert.equal(counts['POST /api/trips/:id/sources'], 1, '재시도 요청 ' + JSON.stringify(counts));
    assert(!await p.isVisible('#error'), await p.innerText('#error').catch(() => ''));

    // 새로고침: 같은 여행과 후보 화면으로 돌아온다.
    await p.reload();
    await idle();
    assert.equal(await p.evaluate(() => sessionStorage.getItem('planpick.trip')), tripId);
    assert(await p.isVisible('#places'), '후보 화면이 복원되지 않음');
    // 같은 결과의 추출 기록은 서버가 한 줄로 합친다(TripService.logSource). 기록이 사라지지 않았는지만 본다.
    assert((await (await p.request.get(base + '/api/trips/' + tripId)).json()).sources.length >= 1);
    assert.deepEqual(errors, []);
    console.log('PASS 저장·추출 5연타 각 1건, 연결 끊김 뒤 잠금 해제·입력 유지·재시도, 새로고침 복원');
  } catch (e) {
    console.error(e, errors);
    process.exitCode = 1;
  } finally {
    await browser.close();
  }
})();
