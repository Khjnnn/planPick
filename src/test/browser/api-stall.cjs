// api() 시간 초과 안내 검증 (2026-12-14). PORT의 서버 앞에 작은 중계 서버를 두고 여행 저장 요청을 일부러 멈춘다.
//  head: 응답 헤더를 보내지 않고 멈춤
//  body: 헤더와 JSON 일부만 보내고 멈춤
//  bad : 서버 검증 오류(400)를 바로 돌려줌. 서버 문구가 그대로 보여야 한다.
// 기본은 제한 시간을 3초로 줄여 빠르게 확인한다. REAL=1이면 실제 60초 제한으로 확인한다.
// OLD_APP=파일 경로를 주면 그 app.js로 바꿔 수정 전 동작을 재현한다.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const http = require('node:http');
const fs = require('node:fs');

const upstream = Number(process.env.PORT) || 18790;
const real = process.env.REAL === '1';
const oldApp = process.env.OLD_APP;
const STALLED = '응답이 너무 오래 걸려 기다리기를 멈췄어요. 잠시 뒤 새로고침해서 결과를 확인해 주세요.';
const BAD = '모의 검증 오류: 오는 편 시각을 확인해 주세요.';
let mode = '';
const hanging = [];

const proxy = http.createServer((req, res) => {
  if (oldApp && req.url === '/app.js') {
    res.writeHead(200, { 'Content-Type': 'text/javascript; charset=utf-8' });
    return res.end(fs.readFileSync(oldApp));
  }
  if (mode && req.method === 'POST' && req.url === '/api/trips/booked') {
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
  const out = http.request({ host: '127.0.0.1', port: upstream, path: req.url, method: req.method, headers: req.headers }, up => {
    res.writeHead(up.statusCode, up.headers);
    up.pipe(res);
  });
  out.on('error', () => res.destroy());
  req.pipe(out);
});

(async () => {
  await new Promise(r => proxy.listen(0, '127.0.0.1', r));
  const base = 'http://127.0.0.1:' + proxy.address().port;
  const browser = await chromium.launch(process.env.CHROME_PATH
    ? { executablePath: process.env.CHROME_PATH, headless: true } : { channel: 'chrome', headless: true });
  let failed = 0;
  try {
    const p = await browser.newPage({ viewport: { width: 390, height: 844 }, locale: 'ko-KR', isMobile: true });
    p.on('dialog', d => d.accept());
    p.setDefaultTimeout(15000);
    await p.route('**/*', r => new URL(r.request().url()).origin === base ? r.continue() : r.abort());
    await p.goto(base + '/');
    if (!real) await p.evaluate(() => { window.__apiTimeoutMs = 3000; });
    await p.click('#demo');
    for (const m of ['head', 'body', 'bad']) {
      mode = m;
      const started = Date.now();
      await p.click('#save');
      await p.locator('#wait').waitFor({ state: 'hidden', timeout: real ? 90000 : 20000 });
      const seconds = (Date.now() - started) / 1000;
      const shown = await p.innerText('#formError').catch(() => '');
      const locked = await p.evaluate(() => document.getElementById('main').inert);
      const want = m === 'bad' ? BAD : STALLED;
      const ok = shown === want && !locked;
      if (!ok) failed++;
      console.log(`${ok ? 'PASS' : 'FAIL'} ${m}: ${seconds.toFixed(1)}초 뒤 잠금 ${locked ? '유지' : '해제'} · 안내 "${shown}"`);
      hanging.splice(0).forEach(r => r.destroy());
    }
  } finally {
    await browser.close();
    proxy.close();
  }
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
