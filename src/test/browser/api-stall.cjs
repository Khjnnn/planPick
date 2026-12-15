// api() 시간 초과 검증 (B05). PORT의 서버 앞에 작은 중계 서버를 두고 여행 저장 요청을 일부러 멈춘다.
//  head: 요청이 서버에 닿지 않고 응답 헤더도 오지 않음
//  body: 요청이 서버에 닿지 않고 헤더와 JSON 일부만 온 뒤 멈춤
//  lost: 서버는 요청을 처리했지만 응답이 오지 않음 (B04 갈래, 재시도해도 여행은 1건이어야 함)
//  bad : 서버 검증 오류(400)를 바로 돌려줌. 서버 문구가 그대로 보여야 한다.
// 갈래마다 새 화면에서 한국어 안내, 잠금 해제, 입력 유지, 실패를 성공처럼 넘기지 않음,
// 같은 버튼으로 재시도 성공, 서버에 생긴 여행 수를 단언한다.
// 기본은 제한 시간을 3초로 줄여 빠르게 확인한다. REAL=1이면 실제 60초 제한으로 확인한다.
// OLD_APP=파일 경로를 주면 그 app.js로 바꿔 수정 전 동작을 재현한다.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const http = require('node:http');
const fs = require('node:fs');

const upstream = Number(process.env.PORT) || 18790;
const real = process.env.REAL === '1';
const oldApp = process.env.OLD_APP;
const STALLED = '응답이 너무 오래 걸려 기다리기를 멈췄어요. 입력한 내용은 그대로 있어요. 잠시 뒤 다시 시도해 주세요.';
const BAD = '모의 검증 오류: 오는 편 시각을 확인해 주세요.';
let mode = '';
let reached = 0;
const hanging = [];

const proxy = http.createServer((req, res) => {
  if (oldApp && req.url === '/app.js') {
    res.writeHead(200, { 'Content-Type': 'text/javascript; charset=utf-8' });
    return res.end(fs.readFileSync(oldApp));
  }
  const stall = mode && req.method === 'POST' && req.url === '/api/trips/booked';
  if (stall && mode !== 'lost') {
    req.resume();
    if (mode === 'bad') {
      res.writeHead(400, { 'Content-Type': 'application/json' });
      return res.end(JSON.stringify({ error: BAD }));
    }
    hanging.push(res);
    if (mode === 'body') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.write('{"id":"stall","request":{"city":"부');
    }
    return; // 나머지는 보내지 않는다.
  }
  if (req.method === 'POST' && req.url === '/api/trips/booked') reached++;
  const out = http.request({ host: '127.0.0.1', port: upstream, path: req.url, method: req.method, headers: req.headers }, up => {
    if (stall) { up.resume(); hanging.push(res); return; } // lost: 서버는 처리했고 응답만 버린다.
    res.writeHead(up.statusCode, up.headers);
    up.pipe(res);
  });
  out.on('error', () => res.destroy());
  req.pipe(out);
});

const tripCount = () => new Promise((resolve, reject) => {
  http.get({ host: '127.0.0.1', port: upstream, path: '/api/trips' }, r => {
    let text = ''; r.setEncoding('utf8'); r.on('data', c => text += c); r.on('end', () => {
      try { resolve(JSON.parse(text).length); } catch (e) { reject(e); }
    });
  }).on('error', reject);
});

(async () => {
  await new Promise(r => proxy.listen(0, '127.0.0.1', r));
  const base = 'http://127.0.0.1:' + proxy.address().port;
  const browser = await chromium.launch(process.env.CHROME_PATH
    ? { executablePath: process.env.CHROME_PATH, headless: true } : { channel: 'chrome', headless: true });
  let failed = 0;
  try {
    for (const m of ['head', 'body', 'lost', 'bad']) {
      const p = await browser.newPage({ viewport: { width: 390, height: 844 }, locale: 'ko-KR', isMobile: true });
      p.on('dialog', d => d.accept());
      p.setDefaultTimeout(15000);
      await p.route('**/*', r => new URL(r.request().url()).origin === base ? r.continue() : r.abort());
      await p.goto(base + '/');
      await p.evaluate(() => sessionStorage.clear());
      if (!real) await p.evaluate(() => { window.__apiTimeoutMs = 3000; });
      await p.click('#demo');
      await p.fill('#arrivalTime', '09:40');
      const before = await tripCount();
      const reachedBefore = reached;
      mode = m;
      const started = Date.now();
      await p.click('#save');
      await p.locator('#wait').waitFor({ state: 'hidden', timeout: real ? 90000 : 20000 });
      const seconds = (Date.now() - started) / 1000;
      try {
        const shown = await p.innerText('#formError').catch(() => '');
        assert.equal(shown, m === 'bad' ? BAD : STALLED, '안내 문구');
        assert.equal(await p.evaluate(() => document.getElementById('main').inert), false, '잠금 해제');
        assert.equal(await p.inputValue('#arrivalTime'), '09:40', '입력 유지');
        assert.equal(await p.isVisible('#places'), false, '실패를 성공처럼 넘기지 않음');
        assert.equal(reached - reachedBefore, m === 'lost' ? 1 : 0, '서버에 닿은 저장 요청 수');
        hanging.splice(0).forEach(r => r.destroy());
        mode = '';
        await p.click('#save');
        await p.locator('#wait').waitFor({ state: 'hidden', timeout: 20000 });
        assert.equal(await p.isVisible('#places'), true, '같은 버튼으로 재시도 성공');
        assert.equal(await tripCount() - before, 1, '서버에 생긴 여행 수');
        console.log(`PASS ${m}: ${seconds.toFixed(1)}초 뒤 안내·잠금 해제·입력 유지, 재시도 후 여행 1건`);
      } catch (e) {
        failed++;
        console.log(`FAIL ${m}: ${seconds.toFixed(1)}초 뒤 · ${e.message.split('\n')[0]}`);
      }
      mode = '';
      hanging.splice(0).forEach(r => r.destroy());
      await p.close();
    }
  } finally {
    await browser.close();
    proxy.close();
  }
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
