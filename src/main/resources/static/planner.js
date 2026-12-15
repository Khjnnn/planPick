'use strict';

// 자동 일정의 필수 방문지와 직접 편집 중인 일정표는 각각 보관한다.
let manualMode=false, editDay=1, candidateFilter='', lastTripId='', lookupTimer;
const entries=()=>trip.manual?.entries||[];
const draftDay=()=>trip.manual?.plan?.days.find(d=>d.dayNo===editDay);
const inDraft=id=>id && entries().find(e=>e.placeId===id);
const candidateType=c=>/숙박시설/.test(c.reason||'')?'HOTEL':
  Object.hasOwn(category,c.category)?c.category:'ATTRACTION';
const typeNames={FOOD:'식당',CAFE:'카페',ATTRACTION:'관광지',CULTURE:'문화',NATURE:'자연',
  SHOPPING:'쇼핑',NIGHTVIEW:'야경',HOTEL:'숙소'};
const typeIcons={
  FOOD:'M4 3v5a3 3 0 0 0 6 0V3M7 3v18M19 21V3q-5 2-5 10h5',
  CAFE:'M3 9h14v5a6 6 0 0 1-6 6H9a6 6 0 0 1-6-6zM17 10h2a3 3 0 0 1 0 6h-2M7 3v2m4-2v2m4-2v2',
  ATTRACTION:'M3 8h4l2-3h6l2 3h4v12H3zM16 14a4 4 0 1 1-8 0 4 4 0 0 1 8 0',
  NATURE:'M2 20l8-15 5 9 3-5 5 11zM7 11l3 2 3-2',
  CULTURE:'M2 9l10-6 10 6H2Zm0 12h20M5 12v6m5-6v6m4-6v6m5-6v6',
  SHOPPING:'M5 8h14l2 13H3zM8 11V7a4 4 0 0 1 8 0v4',
  NIGHTVIEW:'M20 15A9 9 0 0 1 9 4a9 9 0 1 0 11 11Zm-3-12v6m-3-3h6'
};
function tag(type) {
  const key=Object.hasOwn(typeNames,type)?type:'ATTRACTION';
  return `<span class="tag ${key}">${icon(key==='HOTEL'?'bed':key,15)}${typeNames[key]}</span>`;
}
function sourceLinks(c) {
  return c.sources.map(s=>{
    const time=c.quote?.match(/^[[(]?(\d+(?::\d+){1,2})/)||c.reason.match(/^영상 (\d+(?::\d+){1,2})/);
    if(time && c.sources.length===1 && s.platform==='youtube' && s.url){
      const video=new URL(s.url);
      video.searchParams.set('t',time[1].split(':').reduce((t,v)=>t*60+Number(v),0)+'s');
      return link(video.href,'영상 '+time[1]+' ↗');
    }
    return link(s.url,({instagram:'게시물 ↗',youtube:'영상 ↗'})[s.platform]||'원문 ↗');
  }).join(' ');
}
function sourceNotes(c) {
  const details=[];
  const reason=c.reason.replace(/^영상 [\d:]+(?: · 숙박시설)?$/,'').replace(/^(?:글에 이름이 나옵니다\.|본문에 표시된 장소)$/,'');
  if(c.feature) details.push(`<p class="feature">${esc(c.feature)}</p>`);
  if(reason && !c.feature?.includes(reason) && !c.tip?.includes(reason)) details.push(`<p>${esc(reason)}</p>`);
  if(c.tip) details.push(`<p class="tip"><b>TIP</b>${esc(c.tip)}</p>`);
  if(!details.length && c.quote && !c.placeId && !c.areaHint && !/^[[(]?\d+:/.test(c.quote)) details.push(`<p>${esc(c.quote)}</p>`);
  return details.join('');
}
function localDetails(c,point,address){
  if(!point) return '';
  if(trip.destination.countryCode==='KR'){
    const review=trip.locations[c.id]?.status==='CHECK';
    const label=point.name && point.name!==point.address && point.name!==c.name;
    return review && label ? `<p class="localName">지도 검색명 · ${esc(point.name)}</p>` : '';
  }
  const localName=(c.sources.some(s=>s.mapUrl)||point.source==='Google Maps')&&point.name!==c.name&&point.name!==point.address?point.name:'';
  const localAddress=point.address&&point.address!==address&&(point.source?.startsWith('Geolonia')||point.source==='Google Maps')?point.address:'';
  return (localName?`<p class="localName">${esc(localName)}</p>`:'')
    +(localAddress?`<p class="localAddress">현지 주소 · ${esc(localAddress)}</p>`:'');
}
function locationCredit(point){
  const source=point?.source;
  if(!source || source==='지도 검색') return '';
  return `<div class="sourceCredit">위치 출처 · ${point.url?link(point.url,source):esc(source)}</div>`;
}
function mapReference(c){
  return c.sources.find(s=>s.mapUrl)?.mapUrl||'';
}
function distanceLabel(km) {
  return km<1?Math.round(km*1000)+'m':km.toFixed(1)+'km';
}
// 원문 주소(hint)는 고른 결과가 같은 주소를 덜 자세히 적었을 때만 유지한다(번지·층·호 보존).
// 다른 동네의 주소를 골랐다면 더 짧더라도 새 주소를 쓴다.
const compactAddress=a=>(a||'').normalize('NFKC').replace(/^(대한민국|Republic of Korea|日本)\s*/,'')
  .replace(/\s+/g,' ').trim().toLowerCase();
function sameAddressBase(hint,address){
  const h=compactAddress(hint), a=compactAddress(address);
  if(!a || !h.startsWith(a)) return false;
  // 12와 123, 12-1은 별도 건물이다. 같은 번지 뒤의 건물명·층·호 정보만 이어 쓴다.
  const tail=h.slice(a.length);
  return !tail || /^[ ,·(（]/i.test(tail) && !/^\s*[-−－]\s*\d/.test(tail);
}
function locationAddress(c,point){
  const hint=c?.areaHint||'', address=point?.address||'';
  if(!point) return hint;
  if(!address) return '';
  return /\d/.test(hint)&&sameAddressBase(hint,address)&&hint.length>address.length?hint:address;
}
function addressGroup(address){
  if(!address) return '';
  if(trip.destination.countryCode==='JP'){
    const ward=address.replace(/\s/g,'').match(/^(?:.{2,3}?[都道府県])?(?:([^区市]{1,12}市))?([^区市]{1,10}区)/u);
    if(ward) return [ward[1],ward[2]].filter(Boolean).join(' ');
    const latin=address.match(/(?:^|,\s*)([^,]+ (?:Ward|City|ku|shi))\b/i);
    if(latin) return latin[1];
  }
  const a=address.replace(/^(대한민국|Republic of Korea)\s+/,'').trim().split(/\s+/);
  const district=a.findIndex(x=>/^[가-힣]+(?:구|군|읍|면)$/.test(x));
  return a.slice(0,district>=0?district+1:2).join(' ');
}
// 출발점(숙소·역 등)에서 귀가 지점까지 가는 경로에 한 곳을 더 넣을 때 늘어나는 최소 직선거리.
function insertionCost(point,stops) {
  if(!point) return Infinity;
  let a=trip.lodging, extra=Infinity;
  for(const b of [...stops,tripBase().returnPoint]){
    extra=Math.min(extra,distanceTo(a,point)+distanceTo(point,b)-distanceTo(a,b));
    a=b;
  }
  return Math.max(0,extra);
}
function orderCandidates() {
  const sort=val('sortCandidates');
  const anchors=manualMode?(draftDay()?.stops||[]):selected();
  const origin=sort==='last'&&anchors.length?anchors.at(-1):trip.lodging;
  // 방문지가 없어도 출발점에서 귀가 지점까지 가는 길에 들르는 우회 거리로 정렬한다.
  const route=sort==='route';
  const latest=new Map(trip.sources.map((s,i)=>[s.url,i]));
  const items=trip.candidates.map(c=>{
    const lookup=trip.locations[c.id];
    const best=c.placeId?lookup?.matches.find(m=>distanceTo(m,c)<0.06):lookup?.matches[0];
    const point=c.placeId?c:best;
    const address=locationAddress(c,best);
    return {c,lookup,best,address,area:addressGroup(trip.destination.countryCode==='JP'&&best?.address?best.address:address),type:candidateType(c),
      route, distance:route?insertionCost(point,anchors):point?distanceTo(origin,point):Infinity,
      recent:Math.max(-1,...c.sources.map(s=>latest.get(s.url)??-1))};
  });
  const byDistance=(a,b)=>a.distance-b.distance||b.recent-a.recent;
  if(sort==='recent') items.sort((a,b)=>b.recent-a.recent);
  else if(sort==='address') {
    const groupDistance=new Map();
    for(const i of items) groupDistance.set(i.area,Math.min(i.distance,groupDistance.get(i.area)??Infinity));
    items.sort((a,b)=>Number(!a.area)-Number(!b.area)||groupDistance.get(a.area)-groupDistance.get(b.area)
      ||a.area.localeCompare(b.area,'ko')||byDistance(a,b));
  } else items.sort(byDistance);
  return {items,origin,route};
}
function renderCandidateCard(item) {
  const {c,best,lookup,address,type,distance}=item;
  const id=esc(c.id), on=manualMode?inDraft(c.placeId):c.selected;
  const ready=c.placeId||best;
  const approx=lookup?.status==='CHECK'&&(!c.placeId||c.placeId.startsWith('pin-'));
  const waiting=!c.placeId && lookup?.status==='SEARCHING';
  const branches=approx && lookup.matches.length>1;
  const coords=c.placeId?c:best;
  const reference=mapReference(c);
  const map=coords?mapsURL(`${coords.lat},${coords.lon}`):mapsURL(address||trip.request.city+' '+c.name);
  const action=manualMode?(on?`${on.dayNo}일차에 담김`:`${editDay}일차에 넣기`):(on?'✓ 선택됨':'꼭 갈 곳에 추가');
  const selectedClass=on?' included':'';
  const indicate=approx?'자동 선택 · 확인 필요':'';
  const status=waiting?'위치 검색 중':lookup?.status==='UNAVAILABLE'?'검색 연결 실패':'주소 미확인';
  const confirmLabel='위치 지정';
  const compare=branches?`<details class="branches"><summary>지점별 주소 비교</summary>
    ${lookup.matches.map((m,i)=>`<div><button data-branch="${i}" data-resolve="${id}">
      <b>${esc(m.name)}</b> · ${esc(tripBase().start)}에서 ${distanceLabel(distanceTo(trip.lodging,m))}
      <small>${esc(m.address)}</small><strong>${i?'이 지점 확인하기':'자동 선택한 지점'} →</strong></button>
      ${link(mapsURL(m.lat+','+m.lon),'지도 ↗')}</div>`).join('')}</details>`:'';

  return `<article class="candidate${selectedClass}" data-card="${id}">
    <div class="spread"><div class="typeRow">${tag(type)}
      ${c.stance==='NOT_RECOMMEND'?'<span class="caution">비추천</span>':''}
      ${indicate?`<button class="caution" data-resolve="${id}" aria-label="${esc(c.name)} 위치 확인 필요">${indicate} ›</button>`:''}</div>
      <b class="distance">${coords?(item.route?'추가 ':'')+(approx?'약 ':'')+distanceLabel(distance):status}</b></div>
    <h3>${esc(c.name)}</h3>
    ${address?`<p class="address">${icon('pin',14)}${branches&&best&&best.name!==c.name?esc(best.name)+' · ':''}${esc(address)}</p>`:''}
    ${localDetails(c,best,address)}${sourceNotes(c)}${compare}
    <div class="cardBottom"><div class="cardLinks">${sourceLinks(c)}
      ${reference?link(reference,'원문 지도 ↗'):''}
      ${!reference||c.placeId?link(map,'지도 ↗'):''}
      ${ready&&!approx&&(!c.placeId||c.placeId.startsWith('pin-'))?`<button class="link" data-resolve="${id}">${c.placeId?'위치 수정':'지도·정보'}</button>`:''}</div>
      ${ready?`<button class="${on?'added':'addStop'}" data-add="${id}" aria-label="${esc(c.name)} ${action}" aria-pressed="${!!on}">${on?'':'＋ '}${action}</button>`:
        `<button class="outline" data-resolve="${id}">${confirmLabel}</button>`}
    </div>
    ${locationCredit(best)}
  </article>`;
}
function renderCandidates(){
  const {items,origin,route}=orderCandidates();
  const opened=new Set([...$('candidates').querySelectorAll('.branches[open]')].map(d=>d.closest('[data-card]').dataset.card));
  $('candidateBoard').hidden=!items.length;
  $('candidateTotal').textContent=items.length;
  const counts=new Map();
  items.forEach(i=>counts.set(i.type,(counts.get(i.type)||0)+1));
  if(!counts.has(candidateFilter)) candidateFilter='';
  $('filters').innerHTML=['',...Object.keys(typeNames).filter(t=>counts.has(t))].map(k=>
    `<button data-filter="${k}" aria-pressed="${candidateFilter===k}">${k?tag(k):'전체'} ${k?counts.get(k):items.length}</button>`).join('');
  const shown=items.filter(i=>!candidateFilter||candidateFilter===i.type);
  $('visibleCount').textContent=shown.length;
  const pending=items.filter(i=>i.lookup?.status==='SEARCHING').length;
  const point=origin===trip.lodging?tripBase().start:origin.name;
  const anchorCount=(manualMode?(draftDay()?.stops||[]):selected()).length;
  const basis=route?(anchorCount?(manualMode?`${editDay}일차`:'선택 목록 순서')+' 동선에 들를 때 늘어나는 최소 직선거리 · 순서는 직접 조정':
    `${tripBase().start}에서 ${tripBase().returnPoint===trip.lodging?tripBase().start:tripBase().returnPoint.name||'귀가 지점'}까지 가는 길에 들를 때 늘어나는 직선거리`):
    `${point}에서 직선거리 기준`;
  $('lookupStatus').textContent=basis+(pending?` · ${pending}곳 위치 검색 중`:'');
  let previous='';
  $('candidates').innerHTML=shown.map(item=>{
    let heading='';
    if(val('sortCandidates')==='address' && previous!==(item.area||'주소 미확인')){
      previous=item.area||'주소 미확인';
      heading=`<h3 class="areaTitle">${esc(previous)}</h3>`;
    }
    return heading+renderCandidateCard(item);
  }).join('');
  for(const card of $('candidates').querySelectorAll('[data-card]')){
    const details=card.querySelector('.branches');
    if(details && opened.has(card.dataset.card)) details.open=true;
  }
  queueLocationRefresh();
}
function queueLocationRefresh(){
  clearTimeout(lookupTimer);
  if($('places').hidden || !Object.values(trip.locations).some(l=>l.status==='SEARCHING')) return;
  const target=trip;
  lookupTimer=setTimeout(async()=>{
    if($('places').hidden||trip!==target) return;
    if(busy) return queueLocationRefresh();
    try{
      const data=await api(url('/locations'));
      if(target!==trip || $('places').hidden) return;
      if(!busy && JSON.stringify(data)!==JSON.stringify(trip.locations)){
        const focused=document.activeElement.closest('[data-card]');
        const top=focused?.getBoundingClientRect().top;
        const {branch,resolve}=document.activeElement.dataset;
        const action=branch!==undefined?'[data-branch="'+branch+'"]':document.activeElement.matches('summary')?'.branches summary':resolve?'[data-resolve]':'[data-add]';
        trip.locations=data;
        renderCandidates();
        if(focused){
          const card=document.querySelector(`[data-card="${CSS.escape(focused.dataset.card)}"]`);
          card?.querySelector(action)?.focus({preventScroll:true});
          if(card) window.scrollBy(0,card.getBoundingClientRect().top-top);
        }
        return;
      }
    }catch(e){
      $('lookupStatus').textContent='위치 검색 결과를 다시 불러오는 중이에요.';
      if(e.status===404) return message(e.message);
    }
    queueLocationRefresh();
  },1500);
}

function dayLabel(d) {
  return `${d.dayNo}일차 · ${parseInt(d.date.slice(5,7))}/${+d.date.slice(8,10)}`;
}
function renderModes(){
  $('places').classList.toggle('manual-mode',manualMode);
  $('autoMode').setAttribute('aria-pressed',String(!manualMode));
  $('manualMode').setAttribute('aria-pressed',String(manualMode));
  $('editDays').hidden=!manualMode;
  $('planTools').hidden=manualMode;
  $('jumpSchedule').hidden=!manualMode;
  $('placeGuide').textContent=manualMode?'날짜를 고르고 후보를 넣으세요. 시각을 비우면 이동 시간을 반영해 계산해요.':
    trip.hasCatalog?`꼭 갈 곳을 고르면 ${tripBase().lodging?'숙소':'출발·귀가 지점'}와 교통편에 맞춰 남은 시간을 채워요.`:'방문할 장소를 한 곳 이상 고르면 여행 일정에 맞춰 배치해요.';
  syncPinAction();
  rememberEditor(manualMode);
  if(manualMode){
    const offset=$('editDays').scrollLeft;
    $('editDays').innerHTML=trip.windows.map(d=>`<button data-editday="${d.dayNo}" aria-pressed="${d.dayNo===editDay}">
      ${dayLabel(d)} <span>${d.start?entries().filter(e=>e.dayNo===d.dayNo).length:'이동'}</span></button>`).join('');
    $('editDays').scrollLeft=offset;
    const active=$('editDays').querySelector('[aria-pressed=true]');
    if(active) {
      const box=$('editDays').getBoundingClientRect(), rect=active.getBoundingClientRect();
      if(rect.right>box.right || rect.left<box.left) $('editDays').scrollLeft+=rect.left-box.left-6;
    }
  }
}
function renderDraftStop(e,index,group){
  const i=entries().indexOf(e), day=draftDay(), stop=day?.stops.find(s=>s.placeId===e.placeId);
  const place=stop||trip.candidates.find(c=>c.placeId===e.placeId)||results.find(p=>p.id===e.placeId);
  const leg=index?day?.stops[index-1]?.legToNext:day?.fromLodging;
  const clock=stop?`${stop.start}–${stop.end}`:'시간 확인 필요';
  const name=esc(place?.name||e.placeId);
  return `<li data-entry="${i}">
    ${leg?`<span class="hop">${esc(leg.mode)} 약 ${leg.minutes}분</span>`:''}
    <div class="draftTitle"><span class="number">${index+1}</span>
      <div><strong>${name}</strong>${reviewBadge(e.placeId,true)}<div><time>${clock}</time> · ${e.minutes}분</div></div>
      <button class="plain" aria-label="${name} 위로" data-act="up" ${index===0?'disabled':''}>↑</button>
      <button class="plain" aria-label="${name} 아래로" data-act="down" ${index===group.length-1?'disabled':''}>↓</button>
      <button class="plain" aria-label="${name} 삭제" data-act="remove">×</button>
    </div>
    <details class="changeStop"><summary>날짜 · 시간 조정</summary>
      <form class="timing">
        <label>방문 날짜<select name="dayNo">${trip.windows.map(d=>`<option value="${d.dayNo}" ${d.dayNo===e.dayNo?'selected':''} ${d.start?'':'disabled'}>${dayLabel(d)}</option>`).join('')}</select></label>
        <div class="timePair"><label>시작 시각<input name="start" type="time" value="${esc(e.start?.slice(0,5)||'')}"></label>
          <label>체류 (분)<input name="minutes" type="number" min="15" max="480" value="${e.minutes}" required></label></div>
        <div class="spread"><button class="link" type="button" data-act="unset">시작 시각 자동</button><button class="outline">적용</button></div>
      </form>
    </details></li>`;
}
function renderEditor(){
  const window=trip.windows[editDay-1], day=draftDay();
  const group=entries().filter(e=>e.dayNo===editDay), plan=trip.manual?.plan;
  const invalid=entries().some(e=>!trip.windows[e.dayNo-1]?.start);
  const errors=plan?.errors||[];
  const conflicts=(plan?.warnings||[]).filter(w=>
    ['OUTSIDE_OPENING_HOURS','CLOSED_DAY','BREAK_TIME','AFTER_LAST_ORDER'].includes(w.code));
  const ready=!!plan && !errors.length && !invalid;
  const addSelected=selected().filter(c=>!inDraft(c.placeId));
  const base=tripBase();
  const review=invalid||(!plan && entries().length);
  const sharedPin=group.some((entry,i)=>{
    const place=trip.candidates.find(c=>c.placeId===entry.placeId);
    return place && group.slice(0,i).some(prev=>{
      const other=trip.candidates.find(c=>c.placeId===prev.placeId);
      return other && distanceTo(place,other)<0.005 &&
        [place,other].some(c=>trip.locations[c.id]?.status==='CHECK');
    });
  });
  $('picked').innerHTML=`<div class="spread"><h2>${editDay}일차 일정표</h2><b class="blue">${group.length}곳</b></div>
    <p class="editorDate">${window.date} · ${window.start?window.start+'–'+window.end:'이동만 가능한 날'}</p>
    ${review?`<div class="notice">예약 변경 후 맞지 않는 날짜가 있어요. 날짜를 다시 배정해 주세요.
      <button class="link" data-act="recover">사용 가능한 날짜로 옮기기</button></div>`:''}
    ${sharedPin?'<p class="notice">서로 다른 장소가 같은 위치로 잡혔어요. 같은 건물이 아니라면 확인 필요를 눌러 주소와 핀을 바꿔 주세요.</p>':''}
    <div class="editorStops">
      <div class="stay">${icon(base.icon,17)} ${esc(base.out)}</div>
      <ol>${group.map(renderDraftStop).join('')}</ol>
      ${!group.length&&window.start?'<p class="draftEmpty">이날은 아직 비어 있어요. 후보에서 첫 장소를 넣어 보세요.</p>':''}
      ${day?.toLodging?`<div class="hop">${esc(day.toLodging.mode)} 약 ${day.toLodging.minutes}분</div>`:''}
      <div class="stay">${icon(base.end?'pin':base.icon,17)} ${esc(base.back)}</div>
    </div>
    ${window.start?`<div class="editorTools"><button class="outline" data-jump="${trip.candidates.length?'candidateBoard':'searchBox'}">＋ 후보에서 추가</button>
      ${group.some(e=>e.start)?'<button class="link" data-act="autoTimes">이날 시작 시각 모두 자동 조정</button>':''}
      ${addSelected.length?`<button class="link" data-act="selected">선택한 ${addSelected.length}곳 넣기</button>`:''}</div>`:''}
    ${errors.length?`<div role="alert" class="notice bad">${errors.map(e=>`<p>${esc(e.date)} ${esc(e.message)}</p>`).join('')}</div>`:''}
    ${conflicts.length?`<div class="notice bad" role="alert" id="hoursConflict">
      <strong>방문 시간이 게시물의 영업 정보와 맞지 않아요.</strong>
      ${conflicts.map(w=>`<p>${esc(w.date)} · ${esc(w.message)}</p>`).join('')}
      <p>날짜나 시간을 바꾸거나 매장에 직접 확인해 주세요.</p>
      <label class="choice"><input type="checkbox" id="acknowledgeHours">영업 여부를 따로 확인했어요</label>
    </div>`:''}
    <button id="generate" class="primary" ${ready?'':'disabled'}>일정표 보기 · 총 ${entries().length}곳 ${icon('arrow',17)}</button>
    ${trip.plan?'<button class="outline" id="backToPlan">기존 일정 보기</button>':''}
    ${entries().length?'<button class="plain" data-act="clear">직접 짠 일정 비우기</button>':''}`;
  $('jumpSchedule').textContent=`${editDay}일차 · ${group.length}곳`;
  const confirmHours=$('acknowledgeHours');
  const updateReady=()=>{
    const blocked=!!confirmHours && !confirmHours.checked;
    $('generate').disabled=!ready||blocked;
    $('phoneGenerate').disabled=!ready||blocked;
    $('phoneGenerate').textContent=blocked?'영업시간 확인 필요':errors.length||review?'일정 확인 필요':'일정표 보기';
  };
  if(confirmHours) confirmHours.onchange=updateReady;
  updateReady();
  $('generate').onclick=()=>run('직접 만든 일정을 확인하고 있어요',async()=>{
    trip=await api(url('/manual'),'PUT',{entries:entries(),apply:true});
    dayNo=editDay;
    await showPlan();
  });
  $('phoneGenerate').onclick=()=>$('generate').click();
  if($('backToPlan')) $('backToPlan').onclick=()=>run('기존 일정을 열고 있어요',()=>showPlan());
}
function reviewBadge(placeId,editable=false){
  const c=trip.candidates.find(c=>c.placeId===placeId);
  if(!c?.placeId?.startsWith('pin-') || trip.locations[c.id]?.status!=='CHECK') return '';
  return editable?`<button class="review" data-resolve="${esc(c.id)}" aria-label="${esc(c.name)} 위치 확인 필요">확인 필요 ›</button>`:
    '<span class="review">위치 확인 필요</span>';
}
function rememberEditor(active){
  try{
    if(active) sessionStorage.setItem('planpick.editor',trip.id+'/'+editDay);
    else sessionStorage.removeItem('planpick.editor');
  }catch{}
}
function resumeEditor(){
  try{
    const [id,day]=(sessionStorage.getItem('planpick.editor')||'').split('/');
    return trip.id===id && trip.windows[+day-1]?+day:0;
  }catch{return 0;}
}
function switchMode(manual,day=editDay){
  manualMode=manual;
  editDay=trip.windows[day-1]?day:(trip.windows.find(d=>d.start)?.dayNo||1);
  renderChoices();
}
function openWorkspace(){
  if(lastTripId!==trip.id){
    lastTripId=trip.id;
    const savedDay=resumeEditor();
    manualMode=!!(savedDay||trip.manual);
    editDay=savedDay||trip.windows.find(d=>d.start)?.dayNo||1;
    candidateFilter='';
    $('sortCandidates').value='hotel';
  }
  if(!trip.windows[editDay-1]) editDay=1;
}
function stepFor(place){
  return {dayNo:editDay,placeId:place.placeId||place.id,start:null,minutes:place.stayMinutes||place.minutes||60};
}
async function previewManual(list,day=editDay){
  try{
    trip=await api(url('/manual'),'PUT',{entries:list,apply:false});
    editDay=day;
  } finally {renderChoices();}
}
function editList(list,day=editDay){
  return run('방문 시간과 동선을 계산하고 있어요',()=>previewManual(list,day));
}
function allowDay(){
  if(!manualMode||trip.windows[editDay-1]?.start) return true;
  message('이동일에는 장소를 넣을 수 없어요. 다른 날짜를 선택하세요.');
  return false;
}
let feedbackTimer;
function savedMessage(name,day,action='넣었어요'){
  const box=$('saveFeedback');
  box.textContent=day?`${name} · ${day}일차에 ${action}`:`${name} · ${action}`;
  box.hidden=false;
  clearTimeout(feedbackTimer);
  feedbackTimer=setTimeout(()=>{box.hidden=true;},3200);
}
function showExisting(place,entry){
  switchMode(true,entry.dayNo);
  const index=entries().indexOf(entry);
  const row=$('picked').querySelector('[data-entry="'+index+'"]');
  (row||$('selection')).scrollIntoView({block:'center'});
  savedMessage(place.name,entry.dayNo,'이미 담겨 있어요');
}
async function putOnDay(place) {
  const existing=inDraft(place.placeId||place.id);
  if(existing) return showExisting(place,existing);
  if(!allowDay()) return;
  await previewManual([...entries(),stepFor(place)]);
  savedMessage(place.name,editDay);
}
function addCandidate(c){
  if(!c.placeId){
    const lookup=trip.locations[c.id], point=lookup?.matches[0];
    if(!point) return locateCandidate(c);
    const categoryName=Object.hasOwn(category,c.category)?c.category:guessCategory(point);
    const address=lookup.matches.length>1?point.address:locationAddress(c,point);
    return savePin({candidateId:c.id,lat:point.lat,lon:point.lon,address:(address||'').slice(0,300),
      category:categoryName,name:c.name,minutes:c.minutes||60,
      indoor:['FOOD','CAFE','CULTURE','SHOPPING','HOTEL'].includes(categoryName),needsReview:lookup.status==='CHECK'});
  }
  if(manualMode) return run('후보를 일정에 반영하고 있어요',()=>putOnDay(c));
  changeChoice(()=>choose(c.id,!c.selected));
}
function savePin(data,choices=[]){
  if(!data.editLocation&&!allowDay()) return;
  data.confirmDistance=checkDistance(trip.lodging,data,tripBase().start);
  if(data.confirmDistance===null) return;
  data.candidateOnly=manualMode;
  if(manualMode&&!data.editLocation) data.dayNo=editDay;
  if(data.needsReview && choices.length && choices!==trip.locations[data.candidateId]?.matches && choices[0].lat===data.lat && choices[0].lon===data.lon){
    data.alternatives=choices.slice(0,10).map(p=>({name:p.name.slice(0,100),lat:p.lat,lon:p.lon,
      address:(p.address||'').slice(0,300),approximate:!!p.approximate}));
  }
  const before=entries();
  run(data.editLocation?'위치와 동선을 갱신하고 있어요':'장소를 저장하고 있어요',async()=>{
    trip=await api(url('/places'),'POST',data);
    const added=trip.candidates.find(c=>c.id===data.candidateId&&c.placeId)||
      trip.candidates.find(c=>c.name===data.name&&c.lat===data.lat&&c.lon===data.lon);
    const wasEditing=$('custom').open;
    resetManual();
    candidateFilter='';
    const entry=added&&inDraft(added.placeId);
    if(manualMode&&entry) editDay=entry.dayNo;
    renderChoices();
    if(!added) return;
    if(data.editLocation) savedMessage(added.name,null,'위치를 확인했어요');
    else if(manualMode&&entry&&before.some(e=>e.placeId===entry.placeId)) return showExisting(added,entry);
    else savedMessage(added.name,manualMode?entry?.dayNo:null,manualMode?'넣었어요':'꼭 갈 곳에 추가했어요');
    if(wasEditing){
      const row=manualMode&&entry?$('picked').querySelector('[data-entry="'+entries().indexOf(entry)+'"]'):null;
      (row||document.querySelector('[data-card="'+CSS.escape(added.id)+'"]'))?.scrollIntoView({block:'center'});
    }
  });
}
function jumpTo(id){
  if(id==='candidateBoard' && $('candidateBoard').hidden) id='sourceBox';
  $(id).scrollIntoView({block:'start'});
}
function draftAction(button) {
  const act=button.dataset.act, list=entries().slice();
  if(act==='selected') return editList([...list,...selected().filter(c=>!inDraft(c.placeId)).map(stepFor)]);
  if(act==='autoTimes'){
    if(confirm(`${editDay}일차에 고정한 시작 시각을 지우고 동선에 맞춰 계산할까요?`)){
      editList(list.map(e=>e.dayNo===editDay?{...e,start:null}:e));
    }
    return;
  }
  if(act==='clear'){
    if(confirm('직접 짠 일정표를 비울까요? 후보는 남아 있어요.')) editList([]);
    return;
  }
  if(act==='recover'){
    const day=trip.windows.find(w=>w.start)?.dayNo;
    return editList(list.map(e=>trip.windows[e.dayNo-1]?.start?e:{...e,dayNo:day,start:null}),day);
  }
  const i=+button.closest('li').dataset.entry;
  if(act==='unset') {button.form.elements.start.value='';return;}
  if(act==='remove') list.splice(i,1);
  if(act==='up'||act==='down'){
    const sameDay=list.map((e,j)=>e.dayNo===editDay?j:-1).filter(j=>j>=0);
    const j=sameDay[sameDay.indexOf(i)+(act==='down'?1:-1)];
    if(j===undefined) return;
    [list[i],list[j]]=[list[j],list[i]];
  }
  editList(list);
}
function initPlanner(){
  Object.assign(iconPaths,typeIcons);
  $('autoMode').onclick=()=>switchMode(false);
  $('manualMode').onclick=()=>switchMode(true);
  $('sortCandidates').onchange=renderCandidates;
  $('filters').onclick=e=>{
    const b=e.target.closest('[data-filter]');
    if(b){candidateFilter=b.dataset.filter;renderCandidates();}
  };
  $('picked').onsubmit=e=>{
    e.preventDefault();
    const form=e.target, i=+form.closest('li').dataset.entry, list=entries().slice();
    const fields=new FormData(form);
    const entry={...list[i],dayNo:+fields.get('dayNo'),minutes:+fields.get('minutes'),start:fields.get('start')||null};
    if(entry.dayNo===list[i].dayNo) list[i]=entry;
    else { list.splice(i,1);list.push(entry); }
    editList(list,entry.dayNo);
  };
}
async function addFromTimeline(){
  const plan=trip.plan;
  const proposed=plan.days.flatMap(d=>d.stops.map(st=>({dayNo:d.dayNo,placeId:st.placeId,
    start:st.start,minutes:st.durationMinutes})));
  const saved=entries().slice().sort((a,b)=>a.dayNo-b.dayNo);
  const same=plan.engine==='manual'&&saved.length===proposed.length&&proposed.every((e,i)=>{
    const x=saved[i];
    const start=trip.manual.plan?.days.find(d=>d.dayNo===x.dayNo)?.stops.find(s=>s.placeId===x.placeId)?.start;
    return x.placeId===e.placeId&&x.dayNo===e.dayNo&&x.minutes===e.minutes&&start===e.start;
  });
  if(!same&&entries().length&&!confirm('기존 직접 짜기 초안을 지금 보고 있는 일정으로 교체할까요?')) return;
  await showPlaces();
  switchMode(true,dayNo);
  if(!same&&proposed.length) await previewManual(proposed,dayNo);
  $('sortCandidates').value='route';
  renderCandidates();
  if(trip.candidates.length) jumpTo('candidateBoard');
}

function visitInfo(placeId) {
  const c=trip.candidates.find(c=>c.placeId===placeId);
  if(!c) return '';
  const point=trip.locations[c.id]?.matches.find(m=>distanceTo(m,c)<0.06);
  const address=c.areaHint||point?.address;
  if(!address&&!c.sources.length) return '';
  return `<details class="visitInfo"><summary>주소와 방문 팁</summary>
    ${address?`<p>${esc(address)}</p>`:''}${localDetails(c,point,address)}${sourceNotes(c)}
    ${sourceLinks(c)} ${link(mapReference(c),'원문 지도 ↗')}${locationCredit(point)}</details>`;
}
