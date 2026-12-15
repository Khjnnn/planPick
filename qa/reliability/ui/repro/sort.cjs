const {setup,go}=require('../lib.cjs');
go(async(b,w)=>{
 const {p,click,fill,data,msgs}=await setup(b,w,()=>[]);
 await fill('arrivalDate','2026-12-23');await fill('departureDate','2026-12-23');await fill('arrivalTime','08:30');await fill('departureTime','20:00');
 await p.selectOption('#arrivalMode','TRAIN');await p.selectOption('#departureMode','TRAIN');
 await p.check('input[name=baseKind][value=PLACE]');
 await fill('hotel','출발 A');await fill('hotelCoords','35.10, 129.00');await click('#useHotelCoords');
 await click('#endBox summary');await fill('endName','35.10,129.20');await click('#findEnd');
 await click('#save'); await click('#manualMode');
 for (const [name,coords] of [['북쪽 가상카페','35.13,129.00'],['동쪽 가상카페','35.10,129.10']]){
  await click('#custom > summary');await fill('placeName',name);await p.selectOption('#category','CAFE');await fill('placeCoords',coords);await click('#usePlaceCoords');await click('#manualForm .primary');
  await click('#picked button[data-act=remove]');
 }
 const first=await data();console.log(w,'draft',first.manual?.entries?.length,'base',first.lodging);
 await p.selectOption('#sortCandidates','route');
 console.log(w,'sorted',await p.innerText('#candidateBoard'));
 await p.locator('#candidateBoard').scrollIntoViewIfNeeded();await p.screenshot({path:'sort-'+w+'.png'});
});
