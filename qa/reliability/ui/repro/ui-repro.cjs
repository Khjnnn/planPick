const {setup,go,results}=require('../lib.cjs');
go(async(b,w)=>{
 const {p,click,fill,data,msgs}=await setup(b,w,()=>[]);
 await click('#demo');await click('#save');await click('#manualMode');
 await click('#custom > summary');await fill('placeName','남포 예시카페');await p.selectOption('#category','CAFE');await fill('placeCoords','35.097,129.030');await click('#usePlaceCoords');await click('#manualForm .primary');
 const first=await data();console.log(w,'before',first.manual.entries.length,first.candidates.map(c=>[c.name,c.lat,c.lon,c.areaHint]));
 await p.locator('#picked').scrollIntoViewIfNeeded();await p.screenshot({path:'direct-start-'+w+'.png'});await click('#candidates [data-resolve]');
 await fill('query','해운대');await click('#searchForm button');
 const btn='[data-pick=busan-haeundae]';
 await p.locator(btn).waitFor({state:'visible'});
 console.log(w,'action',await p.innerText(btn),'form',await p.inputValue('#placeName'));
 await p.locator(btn).scrollIntoViewIfNeeded();
 await p.screenshot({path:'direct-before-'+w+'.png'});
 await click(btn);
 const after=await data();
 console.log(w,'after',after.manual.entries.length,after.candidates.map(c=>[c.name,c.lat,c.lon,c.areaHint,c.category]),'sameCandidate',first.candidates[0].id===after.candidates[0].id, 'dialog',msgs, 'picked', (await p.innerText('#picked')).slice(0,190));
 await p.locator('#picked').scrollIntoViewIfNeeded();await p.screenshot({path:'direct-after-'+w+'.png'});
});
