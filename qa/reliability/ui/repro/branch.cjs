const {setup,go,results}=require('../lib.cjs');
go(async(b,w)=>{
 const {p,click,fill,data,msgs}=await setup(b,w);
 await click('#demo');await click('#save');await click('#manualMode');
 await fill('query','예시카페');await click('#searchForm button');await click('.quickPlace');
 const first=await data();console.log(w,'before',first.candidates.map(c=>[c.name,c.lat,c.lon,c.areaHint]));
 await click('#candidates .caution[data-resolve]');
 console.log(w,'label',await p.locator('#worldResults .quickPlace').last().innerText());
 await p.locator('#worldResults .quickPlace').last().click(); await p.locator('#wait').waitFor({state:'hidden'});
 const after=await data();console.log(w,'after',after.candidates.map(c=>[c.name,c.lat,c.lon,c.areaHint]), 'card',(await p.innerText('#candidates')).slice(0,210));
});
