'use strict';

const tripImages=(()=>{
  const width=1040, inset=40, contentWidth=width-inset*2;

  // 같은 표와 타임라인을 복제한다. 화면 폭, 스크롤, details의 열림 상태는 저장본에 영향을 주지 않는다.
  const styles=`
    *{box-sizing:border-box;margin:0;padding:0}
    .sheet{width:${width}px;padding:${inset}px;background:#f2f6fc;color:#122340;
      font:17px/1.55 "Apple SD Gothic Neo","Malgun Gothic","Noto Sans KR",sans-serif;
      word-break:keep-all;overflow-wrap:anywhere;letter-spacing:-.3px}
    .brand,.row,.place{display:flex;align-items:center;gap:10px}
    .brand{color:#2057de;font-weight:800;font-size:22px;gap:8px}
    h1{font-size:34px;letter-spacing:-1.3px;margin:6px 0}
    h2{font-size:23px}
    .summary,.day{background:white;margin-top:22px;border:1px solid #dce5f1;border-radius:18px;padding:24px}
    .subtitle,.hint,.weather,small,.caption{color:#536683;font-size:16px}
    .weather{margin-top:3px}
    .hint{margin-top:13px}
    table{border-collapse:collapse;width:100%;table-layout:fixed;margin-top:18px;font-size:16px}
    th,td{padding:13px 9px;text-align:left;vertical-align:top;border-bottom:1px solid #dce5f1}
    th{background:#edf3fd;color:#344f76}
    th:nth-child(1){width:14%}th:nth-child(2){width:42%}th:nth-child(3){width:16%}
    th:nth-child(4){width:16%}th:nth-child(5){width:12%}
    td:nth-child(1),time{color:#174dc4;font-weight:bold;font-variant-numeric:tabular-nums}
    td:nth-child(2){font-size:18px;font-weight:bold}
    .visitInfo{font-size:16px;font-weight:400;color:#344d6d;margin-top:8px}
    .visitInfo p+p{margin-top:4px}
    .visitInfo .feature,.visitInfo .localName{font-weight:700}
    .visitInfo .tip{color:#1646aa}
    .tip b{margin-right:6px}
    .sourceCredit,.source{color:#596d8a;font-size:14px}
    .sourceCredit{margin-top:4px}
    .pill,.tag,.review{display:inline-block;padding:2px 8px;color:#164bc4;border-radius:6px;background:#eaf2ff;font-size:14px;font-weight:bold}
    .review{background:#fff0db;color:#91510b;margin-left:6px}
    .tag svg{vertical-align:middle;margin:0 5px 3px 0}
    .mapSpace{margin:22px 0 8px}
    .caption{font-size:15px}
    .place{align-items:flex-start;gap:16px}
    .place>div:last-child{flex:1;min-width:0}
    .row{flex-wrap:wrap;min-height:36px;font-size:21px}
    .row time{font-size:18px}
    small{display:block;margin-top:5px}
    .number{display:grid;place-items:center;border-radius:50%;width:36px;height:36px;background:#2057de;color:white;font-weight:bold}
    .home{background:#183462}
    .metadata{padding:12px 16px;border-radius:10px;background:#f0f5ff}
    .metadata+*,.timeline+.metadata,.notice+.metadata{margin-top:18px}
    .travel{margin:8px 0 8px 17px;border-left:2px dotted #acc3e3;padding:9px 0 9px 33px;color:#526582;font-size:15px}
    .travel strong{color:#334f76;font-size:16px}
    .notice{margin-top:12px;color:#754814}
  `;

  function expanded(node){
    const copy=node.cloneNode(true);
    copy.querySelectorAll('button,.travel a').forEach(el=>el.remove());
    for(const detail of copy.querySelectorAll('details')){
      const block=document.createElement('div');
      block.className=detail.className;
      const label=detail.querySelector('summary');
      if(label){
        if(detail.matches('.travel')){
          const title=document.createElement('strong');
          title.textContent=label.textContent;
          block.append(title);
        }
        label.remove();
      }
      block.append(...detail.childNodes);
      detail.replaceWith(block);
    }
    for(const link of copy.querySelectorAll('a')){
      const source=document.createElement('span');
      source.className='source';
      source.textContent=link.textContent.replace(' ↗','');
      link.replaceWith(source);
    }
    return copy;
  }

  function newSheet(title,subtitle){
    const sheet=document.createElement('div');
    sheet.className='sheet';
    sheet.lang='ko';
    sheet.innerHTML=`<style>${styles}</style>
      <div class="brand">${icon('plane',25)}PlanPick</div>
      <h1>${esc(trip.request.city)} · ${esc(title)}</h1>
      <p class="subtitle">${esc(subtitle)}</p>`;
    return sheet;
  }

  // 이미지에서는 누를 수 없는 화면 조작 안내(후보 넣기, 순서 바꾸기, 선택 해제 등) 문장을 빼고 사실만 남긴다.
  const SCREEN_ACTION=/아래 후보|직접 넣|순서를 바꿀|고르지 않은 장소는|일정 편집|선택을 해제|다시 짜|늘릴 수 있어요|옮겨 보세요/;
  function factsOnly(text){
    return String(text||'').split(/(?<=[.!?])\s+/).filter(s=>s&&!SCREEN_ACTION.test(s)).join(' ').trim();
  }

  function summarySheet(days){
    const sheet=newSheet('일정 요약표',trip.request.days+'일 여행 · '+baseLine());
    for(const day of days) sheet.append(expanded(day));
    return sheet;
  }

  function daySheet(day,map){
    const sheet=newSheet(day.dayNo+'일차 일정과 지도',
      day.date+' ('+day.weekday+') · '+day.theme+(day.windowStart?' · '+day.windowStart+'–'+day.windowEnd+' 활동 가능':''));
    const w=day.weather, panel=document.createElement('div');
    panel.className='day';
    panel.innerHTML=`<div class="weather">${w?`${esc(w.summary)} ${Math.round(w.tempMin)}~${Math.round(w.tempMax)}°C · 비 ${w.precipitationProbability}%${credit}`:'날씨 예보 없음'}</div>
      <div class="mapSpace" style="height:${Math.round(contentWidth*map.canvas.height/map.canvas.width)}px"></div>
      <div class="caption">${esc(map.caption)}</div>`;
    sheet.append(...expanded(panel).childNodes);
    const warnings=trip.plan.warnings.filter(x=>!x.date||x.date===day.date);
    panel.innerHTML=timeline(day)+warnings.map(w=>factsOnly(w.message)).filter(Boolean)
      .map(m=>`<p class="notice">${esc(m)}</p>`).join('');
    sheet.append(expanded(panel));
    return sheet;
  }

  // 실제 브라우저 레이아웃으로 높이를 재고, 외부 리소스 없는 SVG로 본문만 그린다.
  // 지도는 따로 합성하므로 SDK의 DOM이나 타일 URL이 복제되지 않는다.
  async function png(sheet,mapCanvas){
    const holder=document.createElement('div');
    holder.setAttribute('aria-hidden','true');
    holder.style.cssText='position:fixed;left:-20000px;top:0;pointer-events:none';
    holder.attachShadow({mode:'closed'}).append(sheet);
    document.body.append(holder);
    const output=document.createElement('canvas');
    try {
      await document.fonts.ready;
      const rect=sheet.getBoundingClientRect(), height=Math.ceil(rect.height);
      const slot=sheet.querySelector('.mapSpace')?.getBoundingClientRect();
      // 대형 일정은 해상도를 줄이고, 그래도 읽기 어려운 경우에만 날짜별로 나눈다.
      const scale=Math.min(2,Math.sqrt(15000000/(width*height)),15000/height);
      if(scale<0.9) throw new RangeError('내용이 너무 길어요. 날짜별로 나눠 저장해 주세요.');
      output.width=Math.round(width*scale);
      output.height=Math.ceil(height*scale);
      const xml=new XMLSerializer().serializeToString(sheet);
      const svg=`<svg xmlns="http://www.w3.org/2000/svg" width="${output.width}" height="${output.height}" viewBox="0 0 ${width} ${height}" preserveAspectRatio="none"><foreignObject width="${width}" height="${height}">${xml}</foreignObject></svg>`;
      const img=new Image();
      await new Promise((resolve,reject)=>{
        img.onload=resolve;
        img.onerror=()=>reject(new Error('이미지를 만들 수 없어요. 최신 Chrome 또는 Edge에서 시도해 주세요.'));
        img.src='data:image/svg+xml;charset=utf-8,'+encodeURIComponent(svg);
      });
      const ctx=output.getContext('2d');
      ctx.drawImage(img,0,0);
      if(slot && mapCanvas){
        ctx.scale(output.width/width,output.height/height);
        ctx.drawImage(mapCanvas,inset,slot.top-rect.top,contentWidth,slot.height);
      }
      return await new Promise((resolve,reject)=>output.toBlob(
        blob=>blob?resolve(blob):reject(new Error('이미지 저장 공간이 부족해요. 날짜별로 저장해 주세요.')),'image/png'));
    } finally {
      holder.remove();
      output.width=0;
    }
  }

  function download(name,blob){
    const link=document.createElement('a');
    link.download=name;
    link.href=URL.createObjectURL(blob);
    link.hidden=true;
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(()=>URL.revokeObjectURL(link.href),30000);
  }

  function fileName(type,ext='png'){
    const city=trip.request.city.replace(/[\\/:*?"<>|\u0000-\u001f]/g,'-').slice(0,45);
    return `PlanPick-${city}-${type}.${ext}`;
  }

  async function summary(){
    const days=[...document.querySelectorAll('#panel .summary')];
    if(!days.length) throw new Error('저장할 요약표가 없어요.');
    try {
      download(fileName('일정요약표'),await png(summarySheet(days)));
    } catch(error){
      if(!(error instanceof RangeError) || days.length<2) throw error;
      const files=[];
      for(const day of days){
        const name=fileName(`일정요약표-${files.length+1}일차`);
        files.push({name,blob:await png(summarySheet([day]))});
      }
      download(fileName('일정요약표','zip'),await makeImageZip(files));
      message('긴 요약표를 날짜별 이미지로 나눠 ZIP으로 저장했어요.');
    }
  }

  async function daily(day,map){
    if(!map) map={canvas:routeSketch({...trip.lodging,name:tripBase().start},day.stops,undefined,undefined,tripBase().end),caption:`동선 약도 · ${tripBase().lodging?'숙소':'출발·귀가 지점'}와 방문지를 직선으로 연결했어요. 실제 이동 경로와 다를 수 있어요.`};
    const name=fileName(`${String(day.dayNo).padStart(2,'0')}일차-${day.date}`);
    try {
      const blob=await png(daySheet(day,map),map.canvas);
      return {name,blob};
    } finally {
      map.canvas.width=0;
    }
  }

  const origins={
    kakao:'출처 : 카카오맵 (https://map.kakao.com)',
    google:'Google Maps',
    leaflet:'© OpenStreetMap contributors · openstreetmap.org/copyright'
  };

  function supportsCapture(){
    return !!(navigator.mediaDevices?.getDisplayMedia && window.CropTarget?.fromElement &&
      window.BrowserCaptureMediaStreamTrack?.prototype.cropTo);
  }

  // 사용자 동작으로 시작하고 같은 탭의 지도 영역만 허용한다. 자르기 전 프레임은 읽지 않는다.
  async function capture(node){
    const wrongSource='공유 창에서 이 PlanPick 탭을 선택해 주세요. 전체 화면이나 다른 탭은 저장할 수 없어요.';
    const stream=await navigator.mediaDevices.getDisplayMedia({
      video:true,audio:false,preferCurrentTab:true,monitorTypeSurfaces:'exclude',surfaceSwitching:'exclude'
    }).catch(e=>{
      throw new Error(e.name==='NotAllowedError'?'공유가 취소되었거나 허용되지 않았어요. 약도로도 저장할 수 있어요.':wrongSource);
    });
    const video=document.createElement('video');
    let timer;
    try {
      const [track]=stream.getVideoTracks();
      if(!track?.cropTo || track.getSettings().displaySurface!=='browser') throw new Error(wrongSource);
      const target=await CropTarget.fromElement(node);
      await track.cropTo(target).catch(()=>{throw new Error(wrongSource);});
      // 정지한 지도도 공유 직후 첫 프레임이 도착하도록 최소 갱신 주기를 요청한다.
      await track.applyConstraints({frameRate:{min:1}}).catch(()=>{});
      video.muted=true;
      video.srcObject=stream;
      await Promise.race([
        video.play(),
        new Promise((_,reject)=>{timer=setTimeout(()=>reject(new Error('지도를 읽지 못했어요. 탭으로 돌아와 다시 시도해 주세요.')),6000);})
      ]);
      const box=node.getBoundingClientRect(),canvas=document.createElement('canvas');
      canvas.width=video.videoWidth;
      canvas.height=video.videoHeight;
      if(!origins[node.dataset.provider] || !canvas.width || !canvas.height || box.left<0 || box.right>innerWidth ||
        box.top<0 || box.bottom>innerHeight || Math.abs(canvas.width*box.height/(canvas.height*box.width)-1)>0.025){
        throw new Error('지도 전체가 보이도록 창을 넓힌 뒤 다시 시도해 주세요.');
      }
      canvas.getContext('2d').drawImage(video,0,0);
      return {canvas,caption:origins[node.dataset.provider]};
    } finally {
      clearTimeout(timer);
      stream.getTracks().forEach(track=>track.stop());
      video.srcObject=null;
    }
  }

  function openDay(day){
    const dialog=$('imageDialog'), node=$('routeMap'), home=node.parentNode, next=node.nextSibling;
    const status=$('captureStatus'), guide=$('captureGuide'), saveMap=$('saveMapPng'), sketch=$('saveSketchPng');
    const supported=supportsCapture();
    let saving=false;
    function controls(){
      const canCapture=supported && !!origins[node.dataset.provider];
      saveMap.hidden=!supported;
      saveMap.disabled=saving||!canCapture;
      sketch.className=canCapture?'outline':'primary';
      sketch.disabled=$('saveDaysZip').disabled=$('closeImage').disabled=saving;
      guide.textContent=!supported?'이 브라우저에서는 약도로 저장할 수 있어요. 화면 지도를 넣으려면 PC용 Chrome 또는 Edge에서 열어 주세요.':
        canCapture?'지도가 다 보이면 화면 지도 포함 PNG를 누르고 이 PlanPick 탭을 공유하세요. 지도 영역만 담고 즉시 공유를 끝내요.':
          '화면 지도가 준비되면 저장할 수 있어요. 지도 연결 없이도 동선 약도는 바로 저장돼요.';
    }
    async function save(mode){
      if(saving) return;
      saving=true;
      controls();
      status.className='hint';
      status.textContent='이미지를 만드는 중이에요.';
      try {
        if(mode==='zip'){
          const files=[];
          for(const d of trip.plan.days){
            status.textContent=`${d.dayNo}일차 이미지를 만드는 중이에요. (${files.length+1}/${trip.plan.days.length})`;
            files.push(await daily(d));
          }
          download(fileName('날짜별-일정과약도','zip'),await makeImageZip(files));
        } else {
          const map=mode==='map'?await capture(node):null;
          const file=await daily(day,map);
          download(file.name,file.blob);
        }
        dialog.close();
      } catch(error){
        status.className='hint error';
        status.textContent=error.message;
      } finally {
        saving=false;
        controls();
      }
    }
    $('imageTitle').textContent=day.dayNo+'일차 일정과 지도';
    $('closeImage').onclick=()=>dialog.close();
    saveMap.onclick=()=>save('map');
    sketch.onclick=()=>save('sketch');
    $('saveDaysZip').onclick=()=>save('zip');
    status.textContent='';
    dialog.oncancel=e=>{if(saving) e.preventDefault();};
    const observer=new MutationObserver(controls);
    observer.observe(node,{attributes:true,attributeFilter:['data-provider']});
    dialog.onclose=()=>{
      observer.disconnect();
      home.insertBefore(node,next);
    };
    $('imagePreview').append(node);
    controls();
    dialog.showModal();
  }

  return {summary,openDay};
})();
