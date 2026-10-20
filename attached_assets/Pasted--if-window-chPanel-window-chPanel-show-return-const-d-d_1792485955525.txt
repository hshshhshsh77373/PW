(()=>{
if(window.__chPanel){window.__chPanel.show();return}

const d=document;
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const $=(t,c,x)=>{const e=d.createElement(t);if(c)e.style.cssText=c;if(x!=null)e.textContent=x;return e};
const pageNodes=()=>[...d.querySelectorAll('.react-pdf__Page[data-page-number]')];
const numOf=el=>+el.dataset.pageNumber||0;
async function waitFor(fn,timeout=20000,step=100){
 const t0=Date.now();
 while(Date.now()-t0<timeout){try{const v=fn();if(v)return v}catch{}await sleep(step)}
 return null;
}
const withTimeout=(p,ms)=>new Promise((res,rej)=>{const t=setTimeout(()=>rej(new Error('timeout')),ms);p.then(v=>{clearTimeout(t);res(v)},e=>{clearTimeout(t);rej(e)})});

/* =====================  STRONG PDF ENGINE v5 (adaptive concurrency)  ===================== */
function pdfRun(opts){
  const BRIDGE={obj:'Android',method:'savePdf'};
  const FILE_NAME=opts.fileName||'chapter.pdf';
  const W=opts.quality||1800;
  const STEP=opts.step||0.4;
  const PAUSE=opts.pause||140;
  const JPEG_QUALITY=0.9;
  const MAX_PIXELS=16e6;
  const AFTER_SEND_MS=1500;
  const STALL_MS=opts.stallMs||180000;
  const CAP_TIMEOUT=60000;

  /* ---------- ADAPTIVE CONCURRENCY ----------
     CONC_MAX  : hard ceiling (never exceed)
     CONC_MIN  : floor (always keep at least this many in flight)
     CONC_START: where we begin
     The limiter grows by 1 every GROW_AFTER successful captures
     (no timeouts, no blanks) and shrinks by 1 on any page
     failure/blank/timeout. It is also clamped so that we never
     launch more pages than are currently mounted + a small
     look-ahead (pending), because unmounted pages can't render.
     Memory guard: total in-flight canvas bytes are estimated
     from (W * H * 4); if the estimate would exceed MEM_BUDGET
     bytes we do not launch a new page until one frees up.
  */
  const CONC_MAX=opts.concMax||24;
  const CONC_MIN=opts.concMin||2;
  const CONC_START=opts.conc||6;
  const GROW_AFTER=3;
  const MEM_BUDGET=opts.memBudget||220e6;     // ~220 MB of canvas RAM ceiling
  const LOOKAHEAD=opts.lookahead||6;          // launch a few ahead of what's mounted

  let conc=Math.max(CONC_MIN,Math.min(CONC_START,CONC_MAX));
  let okStreak=0;
  const inflightBytes={n:0};

  const cache=opts.cache||{};
  const queued=new Set(),q=[],tries={},blankTries={},nextTry={};
  let active=0,closed=false,done=false,resolveFn,scCache=null,stalledFlag=false;
  let maxN=Math.max(0,...Object.keys(cache).map(Number));
  let lastKey='',lastProg=Date.now();
  const promise=new Promise(r=>resolveFn=r);
  const say=m=>{opts.onStatus?.(m);console.log('[PDF EXPORT]',m)};
  const got=()=>Object.keys(cache).length;

  function proxyFor(pageEl){
    if(!pageEl)return null;
    const k=Object.keys(pageEl).find(x=>x.startsWith('__reactFiber$'));if(!k)return null;
    for(let f=pageEl[k],n=0;f&&n<120;f=f.return,n++){
      const p=f.memoizedProps;if(!p)continue;
      for(const cand of [p.pdf,p.value?.pdf,p.value,p]){
        if(cand&&typeof cand.getPage==='function'&&cand.numPages)return cand;
      }
      if(p.file){
        for(const cand of [p.pdf,p.value?.pdf,p.value]){
          if(cand&&typeof cand.getPage==='function')return cand;
        }
      }
    }
    return null;
  }

  async function renderPage(proxy,pageNum){
    const pn=(proxy.numPages>1)?pageNum:1;
    const pg=await proxy.getPage(pn);
    if(!pg)throw new Error('no page');
    const v0=pg.getViewport({scale:1});
    let scale=W/v0.width;
    if(v0.width*scale*v0.height*scale>MAX_PIXELS)scale=Math.sqrt(MAX_PIXELS/(v0.width*v0.height));
    const vp=pg.getViewport({scale});
    const c=$('canvas');c.width=Math.floor(vp.width);c.height=Math.floor(vp.height);
    const g=c.getContext('2d',{alpha:false});g.fillStyle='#fff';g.fillRect(0,0,c.width,c.height);
    await pg.render({canvasContext:g,viewport:vp}).promise;
    try{pg.cleanup?.()}catch{}
    return{c,pw:v0.width,ph:v0.height};
  }
  const blobBytes=(c,qy)=>new Promise((res,rej)=>c.toBlob(async b=>b?res(new Uint8Array(await b.arrayBuffer())):rej(new Error('encode failed')),'image/jpeg',qy));
  const isBlank=c=>{
    const t=$('canvas');t.width=48;t.height=64;
    const g=t.getContext('2d',{willReadFrequently:true});g.drawImage(c,0,0,48,64);
    const a=g.getImageData(0,0,48,64).data;let ink=0;
    for(let i=0;i<a.length;i+=4)if(a[i]<235||a[i+1]<235||a[i+2]<235)ink++;
    return ink<=15;
  };

  /* ---- adaptive limiter helpers ---- */
  const mountedPageCount=()=>pageNodes().length;
  function canLaunch(){
    if(closed)return false;
    if(active>=CONC_MAX)return false;
    if(active>=conc)return false;
    // don't outrun what is mounted (+ a little lookahead)
    if(q.length>0 && active>=mountedPageCount()+LOOKAHEAD)return false;
    // memory guard: assume worst-case canvas size for the next page
    const est=Math.floor(W*1.4)*Math.floor(W*1.4)*4;
    if(inflightBytes.n+est>MEM_BUDGET && active>0)return false;
    return true;
  }
  function grow(){ if(conc<CONC_MAX){conc++; okStreak=0; } }
  function shrink(reason){ if(conc>CONC_MIN){conc=Math.max(CONC_MIN,conc-1); okStreak=0; if(reason)console.log('[PDF EXPORT] conc ↓',conc,reason)} }

  async function capture(n,proxy){
    let est=0;
    try{
      const r=await withTimeout(renderPage(proxy,n),CAP_TIMEOUT);
      const w=r.c.width,h=r.c.height;
      est=w*h*4; inflightBytes.n+=est;
      if(isBlank(r.c)&&(blankTries[n]=(blankTries[n]||0)+1)<=2){
        r.c.width=r.c.height=0; inflightBytes.n-=est;
        shrink('blank page '+n);
        throw new Error('blank, retrying');
      }
      const bytes=await blobBytes(r.c,JPEG_QUALITY);
      r.c.width=r.c.height=0; inflightBytes.n-=est; est=0;
      if(!bytes||bytes.length<500)throw new Error('empty image');
      cache[n]={bytes,w,h,pw:r.pw,ph:r.ph};
      if(++okStreak>=GROW_AFTER)grow();
    }catch(e){
      if(est){inflightBytes.n-=est;est=0}
      tries[n]=(tries[n]||0)+1;
      nextTry[n]=Date.now()+Math.min(8000,1000*tries[n]);
      shrink('page '+n+' failed: '+(e&&e.message||e));
      console.warn('[PDF EXPORT] page',n,'try',tries[n],e&&e.message||e);
    }
  }
  function pump(){
    while(!closed && q.length && canLaunch()){
      const [n,p]=q.shift();active++;
      capture(n,p).finally(()=>{
        active--;queued.delete(n);prog();
        say(`Captured ${got()}/${total()||'?'} · conc ${conc} · active ${active}`);
        pump();
      });
    }
  }
  function enqueue(n,p){if(cache[n]||queued.has(n)||Date.now()<(nextTry[n]||0))return;queued.add(n);q.push([n,p]);pump()}
  const drain=(t=60000)=>waitFor(()=>closed||(!active&&!q.length),t,30);

  const prog=()=>{const k=got()+':'+total();if(k!==lastKey){lastKey=k;lastProg=Date.now()}};
  const stalled=()=>{prog();return Date.now()-lastProg>STALL_MS};

  const walk=()=>{
    const first=pageNodes()[0];if(!first)return null;
    for(let el=first.parentElement;el&&el!==d.body;el=el.parentElement){
      const s=getComputedStyle(el);
      if((s.overflowY==='auto'||s.overflowY==='scroll')&&el.scrollHeight>el.clientHeight+40)return el;
    }
    return null;
  };
  const findScroller=()=>{
    if(scCache&&scCache.isConnected&&scCache.scrollHeight>scCache.clientHeight+40)return scCache;
    const w=walk();if(w)scCache=w;
    return scCache||d.scrollingElement;
  };

  const domTotal=()=>{const w=d.querySelector('[class*="pagesWrapper"]');const n=w?w.children.length:0;return n>0&&n<=600?n:0};
  const total=()=>Math.max(maxN,domTotal());
  const missing=()=>{const m=[];for(let n=1;n<=total();n++)if(!cache[n])m.push(n);return m};

  function estTotal(){
    const w=d.querySelector('[class*="pagesWrapper"]');if(!w)return 0;
    const ns=pageNodes();
    for(const a of ns){
      const b=ns.find(x=>numOf(x)===numOf(a)+1);
      if(b){
        const pitch=Math.abs(b.getBoundingClientRect().top-a.getBoundingClientRect().top);
        if(pitch>100)return Math.floor(w.scrollHeight/pitch+0.2);
      }
    }
    return 0;
  }

  function scan(){
    for(const el of pageNodes()){
      const n=numOf(el);if(!n)continue;
      maxN=Math.max(maxN,n);
      if(cache[n]||queued.has(n))continue;
      const p=proxyFor(el);if(!p)continue;
      if(p.numPages>1){
        maxN=Math.max(maxN,p.numPages);
        for(let k=1;k<=p.numPages;k++)enqueue(k,p);
      }else enqueue(n,p);
    }
  }

  async function sweepDown(){
    let sc=findScroller(),stuck=0;
    sc.scrollTop=0;await sleep(150);
    for(let g=0;g<4000&&!closed;g++){
      if(stalled())return;
      sc=findScroller();
      scan();
      // backpressure: keep the scroll from outrunning the renderer.
      // Now keyed on adaptive conc, so fast networks naturally run ahead.
      await waitFor(()=>closed||q.length+active<=Math.max(4,conc*2),60000,30);
      const before=sc.scrollTop;
      sc.scrollTop=Math.min(before+Math.max(200,sc.clientHeight*STEP),sc.scrollHeight);
      await sleep(PAUSE);
      scan();
      const atBottom=sc.scrollTop+sc.clientHeight>=sc.scrollHeight-6;
      if(atBottom){
        for(let k=0;k<6;k++){const h=sc.scrollHeight;await sleep(250);scan();if(sc.scrollHeight!==h)break}
        scan();await drain(60000);
        if(sc.scrollTop+sc.clientHeight>=sc.scrollHeight-6)break;
      }else if(sc.scrollTop===before){stuck++;if(stuck>6)break}else stuck=0;
    }
  }

  async function fillGaps(){
    for(const n of missing()){
      if(closed||stalled())return;
      if(cache[n])continue;
      const sc=findScroller(),T=Math.max(total(),1);
      let el=null;
      for(let t=0;t<14&&!closed;t++){
        el=pageNodes().find(e=>numOf(e)===n);
        if(el)break;
        if(t===0)sc.scrollTop=Math.max(0,(n-0.5)/T*sc.scrollHeight-sc.clientHeight/2);
        else{
          const nums=pageNodes().map(numOf).filter(Boolean);
          if(nums.length){
            const lo=Math.min(...nums),hi=Math.max(...nums);
            sc.scrollTop+= n>hi?sc.clientHeight*0.5:(n<lo?-sc.clientHeight*0.5:0);
          }
        }
        await sleep(220);
      }
      if(!el)continue;
      el.scrollIntoView({block:'center'});
      say(`Waiting for page ${n} (slow network?)`);
      const t0=Date.now();
      while(!cache[n]&&!closed&&Date.now()-t0<45000){
        const e2=pageNodes().find(e=>numOf(e)===n);
        if(!e2){await sleep(200);continue}
        if(!proxyFor(e2)){e2.scrollIntoView({block:'center'});await sleep(400);continue}
        scan();await drain(30000);
        if(!cache[n])await sleep(500);
      }
      prog();
    }
  }

  async function bottomCheck(){
    const sc=findScroller();
    sc.scrollTop=sc.scrollHeight;
    const wait=estTotal()>maxN?20000:1200;
    const t0=Date.now(),m0=maxN;
    while(Date.now()-t0<wait&&!closed){
      await sleep(300);scan();
      if(maxN>m0)break;
    }
    scan();await drain();
  }

  async function sweep(){
    say('Loading pages…');
    await waitFor(()=>pageNodes().length,90000,60);
    let last='',same=0;
    for(let i=0;i<30&&same<4&&!closed;i++){
      const k=findScroller().scrollHeight+':'+pageNodes().length;
      if(k===last)same++;else{same=0;last=k}
      await sleep(150);
    }
    let pass=0;
    while(!closed){
      pass++;
      await sweepDown();
      if(missing().length&&!closed){say(`Filling gaps: ${missing().length} missing`);await fillGaps()}
      const t0=total();
      await sleep(800);scan();await drain();
      await bottomCheck();
      if(!missing().length&&total()===t0)break;
      if(stalled()){stalledFlag=true;break}
      for(const n of missing())nextTry[n]=0;
      if(pass>1)await sleep(1500);
    }
    findScroller().scrollTop=0;
  }

  /* ---------- PDF builder ---------- */
  const enc=new TextEncoder();
  function buildPdf(nums){
    const parts=[],offsets=[];let len=0;
    const push=x=>{const u=typeof x==='string'?enc.encode(x):x;parts.push(u);len+=u.length};
    const obj=(n,b)=>{offsets[n]=len;push(`${n} 0 obj\n${b}\nendobj\n`)};
    const stream=(n,dict,bytes)=>{offsets[n]=len;push(`${n} 0 obj\n<< ${dict} /Length ${bytes.length} >>\nstream\n`);push(bytes);push('\nendstream\nendobj\n')};
    push('%PDF-1.4\n%âãÏÓ\n');
    const N=nums.length,count=2+3*N;
    obj(1,'<< /Type /Catalog /Pages 2 0 R >>');
    obj(2,`<< /Type /Pages /Kids [${nums.map((_,i)=>`${3+i*3} 0 R`).join(' ')}] /Count ${N} >>`);
    for(let i=0;i<N;i++){
      const it=cache[nums[i]],PW=it.pw,PH=it.ph;
      const pg=3+i*3,ct=pg+1,im=pg+2;
      obj(pg,`<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${PW.toFixed(2)} ${PH.toFixed(2)}] /Resources << /XObject << /Im0 ${im} 0 R >> >> /Contents ${ct} 0 R >>`);
      stream(ct,'',enc.encode(`q ${PW.toFixed(2)} 0 0 ${PH.toFixed(2)} 0 0 cm /Im0 Do Q`));
      stream(im,`/Type /XObject /Subtype /Image /Width ${it.w} /Height ${it.h} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode`,it.bytes);
    }
    const xref=len;
    push(`xref\n0 ${count+1}\n0000000000 65535 f \n`);
    for(let n=1;n<=count;n++)push(String(offsets[n]).padStart(10,'0')+' 00000 n \n');
    push(`trailer\n<< /Size ${count+1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF`);
    return new Blob(parts,{type:'application/pdf'});
  }
  const blobToB64=b=>new Promise((res,rej)=>{const r=new FileReader();r.onload=()=>res(String(r.result).split(',')[1]);r.onerror=()=>rej(r.error);r.readAsDataURL(b)});
  async function deliver(blob,name){
    const B=window[BRIDGE.obj];
    if(B&&typeof B[BRIDGE.method]==='function'){say('Sending to app…');B[BRIDGE.method](name,await blobToB64(blob));return}
    const file=new File([blob],name,{type:'application/pdf'});
    try{if(navigator.canShare?.({files:[file]})){await navigator.share({files:[file],title:name});return}}
    catch(e){if(e.name==='AbortError')return}
    const url=URL.createObjectURL(blob);
    const a=$('a','display:none');a.href=url;a.download=name;d.body.append(a);a.click();
    setTimeout(()=>{a.remove();URL.revokeObjectURL(url)},8000);
  }

  (async()=>{
    try{
      await sweep();
      if(closed)return;
      const miss=missing();
      if(miss.length&&stalledFlag&&!opts.allowPartial)return finish({ok:false,stalled:true,missing:miss});
      const keys=Object.keys(cache).map(Number).sort((a,b)=>a-b);
      if(!keys.length)return finish({ok:false,reason:'no pages captured'});
      say(`Building PDF (${keys.length} pages, final conc ${conc})…`);
      await deliver(buildPdf(keys),FILE_NAME);
      await sleep(AFTER_SEND_MS);
      const note=(opts.expected&&opts.expected!==keys.length)?`card says ${opts.expected} pages, got ${keys.length}`:'';
      finish({ok:true,pages:keys.length,missing:miss,note});
    }catch(e){finish({ok:false,reason:e.message})}
  })();

  function finish(res){
    if(done)return;done=true;closed=true;
    resolveFn(res);
  }
  return{promise,abort:()=>finish({aborted:true})};
}

/* =====================  CHAPTER PANEL + AUTOMATION  ===================== */
const css=`
#chp-fab{position:fixed;right:14px;bottom:14px;z-index:2147483645;background:#4af;color:#000;border:0;border-radius:24px;padding:12px 18px;font:bold 14px sans-serif;box-shadow:0 2px 8px #0006}
#chp-box{position:fixed;z-index:2147483645;background:#14161a;color:#eee;font:14px sans-serif;border:2px solid #4af;border-radius:14px;display:none;flex-direction:column;box-shadow:0 8px 30px #000a;overflow:hidden;min-width:220px;min-height:160px;box-sizing:border-box}
#chp-head{display:flex;flex-wrap:wrap;align-items:center;gap:6px;padding:8px 10px;border-bottom:1px solid #2a2e35;cursor:move;touch-action:none;user-select:none;-webkit-user-select:none;background:#1a1d23}
#chp-head b{flex:1;min-width:90px;font-size:14px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
#chp-head button{background:#2a2e35;color:#eee;border:0;border-radius:8px;padding:7px 10px;font-size:12px}
#chp-head button.chp-x{background:#a33}
#chp-head button.chp-auto{background:linear-gradient(135deg,#8b5cf6,#ec4899);font-weight:bold}
#chp-from{width:44px;background:#2a2e35;color:#fff;border:1px solid #444;border-radius:8px;padding:6px 4px;font-size:12px;text-align:center}
#chp-opts{display:flex;flex-wrap:wrap;gap:8px 12px;align-items:center;padding:8px 10px;border-bottom:1px solid #2a2e35;background:#171a1f}
#chp-name{flex:1;min-width:140px;background:#2a2e35;color:#fff;border:1px solid #444;border-radius:8px;padding:7px 8px;font-size:13px}
#chp-q,#chp-sc,#chp-cc{background:#2a2e35;color:#fff;border:1px solid #444;border-radius:8px;padding:6px;font-size:12px}
#chp-opts label{display:flex;gap:6px;align-items:center;font-size:12px;white-space:nowrap;color:#cde}
#chp-opts input[type=checkbox]{width:18px;height:18px}
#chp-opts button{background:#2a2e35;color:#eee;border:0;border-radius:8px;padding:7px 10px;font-size:12px}
#chp-list{flex:1;overflow:auto;padding:8px 10px 24px;display:grid;grid-template-columns:repeat(auto-fill,minmax(210px,1fr));gap:8px;align-content:start}
.chp-card{background:#1f232a;border:1px solid #2f343d;border-radius:10px;padding:10px 12px;display:flex;gap:10px;align-items:center}
.chp-card:active{background:#2a3a4a}
.chp-card.off{opacity:.5}
.chp-tick{width:22px;height:22px;flex:none}
.chp-no{background:#4af;color:#000;font-weight:bold;border-radius:6px;padding:4px 8px;font-size:12px;white-space:nowrap}
.chp-name{flex:1;font-weight:600}
.chp-pg{color:#9aa;font-size:12px;white-space:nowrap}
.chp-msg{padding:16px;color:#9cf;text-align:center}
#chp-rz{position:absolute;right:0;bottom:0;width:30px;height:30px;cursor:nwse-resize;touch-action:none;background:linear-gradient(135deg,transparent 50%,#4af 50%,#4af 58%,transparent 58%,transparent 70%,#4af 70%,#4af 78%,transparent 78%);border-bottom-right-radius:12px}
#chp-pill{position:fixed;left:50%;top:8px;transform:translateX(-50%);z-index:2147483647;background:#14161a;color:#eee;border:2px solid #4af;border-radius:20px;padding:6px 8px 6px 14px;font:600 12px sans-serif;display:flex;gap:10px;align-items:center;box-shadow:0 4px 16px #000a;max-width:92vw}
#chp-pill button{background:#a33;color:#fff;border:0;border-radius:14px;padding:6px 12px;font:bold 12px sans-serif}
#chp-res{position:fixed;inset:0;z-index:2147483647;background:#000c;display:flex;align-items:center;justify-content:center;padding:12px;font:14px sans-serif}
#chp-resbox{width:min(560px,96vw);max-height:92vh;display:flex;flex-direction:column;background:#14161a;color:#eee;border:2px solid #4af;border-radius:16px;overflow:hidden;box-shadow:0 10px 40px #000}
#chp-resbox.good{border-color:#22c55e}
#chp-resbox.warn{border-color:#f59e0b}
#chp-reshead{padding:16px;font-size:18px;font-weight:bold;background:#1a1d23}
.good #chp-reshead{color:#4ade80}
.warn #chp-reshead{color:#fbbf24}
#chp-resbody{flex:1;overflow:auto;padding:12px 16px}
#chp-resbody h4{margin:12px 0 6px;font-size:13px}
.chp-chip{display:inline-block;background:#1f232a;border:1px solid #2f343d;border-radius:6px;padding:3px 8px;margin:2px;font-size:12px}
.chp-line{background:#1f232a;border-left:3px solid #666;border-radius:6px;padding:6px 8px;margin:4px 0;font-size:12px;word-break:break-word}
.chp-line.err{border-color:#ef4444}.chp-line.miss{border-color:#f59e0b}.chp-line.nr{border-color:#60a5fa}.chp-line.note{border-color:#999}
#chp-resbar{display:flex;gap:8px;padding:10px 16px;background:#1a1d23;flex-wrap:wrap}
#chp-resbar button{flex:1;border:0;border-radius:10px;padding:11px;font:bold 13px sans-serif;background:#2a2e35;color:#eee}
#chp-resbar button.pri{background:linear-gradient(135deg,#8b5cf6,#ec4899)}
`;
const st=d.createElement('style');st.textContent=css;d.head.appendChild(st);
const fab=d.createElement('button');fab.id='chp-fab';fab.textContent='📚 Chapters';
const box=d.createElement('div');box.id='chp-box';
const head=d.createElement('div');head.id='chp-head';
const title=d.createElement('b');title.textContent='Chapters';
const back=d.createElement('button');back.textContent='← Back';
const refresh=d.createElement('button');refresh.textContent='Refresh';
const from=d.createElement('input');from.id='chp-from';from.type='number';from.min=0;from.value=1;from.title='Start from chapter #';
const autoBtn=d.createElement('button');autoBtn.textContent='▶ Auto';autoBtn.className='chp-auto';
const mini=d.createElement('button');mini.textContent='— Min';
const close=d.createElement('button');close.textContent='✕ Close';close.className='chp-x';
head.append(title,back,refresh,from,autoBtn,mini,close);

const opts=d.createElement('div');opts.id='chp-opts';

let curBook='';
const readNames=()=>{try{return JSON.parse(localStorage.getItem('__chp_names')||'{}')||{}}catch{return {}}};
const nameInp=d.createElement('input');nameInp.id='chp-name';nameInp.type='text';nameInp.placeholder='File name prefix (auto: book title)';
nameInp.value='';
nameInp.oninput=()=>{
 if(!curBook)return;
 try{const m=readNames();m[curBook]=nameInp.value;localStorage.setItem('__chp_names',JSON.stringify(m))}catch{}
};
const qSel=d.createElement('select');qSel.id='chp-q';
[['Fast 1400',1400],['Good 1800',1800],['HD 2000',2000],['Max 2800',2800]].forEach(([l,v])=>qSel.append(new Option(l,v)));
let savedQ=null;try{savedQ=localStorage.getItem('__chp_q')}catch{}
qSel.value=savedQ||'1800';
qSel.onchange=()=>{try{localStorage.setItem('__chp_q',qSel.value)}catch{}};

const scSel=d.createElement('select');scSel.id='chp-sc';scSel.title='Scroll speed';
[['Scroll: Normal','n'],['Scroll: Fast','f']].forEach(([l,v])=>scSel.append(new Option(l,v)));
let savedSc=null;try{savedSc=localStorage.getItem('__chp_sc')}catch{}
scSel.value=savedSc==='f'?'f':'n';
scSel.onchange=()=>{try{localStorage.setItem('__chp_sc',scSel.value)}catch{}};

/* The "Parallel" dropdown is now a CEILING, not a fixed value.
   Default Auto lets the adaptive limiter decide. */
const ccSel=d.createElement('select');ccSel.id='chp-cc';ccSel.title='Max parallel renders (adaptive ceiling)';
[['Parallel: Auto','auto'],['Max: 6','6'],['Max: 10','10'],['Max: 24','24']].forEach(([l,v])=>ccSel.append(new Option(l,v)));
let savedCc=null;try{savedCc=localStorage.getItem('__chp_cc')}catch{}
ccSel.value=(savedCc&&['auto','6','10','24'].includes(savedCc))?savedCc:'auto';
ccSel.onchange=()=>{try{localStorage.setItem('__chp_cc',ccSel.value)}catch{}};

const zeroLbl=d.createElement('label');
const zeroChk=d.createElement('input');zeroChk.type='checkbox';
zeroLbl.append(zeroChk,d.createTextNode('Chapter 0 present'));
zeroChk.onchange=()=>{from.value=zeroChk.checked?0:1};
const allBtn=d.createElement('button');allBtn.textContent='✔ All';
const noneBtn=d.createElement('button');noneBtn.textContent='✖ None';
opts.append(nameInp,qSel,scSel,ccSel,zeroLbl,allBtn,noneBtn);

const list=d.createElement('div');list.id='chp-list';
const rz=d.createElement('div');rz.id='chp-rz';
box.append(head,opts,list,rz);d.body.append(fab,box);

const pill=d.createElement('div');pill.id='chp-pill';
const pillTxt=d.createElement('span');
const pillBtn=d.createElement('button');
pill.append(pillTxt,pillBtn);
function setPill(t,btn,fn){pillTxt.textContent=t;pillBtn.textContent=btn;pillBtn.onclick=fn;if(!pill.isConnected)d.body.append(pill)}
function hidePill(){pill.remove()}

function center(){
 const vw=innerWidth,vh=innerHeight;
 const w=Math.min(vw*0.9,520),h=Math.min(vh*0.65,520);
 box.style.width=w+'px';box.style.height=h+'px';
 box.style.left=Math.max(0,(vw-w)/2)+'px';
 box.style.top=Math.max(0,(vh-h)/2)+'px';
}
center();

let drag=null;
head.addEventListener('pointerdown',e=>{
 if(['BUTTON','INPUT'].includes(e.target.tagName))return;
 const r=box.getBoundingClientRect();
 drag={dx:e.clientX-r.left,dy:e.clientY-r.top};
 head.setPointerCapture(e.pointerId);
});
head.addEventListener('pointermove',e=>{
 if(!drag)return;
 const w=box.offsetWidth;
 let x=e.clientX-drag.dx,y=e.clientY-drag.dy;
 x=Math.min(Math.max(-w+60,x),innerWidth-60);
 y=Math.min(Math.max(0,y),innerHeight-40);
 box.style.left=x+'px';box.style.top=y+'px';
});
const endDrag=()=>{drag=null};
head.addEventListener('pointerup',endDrag);
head.addEventListener('pointercancel',endDrag);

let rs=null;
rz.addEventListener('pointerdown',e=>{
 rs={x:e.clientX,y:e.clientY,w:box.offsetWidth,h:box.offsetHeight};
 rz.setPointerCapture(e.pointerId);e.preventDefault();
});
rz.addEventListener('pointermove',e=>{
 if(!rs)return;
 box.style.width=Math.max(220,rs.w+(e.clientX-rs.x))+'px';
 box.style.height=Math.max(160,rs.h+(e.clientY-rs.y))+'px';
});
const endRs=()=>{rs=null};
rz.addEventListener('pointerup',endRs);
rz.addEventListener('pointercancel',endRs);

function getCards(){
 return [...d.querySelectorAll('[class*="nonAccordionCard"]')].map(el=>{
  const t=(el.innerText||'').split('\n').map(s=>s.trim()).filter(Boolean);
  const no=t.find(x=>/^CH-?\s*\d+/i.test(x))||'';
  const pg=t.find(x=>/^\d+\s*-\s*\d+$/.test(x))||'';
  const name=t.filter(x=>x!==no&&x!==pg).join(' ');
  return {el,no,name,pg};
 }).filter(c=>c.name||c.no);
}

function getBookTitle(){
 const clean=s=>String(s||'').replace(/\s+/g,' ').trim();
 try{
  const card=d.querySelector('[class*="nonAccordionCard"]');
  const fk=card&&Object.keys(card).find(x=>x.startsWith('__reactFiber$'));
  if(fk){
   for(let f=card[fk],n=0;f&&n<80;f=f.return,n++){
    const p=f.memoizedProps;if(!p)continue;
    const t=p.book&&typeof p.book.title==='string'?p.book.title:'';
    if(clean(t))return clean(t);
   }
  }
 }catch{}
 try{
  const e=d.querySelector('[class*="titleWrapper"]');
  if(e&&clean(e.innerText))return clean(e.innerText);
  for(const h of d.querySelectorAll('h1,h2,h3')){
   const r=h.getBoundingClientRect();
   if(r.width>0&&r.height>0&&clean(h.innerText))return clean(h.innerText);
  }
 }catch{}
 return '';
}
function syncBookName(){
 if(auto)return;
 const t=getBookTitle()||curBook;
 if(t&&t!==curBook){
  curBook=t;
  const m=readNames();
  nameInp.value=(m[t]!=null)?m[t]:t;
 }else if(!nameInp.value&&!curBook){
  nameInp.value=(d.title||'').split('|')[0].trim();
 }
}

const unticked=new Set();
let cardCount=0;
function updTitle(){
 if(!cardCount){title.textContent='Chapters';return}
 title.textContent=`Chapters (${cardCount-[...unticked].filter(i=>i<cardCount).length}/${cardCount})`;
}
function render(){
 list.innerHTML='';
 const cards=getCards();
 if(!cards.length){
  const m=d.createElement('div');m.className='chp-msg';
  m.textContent='No chapter list on this screen. Tap "← Back" to return to the book page, then Refresh.';
  list.appendChild(m);cardCount=0;updTitle();syncBookName();return;
 }
 syncBookName();
 if(cards.length!==cardCount)unticked.clear();
 cardCount=cards.length;
 updTitle();
 cards.forEach((c,idx)=>{
  const x=d.createElement('div');x.className='chp-card'+(unticked.has(idx)?' off':'');
  const tk=d.createElement('input');tk.type='checkbox';tk.className='chp-tick';tk.checked=!unticked.has(idx);
  tk.onclick=e=>e.stopPropagation();
  tk.onchange=()=>{if(tk.checked)unticked.delete(idx);else unticked.add(idx);x.classList.toggle('off',!tk.checked);updTitle()};
  const a=d.createElement('span');a.className='chp-no';a.textContent=c.no||'•';
  const b=d.createElement('span');b.className='chp-name';b.textContent=c.name;
  const p=d.createElement('span');p.className='chp-pg';p.textContent=c.pg?('p. '+c.pg):'';
  x.append(tk,a,b,p);
  x.onclick=()=>{if(auto)return;minimize();c.el.scrollIntoView({block:'center'});c.el.click()};
  list.appendChild(x);
 });
}
allBtn.onclick=()=>{unticked.clear();render()};
noneBtn.onclick=()=>{const n=getCards().length;for(let i=0;i<n;i++)unticked.add(i);render()};

function showResult(info){
 d.getElementById('chp-res')?.remove();
 const {results,notRun,stopped,labels,off}=info;
 const okRes=results.filter(r=>r.status==='ok');
 const missRes=results.filter(r=>r.status==='missing');
 const errRes=results.filter(r=>r.status==='error');
 const noteRes=results.filter(r=>r.note&&r.status==='ok');
 const clean=!stopped&&!missRes.length&&!errRes.length&&!notRun.length;

 const ov=d.createElement('div');ov.id='chp-res';
 const rb=d.createElement('div');rb.id='chp-resbox';rb.className=clean?'good':'warn';
 const hd=d.createElement('div');hd.id='chp-reshead';
 hd.textContent=clean?`✔ All ${results.length} chapter${results.length===1?'':'s'} saved successfully`
   :(stopped?'⏹ Stopped — ':'⚠ Finished with issues — ')+`${okRes.length+missRes.length} saved, ${errRes.length} failed`+(notRun.length?`, ${notRun.length} not run`:'');
 const bd=d.createElement('div');bd.id='chp-resbody';
 const sec=(t,items,cls)=>{
  if(!items.length)return;
  const h=d.createElement('h4');h.textContent=t;bd.append(h);
  items.forEach(s=>{const l=d.createElement('div');l.className='chp-line '+cls;l.textContent=s;bd.append(l)});
 };
 if(okRes.length){
  const h=d.createElement('h4');h.textContent=`✔ Saved fully (${okRes.length})`;bd.append(h);
  okRes.forEach(r=>{const c=d.createElement('span');c.className='chp-chip';c.textContent=`${r.label.split(' ')[0]||r.chNo} · ${r.pages}p`;bd.append(c)});
 }
 sec(`⚠ Saved but pages MISSING (${missRes.length})`,missRes.map(r=>`${r.label} — missing pages: ${r.missing.join(', ')}`),'miss');
 sec(`✖ NOT saved — errors (${errRes.length})`,errRes.map(r=>`${r.label} — ${r.reason}`),'err');
 sec(`⏭ Not run (${notRun.length})`,notRun.map(i=>labels[i]||`Chapter ${i+off}`),'nr');
 sec(`ℹ Page-count notes (${noteRes.length})`,noteRes.map(r=>`${r.label} — ${r.note}`),'note');

 const bar=d.createElement('div');bar.id='chp-resbar';
 const fails=[...new Set([...missRes,...errRes].map(r=>r.idx).concat(notRun))];
 if(fails.length){
  const rt=d.createElement('button');rt.className='pri';rt.textContent=`↻ Tick failed only (${fails.length})`;
  rt.onclick=()=>{
   const n=getCards().length||cardCount;
   unticked.clear();for(let i=0;i<n;i++)if(!fails.includes(i))unticked.add(i);
   ov.remove();hidePill();show();
  };
  bar.append(rt);
 }
 const ok=d.createElement('button');ok.textContent='Close';
 ok.onclick=()=>{ov.remove();hidePill();show()};
 bar.append(ok);
 rb.append(hd,bd,bar);ov.append(rb);d.body.append(ov);
}

let auto=null,activeRun=null;
const safeName=s=>s.replace(/[\\/:*?"<>|]+/g,'-').replace(/\s+/g,' ').trim().slice(0,100);

async function runAuto(){
 if(auto)return;
 const allCards=getCards();
 const total=allCards.length;
 if(!total){alert('Open the chapter list screen first, then press Auto.');return}
 syncBookName();
 const off=zeroChk.checked?0:1;
 const fv=parseInt(from.value,10);
 const startAt=Math.min(total-1,Math.max(0,(isNaN(fv)?off:fv)-off));
 const queue=[];
 for(let i=startAt;i<total;i++)if(!unticked.has(i))queue.push(i);
 if(!queue.length){alert('No chapter is ticked. Tick at least one chapter.');return}
 const labels=allCards.map(c=>`${c.no} ${c.name}`.trim());
 const book=nameInp.value.trim();
 const quality=+qSel.value||1800;
 const fastScroll=scSel.value==='f';
 const step=fastScroll?0.6:0.4;
 const pause=fastScroll?90:140;
 /* Translate the ceiling dropdown into engine options */
 const ccVal=ccSel.value;
 const concOpts=ccVal==='auto'
   ? {conc:6,concMin:2,concMax:16}
   : {conc:+ccVal,concMin:2,concMax:+ccVal};
 auto={stop:false};
 autoBtn.textContent='■ Stop';
 minimize();
 const stopFn=()=>{if(!auto)return;auto.stop=true;activeRun?.abort();setPill('Stopping…','…',()=>{})};
 setPill(`Starting… (${queue.length} chapters ticked)`,'■ Stop',stopFn);
 const results=[];

 const openIdx=async(i,tag)=>{
   let cards=await waitFor(()=>{const c=getCards();return c.length?c:null},8000);
   if(!cards){history.back();await sleep(800);cards=await waitFor(()=>{const c=getCards();return c.length?c:null},8000)}
   if(!cards)return{err:'chapter list not found',fatal:true};
   await waitFor(()=>!pageNodes().length,8000);
   cards=getCards();
   const c=cards[i];
   if(!c)return{err:'chapter card missing',fatal:true};
   setPill(`${tag} · opening…`,'■ Stop',stopFn);
   c.el.scrollIntoView({block:'center'});c.el.click();
   const opened=await waitFor(()=>pageNodes().length,60000);
   if(!opened)return{err:'pages did not load',c};
   return{c};
 };

 for(let k=0;k<queue.length&&!auto.stop;k++){
   const i=queue[k];
   const chNo=i+off;
   const tag=`Ch ${chNo} (${k+1}/${queue.length})`;
   const label=labels[i]||`Chapter ${chNo}`;

   const cache={};
   let res=null,lastErr='',fatal=false;
   for(let attempt=1;attempt<=3&&!auto.stop;attempt++){
     if(attempt>1){
       setPill(`${tag} · retry ${attempt}/3 (kept ${Object.keys(cache).length} pages)`.slice(0,70),'■ Stop',stopFn);
       history.back();await sleep(2000);
     }
     const o=await openIdx(i,tag);
     if(auto.stop)break;
     if(o.fatal){lastErr=o.err;fatal=true;break}
     if(o.err){lastErr=o.err;continue}
     const c=o.c;
     let expected=0;
     const m=(c.pg||'').match(/^(\d+)\s*-\s*(\d+)$/);
     if(m)expected=(+m[2])-(+m[1])+1;
     const fileName=safeName(`${book?book+' - ':''}${c.no} ${c.name}`||`chapter ${chNo}`)+'.pdf';
     activeRun=pdfRun({fileName,quality,expected,cache,step,pause,...concOpts,allowPartial:attempt===3,onStatus:s=>setPill(`${tag} · ${s}`.slice(0,70),'■ Stop',stopFn)});
     res=await activeRun.promise;
     activeRun=null;
     if(res.aborted||auto.stop){auto.stop=true;break}
     if(res.stalled){lastErr=`stalled, missing pages ${res.missing.join(', ')}`;res=null;continue}
     break;
   }
   for(const key in cache)delete cache[key];
   if(auto.stop)break;
   if(fatal){results.push({idx:i,chNo,label,status:'error',reason:lastErr});break}
   if(!res){
     results.push({idx:i,chNo,label,status:'error',reason:lastErr||'failed'});
     history.back();await sleep(800);continue;
   }
   if(res.ok){
     if(res.missing?.length)results.push({idx:i,chNo,label,status:'missing',pages:res.pages,missing:res.missing,note:res.note});
     else results.push({idx:i,chNo,label,status:'ok',pages:res.pages,note:res.note});
     setPill(`${tag} · saved ✓ (${res.pages} pages)`,'■ Stop',stopFn);
   }else results.push({idx:i,chNo,label,status:'error',reason:res.reason||'failed'});

   history.back();
   await sleep(700);
 }

 const stopped=auto.stop;
 auto=null;autoBtn.textContent='▶ Auto';
 const notRun=queue.filter(i=>!results.some(r=>r.idx===i));
 console.log('[AUTO]',{results,notRun});
 hidePill();
 showResult({results,notRun,stopped,labels,off});
}
autoBtn.onclick=()=>{auto?(auto.stop=true,activeRun?.abort()):runAuto()};

function show(){render();box.style.display='flex';fab.style.display='none'}
function minimize(){box.style.display='none';fab.style.display=auto?'none':'block'}
function onResize(){
 const r=box.getBoundingClientRect();
 if(r.right>innerWidth||r.bottom>innerHeight)center();
}
function destroy(){
 if(auto){auto.stop=true;activeRun?.abort()}
 removeEventListener('resize',onResize);
 d.getElementById('chp-res')?.remove();
 box.remove();fab.remove();st.remove();pill.remove();
 delete window.__chPanel;
}
fab.onclick=show;mini.onclick=minimize;close.onclick=destroy;refresh.onclick=render;
back.onclick=()=>{history.back();setTimeout(render,900)};
addEventListener('resize',onResize);
window.__chPanel={show,hide:minimize,destroy};
show();
})();