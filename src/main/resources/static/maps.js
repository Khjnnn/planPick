'use strict';

// 지도 SDK는 해당 지역의 지도를 처음 열 때만 가져온다. 지도별 인스턴스는 좌표 변경 시 재사용한다.
const tripMaps=(()=>{
  const loading=new Map(), views=new Map(), latest=new WeakMap();
  const labels={kakao:'카카오맵',google:'Google 지도',leaflet:'OpenStreetMap'};
  let googleDenied=false;

  function sdk(provider,key) {
    if(loading.has(provider)) return loading.get(provider);
    const ready=new Promise((resolve,reject)=>{
      const script=document.createElement('script');
      script.async=true;
      script.onerror=()=>reject();
      if(provider==='google'){
        window.planpickGoogleReady=()=>resolve(window.google?.maps);
        window.gm_authFailure=()=>{
          googleDenied=true;
          reject();
          for(const view of views.values()) if(view.provider==='google') view.fail();
        };
        script.src='https://maps.googleapis.com/maps/api/js?loading=async&callback=planpickGoogleReady&language=ko&key='+encodeURIComponent(key);
      } else if(provider==='kakao'){
        script.src='https://dapi.kakao.com/v2/maps/sdk.js?autoload=false&appkey='+encodeURIComponent(key);
        script.onload=()=>{
          if(!window.kakao?.maps?.load) return reject();
          kakao.maps.load(()=>resolve(kakao.maps));
        };
      } else {
        const style=document.createElement('link');
        style.rel='stylesheet';
        style.href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css';
        document.head.append(style);
        script.src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js';
        script.onload=()=>resolve(window.L);
      }
      document.head.append(script);
    });
    loading.set(provider,ready);
    return ready;
  }

  // Google OverlayView와 카카오 CustomOverlay에서 같은 순번과 이름을 표시한다.
  function badge(index,place) {
    if(!place) {
      const dot=document.createElement('div');
      dot.className='mapDot';
      return dot;
    }
    const button=document.createElement('button');
    button.type='button';
    button.className='number mapStop'+(index&&!place.finish?'':' home');
    button.textContent=place.badge||index||'숙';
    button.title=place.name||(index?'방문지':'숙소');
    button.setAttribute('aria-label',button.textContent+' '+button.title);
    const label=document.createElement('span');
    label.textContent=button.title;
    button.append(label);
    return button;
  }

  function googleMap(g,canvas,center,pick) {
    const point=p=>new g.LatLng(p.lat,p.lon);
    const map=new g.Map(canvas,{center:point(center),zoom:12,clickableIcons:false,
      streetViewControl:false,mapTypeControl:false,fullscreenControl:false,gestureHandling:'cooperative'});
    const listener=pick && map.addListener('click',e=>{
      if(e.latLng) pick(e.latLng.lat(),e.latLng.lng());
    });
    class Label extends g.OverlayView {
      constructor(position,element) {
        super();
        this.position=position;
        this.element=element;
        this.element.classList.add('mapOverlay');
        this.setMap(map);
      }
      onAdd(){ this.getPanes().overlayMouseTarget.append(this.element); }
      draw(){
        const pixel=this.getProjection().fromLatLngToDivPixel(this.position);
        if(pixel) this.element.style.transform='translate('+pixel.x+'px,'+pixel.y+'px) translate(-50%,-50%)';
      }
      onRemove(){ this.element.remove(); }
    }
    const layers=[];
    return {
      pin(p,chosen) {
        layers.pop()?.setMap(null);
        map.setCenter(point(p));
        map.setZoom(chosen?Math.max(14,map.getZoom()||0):12);
        if(chosen) layers.push(new Label(point(p),badge()));
      },
      route(stops) {
        const path=stops.map(point);
        const bounds=new g.LatLngBounds();
        path.forEach((pos,i)=>{
          bounds.extend(pos);
          layers.push(new Label(pos,badge(i,stops[i])));
        });
        if(path.length>1) layers.push(new g.Polyline({map,path:stops.at(-1).finish?path:[...path,path[0]],strokeColor:'#2057de',strokeWeight:3}));
        const fit=()=>path.length>1?map.fitBounds(bounds,36):map.setZoom(15);
        fit();
        return fit;
      },
      remove(){
        listener?.remove();
        layers.forEach(l=>l.setMap(null));
      }
    };
  }

  function kakaoMap(k,canvas,center,pick) {
    const point=p=>new k.LatLng(p.lat,p.lon);
    const map=new k.Map(canvas,{center:point(center),level:7});
    if(k.ZoomControl) map.addControl(new k.ZoomControl(),k.ControlPosition.RIGHT);
    const click=e=>pick(e.latLng.getLat(),e.latLng.getLng());
    if(pick) k.event.addListener(map,'click',click);
    const layers=[];
    const mark=(position,content)=>layers.push(new k.CustomOverlay({map,position,content,clickable:true,xAnchor:.5,yAnchor:.5}));
    return {
      pin(p,chosen) {
        layers.pop()?.setMap(null);
        map.relayout();
        map.setLevel(chosen?Math.min(4,map.getLevel()):7);
        map.setCenter(point(p));
        if(chosen) mark(point(p),badge());
      },
      route(stops) {
        const path=stops.map(point);
        const bounds=new k.LatLngBounds();
        path.forEach((pos,i)=>{
          bounds.extend(pos);
          mark(pos,badge(i,stops[i]));
        });
        if(path.length>1) layers.push(new k.Polyline({map,path:stops.at(-1).finish?path:[...path,path[0]],strokeColor:'#2057de',strokeWeight:3}));
        const fit=()=>{
          map.relayout();
          if(path.length>1) map.setBounds(bounds,36,36,36,36);
          else map.setLevel(4);
        };
        fit();
        return fit;
      },
      resize(){ map.relayout(); },
      remove(){
        if(pick) k.event.removeListener(map,'click',click);
        layers.forEach(l=>l.setMap(null));
      }
    };
  }

  function leafletMap(L,canvas,center,pick) {
    const map=L.map(canvas,{scrollWheelZoom:false});
    const tiles=L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{
      maxZoom:19,attribution:'© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
    }).addTo(map);
    tiles.once('tileerror',()=>{
      if(canvas.isConnected) canvas.parentElement.nextElementSibling.textContent=
        '지도의 일부를 불러오지 못했어요. 지도 링크를 열거나 좌표를 입력해 주세요.';
    });
    if(pick) map.on('click',e=>pick(e.latlng.lat,e.latlng.wrap().lng));
    let marker;
    return {
      pin(p,chosen) {
        marker?.remove();
        map.invalidateSize();
        const point=[p.lat,p.lon];
        map.setView(point,chosen?Math.max(map.getZoom()||0,14):12);
        if(chosen) marker=L.circleMarker(point,{radius:9,color:'#164fd2',fillOpacity:.85}).addTo(map);
      },
      route(stops) {
        const points=stops.map((s,i)=>{
          const point=[s.lat,s.lon];
          const html='<div class="number '+(i&&!s.finish?'':'home')+'">'+esc(s.badge||i||'숙')+'</div>';
          const icon=L.divIcon({className:'',html,iconSize:[31,31]});
          L.marker(point,{icon,title:s.name}).bindPopup(esc(s.name||'숙소')).addTo(map);
          return point;
        });
        if(points.length>1) L.polyline(stops.at(-1).finish?points:[...points,points[0]],{color:'#2057de',weight:3}).addTo(map);
        const fit=()=>map.invalidateSize().fitBounds(points,{padding:[32,32],maxZoom:15});
        fit();
        return fit;
      },
      resize(){ map.invalidateSize(); },
      remove(){ map.remove(); }
    };
  }

  function discard(id) {
    const view=views.get(id);
    if(!view) return;
    views.delete(id);
    view.observer?.disconnect();
    view.map.remove();
    view.node.replaceChildren();
    delete view.node.dataset.provider;
  }

  async function render({node,country,center,chosen,pick,stops,note,active}) {
    const request={};
    latest.set(node,request);
    const current=()=>latest.get(node)===request && node.isConnected && (!active || active());
    const id=node.id;
    const old=views.get(id);
    if(old && (old.node!==node || old.country!==country || stops)) discard(id);
    let provider;
    const fail=()=>{
      if(!current()) return;
      discard(id);
      const name=labels[provider]||'지도';
      node.hidden=false;
      node.classList.add('errorMap');
      node.textContent=name+' 연결을 확인해 주세요.';
      note.textContent=stops?'이동 구간을 눌러 길찾기를 볼 수 있어요.':'검색 결과를 선택하거나 좌표를 직접 입력해 주세요.';
    };
    // 공급자 인증에 실패한 지도 위에 다른 공급자의 검색 결과를 섞지 않는다.
    const timer=setTimeout(()=>{
      if(latest.get(node)!==request) return;
      fail();
      latest.delete(node);
    },10000);
    try {
      const config=await getMapConfig();
      if(!current()) return;
      if(config.offline) {
        clearTimeout(timer);
        discard(id);
        node.hidden=false;
        node.classList.add('errorMap');
        node.textContent='오프라인 모드라 지도를 불러오지 않아요.';
        note.textContent=stops?'일정과 이미지 저장의 동선 약도는 그대로 볼 수 있어요.':'좌표를 직접 입력하면 위치를 정할 수 있어요.';
        return;
      }
      const domestic=country==='KR';
      const key=domestic?config.kakaoJsKey:config.googleJsKey;
      provider=key?(domestic?'kakao':'google'):'leaflet';
      if(!key && !domestic && config.googleSearch || provider==='google' && googleDenied) return fail();
      let view=views.get(id);
      if(view?.provider!==provider) {
        discard(id);
        node.classList.remove('errorMap');
        node.hidden=false;
        node.textContent=labels[provider]+' 불러오는 중';
        const api=await sdk(provider,key);
        if(!current()) return;
        if(!api || provider==='google' && googleDenied) return fail();
        const canvas=document.createElement('div');
        canvas.className='mapCanvas';
        node.replaceChildren(canvas);
        const create={kakao:kakaoMap,google:googleMap,leaflet:leafletMap}[provider];
        const map=create(api,canvas,center,pick);
        view={map,provider,country,node,fail};
        views.set(id,view);
        node.dataset.provider=provider;
        if(provider==='google' && googleDenied) return fail();
        if(stops) view.fit=map.route(stops);
        view.observer=new ResizeObserver(([entry])=>{
          if(!node.isConnected) {
            if(views.get(id)===view) discard(id);
          } else if(entry.contentRect.width && entry.contentRect.height) {
            if(view.fit) view.fit();
            else map.resize?.();
          }
        });
        view.observer.observe(canvas);
      }
      view.fail=fail;
      if(!stops) {
        view.map.pin(center,chosen);
        note.textContent=labels[provider]+' · '+(chosen?'위치를 지정했어요. 지도를 누르면 변경할 수 있어요.':
          '지도에서 위치를 누르거나 좌표를 입력하세요.')+(id==='placeMap'?' 영업시간은 별도로 확인해 주세요.':'');
      }
    } catch {
      fail();
    } finally {
      clearTimeout(timer);
    }
  }
  return {render};
})();
