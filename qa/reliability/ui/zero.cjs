// C01: 글에서 장소를 못 찾으면 원문을 남기고, 형식 예시·줄별 후보 만들기·직접 검색 길을 보여 주는지.
const {setup,go}=require('./lib.cjs');
const assert=require('node:assert/strict');
go(async(b,w)=>{
 const {p,click,fill,data}=await setup(b,w,()=>[]);
 await click('#demo');await click('#save');
 const before=(await data()).candidates.length;
 const text='오늘 다녀온 곳들\n① 해질녘 그 집 정말 좋았어요\n바다 보이는 언덕 위 작은 가게';
 await fill('pasted',text);await click('#extract');
 const src=(await data()).sources.at(-1);
 assert.equal(src.found,0,'0건 기대: '+JSON.stringify(src));
 assert.equal(await p.inputValue('#pasted'),text,'원문 유지');
 assert(await p.isVisible('#zeroHelp'),'도움말 표시');
 assert.match(await p.innerText('#zeroHelp'),/📍 상호/);
 assert.equal(await p.locator('#zeroHelp [data-jump=searchBox]').count(),1,'직접 검색 버튼');
 await click('#useExample');
 assert.match(await p.inputValue('#pasted'),/📍 상호\n주소:/);
 await fill('line0','해질녘 그 집');
 await click('[data-line="0"]');
 const after=await data();
 assert.equal(after.candidates.length,before+1,'줄에서 후보 1곳 추가');
 assert.equal(after.candidates.at(-1).name,'해질녘 그 집');
 console.log(w,'zero-result help ok',after.candidates.at(-1).name);
});
