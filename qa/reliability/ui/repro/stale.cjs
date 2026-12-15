const {setup,go,results}=require('../lib.cjs');
go(async(b,w)=>{
 const {p,click,fill,data,msgs}=await setup(b,w,()=>[]);
 await click('#demo');await click('#save');await click('#manualMode');
 await click('#custom > summary');await fill('placeName','해운대 예시카페');await p.selectOption('#category','CAFE');await fill('placeCoords','35.158,129.161');await click('#usePlaceCoords');await click('#manualForm .primary');

 await click(w<800?'#phoneGenerate':'#generate');
 let d=await data();const stats=d=>[d.plan?.days[0]?.stops[0]?.name,d.plan?.days[0]?.stops[0]?.start,d.plan?.days[0]?.fromLodging?.minutes,d.plan?.days[0]?.windowStart,d.plan?.status];console.log(w,'initial',stats(d));
 await click('#modify');await click('#manualMode');await click('#candidates [data-resolve]');await fill('placeCoords','35.097,129.030');await click('#usePlaceCoords');await fill('placeName','남포 예시카페');await click('#manualForm .primary');
 d=await data();console.log(w,'after',stats(d),'draft',d.manual?.plan?.days[0]?.stops[0]?.start,'has previous?',await p.isVisible('#backToPlan'));
 if(await p.isVisible('#backToPlan')){
   await click('#backToPlan');
   console.log(w,'timeline',(await p.locator('.timeline').first().innerText()).slice(0,250), await p.isEnabled('#confirm'));
   await p.screenshot({path:'stale-'+w+'.png'});
   await click('#confirm');
   d=await data(); console.log(w,'confirmed?',d.status,await p.innerText('#error'));
 }
});
