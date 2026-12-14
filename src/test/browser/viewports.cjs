// 화면 폭별 점검: 가로 넘침, 누르기 어려운 작은 버튼, 페이지 오류를 단계마다 확인한다.
// 실행: 서버를 -Dplanpick.offline=true 로 띄운 뒤 PORT=8091 node src/test/browser/viewports.cjs
// 외부 지도·검색 요청은 모두 막고 빈 응답으로 바꾸므로 실제 지도 타일은 확인하지 않는다.
// CHROME_PATH 를 주면 그 실행 파일을, 없으면 설치된 Chrome 채널을 쓴다. SHOTS 폴더에 전체 화면을 저장한다.
const { chromium } = require('playwright');
const fs = require('node:fs');
const base='http://127.0.0.1:'+(Number(process.env.PORT)||8091);
const shots=process.env.SHOTS||'build/reports/viewports';
fs.mkdirSync(shots,{recursive:true});
const widths=[360,390,768,1366,1920];
(async()=>{
 const b=await chromium.launch(process.env.CHROME_PATH?{executablePath:process.env.CHROME_PATH}:{channel:'chrome',headless:true});
 const report=[];
 for(const w of widths){
  const h=w<800?844:900;
  const p=await b.newPage({viewport:{width:w,height:h},locale:'ko-KR',deviceScaleFactor:1,isMobile:w<800,hasTouch:w<800});
  const errors=[]; p.on('pageerror',e=>errors.push(e.message)); p.on('dialog',d=>d.accept());
  p.setDefaultTimeout(15000);
  await p.route('**/*',r=>{const u=new URL(r.request().url());
    if(['blob:','data:'].includes(u.protocol))return r.continue();
    if(u.origin!==base)return r.abort();
    if(u.pathname==='/api/maps/config')return r.fulfill({json:{kakaoJsKey:'',googleJsKey:'',kakaoSearch:false,googleSearch:false}});
    if(u.pathname.startsWith('/api/geo/')||(r.request().method()==='GET'&&u.pathname.endsWith('/places')))return r.fulfill({json:[]});
    return r.continue();});
  const ready=async()=>{await p.locator('#wait').waitFor({state:'hidden',timeout:40000});};
  const check=async(stage)=>{
    const r=await p.evaluate(()=>{
      const W=document.documentElement.clientWidth;
      const over=[];
      for(const el of document.querySelectorAll('body *')){
        const cs=getComputedStyle(el); if(cs.display==='none'||cs.visibility==='hidden')continue;
        const rc=el.getBoundingClientRect(); if(!rc.width||!rc.height)continue;
        if(rc.right>W+1||rc.left<-1){ // ignore elements inside a horizontal scroller
          let a=el.parentElement,scroll=false; while(a){const s=getComputedStyle(a); if(['auto','scroll','hidden'].includes(s.overflowX)&&a.scrollWidth>a.clientWidth){scroll=true;break;} a=a.parentElement;}
          if(!scroll) over.push((el.id?'#'+el.id:el.tagName.toLowerCase()+(el.className&&typeof el.className==='string'?'.'+el.className.split(' ')[0]:''))+' '+Math.round(rc.left)+'~'+Math.round(rc.right));
        }
      }
      const small=[...document.querySelectorAll('button,a,input,select,summary')].filter(e=>{const rc=e.getBoundingClientRect();const cs=getComputedStyle(e);return rc.width&&rc.height&&cs.visibility!=='hidden'&&(rc.height<24||rc.width<24)&&e.type!=='checkbox'&&e.type!=='radio'&&e.type!=='file';}).map(e=>(e.id?'#'+e.id:e.tagName.toLowerCase())+' '+Math.round(e.getBoundingClientRect().width)+'x'+Math.round(e.getBoundingClientRect().height)+' '+(e.innerText||'').trim().slice(0,12));
      return {scrollW:document.documentElement.scrollWidth,W,over:over.slice(0,12),overCount:over.length,small:small.slice(0,10),smallCount:small.length};
    });
    await p.screenshot({path:`${shots}/${w}-${stage}.png`,fullPage:true});
    report.push({w,stage,...r});
  };
  await p.goto(base+'/'); await ready(); await check('1start');
  await p.click('#shortcuts button:text("부산")'); await ready();
  await p.click('#demo'); await ready(); await check('2form');
  await p.click('#save'); await ready(); await check('3places');
  const id=await p.evaluate(()=>sessionStorage.getItem('planpick.trip')); const api=base+'/api/trips/'+id;
  await p.click('#manualMode'); await ready();
  for(const [name,category,lat,lon,address,dayNo] of [['여름식당','FOOD',35.1601,129.1634,'부산 해운대구 달빛길 12 2층',1],['푸른바다미술관','CULTURE',35.1582,129.1551,'부산 해운대구 푸른길 21',1],['새봄카페','FOOD',35.1557,129.1497,'부산 해운대구 새봄길 22',2]]){
    await p.request.post(api+'/places',{data:{name,category,lat,lon,address,minutes:45,indoor:true,candidateOnly:true,dayNo}});}
  await p.fill('#pasted','1. 가상우동\n📍 부산 해운대구 구남로 10\n⏰ 영업시간: 11:00~21:00 (브레이크타임 15:00~17:00, 라스트오더 20:30)\n쫄깃한 면\n\n2. 아주아주긴이름을가진가상의해운대오션뷰브런치카페앤베이커리 본점\n📍 부산 해운대구 달맞이길 30');
  await p.click('#extract'); await ready(); await check('4candidates');
  await p.click('[data-editday="1"]'); await ready(); await check('5editday');
  if(await p.isVisible('#generate')) await p.click('#generate'); else await p.click('#phoneGenerate'); await ready(); await check('6plan');
  if(await p.isEnabled('#confirm')){ await p.click('#confirm'); await ready(); await check('7confirmed');
    await p.click('[data-tab="summary"]'); await ready(); await check('8summary');
    await p.click('[data-tab="next"]'); await ready(); await check('9next'); }
  else errors.push('confirm disabled');
  report.push({w,errors});
  await p.close();
 }
 console.log(JSON.stringify(report,null,1));
 await b.close();
 const bad=report.filter(x=>x.stage?(x.scrollW>x.W||x.overCount||(x.w<800&&x.smallCount)):x.errors.length);
 if(bad.length){console.error('viewport check failed',JSON.stringify(bad));process.exit(1);}
 console.error('viewport check passed');
})().catch(e=>{console.error(e);process.exit(1)});
