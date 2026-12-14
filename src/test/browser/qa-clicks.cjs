// QA 2026-12-14: 연속 클릭, 연결 끊김, 새로고침 복원을 모바일 화면에서 확인한다. PORT, CHROME_PATH 환경 변수 사용.
const { chromium } = require('playwright');
(async () => {
  const base='http://127.0.0.1:'+(Number(process.env.PORT)||18790);
  const browser=await chromium.launch(process.env.CHROME_PATH?{executablePath:process.env.CHROME_PATH,headless:true}:{channel:'chrome',headless:true});
  const p=await browser.newPage({viewport:{width:390,height:844},locale:'ko-KR',isMobile:true,hasTouch:true});
  const errors=[]; p.on('pageerror',e=>errors.push(e.message)); p.on('dialog',d=>d.accept());
  p.setDefaultTimeout(15000);
  await p.route('**/*', r=>{const u=new URL(r.request().url()); return (u.hostname==='127.0.0.1')?r.continue():r.abort();});
  const counts={}; p.on('request',r=>{const u=new URL(r.url()); if(u.pathname.startsWith('/api/')&&r.method()!=='GET'){const k=r.method()+' '+u.pathname.replace(/[0-9a-f-]{36}/,':id'); counts[k]=(counts[k]||0)+1;}});
  await p.goto(base+'/');
  await p.click('#demo');
  await p.waitForTimeout(800);
  // A1. 저장 버튼 연타
  await Promise.all([1,2,3,4,5].map(()=>p.click('#save',{force:true,noWaitAfter:true}).catch(()=>{})));
  await p.waitForSelector('#places:not([hidden])',{timeout:20000}).catch(()=>{});
  await p.waitForTimeout(1500);
  console.log('A1 save x5 ->', JSON.stringify(counts));
  const tripId=await p.evaluate(()=>sessionStorage.getItem('planpick.trip'));
  console.log('trip', tripId);
  // A2. 후보 가져오기 연타
  for(const k in counts) delete counts[k];
  await p.fill('#pasted','부산 여행: 가상돼지국밥 맛집, 가상전망대 야경이 좋아요.').catch(e=>console.log('fill fail',e.message));
  await Promise.all([1,2,3,4,5].map(()=>p.click('#extract',{force:true,noWaitAfter:true}).catch(()=>{})));
  await p.waitForTimeout(2500);
  console.log('A2 extract x5 ->', JSON.stringify(counts));
  // B. 서버 연결 끊김
  await p.route('**/api/**', r=>r.abort('internetdisconnected'));
  await p.fill('#pasted','네트워크 끊김 시험 가상카페');
  await p.click('#extract');
  await p.waitForTimeout(1500);
  const err=await p.evaluate(()=>{const e=document.getElementById('error'); const all=[...document.querySelectorAll('[role=alert],.error,#error,#formError')].filter(x=>!x.hidden&&x.textContent.trim()).map(x=>x.id+':'+x.textContent.trim()); return {all, inert:document.querySelector('main')?.inert};});
  console.log('B offline ->', JSON.stringify(err));
  await p.unroute('**/api/**');
  // C. 새로고침 후 복원
  await p.reload(); await p.waitForTimeout(2000);
  const after=await p.evaluate(()=>({trip:sessionStorage.getItem('planpick.trip'), places:!document.getElementById('places')?.hidden, title:document.getElementById('placesTitle')?.textContent}));
  console.log('C reload ->', JSON.stringify(after), 'same trip', after.trip===tripId);
  console.log('page errors', errors);
  await browser.close();
})().catch(e=>{console.error(e);process.exit(1);});
