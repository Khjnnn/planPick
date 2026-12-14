const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

(async () => {
  const base = 'http://127.0.0.1:' + (Number(process.env.PORT) || 18790);
  const browser = await chromium.launch(process.env.CHROME_PATH
    ? { executablePath: process.env.CHROME_PATH, headless: true } : { channel: 'chrome', headless: true });
  const p = await browser.newPage({ viewport: { width: 1320, height: 965 }, locale: 'ko-KR', acceptDownloads: true });
  const errors = [];
  p.on('pageerror', e => errors.push(e.message));
  p.on('dialog', d => d.accept());
  p.setDefaultTimeout(12000);
  await p.route('**/*', r => {
    const u = new URL(r.request().url());
    if (['blob:', 'data:'].includes(u.protocol)) return r.continue();
    if (u.origin !== base) return r.abort();
    if (u.pathname === '/api/maps/config') return r.fulfill({ json: { kakaoJsKey: '', googleJsKey: '', kakaoSearch: false, googleSearch: false } });
    if (u.pathname.startsWith('/api/geo/') || (r.request().method() === 'GET' && u.pathname.endsWith('/places'))) return r.fulfill({ json: [] });
    return r.continue();
  });
  async function ready() {
    await p.locator('#wait').waitFor({ state: 'hidden', timeout: 40000 });
    assert(!await p.isVisible('#error'), await p.innerText('#error'));
  }
  async function click(selector) {
    await p.click(selector);
    await ready();
  }
  async function checkClosed() {
    const n = await p.locator('#panel .visitInfo').count();
    assert(n > 0, '정보가 있는 방문지 없음');
    assert.equal(await p.locator('#panel .visitInfo[open]').count(), 0);
    return n;
  }
  async function save(selector, file) {
    const count = await checkClosed();
    const [d] = await Promise.all([p.waitForEvent('download', { timeout: 45000 }), p.click(selector)]);
    const output = await d.path();
    await ready();
    const name = d.suggestedFilename();
    assert(name.toLowerCase().endsWith(path.extname(file)), name);
    const bytes = fs.readFileSync(output);
    // SAVE_DIR을 주면 받은 파일을 남겨 직접 열어 볼 수 있다.
    if (process.env.SAVE_DIR) fs.copyFileSync(output, path.join(process.env.SAVE_DIR, name));
    assert(bytes.length > 1000, '저장 용량 오류 ' + name);
    if (file.endsWith('.png')) {
      assert.equal(bytes.subarray(0, 8).toString('hex'), '89504e470d0a1a0a');
      console.log(name, bytes.length, 'bytes', bytes.readUInt32BE(16), 'x', bytes.readUInt32BE(20));
    } else {
      const end = bytes.lastIndexOf(Buffer.from('504b0506', 'hex'));
      assert(end >= 0);
      assert.equal(bytes.readUInt16LE(end + 10), 3);
      let pos = bytes.readUInt32LE(end + 16);
      const names = [];
      for (let i = 0; i < 3; i++) {
        assert.equal(bytes.readUInt32LE(pos), 0x02014b50);
        const len = bytes.readUInt16LE(pos + 28);
        names.push(bytes.toString('utf8', pos + 46, pos + 46 + len));
        pos += 46 + len + bytes.readUInt16LE(pos + 30) + bytes.readUInt16LE(pos + 32);
      }
      assert.equal(new Set(names).size, 3);
      assert(names.every(n => n.endsWith('.png')));
      console.log(name, bytes.length, 'bytes', names);
    }
    assert(!await p.isVisible('#imageDialog'), '저장 후 창이 닫히지 않음');
    assert.equal(await checkClosed(), count);
  }
  try {
    await p.goto(base + '/');
    await ready();
    await click('#shortcuts button:text("부산")');
    await click('#demo');
    // 예시는 오늘부터 3일 뒤에 시작하는 3일 여행이다.
    await click('#save');
    await click('#manualMode');
    const id = await p.evaluate(() => sessionStorage.getItem('planpick.trip'));
    assert(id);
    const api = base + '/api/trips/' + id;
    for (const [name, category, lat, lon, address, dayNo] of [
      ['여름식당', 'FOOD', 35.1601, 129.1634, '부산 해운대구 달빛길 12 2층', 1],
      ['푸른바다미술관', 'CULTURE', 35.1582, 129.1551, '부산 해운대구 푸른길 21', 1],
      ['새봄카페', 'FOOD', 35.1557, 129.1497, '부산 해운대구 새봄길 22', 2]
    ]) {
      const res = await p.request.post(api + '/places', { data: { name, category, lat, lon, address, minutes: 45, indoor: true, candidateOnly: true, dayNo } });
      assert(res.ok(), name + ' 등록 실패 ' + res.status() + ' ' + (await res.text()).slice(0, 180));
    }
    await p.fill('#pasted', '📍여름식당\n추천 메뉴: 고등어 정식\n팁: 창가 자리는 미리 예약하세요.');
    const [source] = await Promise.all([p.waitForResponse(r => r.url() === api + '/sources' && r.request().method() === 'POST'), click('#extract')]);
    assert(source.ok());
    const t = await source.json();
    assert(t.candidates.find(c => c.name === '여름식당')?.tip, '팁 병합 실패');
    await click('[data-editday="1"]');
    assert.equal(await p.locator('#picked li').count(), 2);
    await click('#generate');
    await checkClosed();
    await click('#saveDayImage');
    // 아래 캡처 취소 검증에서는 실제 공유 창을 열지 않는다.
    if (await p.isVisible('#saveMapPng')) {
      await p.evaluate(() => {
        navigator.mediaDevices.getDisplayMedia = () => Promise.reject(new DOMException('cancel', 'NotAllowedError'));
        document.querySelector('#routeMap').dataset.provider = 'kakao';
      });
      await p.click('#saveMapPng');
      await p.locator('#captureStatus.error').waitFor();
      assert.match(await p.innerText('#captureStatus'), /취소/);
    }
    await save('#saveSketchPng', 'test-day.png');
    await p.locator('.itinerary-split #routeMap').waitFor();
    await click('[data-day="2"]');
    assert.match(await p.innerText('#saveDayImage'), /2일차/);
    await p.setViewportSize({ width: 390, height: 844 });
    await click('#saveDayImage');
    assert(await p.evaluate(() => {
      const dialog = document.querySelector('#imageDialog');
      return dialog.scrollWidth <= dialog.clientWidth;
    }), '모바일 저장 창 가로 넘침');
    await save('#saveDaysZip', 'test-days.zip');
    await click('#confirm');
    await checkClosed();
    assert.equal(await p.locator('#panel .summary table').count(), 3);
    assert.match(await p.locator('#panel').textContent(), /창가/);
    await p.evaluate(() => {
      const serialize = XMLSerializer.prototype.serializeToString;
      XMLSerializer.prototype.serializeToString = function(node) {
        const xml = serialize.call(this, node);
        if (node.classList?.contains('sheet')) window.savedSheet = xml;
        return xml;
      };
    });
    await save('#saveSummaryPng', 'test-sum.png');
    const sheet = await p.evaluate(() => window.savedSheet);
    assert.match(sheet, /창가 자리는 미리 예약하세요/);
    assert.match(sheet, /달빛길 12/);
    assert.equal(sheet.match(/<table>/g)?.length, 3);
    assert.doesNotMatch(sheet, /<details|<button|<a /);
    assert(await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth), '모바일 가로 넘침');
    assert.deepEqual(errors, []);
    console.log('PASS 데스크톱 일차 PNG, 모바일 전체 ZIP 및 요약표 PNG, 정보 접힘 유지');
  } catch (e) {
    console.error(e, errors);
    process.exitCode = 1;
  } finally { await browser.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; });
