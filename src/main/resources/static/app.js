
'use strict';

const $ = id => document.getElementById(id);
const val = id => $(id).value.trim();
const esc = text => String(text ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;', '<':'&lt;', '>':'&gt;', '"':'&quot;', "'":'&#39;'}[c]));
const iconPaths = {
  saveImage: 'M4 3h16a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1Zm-1 14 5-5 4 4 3-3 6 6M17 8a2 2 0 1 1-4 0 2 2 0 0 1 4 0',
  plane: 'M22 2c-2-1-4 0-6 2l-4 4-9-2-2 2 8 4-4 5-3-1-1 1 4 2 2 4 1-1-1-3 5-4 4 8 2-2-2-9 4-4c2-2 3-4 2-6Z',
  bed: 'M3 20V5m0 11h18v4m0-4v-4a3 3 0 0 0-3-3h-6v7M3 13h9M6 9a1.5 1.5 0 1 0 3 0 1.5 1.5 0 1 0-3 0',
  pin: 'M12 22S4 14 4 10a8 8 0 0 1 16 0c0 4-8 12-8 12Zm-3-12a3 3 0 1 0 6 0 3 3 0 1 0-6 0',
  arrow:'M4 12h16m-6-6 6 6-6 6',
  spark:'M9 4q0 7 7 8-7 1-7 8-1-7-7-8 6-1 7-8Zm9-2v6m-3-3h6m-2 11v4m-2-2h4',
  sliders:'M3 7h4m5 0h9M3 17h9m5 0h4M7 7a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0m5 10a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0',
  info:'M2 12a10 10 0 1 0 20 0 10 10 0 1 0-20 0M12 11v5m0-9v.5',
  link:'M10 13a5 5 0 0 0 7 0l4-4a5 5 0 0 0-7-7l-2 2m2 7a5 5 0 0 0-7 0l-4 4a5 5 0 0 0 7 7l2-2',
  land:'M2 20h20M3 4l2 1 1 5 5 1 1-7 2 1 2 8 4 1 2 3-19-5Z',
  lift:'M2 20h20M2 9l2-1 4 3 4-1-3-7 2-1 6 6 3-1q3 0 2 3L6 15Z'
};
const icon = (name, size=21) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round"><path d="${iconPaths[name]}"/></svg>`;
document.querySelectorAll('[data-icon]').forEach(el => el.innerHTML=icon(el.dataset.icon, el.closest('button') ? 18 : 22));

const AREAS = {
  서울: {'명동': [37.561,126.985], '시청': [37.5665,126.978], '서울역':[37.555,126.971], '홍대입구':[37.557,126.924],
    '종로·인사동':[37.573,126.986], '동대문':[37.566,127.01], '강남역':[37.498,127.028], '잠실':[37.514,127.101], '성수':[37.544,127.056]},
  부산: {'해운대':[35.16,129.16], '광안리':[35.154,129.119], '서면':[35.157,129.059],
    '부산역':[35.115,129.042], '남포동':[35.098,129.032], '송도':[35.076,129.017], '기장':[35.244,129.217]}
};
const category = {ATTRACTION:'명소', CULTURE:'문화', NATURE:'자연', FOOD:'식당', CAFE:'카페', SHOPPING:'쇼핑', NIGHTVIEW:'야경', HOTEL:'숙소'};
const fmt = t => t?.slice(11,16);
const pretty = t => `${+t.slice(5,7)}월 ${+t.slice(8,10)}일 ${fmt(t)}`;

const datePlus = (date,n) => new Date(Date.parse(date)+n*86400000).toISOString().slice(0,10);
const hotelBooking = () => trip.bookings.find(b=>b.kind==='HOTEL');
const url = path => `/trips/${trip.id}${path}`;
let trip, statusInfo={}, busy=false, results=[], dayNo=1, engine='baseline';

async function api(path, method='GET', body) {
  const init={method};
  if (body instanceof FormData) init.body=body;
  else if (body) {
    init.headers={'Content-Type':'application/json'};
    init.body=JSON.stringify(body);
  }
  // 연결이 멈추면 화면이 계속 잠겨 있으므로 시간을 정해 끊는다. AI 일정·자료 분석은 오래 걸릴 수 있어 넉넉히 둔다.
  const slow=/\/(plan|fact-check|sources|bookings)/.test(path);
  const control=new AbortController();
  // 자동 검증에서 두 갈래(헤더 전 멈춤, 본문 중간 멈춤)를 짧게 재현할 수 있도록 제한 시간을 바꿀 수 있게 둔다.
  const limit=Number(window.__apiTimeoutMs)||(slow?300000:60000);
  const timer=setTimeout(()=>control.abort(), limit);
  init.signal=control.signal;
  const stalled='응답이 너무 오래 걸려 기다리기를 멈췄어요. 입력한 내용은 그대로 있어요. 잠시 뒤 다시 시도해 주세요.';
  let res, data=null;
  try {
    res=await fetch('/api'+path,init);
  } catch {
    clearTimeout(timer);
    throw new Error(control.signal.aborted ? stalled : '서버에 연결할 수 없어요. 연결을 확인하고 다시 시도해 주세요.');
  }
  // 헤더를 받은 뒤 본문을 읽다가 멈춰도 시간 초과로 안내한다. 본문을 다 읽었으면 그 결과를 쓴다.
  try { data=await res.json(); } catch { data=null; } finally { clearTimeout(timer); }
  if (!data && control.signal.aborted) throw new Error(stalled);
  if (!res.ok || !data) {
    const error=new Error(data?.error || '요청을 처리하지 못했어요. 다시 시도해 주세요.');
    error.status=res.status;
    error.data=data;
    // 변경은 처리했지만 저장 폴더에 쓰지 못했다. 서버 메모리의 여행으로 화면을 맞추고 다시 저장·백업을 안내한다.
    if(data?.code==='SAVE_FAILED' && data.trip?.id) { unsavedTrip=data.trip; showStorage(data.trip); }
    throw error;
  }
  if(data && typeof data==='object' && data.storage && data.id) showStorage(data);
  return data;
}
// 마지막 변경을 저장 폴더에 쓰지 못한 여행. 다시 저장에 성공할 때까지 안내를 남긴다.
let unsavedTrip=null;
function showStorage(view) {
  const failed=view.storage?.state==='FAILED';
  if(!failed && unsavedTrip && unsavedTrip.id!==view.id) return;
  $('saveState').hidden=!failed;
  if(!failed) { unsavedTrip=null; return; }
  $('saveStateText').textContent=view.storage.message;
  $('saveBackup').href='/api/trips/'+encodeURIComponent(view.id)+'/backup.json';
  $('retrySave').dataset.trip=view.id;
}
$('retrySave').onclick=()=>run('다시 저장하고 있어요',async()=>{
  const saved=await api('/trips/'+encodeURIComponent($('retrySave').dataset.trip)+'/save','POST');
  unsavedTrip=null;
  if(!trip || trip.id!==saved.id) return;
  trip=saved;
  if(!$('itinerary').hidden && trip.plan) await showPlan();
  else if(!$('places').hidden) await showPlaces();
});
function message(text, id='error') {
  $(id).textContent=text;
  $(id).hidden=!text;
  if(text) $(id).scrollIntoView({block:'nearest'});
}
async function run(label, work) {
  if (busy) return;
  busy=true;
  message('');
  $('wait').textContent=label;
  $('wait').hidden=false;
  // 같은 탭의 동시 변경과 뒤늦게 도착한 응답이 다른 화면을 덮어쓰는 일을 막는다.
  const active=document.activeElement;
  $('main').inert=true;
  try { await work(); }
  catch(e) { message(e.message); }
  finally {
    $('main').inert=false;
    $('wait').hidden=true;
    busy=false;
    if (active?.isConnected && active.offsetWidth) active.focus({preventScroll:true});
    else if(active!==document.body) document.querySelector('main section:not([hidden]) h1')?.focus({preventScroll:true});
  }
}
function screen(id) {
  ['booking','places','itinerary'].forEach((name,i)=>{
    $(name).hidden=name!==id;
    const li=$('steps').children[i];
    if(name===id) li.setAttribute('aria-current','step');
    else li.removeAttribute('aria-current');
  });
  $('restart').hidden=!trip;
  window.scrollTo(0,0);
  document.querySelector('main section:not([hidden]) h1').focus({preventScroll:true});
}
// 새 여행 저장 요청마다 id 를 붙여 둔다. 응답을 못 받고 같은 내용으로 다시 저장하면 같은 id 를 보내
// 서버가 여행을 두 번 만들지 않고, 새로고침해도 만든 여행을 찾아 열 수 있다.
function pendingCreate(value) {
  try {
    if(value) sessionStorage.setItem('planpick.pending',JSON.stringify(value));
    else if(value===null) sessionStorage.removeItem('planpick.pending');
    return JSON.parse(sessionStorage.getItem('planpick.pending')||'null');
  } catch { return null; }
}
// 응답을 못 받은 저장 요청이 있으면 입력을 고쳤어도 같은 요청 id 를 쓴다. 서버가 이미 만든 여행이 있으면
// 내용이 같을 때는 그 여행을 돌려주고, 다를 때는 기존 여행을 고칠지 새로 만들지 묻는다.
function pendingRequest(body, fresh=false) {
  const {requestId,...rest}=body;
  const key=JSON.stringify(rest);
  const saved=fresh?null:pendingCreate();
  if(saved) { if(saved.key!==key) pendingCreate({id:saved.id,key}); return saved.id; }
  const id=(crypto.randomUUID?crypto.randomUUID():Date.now().toString(36)+Math.random().toString(36).slice(2));
  pendingCreate({id,key});
  return id;
}
async function recoverPending() {
  const saved=pendingCreate();
  if(!saved) return null;
  try {
    const found=await api('/trips/created/'+encodeURIComponent(saved.id));
    pendingCreate(null);
    return found.id;
  } catch { return null; }
}
function remember(id) {
  try {
    if(id) sessionStorage.setItem('planpick.trip',id);
    else sessionStorage.removeItem('planpick.trip');
  } catch { /* 브라우저에서 저장을 끈 경우에도 현재 일정은 사용할 수 있다. */ }
}
$('restart').onclick=()=>{
  const ask=statusInfo.saved?'새 여행을 시작할까요? 지금 여행은 저장돼 있어 첫 화면의 내 여행에서 다시 열 수 있어요.':
    '새 여행을 시작하면 이 탭에서 현재 일정을 다시 열 수 없어요. 새로 시작할까요?';
  if(!busy && confirm(ask)) {
    remember(null);
    location.reload();
  }
};
$('help').onclick=()=>$('guide').showModal();

// 예약 정보
function setAreas(selected='') {
  $('area').hidden=!Object.keys(areas()).length;
  $('area').innerHTML='<option value="">근처 동네로 지정</option>'+
    Object.keys(areas()).map(a=>`<option>${a}</option>`).join('')+'<option value="pin">지도 위치</option>';
  $('area').value=selected;
  setPicker();
}
function setPicker() {
  const isPin=val('area')==='pin';
  $('picker').hidden=!isPin;
  $('lat').disabled=$('lon').disabled=!isPin;
  // 숙소가 아닌 출발점은 저장할 때 직접 확인해 검색 결과를 보여 주므로 브라우저 기본 경고를 쓰지 않는다.
  $('lat').required=$('lon').required=isPin && formBase()==='LODGING';
  if(!isPin) {
    $('hotelCoords').setCustomValidity('');
    $('chosenAddress').textContent=val('area')?val('area')+' 중심을 숙소로 사용해요.':'';
  }
  if (isPin) drawPin();
  preview();
}
function timeOf(kind) {
  const date=val(kind+'Date'), time=val(kind+'Time');
  return date && time ? date+'T'+time : '';
}
// 당일치기는 도착 시각부터 움직일 수 있게, 사용자가 바꾸지 않은 하루 시작 시각을 도착 시각에 맞춘다.
function syncDayStart() {
  const input=$('dayStart');
  if(input.dataset.touched) return;
  const arrival=val('arrivalTime');
  input.value=sameDayForm()&&arrival?(arrival<'09:30'?arrival:'09:30'):'09:30';
}
$('dayStart').addEventListener('input',()=>{$('dayStart').dataset.touched='1';});
function preview() {
  syncBase();
  syncDayStart();
  const a=timeOf('arrival'), b=timeOf('departure'), base=formBase();
  const days=a&&b ? (Date.parse(b.slice(0,10))-Date.parse(a.slice(0,10)))/86400000+1 : 0;
  const length=days>0 && days<=7 ? days===1 ? '당일 여행' : `${days-1}박 ${days}일` : '여행 기간 미정';
  const first=val('dayStart'), last=val('dayEnd');
  const text=(k,t,v)=>`<div class="row"><div class="icon">${icon(k,20)}</div><div><small>${t}</small><b>${esc(v||'입력 전')}</b></div></div>`;
  const arrive=modes[val('arrivalMode')], depart=modes[val('departureMode')];
  $('arrivalStation').placeholder=arrive[3]+' 이름';
  $('departureStation').placeholder=depart[3]+' 이름';
  const rows=[];
  if(days>0 && days<=7 && first && last) {
    const ready=new Date(Date.parse(a+'Z')+arrive[1]*60000).toISOString().slice(0,16);
    const leave=new Date(Date.parse(b+'Z')-depart[2]*60000).toISOString().slice(0,16);
    for(let i=0;i<days;i++){
      const date=datePlus(a.slice(0,10),i);
      const start=[ready,date+'T'+first].sort()[1], end=[leave,date+'T'+last].sort()[0];
      rows.push(`<div class="spread"><span>${i+1}일차</span><b>${start<end?fmt(start)+' – '+fmt(end):'이동만 가능'}</b></div>`);
    }
  }
  const art=city()==='서울'?'seoul':city()==='부산'?'busan':'world';
  const title=art==='world'?destination.countryCode:art.toUpperCase();
  $('preview').innerHTML=`<div class="ticket">
    <div class="city" style="background-image:url('${art==='world'?'world.svg':'cities.svg#'+art}')">
      <h2>${esc(city())}<span>${esc(title)}</span></h2><strong>${length}</strong>
    </div><div class="ticketBody">
      ${text(arrive[0]==='항공'?'land':'pin',esc(val('arrivalStation')||'여행지')+' 도착 · '+arrive[0],a && pretty(a))}
      ${text(depart[0]==='항공'?'lift':'pin',esc(val('departureStation')||'여행지')+' 출발 · '+depart[0],b && pretty(b))}
      ${text(base==='LODGING'?'bed':'pin',baseNames[base],val('hotel'))}
      ${endPoint?text('pin','귀가 지점',endPoint.name):''}
    </div><div class="ticketFoot"><h3>여행 가능 시간</h3>
      ${rows.join('') || '<p>교통편을 입력하면 시간대를 보여드려요.</p>'}
    </div></div>
    <div class="info">${icon('info',17)}<span>이동과 준비에 도착 후 ${arrive[1]}분, 출발 전 ${depart[2]}분을 배정해요.</span></div>`;
  $('optionSummary').textContent=$('pace').selectedOptions[0].text.split(' ·')[0]+' · '+$('scenario').selectedOptions[0].text;
}
$('reservations').oninput=()=>{
  message('','formError');
  preview();
};
$('reservations').onchange=e=>{
  if(e.target.name==='region') selectCity(presets.find(p=>(region()==='KR')===(p.countryCode==='KR')));
  if(e.target.id==='arrivalDate' && val('arrivalDate') && !val('departureDate')){
    $('departureDate').value=val('arrivalDate');
  }
  if(e.target.id==='area') {
    if(val('area')!=='pin') {
      $('lat').value=$('lon').value='';
      hotelAddress='';
    }
    setPicker();
  }
  if(['lat','lon'].includes(e.target.id)) {markHotelPin();drawPin();}
  preview();
};
$('reservations').addEventListener('invalid',e=>{
  if(e.target.closest('#options')) $('options').open=true;
},true);
$('pin').onclick=()=>{
  if(val('citySearch')!==city()) return searchCity();
  if(areas()[val('area')]) {
    const [lat,lon]=areas()[val('area')];
    $('lat').value=lat;
    $('lon').value=lon;
    hotelAddress='';
  }
  $('area').value='pin';
  setPicker();
  showAddress();
};
$('demo').onclick=()=>{
  const today=localNow(destination.timezone||'UTC').slice(0,10);
  $('arrivalDate').value=datePlus(today,3);
  $('arrivalTime').value='10:00';
  $('departureDate').value=datePlus(today,5);
  $('departureTime').value='19:30';
  $('reservations').elements.baseKind.value='LODGING';
  shownBase='LODGING';
  clearHotel();
  clearEnd();
  const first=Object.keys(areas())[0];
  $('hotel').value=(first||city())+' 예시 호텔';
  refreshLinks();
  $('checkIn').value=$('checkOut').value='';
  if(first) setAreas(first);
  else setHotelPoint(destination,'예시 · 도심 기준');
  message('','formError');
};
function loadForm() {
  const t=trip.request,c=trip.constraints,h=hotelBooking();
  selectCity({...trip.destination,name:t.city});
  $('arrivalStation').value=trip.bookings.find(b=>b.kind!=='HOTEL'&&b.end?.slice(0,16)===c.arrival.slice(0,16))?.to||'';
  $('departureStation').value=trip.bookings.find(b=>b.kind!=='HOTEL'&&b.start?.slice(0,16)===c.departure.slice(0,16))?.from||'';
  $('stations').open=!!(val('arrivalStation')||val('departureStation'));
  for(const type of ['arrival','departure']) {
    $(type+'Mode').value=c[type+'Mode'];
    $(type+'Date').value=c[type].slice(0,10);
    $(type+'Time').value=fmt(c[type]);
  }
  const base=tripBase();
  $('reservations').elements.baseKind.value=base.kind;
  shownBase=base.kind;
  $('endName').value='';
  setEndPoint(base.end);
  $('lat').value=trip.lodging.lat;
  $('lon').value=trip.lodging.lon;
  $('hotel').value=trip.lodging.name;
  hotelPointName=trip.lodging.name.trim();
  $('hotelResults').replaceChildren();
  $('hotelCoords').value='';
  $('hotelCoords').setCustomValidity('');
  $('dayStart').value=t.dayStart.slice(0,5);
  $('dayStart').dataset.touched='1';
  $('dayEnd').value=t.dayEnd.slice(0,5);
  $('pace').value=t.pace;
  $('scenario').value=trip.scenario;
  $('interests').value=t.interests.join(', ');
  $('notes').value=t.notes;
  $('checkIn').value=h?.start?.slice(0,16)||'';
  $('checkOut').value=h?.end?.slice(0,16)||'';
  hotelAddress=h?.address==='pin'?'':h?.address||'';
  setAreas(base.lodging&&Object.hasOwn(areas(),hotelAddress)?hotelAddress:'pin');
  if(val('area')==='pin') showAddress();
  refreshLinks();
  $('cancelEdit').hidden=false;
  $('demo').hidden=true;
  $('save').innerHTML='수정하고 장소 고르기'+icon('arrow');
  message('','formError');
}
$('edit').onclick=()=>{ screen('booking'); loadForm(); };
$('cancelEdit').onclick=()=>{screen('places');refreshLinks();};
$('file').onchange=()=>{
  const f=$('file').files[0], kind=val('scanType');
  if(!f) return;
  $('file').value='';
  run('예약 캡처를 읽고 있어요',async()=>{
    if(f.size>5*1024*1024) throw new Error('5MB 이하의 이미지를 선택해 주세요.');
    const fd=new FormData();
    fd.append('file',f);
    const b=await api('/bookings/preview','POST',fd);
    if(kind==='hotel' && b.kind==='HOTEL' && b.hotelName){
      $('hotel').value=b.hotelName;
      $('checkIn').value=b.checkIn?.length===16?b.checkIn:'';
      $('checkOut').value=b.checkOut?.length===16?b.checkOut:'';
      clearHotel();
      if (b.hotelAddress) showAddress(b.hotelAddress+' · 숙소 검색으로 위치를 확인해 주세요.');
    } else if (kind!=='hotel' && !['OTHER','HOTEL'].includes(b.kind) && b[kind+'Time']) {
      $(kind+'Mode').value=b.kind==='TRANSFER'?'OTHER':b.kind;
      $(kind+'Station').value=b[kind+'Airport']||'';
      $('stations').open=!!val(kind+'Station');
      $(kind+'Date').value=b[kind+'Time'].slice(0,10);
      $(kind+'Time').value=fmt(b[kind+'Time']);
    } else throw new Error('선택한 예약 정보를 읽지 못했어요. 예약 종류를 확인하거나 직접 입력해 주세요.');
    $('scanResult').textContent='입력한 정보가 예약과 맞는지 확인해 주세요. '+(b.uncertainty||'');
    preview();
  });
};
$('reservations').onsubmit=e=>{
  e.preventDefault();
  const area=val('area'), arrival=timeOf('arrival'), departure=timeOf('departure');
  if(val('citySearch')!==city()){
    message('검색 결과에서 여행할 도시를 선택해 주세요.','formError');
    return searchCity();
  }
  const base=formBase();
  if(!val('hotel')) {
    message(baseNames[base]+' 이름을 입력해 주세요.','formError');
    return $('hotel').focus();
  }
  // 숙소가 아닌 출발점은 동네 중심을 쓰지 않고, 검색 결과나 지도에서 고른 정확한 지점만 받는다.
  if(base!=='LODGING' && (area!=='pin' || !val('lat') || !val('lon'))) {
    message(baseNames[base]+'의 정확한 위치를 검색 결과나 지도에서 골라 주세요.','formError');
    $('area').value='pin';
    setPicker();
    $('hotel').scrollIntoView({block:'center'});
    return searchHotel();
  }
  if(sameDayForm() && val('endName') && !endPoint) {
    message('귀가 지점은 검색 결과에서 정확한 위치를 골라 주세요. 출발한 곳으로 돌아온다면 칸을 비워 주세요.','formError');
    $('endBox').open=true;
    return searchEnd();
  }
  if(!area) {
    $('area').value='pin';
    setPicker();
    showAddress('숙소 검색 결과를 선택하거나 지도에서 숙소를 눌러 주세요.');
    return $('hotel').scrollIntoView({block:'center'});
  }
  const [lat,lon]=area==='pin'?[+val('lat'),+val('lon')]:areas()[area];
  const interests=val('interests').split(',').map(x=>x.trim()).filter(Boolean);
  const body={city:city(),arrival,departure,lat,lon,lodgingName:val('hotel'),area:area==='pin'?hotelAddress||'pin':area,
    destination:{countryCode:destination.countryCode,timezone:destination.timezone,lat:destination.lat,lon:destination.lon},
    arrivalMode:val('arrivalMode'), departureMode:val('departureMode'),
    arrivalStation:val('arrivalStation'),departureStation:val('departureStation'),
    dayStart:val('dayStart'),dayEnd:val('dayEnd'),scenario:val('scenario'),pace:val('pace'),
    checkIn:base==='LODGING'&&val('checkIn')||null,checkOut:base==='LODGING'&&val('checkOut')||null,interests,notes:val('notes'),
    baseKind:base};
  if(sameDayForm() && endPoint) Object.assign(body,{endName:endPoint.name,endLat:endPoint.lat,endLon:endPoint.lon});
  if(departure<=arrival) return message('오는 편 출발은 도착 이후여야 해요. 날짜와 시각을 확인해 주세요.','formError');
  if(interests.length>5) return message('관심사는 5개까지 입력해 주세요.','formError');
  const farBase=checkDistance(destination,body,city()+' 중심');
  if(farBase===null) return;
  const farEnd=body.endName?checkDistance(destination,endPoint,city()+' 중심'):false;
  if(farEnd===null) return;
  body.confirmDistance=farBase||farEnd;
  const editing=trip && trip.request.city===city() && trip.destination.countryCode===destination.countryCode;
  if(trip&&!editing&&!confirm('다른 여행지로 새 일정을 시작할까요? 현재 선택한 장소와 링크는 새 일정에 옮겨지지 않아요.')) return;
  // 교통편·숙소를 저장하면 서버가 만들어 둔 자동 일정과 사실 확인 결과를 지우므로 먼저 알린다.
  if(editing&&trip.plan&&!confirm('교통편이나 숙소를 저장하면 지금 만든 일정과 확인 결과가 지워지고 다시 만들어야 해요. 고른 장소와 직접 짠 초안은 남아요. 저장할까요?')) return;
  if(!editing) body.requestId=pendingRequest(body);
  run('교통편과 날씨를 확인하고 있어요',async()=>{
    try {
      trip=await api(editing?url('/reservations'):'/trips/booked',editing?'PUT':'POST',body);
    } catch(err){
      if(err.data?.code==='REQUEST_CHANGED'){
        const {requestId,...input}=body;
        try {
          if(confirm('응답을 받기 전에 이 저장 요청으로 여행이 이미 만들어졌어요. 그 여행에 지금 입력한 교통편·숙소를 반영할까요?\n취소를 누르면 새 여행을 따로 만들어요.')){
            trip=await api('/trips/'+encodeURIComponent(err.data.existingId)+'/reservations','PUT',input);
          } else {
            trip=await api('/trips/booked','POST',{...input,requestId:pendingRequest(input,true)});
          }
        } catch(again){message(again.message,'formError');return;}
      } else {message(err.message,'formError');return;}
    }
    if(!editing) pendingCreate(null);
    remember(trip.id);
    $('query').value='';
    if(!editing) $('url').value=$('pasted').value='';
    await showPlaces();
  });
};

// 장소 검색과 후보 선택
const link = (href,label) => /^https:\/\//.test(href||'') ? `<a href="${esc(href)}" target="_blank" rel="noopener noreferrer">${esc(label)}</a>` : '';
const credit = ` · ${link('https://open-meteo.com/','Open-Meteo')} (${link('https://creativecommons.org/licenses/by/4.0/','CC BY 4.0')})`;
// 꼭 갈 곳은 우선순위 순서로 보여 준다. 시간이 부족하면 앞쪽 장소를 먼저 넣는다.
const selected = ()=>{
  const order=trip.selectionOrder||[];
  const rank=c=>{const i=order.indexOf(c.id);return i<0?order.length:i;};
  return trip.candidates.filter(c=>c.selected).sort((a,b)=>rank(a)-rank(b));
};
const tripLine = ()=>`${pretty(trip.constraints.arrival)} ${modes[trip.constraints.arrivalMode][0]} 도착 – ${pretty(trip.constraints.departure)} ${modes[trip.constraints.departureMode][0]} 출발`;
const baseLine = ()=>{
  const h=hotelBooking(), base=tripBase();
  if(!base.lodging) return `${baseNames[base.kind]} ${base.start}에서 출발`+(base.end?` · ${base.end.name}에서 귀가`:' · 같은 곳으로 귀가')+' · 숙소 없음';
  return `${trip.lodging.name} · ${h?.address && h.address!=='pin'?h.address+' 근처':'직접 지정한 위치'}`
    +(h?.start?' · 체크인 '+pretty(h.start):'')+(h?.end?' · 체크아웃 '+pretty(h.end):'')
    +(base.end?` · ${base.end.name}에서 귀가`:'');
};
function renderChoices() {
  const picks=selected();
  $('sortCandidates').options[0].text=tripBase().lodging?'숙소 가까운 순':'출발 지점 가까운 순';
  const needsPlace=!picks.length && !trip.hasCatalog;
  $('phoneGenerate').textContent=picks.length?'일정 만들기 · '+picks.length+'곳 선택':needsPlace?'먼저 방문할 장소를 선택하세요':'추천으로 일정 만들기';
  $('phoneGenerate').disabled=needsPlace;
  renderModes();
  renderSearchResults();
  $('sources').innerHTML=[...trip.sources].reverse().map(s=>`<p><strong>${esc(s.title||s.url||'입력한 글')}</strong> · 후보 ${s.found}곳
    ${s.note?'<br>'+esc(s.note):''} ${s.error?'<br>'+esc(s.error):''}
    ${!s.found&&!s.error?'장소 이름을 찾지 못했어요. 붙여넣은 글은 그대로 두었어요.':''}</p>`).join('')+zeroHelp();
  renderCandidates();
  if(manualMode) return renderEditor();
  $('picked').innerHTML=`<h3>${esc(trip.request.city)} · ${trip.request.days}일</h3>
    <p>${tripLine()}</p><p>${esc(baseLine())}</p>
    <h2>꼭 갈 곳 <span class="blue">${picks.length}</span></h2>
    ${picks.length>1?'<p class="hint">시간이 부족하면 위쪽 장소부터 넣어요. 화살표로 순서를 바꿀 수 있어요.</p>':''}
    ${picks.map((c,i)=>`<div class="spread priority"><b><span class="rank" aria-label="우선순위 ${i+1}">${i+1}</span>${tag(candidateType(c))} ${esc(c.name)}</b>
      <span class="rankButtons">${picks.length>1?`<button class="plain" data-up="${esc(c.id)}" ${i===0?'disabled':''} aria-label="${esc(c.name)} 우선순위 올리기">↑</button>
      <button class="plain" data-down="${esc(c.id)}" ${i===picks.length-1?'disabled':''} aria-label="${esc(c.name)} 우선순위 내리기">↓</button>`:''}
      <button class="plain" data-remove="${esc(c.id)}" aria-label="${esc(c.name)} 선택 해제">해제</button></span></div>`).join('')||
      (needsPlace?'<p>방문할 장소를 한 곳 이상 담아 주세요.</p>':`<p>선택한 곳이 없으면 ${esc(tripBase().start)} 근처부터 추천해요.</p>`)}
    ${statusInfo.claude?`<label>일정 생성 방식<select id="engine">
      <option value="baseline">기본 플래너</option><option value="claude">Claude</option></select></label>`:''}
    <button class="primary" id="generate" ${needsPlace?'disabled':''}>일정 만들기 ${icon('arrow',18)}</button>
    ${trip.plan?'<button class="outline" id="backToPlan">기존 일정 보기</button>':''}
    <p class="hint">${!trip.hasCatalog?'직접 고른 장소로 동선을 짜요. 영업시간은 방문 전 확인하세요.':statusInfo.places==='sample'?'자동 추천은 예시 장소를 사용해요.':'관광공사 장소의 실제 영업시간은 따로 확인해 주세요.'}</p>`;
  if($('engine')){
    $('engine').value=engine;
    $('engine').onchange=()=>{engine=val('engine');};
  }
  $('generate').onclick=()=>run(`${tripBase().lodging?'숙소로 돌아오는':'귀가하는'} 시간까지 계산하고 있어요`,async()=>{
    trip=await api(url('/plan?engine='+engine),'POST');
    dayNo=1;
    await showPlan();
  });
  $('phoneGenerate').onclick=()=>$('generate').click();
  if($('backToPlan')) $('backToPlan').onclick=()=>run('일정을 열고 있어요',()=>showPlan());
}
let searchSeq=0;
function renderSearchResults(){
  $('results').innerHTML=results.map(p=>{
    const on=manualMode?inDraft(p.id):selected().some(c=>c.placeId===p.id);
    const action=manualMode?(on?`✓ ${on.dayNo}일차에 담김`:`＋ ${editDay}일차에 넣기`):(on?'✓':'＋');
    return `<button data-pick="${esc(p.id)}" aria-pressed="${!!on}">${tag(p.category)} ${esc(p.name)} ${action}</button>`;
  }).join('');
  renderMapResults();
}
async function search() {
  const q=val('query'), seq=++searchSeq, id=trip.id;
  const current=()=>id===trip?.id && seq===searchSeq && !$('places').hidden;
  results=[];
  mapSearch=null;
  $('worldResults').replaceChildren();
  message(q?'장소를 찾고 있어요.':'','searchHint');
  message('');
  renderSearchResults();
  // 두 공급자의 응답 속도가 달라도 먼저 도착한 검색 결과는 바로 사용할 수 있다.
  const catalog=async()=>{
    if(!trip.hasCatalog) return;
    try {
      const data=await api(url('/places?keyword='+encodeURIComponent(q)));
      if(!current()) return;
      results=data;
      if(!q) results.sort((a,b)=>distanceTo(trip.lodging,a)-distanceTo(trip.lodging,b));
      renderSearchResults();
    } catch(e) {
      if(!current()) return;
      if(!q) {
        trip.hasCatalog=false;
        $('worldResults').textContent='자동 추천을 불러오지 못했어요. 지도에서 검색하거나 주변 명소를 선택하세요.';
        renderChoices();
      }
    }
  };
  const map=async()=>{
    if(!q) return;
    try{
      const data=await findLocations(q,'place',trip.destination.countryCode,trip.lodging);
      if(current()) displayPlaceMatches(data,false,q);
    } catch(e) { if(current()) $('worldResults').textContent=e.message; }
  };
  await Promise.all([catalog(),map()]);
  if(current()) message('','searchHint');
}
async function showPlaces() {
  screen('places');
  openWorkspace();
  results=[];
  resetManual();
  mapSearch=null;
  renderChoices();
  $('query').value='';
  refreshLinks();
  await search();
}
$('nearby').onclick=nearbyPlaces;
$('cancelResolve').onclick=resetManual;
$('searchForm').onsubmit=e=>{e.preventDefault();search().catch(e=>message(e.message));};
// 글에서 장소를 하나도 못 찾았을 때: 원문은 그대로 두고, 형식 예시·줄별 후보 만들기·직접 검색 길을 보여 준다.
const SOURCE_EXAMPLE='📍 상호\n주소: 시 구 도로명 번지\n팁: 방문 팁';
function zeroHelp(){
  const last=trip.sources.at(-1);
  const text=$('pasted')?.value||'';
  if(!last||last.found||last.error||!text.trim()) return '';
  const lines=[...new Set(text.split(/\n/).map(l=>l.replace(/^\s*(?:\d{1,2}[.)]|[-•·▶■□●◆★☆📍📌🚩]|\[\d{1,2}:\d{2}\])\s*/u,'').trim())
    .filter(l=>l.length>=2&&l.length<=40&&!/^https?:\/\//.test(l)))].slice(0,12);
  return `<div class="zeroHelp" id="zeroHelp"><p class="hint">상호 앞에 📍를 붙이고 주소와 팁을 다음 줄에 적으면 더 잘 찾아요.</p>
    <pre class="example">${esc(SOURCE_EXAMPLE)}</pre>
    <div class="actions"><button type="button" class="outline" id="useExample">예시 형식 넣기</button>
    <button type="button" class="plain" data-jump="searchBox">장소 찾기에서 직접 추가</button></div>
    ${lines.length?`<p class="hint">줄마다 상호만 남기고 고친 뒤 후보로 넣을 수 있어요.</p><ul class="lineCandidates">${lines.map((l,i)=>`<li>
      <input id="line${i}" value="${esc(l)}" maxlength="60" aria-label="${i+1}번째 줄 후보 이름">
      <button type="button" class="outline" data-line="${i}">후보로 넣기</button></li>`).join('')}</ul>`:''}</div>`;
}
$('sources').addEventListener('click',e=>{
  const b=e.target.closest('button');
  if(!b) return;
  if(b.id==='useExample'){
    const box=$('pasted');
    box.value=(box.value.trim()?box.value.trim()+'\n\n':'')+SOURCE_EXAMPLE;
    box.focus();
    return;
  }
  if(b.dataset.jump) return jumpTo(b.dataset.jump);
  if(b.dataset.line!==undefined){
    const name=$('line'+b.dataset.line).value.trim();
    if(name.length<2) return message('후보로 넣을 이름을 두 글자 이상 입력해 주세요.');
    run('후보를 만들고 있어요',async()=>{
      trip=await api(url('/sources'),'POST',{url:'',pastedText:'📍 '+name});
      renderChoices();
    });
  }
});
$('sourceForm').onsubmit=e=>{
  e.preventDefault();
  if(!val('url')&&!val('pasted')) return message('링크나 본문을 입력해 주세요.');
  const links=val('url')?[...new Set(val('url').split(/\s+/))]:[];
  if(links.some(s=>!/^https?:\/\/\S+$/i.test(s))) return message('링크 칸에는 http 또는 https로 시작하는 주소를 입력해 주세요.');
  const pasted=val('pasted');
  if(!links.length || (links.length>1 && pasted)) links.push('');
  run('글과 영상에서 장소를 찾고 있어요',async()=>{
    const retry=[];
    for(const [i,address] of links.entries()){
      $('wait').textContent=`글과 영상에서 장소를 찾고 있어요 · ${i+1}/${links.length}`;
      const pastedText=links.length===1 || !address?pasted:'';
      candidateFilter='';
      trip=await api(url('/sources'),'POST',{url:address,pastedText});
      const last=trip.sources.at(-1);
      if(!last.found) retry.push(address);
      else if(pastedText) $('pasted').value='';
      renderChoices();
    }
    $('url').value=retry.filter(Boolean).join('\n');
    $('sources').scrollIntoView({block:'start'});
  });
};
function choose(c, on) {
  return api(url('/candidates/'+encodeURIComponent(c)+'/selection'),'PUT',{selected:on});
}
function changeChoice(work) {
  run('선택한 장소를 저장하고 있어요',async()=>{
    try {trip=await work();}
    finally {renderChoices();}
  });
}
$('places').onclick=e=>{
  const button=e.target.closest('button');
  if(!button) return;
  const {pick,remove,resolve,editday,add,act,jump,up,down}=button.dataset;
  if(jump) return jumpTo(jump);
  if(up||down) return movePriority(up||down,up?-1:1);
  if(act) return draftAction(button);
  if(editday) return switchMode(true,+editday);
  if(add) return addCandidate(trip.candidates.find(c=>c.id===add));
  if(resolve) return locateCandidate(trip.candidates.find(c=>c.id===resolve),button.dataset.branch);
  if(pick){
    const result=results.find(p=>p.id===pick);
    // 위쪽 검색 결과의 '넣기'는 위치 편집이 열려 있어도 새 장소를 넣는다.
    if(manualMode && result) return run('일정에 넣고 있어요',()=>putOnDay(result));
    const c=selected().find(c=>c.placeId===pick);
    changeChoice(()=>c?choose(c.id,false):api(url('/places/'+encodeURIComponent(pick)),'POST'));
  } else if(remove) changeChoice(()=>choose(remove,false));
};
function movePriority(id,step) {
  const order=selected().map(c=>c.id);
  const i=order.indexOf(id), j=i+step;
  if(i<0||j<0||j>=order.length) return;
  [order[i],order[j]]=[order[j],order[i]];
  if(trip.plan&&!confirm('우선순위를 바꾸면 지금 만든 일정이 지워지고 다시 만들어야 해요. 바꿀까요?')) return;
  changeChoice(()=>api(url('/priority'),'PUT',{order}));
}
$('custom').ontoggle=()=>{
  if(!$('custom').open) {
    if(resolving) resetManual();
    return;
  }
  if(!val('placeName')) $('placeName').value=val('query');
  drawPin(true);
};
$('manualForm').onsubmit=e=>{
  e.preventDefault();
  const data={name:val('placeName'),category:val('category'),minutes:$('stay').disabled?resolving.minutes:+val('stay'),indoor:$('indoor').checked,
    lat:+val('placeLat'),lon:+val('placeLon'),candidateId:resolving?.id||null,
    address:(placeAddress||keptAddress(resolving,+val('placeLat'),+val('placeLon'))).slice(0,300),editLocation:!!resolving?.placeId};
  data.needsReview=!!unconfirmedOptions.length && !data.editLocation;
  savePin(data,unconfirmedOptions);
};
// 핀만 옮길 때 기존 주소는 같은 건물(60m 이내)일 때만 이어 쓴다. 멀리 옮기면 비워 두고 '위치 확인 필요'로 남긴다.
function keptAddress(c,lat,lon){
  if(!c?.areaHint) return '';
  if(!c.placeId) return '';
  return distanceTo(c,{lat,lon})<=0.06?c.areaHint:'';
}
$('placeLat').onchange=$('placeLon').onchange=()=>{unconfirmedOptions=[];placeAddress='';$('placeAccuracy').textContent='';drawPin(true);};

// 일정과 이동
// 이동 시간과 요금은 직선 거리로 어림한 값이다. 요금 기준이 국내 요금이라 해외 여행에서는 보여 주지 않는다.
function leg(l) {
  if(!l) return '';
  const fare=w=>trip.destination?.countryCode==='KR'&&w?' '+w.toLocaleString()+'원':'';
  const options=l.options.map(o=>`${{WALK:'도보',TRANSIT:'대중교통',TAXI:'택시'}[o.mode]} ${o.minutes}분${fare(o.fareWon)}`).join(' · ');
  return `<details class="travel"><summary>${esc(l.mode)} 약 ${l.minutes}분 · 직선 ${l.km}km${fare(l.fareWon)?' ·'+fare(l.fareWon):''} <span class="estimate">추정</span></summary>
    <p>${esc(options)}</p><p class="hint">직선 거리로 어림한 시간이에요. 실제 경로와 시간은 지도 앱 길찾기로 확인해 주세요.</p>${link(l.kakaoUrl,'카카오맵 길찾기')} ${link(l.googleUrl,'Google 지도')}</details>`;
}
const timeOffset=(t,n)=>new Date(Date.parse('2000-01-01T'+t+'Z')+n*60000).toISOString().slice(11,16);
function timeline(d) {
  const c=trip.constraints, base=tripBase();
  const edge=(t,name,i)=>`<div class="place"><div class="number home">${icon(i,16)}</div><div class="row"><time>${esc(t)}</time><b>${name}</b></div></div>`;
  const air=(t,name,i)=>`<div class="metadata">${edge(t,name,i)}</div>`;
  const inStop=trip.bookings.find(b=>b.kind!=='HOTEL'&&b.end?.slice(0,16)===c.arrival.slice(0,16))?.to;
  const outStop=trip.bookings.find(b=>b.kind!=='HOTEL'&&b.start?.slice(0,16)===c.departure.slice(0,16))?.from;
  let html=d.dayNo===1?air(fmt(c.arrival),esc(inStop||'여행지')+' 도착 · '+modes[c.arrivalMode][0],c.arrivalMode==='FLIGHT'?'land':'pin'):'';
  if (d.stops.length) {
    const first=d.stops[0],last=d.stops.at(-1);
    const leave=d.fromLodging && first.start?.match(/^\d\d:\d\d$/)?timeOffset(first.start,-d.fromLodging.minutes):'';
    const back=d.toLodging && last.end?timeOffset(last.end,d.toLodging.minutes):'';
    html+=`<div class="timeline">${edge(leave,esc(base.out),base.icon)}${leg(d.fromLodging)}`;
    html+=d.stops.map(s=>`<div class="place"><div class="number">${s.order}</div><div>
      <div class="row"><time>${esc(s.start)}–${esc(s.end)}</time><strong>${esc(s.name)}</strong>${s.selectedByUser?'<span class="pill">꼭 갈 곳</span>':''}</div>
      <small>${tag(candidateType(trip.candidates.find(c=>c.placeId===s.placeId)||s))} · ${s.durationMinutes}분 ${s.indoor?' · 실내':''}${s.note?' · '+esc(s.note):''}</small>
      ${reviewBadge(s.placeId)}${visitInfo(s.placeId)}</div></div>${leg(s.legToNext)}`).join('');
    html+=leg(d.toLodging)+edge(back,esc(base.back),base.end?'pin':base.icon)+'</div>';
  } else html+='<p class="notice">방문 일정이 없는 날이에요.</p>';
  if(d.dayNo===trip.request.days) html+=air(fmt(c.departure),esc(outStop||'돌아가는 편')+' 출발 · '+modes[c.departureMode][0],c.departureMode==='FLIGHT'?'lift':'pin');
  return html;
}
function dayPanel() {
  const p=trip.plan, d=p.days[dayNo-1];
  if(!d){$('panel').innerHTML='<p>일정이 생성되지 않았어요. 장소 선택에서 기본 플래너로 다시 시도해 주세요.</p>';return;}
  const w=d.weather;
  const warnings=p.warnings.filter(x=>!x.date||x.date===d.date);
  $('panel').innerHTML=`<div class="dayImageBar"><nav aria-label="날짜 선택">${p.days.map(x=>`<button data-day="${x.dayNo}"
    ${x.dayNo===dayNo?'aria-current="date"':''}>${x.dayNo}일차</button>`).join('')}</nav>
      <button id="saveDayImage" type="button" class="outline">${icon('saveImage',18)}${d.dayNo}일차 이미지 저장</button>
    </div>
    <div class="split itinerary-split"><div>
      <div class="panel"><h2>${d.date} (${esc(d.weekday)})</h2>
      <p class="hint">${esc(d.theme)}${d.windowStart?' · '+d.windowStart+'–'+d.windowEnd+' 활동 가능':''}</p>
      <p class="weather">${w?`${esc(w.summary)} ${Math.round(w.tempMin)}~${Math.round(w.tempMax)}°C · 비 ${w.precipitationProbability}%${credit}`:'날씨 예보 없음'}</p>
      ${timeline(d)}
      ${trip.status==='CONFIRMED'?'':'<button class="outline" id="editTimeline">＋ 후보 넣기 · 순서 편집</button>'}</div>
      ${warnings.length?`<div class="notice">${warnings.map(x=>`<p>${esc(x.date)} ${esc(x.message)}</p>`).join('')}</div>`:''}
      ${trip.suggestions.length?`<details><summary>근처의 다른 후보</summary>${trip.suggestions.map(s=>`<p>${esc(s.name)} · ${s.dayNo}일차 동선에서 약 ${s.km}km</p>`).join('')}</details>`:''}
      </div><aside><div class="panel"><h2>${icon('pin')}${d.dayNo}일차 동선</h2>
        <div id="routeMap" class="map" aria-label="숙소와 방문지 지도">지도 불러오는 중</div>
        <p class="hint">이동 구간을 누르면 ${trip.destination.countryCode==='KR'?'카카오맵과 ':''}Google 지도에서 길을 찾을 수 있어요.</p></div>
        <div class="panel"><button class="outline" id="check">운영 정보 확인</button>
          ${Object.values(trip.factChecks).map(f=>`<details class="check"><summary>${esc(f.name)} · ${{OK:'확인',CAUTION:'주의',PROBLEM:'문제',UNKNOWN:'정보 부족'}[f.level]}</summary>
            ${f.findings.map(x=>`<p>${esc(x.message)} ${link(x.source,'출처')}</p>`).join('')}</details>`).join('')}
        </div></aside>
    </div>`;
  drawRoute(d);
  $('saveDayImage').onclick=()=>tripImages.openDay(d);
  if($('editTimeline')) $('editTimeline').onclick=()=>run('직접 짜기에서 일정을 열고 있어요',addFromTimeline);
  $('check').onclick=()=>run('운영 정보를 확인하고 있어요',async()=>{
    trip=await api(url('/fact-check'),'POST');
    dayPanel();
    if(!Object.keys(trip.factChecks).length) message('확인할 식당·카페나 후보가 없어요.');
  });
}
function summaryPanel(sum) {
  $('panel').innerHTML=`<div class="actions saveActions">
    <button type="button" class="primary" id="saveSummaryPng">${icon('saveImage',18)}요약표 이미지 저장</button>
    <button class="outline" id="print">인쇄</button>
    <a class="button" href="/api${url('/summary.csv')}" download>CSV 저장</a>
    <a class="button" href="/api${url('/summary.md')}" download="PlanPick.md">마크다운 저장</a></div>
    <p class="hint exportHint">이미지에는 모든 날짜의 주소와 방문 팁이 펼쳐진 표로 저장돼요.</p>
    ${sum.days.map(d=>`<div class="panel summary">
      <h2>${d.dayNo}일차 · ${d.date} (${esc(d.weekday)})</h2>
      <p class="weather">${esc(d.weather)}${d.weather!=='예보 없음'?credit:''}</p>
      <table><thead><tr><th>시각</th><th>장소</th><th>일정</th><th>다음 이동</th><th>확인</th></tr></thead><tbody>
        ${d.rows.map(r=>`<tr><td>${esc(r.time)}</td><td>${esc(r.place)}${r.placeId?reviewBadge(r.placeId)+visitInfo(r.placeId):''}</td>
          <td>${esc(r.category)} ${r.stayMinutes?r.stayMinutes+'분':''} ${esc(r.note)}</td>
          <td>${esc(r.moveToNext)}</td><td>${esc(r.check)}</td></tr>`).join('')}
      </tbody></table><p class="hint">도보 ${d.walkMinutes}분${trip.destination.countryCode==='KR'?` · 대중교통 ${d.transitFareWon.toLocaleString()}원 · 택시 ${d.taxiFareWon.toLocaleString()}원 (추정)`:''}</p></div>`).join('')}`;
  $('print').onclick=()=>window.print();
  $('saveSummaryPng').onclick=()=>run('요약표를 이미지로 만들고 있어요',tripImages.summary);
}
async function showPlan(tab='days') {
  rememberEditor(false);
  const p=trip.plan, confirmed=trip.status==='CONFIRMED';
  screen('itinerary');
  $('planTitle').textContent=trip.request.city+' '+trip.request.days+'일 여행'+(confirmed?' · 확정':'');
  $('tripInfo').textContent=tripLine()+' · '+baseLine();
  const valid=p.status==='SUCCEEDED'&&!p.errors.length && p.days.some(d=>d.stops.length);
  $('planActions').innerHTML=confirmed?'<button class="outline" id="unlock">확정 풀기</button>':
    `<button class="outline" id="modify">장소·예약 수정</button><button class="primary" id="confirm" ${valid?'':'disabled'}>일정 확정</button>`;
  $('planNotice').innerHTML=(valid?'':`<div class="notice bad"><b>일정을 확정할 수 없어요.</b>
    ${p.errors.length?p.errors.filter(x=>x.code!=='MISSING_SELECTED' || !p.errors.some(y=>y.code==='CLOSED_DAY' && y.placeId===x.placeId))
        .map(x=>`<p>${esc(x.date)} ${esc(x.message)}</p>`).join(''):`<p>${esc(p.message)}</p>`}</div>`)+
    (p.engine==='claude'?`<details class="metadata"><summary>Claude · ${p.turns}턴 · 약 $${esc(p.usage?.costUsd)}</summary>
      <p>${esc(p.summary)}</p>${p.trace.map(esc).join('<br>')}</details>`:'');
  if(confirmed){
    $('unlock').onclick=()=>{
      if(confirm('확정을 풀면 방문 기록이 초기화돼요. 계속할까요?')) run('일정 확정을 풀고 있어요',async()=>{
        trip=await api(url('/confirm'),'DELETE'); await showPlan();
      });
    };
  } else {
    $('modify').onclick=()=>run('예약 정보를 열고 있어요',showPlaces);
    $('confirm').onclick=()=>run('일정표를 만들고 있어요',async()=>{
      trip=await api(url('/confirm'),'POST'); await showPlan('summary');
    });
  }
  $('tabs').innerHTML=confirmed?[['days','일정과 지도'],['summary','요약표·저장'],['next','다음 장소']].map(([k,t])=>
    `<button data-tab="${k}" ${tab===k?'aria-current="page"':''}>${t}</button>`).join(''):'';
  $('panel').replaceChildren();
  if(tab==='summary') summaryPanel(await api(url('/summary')));
  else if(tab==='next') nextPanel();
  else dayPanel();
}
$('tabs').onclick=e=>{
  const tab=e.target.closest('[data-tab]')?.dataset.tab;
  if(tab)run('일정을 열고 있어요',()=>showPlan(tab));
};
$('panel').onclick=e=>{
  const day=e.target.closest('[data-day]')?.dataset.day;
  if(day){ dayNo=+day; dayPanel(); }
};

// 다음 장소는 방문 완료와 건너뛰기를 구분한다.
function nextPanel() {
  const today=trip.plan.days.find(d=>d.date===localNow(trip.destination.timezone).slice(0,10));
  let pos=null;
  $('panel').innerHTML=`<div class="panel"><div class="pair">
    <label>안내 날짜<select id="nDay">${trip.plan.days.map(d=>`<option value="${d.dayNo}">${d.dayNo}일차 · ${d.date}</option>`).join('')}</select></label>
    <label>현재 시각 (${esc(trip.destination.timezone)})<input type="time" id="now" required></label></div>
    <label class="choice"><input type="checkbox" id="previewDay">선택한 일정 날짜로 미리 보기</label>
    <p class="hint" id="guideDate"></p>
    <div class="actions"><button id="gps" class="outline">현재 위치 사용</button><button class="primary" id="go">다음 장소 보기</button></div>
    <div id="nextResult" aria-live="polite"></div></div>`;
  $('nDay').value=today?.dayNo||dayNo;
  $('now').value=fmt(localNow(trip.destination.timezone));
  const base=()=>url('/days/'+val('nDay'));
  const clear=()=>$('nextResult').replaceChildren();
  let edited=false;
  const guideClock=()=>{
    const local=localNow(trip.destination.timezone);
    if(!edited) $('now').value=fmt(local);
    const preview=$('previewDay').checked;
    const date=preview?trip.plan.days.find(d=>d.dayNo===+val('nDay')).date:local.slice(0,10);
    $('guideDate').textContent=(preview?'일정 미리 보기 · ':'여행지 현지 날짜 · ')+date;
    return {now:val('now'),...(preview?{}:{date})};
  };
  const selectDay=()=>{
    const date=trip.plan.days.find(d=>d.dayNo===+val('nDay')).date;
    $('previewDay').checked=date>localNow(trip.destination.timezone).slice(0,10);
    guideClock();clear();
  };
  $('nDay').onchange=selectDay;
  $('previewDay').onchange=()=>{guideClock();clear();};
  $('now').oninput=()=>{edited=true;clear();};
  selectDay();
  $('gps').onclick=()=>run('위치를 확인하고 있어요',async()=>{
    if(pos) {pos=null;}
    else {
      const coords=await new Promise((resolve,reject)=>{
        const fail=()=>reject(new Error('위치를 가져오지 못했어요. 권한을 확인하거나 위치 없이 진행해 주세요.'));
        if(!navigator.geolocation) return fail();
        navigator.geolocation.getCurrentPosition(p=>resolve(p.coords),fail,{timeout:8000});
      });
      pos={lat:coords.latitude,lon:coords.longitude};
    }
    $('gps').textContent=pos?'현재 위치 해제':'현재 위치 사용';
    clear();
  });
  const show=n=>{
    const preview=$('previewDay').checked;
    const back=n.returnTrip;
    const backHtml=back?`<div class="returnTrip"><h3>${esc(back.name)}(으)로 이동 · ${esc(back.eta)} 도착 예상</h3>${leg(back.leg)}
       <p class="${back.late?'bad':'notice'}">${esc(back.message)}</p></div>`:'';
    $('nextResult').innerHTML=(n.dayFinished?`<h3 class="${back?.late?'bad':''}">${esc(n.tip)}</h3>${back?leg(back.leg):''}`:
      `<p>${esc(n.currentLabel)}에서 이동 · ${esc(n.eta)} 도착 예상</p>
       <h2>${esc(n.next.name)}</h2>${leg(n.leg)}
       <p class="notice">${esc(n.tip)}</p>
       ${preview?'':'<div class="actions"><button id="done" class="primary">방문 완료</button><button id="skip" class="outline">건너뛰기</button></div>'}
       <table><thead><tr><th>장소</th><th>예정</th><th>다시 계산</th></tr></thead><tbody>
       ${n.remaining.map(r=>`<tr><td>${esc(r.name)}</td><td>${esc(r.plannedStart)}</td><td>${esc(r.newStart)}–${esc(r.newEnd)}
        ${r.status==='OK'?'':`<p class="bad">${esc(r.status)}</p>`}</td></tr>`).join('')}</tbody></table>${backHtml}`) +
       (preview?'<p class="hint">미리 보기 중에는 방문 기록이 바뀌지 않아요. 실제 방문을 기록하려면 미리 보기를 해제하세요.</p>':
        '<div class="actions"><button id="resetDay" class="plain">이날 방문 기록 초기화</button></div>');
    if(preview) return;
    const mark=skipped=>run('남은 시간을 계산하고 있어요',async()=>{
      const result=await api(base()+'/stops/'+encodeURIComponent(n.next.placeId)+'/done','POST',
        {...guideClock(),skipped,...(skipped?pos:null)});
      if(!skipped){pos=null;$('gps').textContent='현재 위치 사용';}
      show(result);
    });
    if(!n.dayFinished){
      $('done').onclick=()=>mark(false);
      $('skip').onclick=()=>mark(true);
    }
    $('resetDay').onclick=()=>{
      if(confirm('선택한 날짜의 방문 기록을 초기화할까요?')) run('방문 기록을 초기화하고 있어요',async()=>{
        await api(base()+'/progress','DELETE'); await go();
      });
    };
  };
  const go=async()=>show(await api(base()+'/next?'+new URLSearchParams({...guideClock(),...pos})));
  $('go').onclick=()=>{if($('now').reportValidity())run('남은 시간을 계산하고 있어요',go);};
}

// 지도 모듈은 요청 시에만 로드한다. 지도 로딩 실패도 예약과 일정 생성을 막지 않는다.
function drawPin(custom=false){
  const lat=$(custom?'placeLat':'lat'), lon=$(custom?'placeLon':'lon');
  const active=()=>custom?$('custom').open:!$('picker').hidden;
  if(!active()) return;
  const chosen=!!(lat.value && lon.value && lat.validity.valid && lon.validity.valid);
  const fallback=custom?trip.lodging:destination;
  tripMaps.render({
    node:$(custom?'placeMap':'pinMap'),note:$(custom?'placeNote':'mapNote'),
    country:custom?trip.destination.countryCode:destination.countryCode,
    center:chosen?{lat:+lat.value,lon:+lon.value}:fallback,chosen,active,
    pick(y,x){
      const coords=$(custom?'placeCoords':'hotelCoords');
      coords.setCustomValidity('');
      coords.value='';
      lat.value=y.toFixed(6);
      lon.value=x.toFixed(6);
      if(!custom) markHotelPin();
      else { unconfirmedOptions=[]; placeAddress=''; $('placeAccuracy').textContent=''; }
      drawPin(custom);
    }
  });
}
// 지도와 약도에 쓰는 출발점·방문지·귀가 지점 목록. 다른 곳에서 귀가하면 경로를 닫지 않는다.
function routeStops(stops) {
  const base=tripBase();
  const list=[{...trip.lodging,name:base.start,badge:base.lodging?'숙':'출'},...stops];
  if(base.end&&stops.length) list.push({...base.end,badge:'끝',finish:true});
  return list;
}
function drawRoute(day) {
  const node=$('routeMap');
  tripMaps.render({
    node,note:node.nextElementSibling,country:trip.destination.countryCode,center:trip.lodging,
    stops:routeStops(day.stops)
  });
}
// 저장된 여행 목록. 지우기는 제공하지 않는다(파일은 사용자가 직접 관리).
async function listTrips(){
  if(!statusInfo.saved) return;
  let list=[];
  try{list=await api('/trips');}catch{return;}
  $('myTrips').hidden=!list.length;
  $('tripCount').textContent=list.length?list.length+'개':'';
  const label={DRAFT:'작성 중',PLANNED:'일정 있음',CONFIRMED:'확정'};
  $('tripList').innerHTML=list.map(t=>`<li><div><b>${esc(t.city)}</b> ${esc(t.startDate)}–${esc(t.endDate)}
      <span class="hint">${esc(t.lodgingName||'숙소 미정')} · 후보 ${t.candidates}곳 · ${label[t.status]||''}</span></div>
    <div class="tripActions"><button class="outline" data-open="${esc(t.id)}">열기</button>
      <button class="plain" data-copy="${esc(t.id)}">복사</button>
      <a class="plain" href="/api/trips/${encodeURIComponent(t.id)}/backup.json" download>백업</a></div></li>`).join('');
}
async function openTrip(id){
  trip=await api('/trips/'+encodeURIComponent(id));
  remember(trip.id);
  lastTripId='';
  if(trip.plan && trip.status==='CONFIRMED') await showPlan('summary');
  else if(trip.plan) await showPlan('days');
  else await showPlaces();
}
$('tripList').onclick=e=>{
  const b=e.target.closest('button');
  if(!b) return;
  if(b.dataset.open) run('여행을 여는 중이에요',()=>openTrip(b.dataset.open));
  if(b.dataset.copy) run('여행을 복사하고 있어요',async()=>{
    const copy=await api('/trips/'+encodeURIComponent(b.dataset.copy)+'/copy','POST');
    await listTrips();
    await openTrip(copy.id);
  });
};
$('importTrip').onchange=e=>{
  const file=e.target.files[0];
  e.target.value='';
  if(!file) return;
  if(file.size>5_000_000) return message('백업 파일이 너무 커요.');
  run('백업을 불러오고 있어요',async()=>{
    const text=await file.text();
    const res=await fetch('/api/trips/import',{method:'POST',headers:{'Content-Type':'application/json'},body:text});
    const data=await res.json().catch(()=>null);
    if(!res.ok||!data) throw new Error(data?.error||'백업 파일을 불러오지 못했어요.');
    await openTrip(data.id);
  });
};
async function init() {
  initLocations();
  initPlanner();
  showMapSettings();
  statusInfo=await api('/status');
  $('dataset').textContent=statusInfo.places==='tourapi'?'한국관광공사 TourAPI · 실제 운영시간은 방문 전 확인하세요.':'서울·부산 자동 추천은 예시 데이터예요.';
  $('scan').hidden=$('noteField').hidden=!statusInfo.claude;
  $('mode').textContent=statusInfo.claude?'예약 캡처 인식과 Claude 일정 생성을 선택할 수 있어요.':'글과 영상의 챕터, 상호와 주소를 찾아요. 공개 본문을 읽을 수 없을 때는 글을 붙여넣어 주세요.';
  await listTrips();
  let id;
  try {id=sessionStorage.getItem('planpick.trip');}catch{return;}
  // 저장 응답을 받기 전에 새로고침했으면 그 요청으로 만든 여행을 찾아 연다.
  if(!id) { id=await recoverPending(); if(id) remember(id); }
  if(!id) return;
  try {
    trip=await api('/trips/'+encodeURIComponent(id));
  } catch(e) {
    if(e.status===404) remember(null);
    throw e;
  }
  if(trip.plan && (trip.status==='CONFIRMED'||!resumeEditor())) await showPlan(trip.status==='CONFIRMED'?'summary':'days');
  else await showPlaces();
}
run('여행 정보를 확인하고 있어요',init);
