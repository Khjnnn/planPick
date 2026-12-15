
'use strict';

// 바로 고를 수 있는 도시 중심점. 숙소를 고를 때는 별도 좌표를 받는다.
const presets = [
  ['서울',37.5665,126.978],['부산',35.1796,129.0756],['제주',33.4996,126.5312],
  ['강릉',37.7519,128.8761],['경주',35.8562,129.2247],['전주',35.8242,127.148],
  ['김해',35.2285,128.8894],['여수',34.7604,127.6622],
  ['도쿄',35.6812,139.7671,'JP','Asia/Tokyo'],['오사카',34.6937,135.5023,'JP','Asia/Tokyo'],
  ['후쿠오카',33.59,130.402,'JP','Asia/Tokyo'],['타이베이',25.0478,121.517,'TW','Asia/Taipei'],
  ['방콕',13.7563,100.5018,'TH','Asia/Bangkok'],['다낭',16.0544,108.2022,'VN','Asia/Ho_Chi_Minh'],
  ['파리',48.8566,2.3522,'FR','Europe/Paris'],['뉴욕',40.7128,-74.006,'US','America/New_York']
].map(([name,lat,lon,countryCode='KR',timezone='Asia/Seoul'])=>({name,lat,lon,countryCode,timezone}));
const modes = {
  FLIGHT:['항공',90,150,'공항'], TRAIN:['기차',30,40,'기차역'], BUS:['버스',20,30,'터미널'],
  CAR:['자동차',0,0,'주차장'], SHIP:['선박',60,90,'항구'], OTHER:['기타',0,0,'장소']
};
const countryName = new Intl.DisplayNames(['ko'],{type:'region'});
const region = ()=> $('reservations').elements.region.value;
const city = ()=> destination.name;
const areas = ()=> Object.hasOwn(AREAS,city()) && destination.countryCode==='KR' ? AREAS[city()] : {};
let destination=presets[0], hotelAddress='', resolving=null, hotelPointName=null;
// 당일치기는 숙소 없이 도착역·공항이나 직접 고른 위치에서 시작할 수 있고, 다른 역에서 귀가할 수 있다.
let endPoint=null;
// 화면에 마지막으로 반영한 기준점 종류. 날짜를 바꿔 종류가 달라지면 이전 위치를 숙소로 넘기지 않는다.
let shownBase='LODGING';
const baseNames={LODGING:'숙소',STATION:'도착역·공항',PLACE:'출발 위치'};
const sameDayForm=()=>!!val('arrivalDate') && val('arrivalDate')===val('departureDate');
const formBase=()=>sameDayForm()?$('reservations').elements.baseKind.value:'LODGING';
// 저장된 여행의 기준점. 예전 파일에는 kind가 없으므로 숙소로 본다.
function tripBase(t=trip){
  const kind=t?.lodging?.kind||'LODGING', lodging=kind==='LODGING', end=t?.lodging?.end||null;
  const start=t?.lodging?.name||baseNames[kind];
  return {kind,lodging,start,end,icon:lodging?'bed':'pin',
    out:start+' 출발',
    back:end?end.name+' 도착':lodging?start+' 복귀':start+' 도착',
    returnPoint:end||t?.lodging};
}
function setEndPoint(p,name='') {
  endPoint=p?{name:(name||p.name||'귀가 지점').slice(0,100),lat:+p.lat,lon:+p.lon}:null;
  $('endResults').replaceChildren();
  if(endPoint) $('endName').value=endPoint.name;
  $('endChosen').textContent=endPoint?`${endPoint.name} · ${endPoint.lat.toFixed(5)}, ${endPoint.lon.toFixed(5)}`
    +(p.approximate?' · 대략적인 위치예요. 다시 검색해 정확한 지점을 골라 주세요.':''):'';
  $('clearEnd').hidden=!endPoint;
  if(endPoint) $('endBox').open=true;
  preview();
}
function searchEnd() {
  const q=val('endName');
  if(!q) return $('endName').focus();
  const point=readPoint(q);
  if(point) return setEndPoint(point,'귀가 지점');
  run('귀가 지점을 찾고 있어요',async()=>{
    try {
      const list=await findLocations(q,'place',destination.countryCode,destination);
      showMatches('endResults',list,p=>setEndPoint(p,p.approximate?q:p.name),'검색 결과가 없어요. 역 이름을 다시 입력하거나 좌표를 붙여 넣어 주세요.',destination);
    } catch(e) { $('endResults').textContent=e.message; }
  });
}
// 날짜와 기준점 선택에 맞춰 숙소 칸의 이름, 체크인 칸, 귀가 지점 칸을 바꾼다.
function syncBase() {
  const day=sameDayForm(), kind=formBase(), lodging=kind==='LODGING';
  if(kind!==shownBase) {
    const before=shownBase;
    shownBase=kind;
    // 역이나 출발 위치를 숙소로, 숙소를 역으로 그대로 쓰면 없는 숙소 예약이나 엉뚱한 출발점이 생긴다.
    clearHotel();
    $('hotel').value=kind==='STATION'?val('arrivalStation'):'';
    showAddress(lodging?`${baseNames[before]} 정보는 숙소로 쓰지 않아요. 1박 이상이라 묵을 숙소를 입력해 주세요.`
      :'출발할 곳을 검색하거나 지도에서 눌러 주세요.');
  }
  $('baseChoice').hidden=!day;
  $('endBox').hidden=!day;
  if(!day && endPoint) { endPoint=null; $('endName').value=''; $('endChosen').textContent=''; $('clearEnd').hidden=true; }
  $('baseLegend').textContent=lodging?'숙소':kind==='STATION'?'출발하는 역·공항':'출발 위치';
  const legendIcon=$('baseLegend').previousElementSibling;
  const iconName=lodging?'bed':'pin';
  if(legendIcon && legendIcon.dataset.icon!==iconName) { legendIcon.dataset.icon=iconName; legendIcon.innerHTML=icon(iconName,22); }
  const label=lodging?'숙소 이름 또는 주소':kind==='STATION'?'도착역·공항 이름':'출발할 장소 이름 또는 주소';
  $('hotel').placeholder=label;
  $('hotel').setAttribute('aria-label',label);
  $('findHotel').textContent=lodging?'숙소 검색':'위치 검색';
  $('area').hidden=!lodging || !Object.keys(areas()).length;
  $('baseHint').hidden=lodging;
  $('baseHint').textContent=lodging?'':'숙소 예약은 만들지 않아요. 이름만으로는 위치가 모호하니 검색 결과나 지도에서 정확한 지점을 골라 주세요.';
  for(const id of ['checkIn','checkOut']) {
    $(id).disabled=!lodging;
    if(!lodging) $(id).value='';
  }
  $('stayHint').textContent=lodging?'숙소에 짐을 맡길 수 있다고 가정해요. 체크인·아웃 시각은 방문 일정을 제한하지 않아요.'
    :'숙소 없이 다니는 당일치기라 체크인·체크아웃은 쓰지 않아요.';
}
function changeBase() {
  const kind=formBase();
  // 기준점 종류가 바뀌면 이전 좌표는 다른 곳의 위치이므로 지우고 다시 고르게 한다.
  clearHotel();
  $('hotel').value=kind==='STATION'?val('arrivalStation'):'';
  shownBase=kind;
  syncBase();
  if(kind!=='LODGING') {
    $('area').value='pin';
    setPicker();
    showAddress(kind==='STATION'&&val('hotel')?'위치 검색을 눌러 정확한 역·공항 지점을 골라 주세요.':'출발할 곳을 검색하거나 지도에서 눌러 주세요.');
  }
  refreshLinks();
}
function localNow(zone) {
  const parts = new Intl.DateTimeFormat('sv-SE',{timeZone:zone,year:'numeric',month:'2-digit',day:'2-digit',
    hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).formatToParts();
  const t=Object.fromEntries(parts.map(p=>[p.type,p.value]));
  return `${t.year}-${t.month}-${t.day}T${t.hour}:${t.minute}`;
}
let mapConfigRequest, mapsOffline=false;
function getMapConfig(){
  if(!mapConfigRequest) mapConfigRequest=api('/maps/config').then(c=>{
    // 오프라인 실행이면 지도 SDK·타일·주소 검색 스크립트를 하나도 요청하지 않는다.
    mapsOffline=!!c.offline;
    if(mapsOffline) $('postcode').hidden=true;
    return c;
  }).catch(error=>{
    mapConfigRequest=null;
    throw error;
  });
  return mapConfigRequest;
}
async function showMapSettings(){
  const box=$('providerStatus');
  try{
    const c=await getMapConfig();
    if(c.offline) {
      box.textContent='오프라인 모드 · 지도, 위치 검색, 날씨, 링크 읽기를 쓰지 않아요.\n위치는 좌표를 직접 입력하고, SNS 내용은 붙여넣어 주세요.';
      return;
    }
    const domestic=[c.kakaoJsKey?'카카오맵':'OpenStreetMap',c.kakaoSearch?'카카오 로컬':'공개 검색'];
    const world=[c.googleJsKey?'Google 지도':'OpenStreetMap',c.googleSearch?'Google Places':'공개 검색'];
    box.textContent='국내 · '+domestic.join(' / ')+'\n해외 · '+world.join(' / ');
    if(c.googleJsKey&&!c.googleSearch) box.textContent+='\n해외 장소 검색에는 별도의 서버 키도 필요해요.';
  }catch{
    box.textContent='지도 설정을 읽지 못했어요. 잠시 후 새로고침해 주세요.';
  }
}
function mapsURL(where,country=trip?.destination.countryCode||destination.countryCode) {
  if(country==='KR'){
    if(/^-?[\d.]+,-?[\d.]+$/.test(where)) return 'https://map.kakao.com/link/map/방문지,'+where;
    return 'https://map.kakao.com/link/search/'+encodeURIComponent(where);
  }
  return 'https://www.google.com/maps/search/?api=1&query='+encodeURIComponent(where);
}
function isStreetAddress(q){
  return /(?:〒\s*\d|\d+\s*(?:丁目|ch[oō]me)|\d+-\d+-\d+|\d+\s+.+\s+(?:st|street|road|rd|ave|avenue|blvd|boulevard|ln|lane|drive|dr)\b)/i.test(q);
}
function readPoint(raw) {
  try { raw=decodeURIComponent(raw.trim()); } catch { return null; }
  // Google 지도에서 !3d/!4d는 선택한 장소, @는 화면 중심이다.
  const found=raw.match(/!3d(-?[\d.]+)!4d(-?[\d.]+)/)
      ||raw.match(/(?:^|[?&](?:q|query|ll)=|\/place\/)(-?[\d.]+),[\s+]*(-?[\d.]+)(?:$|[&/?#])/)
      ||raw.match(/@(-?[\d.]+),(-?[\d.]+)/);
  if(!found) return null;
  const lat=Number(found[1]), lon=Number(found[2]);
  return Math.abs(lat)<=90 && Math.abs(lon)<=180?{lat,lon,approximate:found[0].startsWith('@')}:null;
}
function distanceTo(a,b) {
  const rad=Math.PI/180;
  const h=Math.sin((a.lat-b.lat)*rad/2)**2+Math.cos(a.lat*rad)*Math.cos(b.lat*rad)*Math.sin((a.lon-b.lon)*rad/2)**2;
  return 12742.0176*Math.asin(Math.sqrt(Math.min(h,1)));
}
function checkDistance(a,b,origin) {
  const km=distanceTo(a,b);
  if(km<=100) return false;
  return confirm(`${origin}에서 약 ${Math.round(km)}km 떨어진 곳이에요. 이 위치를 그대로 사용할까요?`) ? true : null;
}
async function findLocations(q,kind,country,center) {
  if(country!=='KR'&&kind==='place'&&isStreetAddress(q)) kind='address';
  const params=new URLSearchParams({q,kind,country});
  if(center) {
    params.set('lat',center.lat.toFixed(3));
    params.set('lon',center.lon.toFixed(3));
  }
  return api('/geo/search?'+params);
}
function showMatches(id,items,choose,empty,center) {
  const box=$(id);
  box.replaceChildren();
  if(!items.length) { box.textContent=empty; return; }
  items.forEach(p=>{
    const row=document.createElement('div'), b=document.createElement('button');
    b.type='button';
    const distance=center && p.source!=='Wikipedia'?' · '+distanceTo(center,p).toFixed(1)+' km':'';
    b.innerHTML=`<strong>${esc(p.name)}</strong><small>${esc(p.address)}${distance} · ${esc(p.source)}</small>`;
    b.onclick=()=>choose(p);
    row.append(b);
    if(p.url) row.insertAdjacentHTML('beforeend',link(p.url,'출처 ↗'));
    box.append(row);
  });
}
function clearEnd() {
  $('endName').value='';
  setEndPoint(null);
}
function clearHotel() {
  hotelPointName=null;
  hotelAddress='';
  for(const id of ['lat','lon','hotelCoords']) $(id).value='';
  $('hotelResults').replaceChildren();
  $('chosenAddress').textContent='';
  setAreas();
}
function selectCity(place) {
  const changed=city()!==place.name || destination.countryCode!==place.countryCode
    || destination.lat!==place.lat || destination.lon!==place.lon;
  destination={...place};
  const domestic=place.countryCode==='KR';
  $('reservations').elements.region.value=domestic?'KR':'WORLD';
  $('citySearch').value=place.name;
  $('cityResults').replaceChildren();
  $('shortcuts').replaceChildren();
  for(const p of presets.filter(x=>(x.countryCode==='KR')===domestic)) {
    const b=document.createElement('button');
    b.type='button';
    b.textContent=p.name;
    b.setAttribute('aria-pressed',String(city()===p.name && destination.countryCode===p.countryCode));
    b.onclick=()=>selectCity(p);
    $('shortcuts').append(b);
  }
  if(domestic) destination.timezone='Asia/Seoul';
  if(destination.timezone && ![...$('timezone').options].some(o=>o.value===destination.timezone))
    $('timezone').add(new Option(destination.timezone,destination.timezone));
  $('timezone').value=destination.timezone||'';
  $('zoneField').hidden=!!destination.timezone;
  $('timezone').required=!destination.timezone;
  $('localZone').textContent=`${countryName.of(place.countryCode)} · ${place.name} · ${destination.timezone||'시간대를 선택해 주세요.'}`;
  $('postcode').hidden=!domestic||mapsOffline;
  $('googleHotel').hidden=domestic;
  if(changed) {
    $('arrivalStation').value=$('departureStation').value='';
    $('hotel').value='';
    clearHotel();
    clearEnd();
  } else setAreas(val('area'));
  refreshLinks();
  preview();
}
function refreshLinks() {
  $('googleHotel').href=mapsURL([city(),val('hotel')].join(' '),destination.countryCode);
  $('googlePlace').textContent=(trip?.destination.countryCode||destination.countryCode)==='KR'?'카카오맵에서 찾기 ↗':'Google 지도에서 찾기 ↗';
  $('googlePlace').href=mapsURL([trip?.request.city||city(),val('query')].join(' '));
}
function searchCity() {
  const q=val('citySearch');
  if(!q) return $('citySearch').focus();
  const fixed=presets.find(x=>x.name===q && (region()==='KR')===(x.countryCode==='KR'));
  if(fixed) return selectCity(fixed);
  run('도시와 현지 시간대를 찾고 있어요',async()=>{
    const box=$('cityResults');
    try{
      const items=await findLocations(q,'city',region());
      showMatches('cityResults',items,selectCity,'도시가 없어요. 영문 이름 또는 가까운 도시로 검색해 주세요.');
    }catch(e){box.textContent=e.message;}
    box.scrollIntoView({block:'nearest'});
  });
}
function showAddress(text='') {
  const point=val('lat')&&val('lon');
  $('chosenAddress').textContent=text || (point && val('area')==='pin' ?
    `${hotelAddress || '지도에서 지정한 위치'} · ${(+val('lat')).toFixed(5)}, ${(+val('lon')).toFixed(5)}`:'');
}
// 직접 선택한 좌표는 이전 검색 결과와 독립적이다. 빈 이름은 처음 한 번 입력할 수 있다.
function markHotelPin(){
  hotelPointName=val('hotel').trim();
  hotelAddress='';
  $('hotelResults').replaceChildren();
  $('hotelCoords').setCustomValidity('');
  showAddress();
}
function setHotelPoint(p,address='') {
  // 좌표만 넣은 지점은 이름이 비어 있다. 처음 붙이는 이름은 그 좌표의 이름으로 본다.
  hotelPointName=val('hotel').trim();
  $('lat').value=p.lat;
  $('lon').value=p.lon;
  hotelAddress=address.slice(0,300);
  $('area').value='pin';
  $('hotelResults').replaceChildren();
  $('hotelCoords').setCustomValidity('');
  setPicker();
  showAddress(p.approximate?`${address} · 대략적인 위치예요. 건물을 확인하고 핀을 조정하세요.`:'');
}
function searchHotel(address='') {
  const q=address||val('hotel');
  if(val('citySearch')!==city()) return searchCity();
  if(!q) return $('hotel').focus();
  const point=readPoint(q);
  if(point) {
    $('hotel').value='';
    setHotelPoint(point);
    return $('hotel').focus();
  }
  if(/^https?:/i.test(q)) return showAddress('링크에 좌표가 없어요. Google 지도에서 위도와 경도를 복사해 주세요.');
  run('숙소 위치를 찾고 있어요',async()=>{
    try {
      const list=await findLocations(q,address?'address':'place',destination.countryCode,destination);
      const apply=p=>{
        if(!address&&!p.approximate) $('hotel').value=p.name.slice(0,100);
        setHotelPoint(p,address|| (p.approximate?q:p.address));
        refreshLinks();
      };
      if(address && list.length===1) return apply(list[0]);
      if(!list.length) {$('area').value='pin';setPicker();}
      showMatches('hotelResults',list,apply,'검색 결과가 없어요. 주소를 다시 검색하거나 지도에서 위치를 지정하세요.',destination);
    } catch(e) {
      $('hotelResults').textContent=e.message;
      $('area').value='pin';
      setPicker();
    }
  });
}
function loadPostcode() {
  if(window.kakao?.Postcode) return Promise.resolve();
  return new Promise((resolve,reject)=>{
    const s=document.createElement('script');
    s.src='https://t1.kakaocdn.net/mapjsapi/bundle/postcode/prod/postcode.v2.js';
    const timer=setTimeout(reject,9000);
    s.onload=()=>{clearTimeout(timer);resolve();};
    s.onerror=()=>{clearTimeout(timer);reject();};
    document.head.append(s);
  });
}
async function openPostcode() {
  if(mapsOffline) return;
  const dialog=$('addressDialog'), frame=$('addressFrame');
  dialog.showModal();
  frame.textContent='카카오 주소 검색을 불러오고 있어요.';
  try {
    await loadPostcode();
    if(!dialog.open) return;
    frame.replaceChildren();
    new kakao.Postcode({width:'100%',height:'100%',oncomplete(data){
      const address=data.roadAddress||data.address;
      dialog.close();
      if(!val('hotel')) $('hotel').value=(data.buildingName||address).slice(0,100);
      clearHotel();
      hotelAddress=address;
      showAddress(address+' · 지도에서 숙소 위치를 확인하세요.');
      searchHotel(address);
    }}).embed(frame);
  } catch {
    frame.textContent='주소 검색을 열지 못했어요. 닫은 뒤 숙소 검색에 도로명 주소를 입력해 주세요.';
  }
}
function applyCoordinates(custom) {
  const id=custom?'placeCoords':'hotelCoords', p=readPoint(val(id));
  if(!p) {
    $(id).setCustomValidity('좌표가 포함된 URL 또는 위도, 경도 순서로 입력해 주세요. 예시 35.68, 139.76');
    return $(id).reportValidity();
  }
  if(custom) setPlacePoint(p);
  else setHotelPoint(p);
  $(id).value='';
}
function initLocations() {
  for(const id of ['arrivalMode','departureMode']) {
    for(const [k,[label]] of Object.entries(modes)) $(id).add(new Option(label,k));
  }
  $('timezone').add(new Option('시간대 선택',''));
  for(const zone of Intl.supportedValuesOf('timeZone')) $('timezone').add(new Option(zone,zone));
  $('timezone').onchange=()=>{destination.timezone=val('timezone');preview();};
  selectCity(presets[0]);
  $('findCity').onclick=searchCity;
  $('findHotel').onclick=()=>searchHotel();
  $('findEnd').onclick=searchEnd;
  $('clearEnd').onclick=clearEnd;
  for(const r of $('reservations').elements.baseKind) r.onchange=changeBase;
  $('postcode').onclick=openPostcode;
  $('refineButton').onclick=findCandidatePoint;
  $('useHotelCoords').onclick=()=>applyCoordinates(false);
  $('usePlaceCoords').onclick=()=>applyCoordinates(true);
  for(const [id,button] of Object.entries({citySearch:'findCity',hotel:'findHotel',endName:'findEnd',hotelCoords:'useHotelCoords',placeCoords:'usePlaceCoords',refineQuery:'refineButton'})){
    $(id).onkeydown=e=>{
      if(e.key==='Enter'&&!e.isComposing){e.preventDefault();$(button).click();}
    };
    $(id).oninput=()=>$(id).setCustomValidity('');
  }
  $('citySearch').oninput=()=>{
    $('cityResults').replaceChildren();
    $('localZone').textContent=val('citySearch')!==city()?'도시를 검색한 뒤 결과를 선택하세요.':`${city()} · ${destination.timezone}`;
  };
  $('hotel').oninput=()=>{
    refreshLinks();
    $('hotelResults').replaceChildren();
    if(formBase()!=='LODGING' && val('lat') && hotelPointName==='') {
      showAddress('입력한 좌표에 이름을 붙였어요. 다른 장소라면 위치를 다시 검색해 주세요.');
    } else if(formBase()!=='LODGING' && val('lat') && val('hotel').trim()!==hotelPointName) {
      // 숙소가 아닌 출발점은 이름이 다른 곳으로 바뀌면 위치를 다시 확인받는다.
      for(const id of ['lat','lon']) $(id).value='';
      hotelAddress='';
      showAddress('이름이 바뀌었어요. 위치 검색으로 정확한 지점을 다시 골라 주세요.');
    } else if(hotelAddress&&val('area')==='pin') showAddress('숙소명이 바뀌었어요. 기존 위치를 유지하려면 그대로 저장하고, 다른 숙소라면 다시 검색하세요.');
  };
  $('hotel').onchange=()=>{
    // 입력을 마치면 그 이름을 좌표의 이름으로 확정한다. 이후 다른 이름으로 바꾸면 위치를 다시 고른다.
    if(hotelPointName===''&&val('lat')) hotelPointName=val('hotel').trim();
  };
  $('endName').oninput=()=>{
    $('endName').setCustomValidity('');
    if(endPoint && val('endName')!==endPoint.name) {
      endPoint=null;
      $('clearEnd').hidden=true;
      $('endChosen').textContent='이름이 바뀌었어요. 위치 검색으로 정확한 귀가 지점을 골라 주세요.';
    }
  };
  $('query').oninput=refreshLinks;
}

let placeAddress='', mapSearch=null, unconfirmedOptions=[];
function syncPinAction(){
  const action=resolving?.placeId?'이 위치로 확인':manualMode?`${editDay}일차에 넣기`:'꼭 갈 곳에 추가';
  $('manualForm').querySelector('button.primary').textContent=action;
  $('quickConfirm').textContent=action;
  $('custom').querySelector('summary').textContent=resolving?.placeId?'위치 확인 및 수정':resolving?'후보 위치 선택':'지도에서 장소 추가';
  $('cancelResolve').textContent=resolving?.placeId?'수정 취소':'후보 연결 취소';
}
function setPlacePoint(p) {
  unconfirmedOptions=[];
  placeAddress=p.source==='Wikipedia'?'':p.approximate||p.source?.startsWith('Geolonia')?locationAddress(resolving,p):p.address||'';
  $('placeLat').value=p.lat;
  $('placeLon').value=p.lon;
  $('placeCoords').setCustomValidity('');
  $('placeAccuracy').textContent=!p.approximate?'':p.source?.includes('소상공인')?
    '상호가 비슷한 곳이에요. 지점명과 주소를 확인한 뒤 추가하세요.':'도로 또는 지도 중심의 좌표예요. 건물 위치를 확인하고 핀을 조정하세요.';
  drawPin(true);
}
function resetManual() {
  resolving=null;
  unconfirmedOptions=[];
  placeAddress='';
  $('manualForm').reset();
  $('stay').disabled=false;
  $('quickConfirm').hidden=true;
  $('placeCoords').setCustomValidity('');
  $('resolveMatches').replaceChildren();
  $('refine').hidden=$('resolveLabel').hidden=true;
  $('placeAccuracy').textContent='';
  $('custom').open=false;
  syncPinAction();
}
function startManual(name,point=null,candidate=null) {
  resetManual();
  resolving=candidate;
  $('placeName').value=name.slice(0,100);
  $('custom').open=true;
  if(candidate){
    $('refine').hidden=$('resolveLabel').hidden=false;
    $('resolveLabel').querySelector('p').textContent=`${candidate.name} · ${candidate.areaHint||(!candidate.placeId&&candidate.quote)||'후보 위치 지정'}`;
    $('category').value=Object.hasOwn(category,candidate.category)?candidate.category:'ATTRACTION';
    $('indoor').checked=['FOOD','CAFE','CULTURE','SHOPPING','HOTEL'].includes(candidate.category);
  }
  const current=candidate&&inDraft(candidate.placeId);
  if(candidate?.minutes) $('stay').value=current?.minutes||candidate.minutes;
  $('stay').disabled=!!current;
  syncPinAction();
  if(point) setPlacePoint(point);
  else drawPin(true);
  $('custom').scrollIntoView({block:'start'});
}
function displayPlaceMatches(items,nearby=false,q='') {
  mapSearch={items,nearby,q};
  renderMapResults();
}
function renderMapResults(){
  if(!mapSearch) return;
  const {items,nearby,q}=mapSearch;
  const box=$('worldResults'), top=box.scrollTop;
  box.replaceChildren();
  if(!items.length){
    box.textContent=nearby?'가까운 명소를 찾지 못했어요. 명소 이름을 입력하거나 지도에서 지정하세요.':
      '지도 검색 결과가 없어요. 다른 표기나 주소로 검색하거나 직접 추가하세요.';
    return;
  }
  items.forEach((point,i)=>{
    const row=document.createElement('div');
    const suggested=!nearby&&items.length>1&&i===0;
    const review=suggested||point.approximate;
    const saved=trip.candidates.find(c=>c.lat===point.lat&&c.lon===point.lon&&c.name===point.name.trim().slice(0,100));
    const on=saved&&(manualMode?inDraft(saved.placeId):saved.selected);
    const needsReview=saved?trip.locations[saved.id]?.status==='CHECK':review;
    const label=manualMode?(on?`✓ ${on.dayNo}일차에 담김`:`＋ ${editDay}일차에 넣기`):'지도에서 선택';
    const distance=point.source==='Wikipedia'?'':' · '+distanceLabel(distanceTo(trip.lodging,point));
    row.className='mapResult'+(suggested?' recommended':'');
    row.innerHTML=`<button type="button" class="quickPlace" aria-pressed="${!!on}">
      <strong>${esc(point.name)}</strong>
      ${needsReview?`<span class="review">${suggested&&!saved?'자동 선택 · ':''}확인 필요</span>`:''}
      <small>${esc(point.address)}${distance} · ${esc(point.source)}</small>
      <b>${label}</b></button>
      <div>${manualMode?`<button class="link mapAdjust" type="button">지도·정보</button>`:''}
      ${resolving?`<button class="link mapReplace" type="button">‘${esc(resolving.name)}’ 위치를 여기로 바꾸기</button>`:''}
      ${point.url?link(point.url,'출처 ↗'):''}</div>`;
    // 위쪽 검색 결과는 언제나 새 장소다. 편집 중인 후보를 바꾸는 일은 아래 '위치를 여기로 바꾸기'에서만 한다.
    const details=()=>{
      const candidate=saved;
      startManual(pointName(candidate,point),point,candidate);
      if(candidate) {
        $('refineQuery').value=q||candidate.name;
        $('resolveMatches').textContent=point.address;
      } else {
        $('category').value=guessCategory(point);
        $('indoor').checked=['FOOD','CAFE','CULTURE','SHOPPING'].includes(val('category'));
      }
    };
    row.querySelector('.quickPlace').onclick=()=>{
      if(!manualMode) return details();
      if(saved) return addCandidate(saved);
      saveMapResult(point,review,items,true);
    };
    if(manualMode) row.querySelector('.mapAdjust').onclick=details;
    const replace=row.querySelector('.mapReplace');
    if(replace) replace.onclick=()=>{
      const c=resolving;
      if(c.placeId&&!confirm(`‘${c.name}’의 위치를 ‘${point.name}’(으)로 바꿀까요? 새 장소를 넣으려면 취소하고 위쪽 버튼을 누르세요.`)) return;
      saveMapResult(point,review,items);
    };
    box.append(row);
  });
  box.scrollTop=top;
}
function guessCategory(p){
  if(Object.hasOwn(category,p.category)) return p.category;
  const n=p.name.toLowerCase();
  if(/카페|커피|베이커리|다방|coffee|caf[eé]|bakery/.test(n)) return 'CAFE';
  if(/식당|국밥|김밥|횟집|갈비|밀면|떡볶이|주꾸미|쭈꾸미|국수|고기|피자|레스토랑|restaurant|kitchen|bistro/.test(n)) return 'FOOD';
  if(/공원|해수욕장|산책로|수목원|폭포|beach|park\b/.test(n)) return 'NATURE';
  if(/박물관|미술관|전시관|museum|gallery/.test(n)) return 'CULTURE';
  if(/시장|백화점|아울렛|market|mall/.test(n)) return 'SHOPPING';
  return 'ATTRACTION';
}
function pointName(c,p){
  const name=p.name.trim().slice(0,100);
  // 도로명 검색 결과가 링크에서 읽은 상호를 덮어쓰지 않게 한다.
  if(!c||name===c.name) return name;
  if(!c.sources.length || p.source?.includes('소상공인')) return name.includes('도로 위치')?c.name:name;
  const compact=s=>s.replace(/\s+/g,'').toLowerCase();
  return !name.includes('도로 위치')&&compact(name).includes(compact(c.name))?name:c.name;
}
// 링크에서 뽑힌 같은 이름의 후보가 아직 위치 없이 남아 있으면, 지도 검색으로 고른 위치를 그 후보에 붙인다.
// 따로 새 장소를 만들면 후보 목록과 일정이 서로 다른 항목을 가리키게 된다.
function sameNameCandidate(p){
  const compact=s=>(s||'').replace(/[\s·()\[\]\-_.,]/g,'').toLowerCase();
  const name=compact(p.name);
  if(name.length<2) return null;
  const open=trip.candidates.filter(c=>!c.placeId&&c.sources?.length&&compact(c.name)===name);
  return open.length===1?open[0]:null;
}
function saveMapResult(p,needsReview,choices=[],asNew=false){
  const c=asNew?sameNameCandidate(p):resolving||sameNameCandidate(p), form=!asNew&&!!resolving;
  const type=form?val('category'):Object.hasOwn(category,c?.category)?c.category:guessCategory(p);
  savePin({name:pointName(c,p),category:type,lat:p.lat,lon:p.lon,
    address:(p.source==='Wikipedia'?'':locationAddress(c,p)).slice(0,300),
    indoor:form?$('indoor').checked:['FOOD','CAFE','CULTURE','SHOPPING'].includes(type),
    minutes:form?($('stay').disabled?c.minutes:+val('stay')):c?.minutes||p.stayMinutes||60,candidateId:c?.id,editLocation:!!c?.placeId,
    needsReview:!c?.placeId&&needsReview},choices);
}
function nearbyPlaces() {
  ++searchSeq;
  message('','searchHint');
  run('숙소 주변의 명소를 찾고 있어요',async()=>{
    const {lat,lon}=trip.lodging;
    const args=new URLSearchParams({lat:lat.toFixed(3),lon:lon.toFixed(3),country:trip.destination.countryCode});
    const places=await api('/geo/nearby?'+args);
    displayPlaceMatches(places,true);
    $('worldResults').scrollIntoView({block:'nearest'});
  });
}
function locateCandidate(c,branch) {
  const q=!c.placeId&&c.areaHint&&/\d/.test(c.areaHint)?c.areaHint:c.name;
  startManual(c.name,null,c);
  $('refineQuery').value=q;
  const prefetched=trip.locations[c.id];
  const choices=prefetched?.matches||[];
  if(choices.length){
    const current=choices.findIndex(m=>m.lat===c.lat&&m.lon===c.lon);
    showCandidatePoints(c,q,choices,branch===undefined?Math.max(0,current):Number(branch));
  } else if(c.placeId) {
    showCandidatePoints(c,q,[{name:c.name,lat:c.lat,lon:c.lon,address:c.areaHint,source:'저장한 위치'}]);
  } else if(prefetched?.status==='NOT_FOUND') showCandidatePoints(c,q,[]);
  else findCandidatePoint();
}
function showCandidatePoints(c,q,items,initial=0){
  const target=c.areaHint===q?q:trip.request.city+' '+q;
  const box=$('resolveMatches');
  const select=(p,automatic=false)=>{
    const buttons=box.querySelectorAll('button');
    buttons.forEach((b,i)=>b.setAttribute('aria-pressed',String(items[i]===p)));
    $('placeName').value=pointName(c,p);
    setPlacePoint(p);
    if(items.length>1 && !p.name.includes('도로 위치')) placeAddress=p.address||'';
    if(c.placeId && p.lat===c.lat&&p.lon===c.lon) {
      $('placeName').value=c.name;
      placeAddress=c.areaHint||placeAddress;
    }
    if(automatic&&(items.length>1||p.approximate||trip.locations[c.id]?.status==='CHECK')){
      if(!c.placeId) unconfirmedOptions=items;
      $('placeAccuracy').textContent=p.source?.startsWith('Geolonia')&&p.approximate?
        '확인 필요 · 블록 중심의 추정 위치예요. 원문 주소의 건물·층을 확인하고 핀을 조정하세요.':
        `확인 필요 · ${c.placeId?'저장한 위치':'자동 선택한 위치'}의 지점과 주소를 확인하세요.`+(items.length>1?' 다른 결과를 누르면 핀이 바뀝니다.':'');
    }
  };
  showMatches('resolveMatches',items,p=>select(p),'위치를 찾지 못했어요. 주소로 다시 검색하거나 지도에서 지정하세요.',trip.lodging);
  box.insertAdjacentHTML('beforeend',`<p class="hint">${link(mapsURL(target),trip.destination.countryCode==='KR'?'카카오맵 ↗':'Google 지도 ↗')} · 좌표를 붙여넣거나 지도를 눌러도 돼요.</p>`);
  $('quickConfirm').hidden=!items.length;
  if(items.length) {
    const choice=items[initial]||items[0];
    select(choice,true);
    const active=box.querySelector('[aria-pressed=true]');
    if(active) box.scrollTop=active.offsetTop-box.querySelector('button').offsetTop;
  }
  $('custom').scrollIntoView({block:'start'});
}
function findCandidatePoint(){
  const q=val('refineQuery');
  if(!q||!resolving) return;
  const c=resolving, box=$('resolveMatches');
  box.replaceChildren();
  $('quickConfirm').hidden=true;
  if(!c.placeId){
    unconfirmedOptions=[];
    $('placeLat').value=$('placeLon').value='';
    placeAddress='';
    $('placeAccuracy').textContent='';
    drawPin(true);
  }
  run('후보의 위치를 찾고 있어요',async()=>{
    try {
      const items=await findLocations(q,c.areaHint===q?'address':'place',trip.destination.countryCode,trip.lodging);
      if(trip.hasCatalog && statusInfo.places==='tourapi') {
        const more=await api(url('/places?keyword='+encodeURIComponent(q))).catch(()=>[]);
        items.push(...more.map(p=>({...p,source:'한국관광공사'})));
      }
      showCandidatePoints(c,q,items);
    }catch(e){box.textContent=e.message;}
    $('custom').scrollIntoView({block:'start'});
  });
}
