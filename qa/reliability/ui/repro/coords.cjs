const {setup,go,results}=require('../lib.cjs');
go(async(b,w)=>{
 const {p,click,fill,data,msgs}=await setup(b,w,()=>[results[0]]);
 await click('#demo');await click('#save');await click('#manualMode');
 await fill('query','남포 예시카페');await click('#searchForm button');await click('.quickPlace');
 const first=await data();console.log(w,'before',first.manual.entries.length,first.candidates.map(c=>[c.name,c.lat,c.lon,c.areaHint]));
 await click('#candidates [data-resolve]');
 await fill('placeCoords','35.158,129.161');await click('#usePlaceCoords');
 await fill('placeName','해운대 예시카페');await click('#manualForm .primary');
 const after=await data();
 console.log(w,'after',after.manual.entries.length,after.candidates.map(c=>[c.name,c.lat,c.lon,c.areaHint,c.category]), 'card', (await p.innerText('#candidates')).slice(0,230));
 await p.locator('#candidates').scrollIntoViewIfNeeded();await p.screenshot({path:'coord-after-'+w+'.png'});
 await click(w<=400?'#phoneGenerate':'#generate');
 await click('.visitInfo summary');console.log(w,'saved plan',(await p.locator('.visitInfo').first().innerText()).slice(0,150));
 await p.screenshot({path:'coord-plan-'+w+'.png'});
});
