'use strict';

// PNG는 이미 압축돼 있어 ZIP의 저장 방식(method 0)으로 원본을 묶는다.
async function makeImageZip(files) {
  const tooLarge=()=>new RangeError('ZIP 용량 한도를 넘었어요. 날짜별로 저장해 주세요.');
  if(!Array.isArray(files)||!files.length) throw new Error('저장할 이미지가 없어요.');
  if(files.length>=0xffff) throw tooLarge();

  const table=new Uint32Array(256);
  for(let i=0;i<table.length;i++){
    let crc=i;
    for(let bit=0;bit<8;bit++) crc=(crc>>>1)^((crc&1)?0xedb88320:0);
    table[i]=crc;
  }
  async function crc32(blob){
    let crc=0xffffffff;
    // 긴 일정이라도 한 이미지 전체를 별도의 버퍼에 복사하지 않는다.
    const chunk=1024*1024;
    for(let start=0;start<blob.size;start+=chunk){
      const bytes=new Uint8Array(await blob.slice(start,start+chunk).arrayBuffer());
      for(let i=0;i<bytes.length;i++) crc=(crc>>>8)^table[(crc^bytes[i])&255];
    }
    return (crc^0xffffffff)>>>0;
  }

  const now=new Date();
  const year=Math.min(2107,Math.max(1980,now.getFullYear()));
  const date=((year-1980)<<9)|((now.getMonth()+1)<<5)|now.getDate();
  const time=(now.getHours()<<11)|(now.getMinutes()<<5)|(now.getSeconds()>>1);
  const encoder=new TextEncoder(), names=new Set();
  const parts=[], directory=[];
  let offset=0, directorySize=0;
  for(const {name,blob} of files){
    if(typeof name!=='string'||!name.trim()||/[\\/:*?"<>|\x00-\x1f]/.test(name)||/[. ]$/.test(name))
      throw new Error('이미지 파일 이름을 확인해 주세요.');
    const key=name.normalize('NFC').toLowerCase();
    if(names.has(key)) throw new Error('이미지 파일 이름이 중복됐어요.');
    names.add(key);
    if(!(blob instanceof Blob)||!blob.size) throw new Error('저장할 이미지가 비어 있어요.');
    const filename=encoder.encode(name);
    const next=offset+30+filename.length+blob.size;
    directorySize+=46+filename.length;
    // 0xffffffff와 파일 수 0xffff는 ZIP64를 나타내는 예약값이다.
    if(filename.length>0xffff||next+directorySize+22>=0xffffffff) throw tooLarge();

    const local=new DataView(new ArrayBuffer(30));
    local.setUint32(0,0x04034b50,true);
    local.setUint16(4,20,true);
    local.setUint16(6,0x0800,true); // UTF-8 파일명
    local.setUint16(10,time,true);
    local.setUint16(12,date,true);
    local.setUint32(14,await crc32(blob),true);
    local.setUint32(18,blob.size,true);
    local.setUint32(22,blob.size,true);
    local.setUint16(26,filename.length,true);
    parts.push(local,filename,blob);

    const entry=new DataView(new ArrayBuffer(46));
    entry.setUint32(0,0x02014b50,true);
    entry.setUint16(4,20,true);
    // 로컬 헤더의 버전부터 추가 필드 길이까지는 중앙 디렉터리에도 똑같이 들어간다.
    new Uint8Array(entry.buffer,6,26).set(new Uint8Array(local.buffer,4));
    entry.setUint32(42,offset,true);
    directory.push(entry,filename);
    offset=next;
  }
  const end=new DataView(new ArrayBuffer(22));
  end.setUint32(0,0x06054b50,true);
  end.setUint16(8,files.length,true);
  end.setUint16(10,files.length,true);
  end.setUint32(12,directorySize,true);
  end.setUint32(16,offset,true);
  return new Blob([...parts,...directory,end],{type:'application/zip'});
}
