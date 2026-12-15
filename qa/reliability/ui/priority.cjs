if (!Number(process.env.PORT)) throw new Error('Use python qa/reliability/run_local.py');
const { chromium } = require('playwright');
const assert = require('node:assert/strict');

const base = 'http://127.0.0.1:' + Number(process.env.PORT);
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

async function priority(b,width) {
 const {p, ready, click, errors}=await open(b,{width,height:880});
 await click('#demo');await click('#save');
 const id=await addCatalog(p,ready);
 const get=async()=> (await p.request.get(base+'/api/trips/'+id)).json();
 const order=async()=> p.locator('#picked button[data-up]').evaluateAll(bs=>bs.map(btn=>btn.dataset.up));
 const a=await order(), r=[...a].reverse();
 assert.equal(a.length,2);
 let count=0;
 p.on('request',req=>{if(req.method()==='PUT'&&req.url().endsWith('/priority'))count++;});
 let up='#picked [data-up]:enabled',down='#picked [data-down]:enabled';
 await click(up);assert.deepEqual((await get()).selectionOrder,r);
 await p.reload();await ready();assert.deepEqual(await order(),r);
 await click(down);assert.deepEqual((await get()).selectionOrder,a);
 await click('#generate');await click('#modify');
 p.removeAllListeners('dialog');let msgs=[];
 p.on('dialog',d=>{msgs.push(d.message());if(msgs.length==1)return d.dismiss();return d.accept()});
 await click(up);assert.equal(count,2);assert.ok((await get()).plan);assert.deepEqual(await order(),a);
 await click(up);assert.equal(count,3);assert.ok(!(await get()).plan);
 assert.deepEqual((await get()).selectionOrder,r);assert.deepEqual(errors,[]);
 console.log(width,'PASS up, reload, down, plan, cancel, accept',count,msgs.length);
}
(async()=>{let b=await chromium.launch(process.env.CHROME_PATH?{executablePath:process.env.CHROME_PATH,headless:true}:{channel:'chrome',headless:true});try{await Promise.all([1366,390].map(w=>priority(b,w)))}finally{await b.close()}})()
