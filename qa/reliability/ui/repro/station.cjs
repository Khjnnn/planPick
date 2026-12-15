const {setup,go,results}=require('../lib.cjs');
go(async(b,w)=>{
 const {p,click,fill,data,msgs}=await setup(b,w,()=>[]);
 await fill('arrivalDate','2026-12-23');await fill('departureDate','2026-12-23');await fill('arrivalTime','08:30');await fill('departureTime','20:00');
 await p.selectOption('#arrivalMode','TRAIN');await p.selectOption('#departureMode','TRAIN');
 await p.check('input[name=baseKind][value=PLACE]');
 await fill('hotel','35.1151, 129.0403');await click('#findHotel');
 console.log(w,'coords received',await p.inputValue('#lat'),await p.inputValue('#hotel'));
 await fill('hotel','부산역');
 console.log(w,'after adding name',await p.inputValue('#lat'),await p.innerText('#chosenAddress'));
 await click('#save'); console.log(w,'after save',await p.innerText('#formError'),await p.isVisible('#places'));
 await p.screenshot({path:'station-'+w+'.png'});
});
