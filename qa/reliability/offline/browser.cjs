// check.py 가 띄운 서버를 브라우저로 조작하며 앱 밖으로 나가는 요청을 모두 기록한다.
// 요청을 가로채 막지 않는다. 브라우저 프록시가 check.py 의 집계용 프록시라서 실제로 나가지도 않는다.
const { chromium } = require('playwright');

(async () => {
  const base = 'http://127.0.0.1:' + process.env.PORT;
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH || undefined, headless: true,
    args: ['--proxy-server=http://127.0.0.1:' + process.env.PROXY_PORT]
  });
  const out = { external: [], errors: [], notes: {} };
  try {
    const p = await browser.newPage({ viewport: { width: 1366, height: 900 }, locale: 'ko-KR' });
    p.setDefaultTimeout(15000);
    p.on('request', r => {
      const u = r.url();
      if (!u.startsWith(base) && !/^(data|blob|about):/.test(u)) out.external.push(new URL(u).host);
    });
    p.on('pageerror', e => out.errors.push(e.message));
    p.on('dialog', d => d.accept());
    const ready = async () => {
      await p.locator('#wait').waitFor({ state: 'hidden', timeout: 60000 });
      if (await p.isVisible('#error')) out.errors.push((await p.innerText('#error')).slice(0, 200));
    };
    await p.goto(base + '/');
    await ready();
    await p.click('#shortcuts button:text("부산")');
    await ready();
    await p.fill('#hotel', '해운대');
    await p.waitForTimeout(2500);
    out.notes.postcodeHidden = await p.locator('#postcode').isHidden();
    if (!out.notes.postcodeHidden) {
      await p.click('#postcode');
      await p.waitForTimeout(2000);
      await p.keyboard.press('Escape');
    }
    await p.click('#demo');
    await ready();
    await p.click('#save');
    await ready();
    await p.fill('#url', 'https://www.youtube.com/watch?v=dQw4w9WgXcQ\nhttps://www.instagram.com/p/AbCdEf12345/\nhttps://blog.naver.com/someone/223000000000');
    await p.fill('#pasted', '📍여름식당\n추천 메뉴: 고등어 정식');
    out.errors.length = 0;
    await p.click('#extract');
    await ready();
    out.notes.extract = (await p.locator('#sourceList, #sources, .sourceNote').allInnerTexts().catch(() => [])).join(' / ').slice(0, 400);
    await p.click('#generate');
    await ready();
    await p.locator('#routeMap').waitFor({ state: 'attached' });
    await p.waitForTimeout(4000);
    out.notes.routeMap = (await p.locator('#routeMap').innerText().catch(() => '')).slice(0, 120);
    out.notes.mapProvider = await p.locator('#routeMap').getAttribute('data-provider');
  } catch (e) {
    out.error = String(e.message || e).slice(0, 400);
  } finally {
    await browser.close();
    console.log(JSON.stringify(out));
  }
})();
