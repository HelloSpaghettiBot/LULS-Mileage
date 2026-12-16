import React,{useState,useEffect,useMemo,useCallback,useRef,type FormEvent} from 'react';
import {createRoot} from 'react-dom/client';
import {MileageDB,save} from './storage';
import {type Resource,type LocalRecord,type Kind,type Trip,type Classification,newTrip,distance,distanceDecimal,miles,localDateKey,reimbursementMinor,tripsCSV,importCSV,decimal,milesToMeters,scheduleMatches} from './domain';
import './style.css';
import {RoutePlanner,TripRoute,RouteMap} from './maps';
import {mapApi} from './providers';
import {businessPDF} from './reports';

const money=(minor:number)=>(minor/100).toLocaleString(undefined,{style:'currency',currency:'USD'});
function download(name:string,data:string|Blob,type='application/json'){
  const url=URL.createObjectURL(data instanceof Blob?data:new Blob([data],{type}));const a=document.createElement('a');a.href=url;a.download=name;a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
}
function Icon({name}:{name:string}){
  const paths:Record<string,string>={Map:'M3 5l6-2 6 2 6-2v16l-6 2-6-2-6 2zM9 3v16M15 5v16',Home:'M3 10 12 3l9 7v11h-6v-7H9v7H3z',Drives:'M4 17 9 7l6 10 5-10M4 21h16',Reports:'M5 3h14v18H5zM8 8h8M8 12h8M8 16h5',Vehicles:'m3 15 2-8h14l2 8M3 15h18v5h-3v-3H6v3H3z',Settings:'M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8M12 2v3m0 14v3M2 12h3m14 0h3M5 5l2 2m10 10 2 2M5 19l2-2M17 7l2-2'};
  return <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={paths[name]||paths.Drives}/></svg>;
}
function App(){
  const [planner,setPlanner]=useState(false);
  const [loading,setLoading]=useState(true),[screen,setScreen]=useState('Home');
  const [records,setRecords]=useState<LocalRecord[]>([]);
  const [error,setError]=useState(''),[notice,setNotice]=useState(''),[editor,setEditor]=useState<{kind:Kind;value:Resource}|null>(null);
  const [busy,setBusy]=useState(false),[filter,setFilter]=useState('all'),[search,setSearch]=useState('');
  const [from,setFrom]=useState(''),[until,setUntil]=useState(''),[vehicle,setVehicle]=useState(''),[source,setSource]=useState('');
  const [selected,setSelected]=useState<Set<string>>(new Set()),[undo,setUndo]=useState<Trip[]>([]),[preview,setPreview]=useState<Trip[]|null>(null);
  const [settingsTab,setSettingsTab]=useState<Kind|'account'>('account'),[rulePreview,setRulePreview]=useState<{trip:Trip;classification:Classification;reason:string}[]|null>(null);
  const [dark,setDark]=useState(localStorage.getItem('mileage-theme')==='dark');
  const db=useMemo(()=>new MileageDB('guest',false),[]);
  const api=mapApi;
  const action=async(fn:()=>Promise<void>)=>{setBusy(true);setError('');try{await fn();}catch(e){setError(e instanceof Error?e.message:String(e));}finally{setBusy(false);}};
  const refresh=useCallback(async()=>{setRecords(await db.records.toArray());},[db]);
  useEffect(()=>{void (async()=>{
    try {
      // Copy locally cached account libraries without login or contacting the retired API.
      const names=(await db.meta.get('localMigrationV2'))?[]:(await MileageDB.getDatabaseNames()).filter(name=>name.startsWith('luls-mileage-v1-')&&name!=='luls-mileage-v1-guest');
      for(const name of names){const old=new MileageDB(name.slice('luls-mileage-v1-'.length),false);try{
        for(const row of await old.records.toArray())if(!await db.records.get(row.key))await db.records.put(row);
      }finally{old.close();}}
      await db.meta.put({key:'localMigrationV2',value:true});localStorage.removeItem('mileage-identity');await db.outbox.clear();await db.conflicts.clear();await refresh();
    }catch(e){setError('Local storage unavailable: '+String(e));}finally{setLoading(false);}
  })();const timer=setInterval(()=>void refresh(),1500);return()=>{clearInterval(timer);db.close();};},[db,refresh]);
  useEffect(()=>{document.documentElement.dataset.theme=dark?'dark':'light';localStorage.setItem('mileage-theme',dark?'dark':'light');},[dark]);
  const trips=records.filter(r=>r.kind==='trip'&&!r.payload.deleted).map(r=>r.payload as Trip).sort((a,b)=>b.started_at.localeCompare(a.started_at));
  const vehicles=records.filter(r=>r.kind==='vehicle'&&!r.payload.deleted).map(r=>r.payload);
  const filtered=trips.filter(t=>(filter==='all'||t.classification===filter)&&(!from||localDateKey(t.started_at)>=from)&&(!until||localDateKey(t.started_at)<=until)&&(!vehicle||t.vehicle_id===vehicle)&&(!source||t.source===source)&&[t.origin,t.destination,t.purpose,t.notes||'',t.customer||'',t.employer||''].join(' ').toLowerCase().includes(search.toLowerCase()));
  const month=localDateKey(new Date().toISOString()).slice(0,7),monthTrips=trips.filter(t=>localDateKey(t.started_at).slice(0,7)===month);
  const reportValid=!from||!until||from<=until;
  const business=trips.filter(t=>t.classification==='business'&&(!from||localDateKey(t.started_at)>=from)&&(!until||localDateKey(t.started_at)<=until));
  const classify=async(ts:Trip[],type:Classification)=>{setUndo(ts.map(t=>({...t})));for(const t of ts)await save(db,'trip',{...t,classification:type,provenance:'user'});await refresh();};
  const addTrip=()=>setEditor({kind:'trip',value:{...newTrip(),rate:localStorage.getItem('mileage-rate')||'0'}});
  const previewRules=()=>{
    const rules=records.filter(r=>r.kind==='rule'&&r.payload.enabled&&!r.payload.deleted).sort((a,b)=>Number(a.payload.priority)-Number(b.payload.priority)||a.id.localeCompare(b.id));
    const schedules=records.filter(r=>r.kind==='schedule'&&r.payload.enabled&&!r.payload.deleted).sort((a,b)=>a.id.localeCompare(b.id));
    const suggestions:{trip:Trip;classification:Classification;reason:string}[]=[];
    for(const t of trips.filter(t=>t.classification==='unclassified')){
      const r=rules.find(r=>(!r.payload.origin||String(r.payload.origin).toLowerCase()===t.origin.toLowerCase())&&(!r.payload.destination||String(r.payload.destination).toLowerCase()===t.destination.toLowerCase()));
      const s=r?undefined:schedules.find(s=>scheduleMatches(t,s.payload));const chosen=r||s;
      if(chosen)suggestions.push({trip:t,classification:chosen.payload.classification as Classification,reason:String(chosen.payload.name)});
    }setRulePreview(suggestions);
  };
  if(loading)return <div className="loading">Opening your mileage workspace…</div>;
  const nav=['Home','Map','Drives','Reports','Vehicles','Settings'];
  const active=nav.includes(screen)?screen:nav[0];
  return <div className="app">
    <aside className="sidebar"><a className="brand" href="#" onClick={e=>{e.preventDefault();setScreen(nav[0]);}}><img src={`${import.meta.env.BASE_URL}icon.svg`} alt=""/><span>LULS<span className="brand-sub">MILEAGE</span></span></a>
      <div className="workspace-label">YOUR PRIVATE LOGBOOK</div>
      <nav aria-label="Main navigation">{nav.map(name=><button key={name} className={active===name?'nav active':'nav'} onClick={()=>setScreen(name)}><Icon name={name}/><span>{name}</span>{name==='Drives'&&trips.some(t=>t.classification==='unclassified')&&<small>{trips.filter(t=>t.classification==='unclassified').length}</small>}</button>)}</nav>
      <div className="sidebar-bottom"><span className="privacy-dot"/> No ads. No trip limits.<p>Your records stay yours.</p><button className="text-button" onClick={()=>{setScreen('Settings');setSettingsTab('account');}}>Privacy & backup ↗</button></div>
    </aside>
    <main><header className="topbar"><span>Personal mileage workspace</span><div><span className="privacy-dot"/><span role="status">Saved on this device · No login</span></div></header>
      <div className="page"><div className="page-heading"><div><p className="eyebrow">{new Date().toLocaleDateString(undefined,{month:'long',year:'numeric'})}</p><h1>{active==='Home'?'Every mile, accounted for.':active}</h1><p className="muted">{active==='Home'?'A clear view of where you’ve been and what comes next.':active==='Drives'?'Review, organize and correct your drive history.':active==='Reports'?'Miles, rates and reimbursement. Export a PDF to share.':active==='Vehicles'?'One logbook for every vehicle you use.':'Make this workspace your own.'}</p></div>{<div className="actions"><button className="secondary" onClick={()=>{setPlanner(true);}}>Calculate road mileage</button><button className="primary" onClick={addTrip}>＋ Add drive</button></div>}</div>
        {error&&<div role="alert" className="alert error">{error}<button aria-label="Dismiss error" onClick={()=>setError('')}>×</button></div>}
        {notice&&<div role="status" className="alert">{notice}<button aria-label="Dismiss message" onClick={()=>setNotice('')}>×</button></div>}
        {undo.length>0&&<div className="alert">Updated {undo.length} drive{undo.length!==1?'s':''}. <button onClick={()=>void action(async()=>{for(const t of undo)await save(db,'trip',t);setUndo([]);await refresh();})}>Undo</button><button aria-label="Dismiss undo" onClick={()=>setUndo([])}>×</button></div>}
        {active==='Home'&&<>
          <section className="stats" aria-label="This month’s totals"><div className="stat featured"><span>Total miles this month</span><strong>{miles(monthTrips.reduce((s,t)=>s+distance(t),0))}<small>mi</small></strong><div>{monthTrips.length} drives in your logbook <span>↗</span></div></div>
            {(['business','personal','unclassified'] as const).map(type=><div className="stat" key={type}><span><i className={'dot '+type}/>{type==='unclassified'?'Needs review':type.replace(/^./,c=>c.toUpperCase())}</span><strong>{miles(monthTrips.filter(t=>t.classification===type).reduce((s,t)=>s+distance(t),0))}<small>mi</small></strong><div>{monthTrips.filter(t=>t.classification===type).length} drives</div></div>)}</section>
          <div className="home-grid"><section className="panel"><div className="section-heading"><div><p className="eyebrow">ONE DRIVE AT A TIME</p><h2>Your review queue <span className="count">{trips.filter(t=>t.classification==='unclassified').length}</span></h2></div><button className="text-button" onClick={()=>{setFilter('unclassified');setScreen('Drives');}}>View all ↗</button></div>
            {trips.filter(t=>t.classification==='unclassified').slice(0,4).map(t=><TripCard key={t.id} trip={t} open={()=>setEditor({kind:'trip',value:t})} classify={c=>void action(()=>classify([t],c))}/>)}
            {!trips.some(t=>t.classification==='unclassified')&&<div className="empty"><span className="empty-symbol">✓</span><h3>You’re all caught up.</h3><p>Add a drive or import a CSV to get started. Devices keep separate local records.</p><button className="secondary" onClick={addTrip}>Add your first drive</button></div>}
          </section><div className="right-column"><section className="recorder panel"><span className="tag">BROWSER CAPABILITIES</span><h2>Your logbook, anywhere.</h2><p>Automatic background recording requires the Android app. This browser, including iPhone Safari, cannot record drives in the background.</p><p>Enter trips manually here. Keep your phone’s original records backed up.</p><button className="secondary" onClick={addTrip}>Enter a drive <span>↗</span></button></section><section className="panel reimbursement"><p className="eyebrow">THIS MONTH · BUSINESS</p><h2>{money(monthTrips.filter(t=>t.classification==='business').reduce((s,t)=>s+reimbursementMinor(distanceDecimal(t),t.rate),0))}</h2><p className="muted">Employer reimbursement estimate at each trip’s saved rate. No tax eligibility is implied.</p><button className="text-button" onClick={()=>setScreen('Reports')}>Build a report ↗</button></section></div></div>
        </>}
        {active==='Drives'&&<>
          <div className="panel filterbar"><label className="search">Search drives<input placeholder="Place, purpose, notes…" value={search} onChange={e=>setSearch(e.target.value)}/></label><label>From<input type="date" value={from} onChange={e=>setFrom(e.target.value)}/></label><label>Through<input type="date" value={until} onChange={e=>setUntil(e.target.value)}/></label>
            <label>Vehicle<select value={vehicle} onChange={e=>setVehicle(e.target.value)}><option value="">All vehicles</option>{vehicles.map(v=><option value={v.id} key={v.id}>{String(v.name)}</option>)}</select></label><label>Source<select value={source} onChange={e=>setSource(e.target.value)}><option value="">Every source</option>{[...new Set(trips.map(t=>t.source))].map(s=><option key={s}>{s}</option>)}</select></label></div>
          <div className="tabs" role="group" aria-label="Classification filter">{['all','unclassified','business','personal'].map(f=><button key={f} className={filter===f?'selected':''} onClick={()=>setFilter(f)}>{f==='all'?'All drives':f==='unclassified'?'Needs review':f.replace(/^./,c=>c.toUpperCase())}</button>)}<span>{filtered.length} drives · {miles(filtered.reduce((s,t)=>s+distance(t),0))} mi</span></div>
          {selected.size>0&&<div className="bulk"><strong>{selected.size} selected</strong><button onClick={()=>void action(()=>classify(filtered.filter(t=>selected.has(t.id)),'business'))}>Business</button><button onClick={()=>void action(()=>classify(filtered.filter(t=>selected.has(t.id)),'personal'))}>Personal</button><button onClick={()=>setSelected(new Set())}>Clear selection</button></div>}
          <section className="panel drive-list">{filtered.slice(0,200).map(t=><div className="drive-select" key={t.id}><input type="checkbox" aria-label={`Select drive ${t.origin||t.started_at}`} checked={selected.has(t.id)} onChange={e=>setSelected(prev=>{const next=new Set(prev);e.target.checked?next.add(t.id):next.delete(t.id);return next;})}/><TripCard trip={t} open={()=>setEditor({kind:'trip',value:t})} classify={c=>void action(()=>classify([t],c))}/></div>)}{!filtered.length&&<div className="empty"><h3>No drives in this view.</h3><p>Change the filters or add a drive.</p></div>}{filtered.length>200&&<p>Showing the first 200 matches. Narrow the dates to review older records.</p>}</section>
          <div className="actions"><button className="secondary" onClick={()=>document.getElementById('csv-upload')?.click()}>Import CSV</button><button className="secondary" onClick={()=>download('luls-mileage.csv',tripsCSV(filtered),'text/csv')}>Export this view</button><input id="csv-upload" hidden type="file" accept=".csv,text/csv" onChange={e=>{const file=e.target.files?.[0];if(file)void action(async()=>setPreview(await importCSV(await file.text())));e.target.value='';}}/></div>
        </>}
        {active==='Map'&&<section className="panel"><h2>OpenStreetMap</h2><p>Explore the map or calculate a road route. Tiles need internet; saved mileage remains local.</p><RouteMap segments={[]}/><button className="primary" onClick={()=>setPlanner(true)}>Plan a drive</button></section>}
        {active==='Reports'&&<section className="panel report-builder"><h2>Business mileage & reimbursement</h2><p>Choose a period, then export a local PDF with every business drive, saved rate, mileage reimbursement, parking, tolls and totals.</p><div className="filterbar"><label>From<input type="date" value={from} onChange={e=>setFrom(e.target.value)}/></label><label>Through<input type="date" value={until} onChange={e=>setUntil(e.target.value)}/></label></div>
          {!reportValid&&<p role="alert">End date must be on or after the start.</p>}
          <p><strong>{business.length}</strong> business drives · {miles(business.reduce((s,t)=>s+distance(t),0))} mi · {money(business.reduce((s,t)=>s+reimbursementMinor(distanceDecimal(t),t.rate)+(t.parking_minor||0)+(t.tolls_minor||0),0))}</p>
          <div className="actions"><button className="primary" disabled={!reportValid||!business.length} onClick={()=>download('luls-mileage-business.pdf',businessPDF(business,`${from||'Start of history'} through ${until||'latest'}`),'application/pdf')}>Export business PDF</button><button className="secondary" disabled={!reportValid||!business.length} onClick={()=>download('luls-business-mileage.csv',tripsCSV(business),'text/csv')}>Download business CSV</button></div><p className="muted">Reports exclude personal drives, private notes and raw GPS coordinates. Keep a JSON backup of your full history in Settings.</p>
        </section>}
        {active==='Vehicles'&&<><div className="actions"><button className="primary" onClick={()=>setEditor({kind:'vehicle',value:{id:crypto.randomUUID(),name:'',details:'',archived:false,deleted:false}})}>＋ Add vehicle</button></div><div className="vehicle-grid">{vehicles.map(v=><section className="panel vehicle" key={v.id}><Icon name="Vehicles"/><span className="tag">{v.archived?'ARCHIVED':'AVAILABLE'}</span><h2>{String(v.name)}</h2><p>{String(v.details||'')}</p><strong>{miles(trips.filter(t=>t.vehicle_id===v.id).reduce((s,t)=>s+distance(t),0))} mi</strong><div className="actions"><button className="text-button" onClick={()=>setEditor({kind:'vehicle',value:v})}>Edit vehicle</button><button className="text-button" onClick={()=>void action(async()=>{await save(db,'vehicle',{...v,archived:!v.archived});await refresh();})}>{v.archived?'Restore':'Archive'}</button></div></section>)}</div>{!vehicles.length&&<section className="panel empty"><h3>Your garage is empty.</h3><p>Add a vehicle to keep separate mileage totals.</p></section>}</>}
        {active==='Settings'&&<><div className="tabs">{(['account','location','schedule','rule'] as const).map(t=><button key={t} className={settingsTab===t?'selected':''} onClick={()=>setSettingsTab(t)}>{t==='account'?'Privacy & backup':t==='location'?'Named locations':t==='schedule'?'Work hours':'Route rules'}</button>)}</div>
          {settingsTab==='account'?<div className="settings-grid"><section className="panel"><h2>Your local logbook</h2><p>No account or server. Drives stay in this browser; Android keeps its own library. Share exported PDF reports yourself. Browser data can be cleared or evicted, so keep backups.</p></section>
          <section className="panel"><h2>Preferences & backup</h2><label>Theme<select value={dark?'dark':'light'} onChange={e=>setDark(e.target.value==='dark')}><option value="light">Light</option><option value="dark">Dark</option></select></label><label>Employer USD per mile, for future drives<input type="number" min="0" max="100" step="0.0001" defaultValue={localStorage.getItem('mileage-rate')||'0'} onBlur={e=>void action(async()=>{const value=decimal(e.target.value,100);if(value.split('.')[1]?.length>4)throw Error('Rates allow up to four decimal places.');localStorage.setItem('mileage-rate',value);setNotice('Rate saved for future drives. Edit existing drives to change their saved rate.');})}/></label><button className="secondary" onClick={()=>void action(async()=>download('luls-mileage-local-backup.json',JSON.stringify({format:'luls-mileage-web-backup',version:1,records:await db.records.toArray()},null,2)))}>Export JSON backup</button>
          <label>Restore browser JSON backup<input type="file" accept=".json,application/json" onChange={e=>{const file=e.target.files?.[0];if(file)void action(async()=>{if(file.size>64*1024*1024)throw Error('Backup limit is 64 MiB.');const data=JSON.parse(await file.text());if(data.format!=='luls-mileage-web-backup'||data.version!==1||!Array.isArray(data.records))throw Error('Choose a browser backup from LULS Mileage.');const allowed=['trip','vehicle','location','schedule','rule'];for(const r of data.records){if(!allowed.includes(r.kind)||typeof r.id!=='string'||r.key!==r.kind+':'+r.id||r.payload?.id!==r.id)throw Error('Invalid backup record.');}if(!confirm(`Restore ${data.records.length} records? Existing IDs will be retained.`))return;await db.transaction('rw',db.records,async()=>{for(const r of data.records)if(!await db.records.get(r.key))await db.records.put(r);});await refresh();setNotice('Missing records restored.');});e.target.value='';}}/></label></section>
          <section className="panel"><h2>Privacy & browser support</h2><p>No account, synchronization or advertising. Visible map tiles load directly from OpenStreetMap. Explicit place searches go to Photon/komoot; route endpoints go to OSRM/FOSSGIS. Providers may log requests. Maps, address search and road calculations require internet. Manual entries and PDF reports work offline after the app loads.</p><p>iPhone: use Safari → Share → Add to Home Screen. Background drive recording requires Android. Each device stores its own drives; there is no automatic sharing.</p></section>
          {records.some(r=>r.payload.deleted)&&<section className="panel"><h2>Deleted records</h2>{records.filter(r=>r.payload.deleted).map(r=><div className="report-row" key={r.key}><span>{String(r.payload.origin||r.payload.name||r.id)}</span><button onClick={()=>void action(async()=>{await save(db,r.kind,{...r.payload,deleted:false});await refresh();})}>Restore</button></div>)}</section>}
          </div>:<section className="panel"><div className="section-heading"><h2>{settingsTab==='location'?'Saved places':settingsTab==='schedule'?'Work schedules':'Frequent-route rules'}</h2><button className="primary" onClick={()=>setEditor({kind:settingsTab as Kind,value:{id:crypto.randomUUID(),name:'',deleted:false,...(settingsTab==='location'?{lat:0,lon:0,radius_m:150}:settingsTab==='schedule'?{timezone:Intl.DateTimeFormat().resolvedOptions().timeZone,days:[0,1,2,3,4],start:'09:00',end:'17:00',classification:'business',enabled:false}:{origin:'',destination:'',classification:'business',priority:100,enabled:false})}})}>＋ Add</button></div>
            <p className="muted">{settingsTab==='location'?'Home and work coordinates are sensitive. Labels and pins are stored with your records. External address lookup is disabled.':'Rules are opt-in. Preview matches before applying; existing classifications remain unchanged. Work hours do not establish tax eligibility.'}</p>
            {records.filter(r=>r.kind===settingsTab&&!r.payload.deleted).map(r=><article className="report-row" key={r.key}><div><h3>{String(r.payload.name)}</h3><p>{r.kind==='location'?`${r.payload.lat}, ${r.payload.lon} · ${r.payload.radius_m} m`:r.kind==='schedule'?`${r.payload.start}–${r.payload.end} · ${r.payload.timezone} · ${r.payload.enabled?'enabled':'disabled'}`:`${r.payload.origin||'Any origin'} → ${r.payload.destination||'Any destination'} · ${r.payload.classification} · priority ${r.payload.priority}`}</p></div><button className="secondary" onClick={()=>setEditor({kind:r.kind,value:r.payload})}>Edit</button></article>)}
            {settingsTab!=='location'&&<button className="secondary" onClick={previewRules}>Preview rules on unclassified drives</button>}
          </section>}
        </>}
        <footer><span>LULS Mileage · Private by choice.</span><span>{records.filter(r=>r.kind==='trip').length} local records · v0.2.0</span></footer>
      </div>
    </main>
    {planner&&<Modal title="Calculate road mileage" close={()=>setPlanner(false)}><RoutePlanner api={api} vehicles={vehicles} rate={localStorage.getItem('mileage-rate')||'0'} close={()=>setPlanner(false)} save={async trip=>{await save(db,'trip',trip);setPlanner(false);await refresh();setNotice('Estimated drive saved on this device.');}}/></Modal>}
    {editor&&<Editor kind={editor.kind} value={editor.value} vehicles={vehicles} close={()=>setEditor(null)} saveValue={async payload=>{await save(db,editor.kind,payload);setEditor(null);await refresh();}} onError={setError}/>}
    {preview&&<Modal title="Review CSV import" close={()=>setPreview(null)}><p>{preview.length} valid, distinct trips. Imported records keep their source label. Existing matching IDs will be skipped.</p><div className="preview-rows">{preview.slice(0,10).map(t=><p key={t.id}>{t.started_at.slice(0,10)} · {t.origin||'No origin'} → {t.destination||'No destination'} · {miles(distance(t))} mi</p>)}</div><button className="primary" disabled={busy} onClick={()=>void action(async()=>{let added=0;for(const t of preview)if(!await db.records.get('trip:'+t.id)){await save(db,'trip',t);added++;}setPreview(null);setNotice(`Imported ${added} trips. Existing matches skipped.`);await refresh();})}>Confirm import</button></Modal>}
    {rulePreview&&<Modal title="Classification preview" close={()=>setRulePreview(null)}><p>{rulePreview.length} unclassified drives match an enabled route rule or work schedule. Route rules take precedence.</p>{rulePreview.slice(0,30).map(s=><p key={s.trip.id}>{s.trip.origin||s.trip.started_at.slice(0,10)} → {s.classification} · {s.reason}</p>)}<button className="primary" disabled={!rulePreview.length||busy} onClick={()=>void action(async()=>{setUndo(rulePreview.map(s=>s.trip));for(const s of rulePreview)await save(db,'trip',{...s.trip,classification:s.classification,provenance:'user'});setRulePreview(null);await refresh();})}>Apply these classifications</button></Modal>}
  </div>;
}

function Modal({title,children,close}:{title:string;children:React.ReactNode;close:()=>void}){
  const ref=useRef<HTMLDialogElement>(null);useEffect(()=>{ref.current?.showModal();return()=>ref.current?.close();},[]);
  return <dialog ref={ref} onCancel={close} aria-label={title}><div className="modal-heading"><h2>{title}</h2><button className="icon-button" onClick={close} aria-label="Close dialog">×</button></div>{children}</dialog>;
}
function TripCard({trip:t,open,classify}:{trip:Trip;open:()=>void;classify:(c:Classification)=>void}){
  const [touch,setTouch]=useState<number|null>(null);return <article className="trip-card" onTouchStart={e=>setTouch(e.touches[0].clientX)} onTouchEnd={e=>{if(touch!==null){const delta=e.changedTouches[0].clientX-touch;if(Math.abs(delta)>90)classify(delta>0?'business':'personal');}setTouch(null);}}>
    <button className="trip-open" onClick={open}><span className="trip-icon"><Icon name="Drives"/></span><span className="trip-body"><span className="trip-date">{new Date(t.started_at).toLocaleDateString(undefined,{month:'short',day:'numeric'})} · {new Date(t.started_at).toLocaleTimeString(undefined,{hour:'2-digit',minute:'2-digit'})}</span><strong>{t.origin||'Recorded start'} <span className="route-arrow">→</span> {t.destination||'Recorded end'}</strong><span className="trip-source">{t.source.replaceAll('_',' ')}{t.gap_count?` · ${t.gap_count} coverage gaps`:''}{t.purpose?` · ${t.purpose}`:''}</span></span><span className="trip-distance">{miles(distance(t))}<small>miles</small></span></button>
    <div className="trip-actions"><span className={'badge '+t.classification}>{t.classification}</span><button className="classify business-button" aria-label={`Classify ${t.origin||'drive'} as business`} onClick={()=>classify('business')}>Business <span>↗</span></button><button className="classify personal-button" aria-label={`Classify ${t.origin||'drive'} as personal`} onClick={()=>classify('personal')}>Personal <span>↙</span></button></div>
  </article>;
}
function Editor({kind,value,vehicles,routeApi,close,saveValue,onError,split}:{kind:Kind;value:Resource;vehicles:Resource[];routeApi?:import('./storage').Api;close:()=>void;saveValue:(v:Resource)=>Promise<void>;onError:(s:string)=>void;split?:((fraction:string)=>Promise<void>)|null}){
  const [distanceChanged,setDistanceChanged]=useState(false);
  const [error,setError]=useState(''),[busy,setBusy]=useState(false),[fraction,setFraction]=useState('0.5');
  const field=(name:string,label:string,type='text',defaultValue?:string)=> <label key={name}>{label}<input name={name} type={type} defaultValue={defaultValue??String(value[name]??'')} step={type==='number'?'any':type==='datetime-local'?'1':undefined} required={['name','started_at','ended_at','distance_m'].includes(name)}/></label>;
  const submit=async(e:FormEvent<HTMLFormElement>)=>{
    e.preventDefault();setBusy(true);setError('');const f=Object.fromEntries(new FormData(e.currentTarget));
    try{
      let payload:Resource={...value};
      if(kind==='trip'){
        const start=new Date(String(f.started_at)),end=new Date(String(f.ended_at));if(!Number.isFinite(+start)||!Number.isFinite(+end)||end<start)throw Error('Check start and end dates.');
        if(String(f.rate).split('.')[1]?.length>4)throw Error('Rates allow up to four decimal places.');
        payload={...payload,started_at:start.toISOString(),ended_at:end.toISOString(),origin:String(f.origin),destination:String(f.destination),purpose:String(f.purpose),notes:String(f.notes),classification:String(f.classification),provenance:'user',corrected_m:distanceChanged?milesToMeters(f.distance_m):distanceDecimal(value),rate:decimal(f.rate,100),parking_minor:Math.round(Number(decimal(f.parking,1_000_000))*100),tolls_minor:Math.round(Number(decimal(f.tolls,1_000_000))*100)};
        if(f.vehicle_id)payload.vehicle_id=String(f.vehicle_id);else delete payload.vehicle_id;
      }else{
        payload={...payload,name:String(f.name).trim()};if(!payload.name)throw Error('Enter a name.');
        if(kind==='vehicle')payload.details=String(f.details);
        if(kind==='location'){
          const lat=Number(f.lat),lon=Number(f.lon),radius=Number(f.radius_m);if(!Number.isFinite(lat)||!Number.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180||!Number.isInteger(radius)||radius<20||radius>5000)throw Error('Check coordinates and radius (20–5000 m).');
          Object.assign(payload,{lat,lon,radius_m:radius});
        }
        if(kind==='schedule'){
          const timezone=String(f.timezone);new Intl.DateTimeFormat('en',{timeZone:timezone});const days=String(f.days).split(',').map(Number);if(days.some(d=>!Number.isInteger(d)||d<0||d>6))throw Error('Days use 0–6 (Monday–Sunday).');
          Object.assign(payload,{timezone,days,start:String(f.start),end:String(f.end),classification:String(f.classification),enabled:f.enabled==='on'});
        }
        if(kind==='rule'){
          if(!f.origin&&!f.destination)throw Error('Specify at least one endpoint.');const priority=Number(f.priority);if(!Number.isInteger(priority)||priority<0||priority>10000)throw Error('Priority must be an integer from 0 to 10000.');
          Object.assign(payload,{origin:String(f.origin),destination:String(f.destination),classification:String(f.classification),priority,enabled:f.enabled==='on'});
        }
      }
      await saveValue(payload);
    }catch(e){setError(e instanceof Error?e.message:String(e));}finally{setBusy(false);}
  };
  const localTime=(key:string)=>{const date=new Date(String(value[key]));return new Date(date.getTime()-date.getTimezoneOffset()*60000).toISOString().slice(0,19);};
  return <Modal title={kind==='trip'?'Drive details':`Edit ${kind}`} close={close}><form onSubmit={e=>void submit(e)}><div className="form-grid">{kind==='trip'?<>
    {field('origin','Origin')}{field('destination','Destination')}{field('started_at','Start · device local time','datetime-local',localTime('started_at'))}{field('ended_at','End · device local time','datetime-local',localTime('ended_at'))}<label>Distance · miles<input name="distance_m" type="number" min="0" max="62137.119" step="any" defaultValue={Number(distanceDecimal(value))/1609.344} onChange={()=>setDistanceChanged(true)} required/></label>{field('rate','Employer USD per mile','number',String(value.rate||'0'))}
    <label>Classification<select name="classification" defaultValue={String(value.classification)}><option>unclassified</option><option>business</option><option>personal</option></select></label><label>Vehicle<select name="vehicle_id" defaultValue={String(value.vehicle_id||'')}><option value="">Unassigned</option>{vehicles.filter(v=>!v.archived||v.id===value.vehicle_id).map(v=><option key={v.id} value={v.id}>{String(v.name)}</option>)}</select></label>
    {field('purpose','Purpose (keep commuting distinguishable)')}{field('parking','Parking · USD','number',String(Number(value.parking_minor||0)/100))}{field('tolls','Tolls · USD','number',String(Number(value.tolls_minor||0)/100))}<label className="full">Private notes<textarea name="notes" defaultValue={String(value.notes||'')} maxLength={5000}/></label><p className="full muted">Source: {String(value.source)}. Original measured distance: {String(value.measured_m)} m. Estimated portion: {String(value.estimated_m)} m. Changes preserve the original mileage. Classification does not guarantee tax eligibility.</p>
  </>:<>{field('name','Name')}{kind==='vehicle'&&field('details','Make, model, year')}{kind==='location'&&<>{field('lat','Latitude','number')}{field('lon','Longitude','number')}{field('radius_m','Radius · meters','number')}</>}
    {kind==='schedule'&&<>{field('timezone','IANA timezone')}{field('days','Days: Monday=0 … Sunday=6','text',(value.days as number[]).join(','))}{field('start','Start','time')}{field('end','End (may be next day)','time')}</>}
    {kind==='rule'&&<>{field('origin','Origin label (exact match)')}{field('destination','Destination label (exact match)')}{field('priority','Priority (lower wins)','number')}</>}
    {(kind==='rule'||kind==='schedule')&&<><label>Classification<select name="classification" defaultValue={String(value.classification)}><option>business</option><option>personal</option></select></label><label className="checkbox"><input type="checkbox" name="enabled" defaultChecked={!!value.enabled}/> Enable for preview</label></>}
  </>}</div>{error&&<p role="alert" className="form-error">{error}</p>}<div className="actions"><button className="primary" disabled={busy}>Save {kind}</button><button type="button" className="secondary" onClick={close}>Cancel</button>{!value.deleted&&<button type="button" className="text-button danger-text" onClick={()=>{if(confirm('Move this record to deleted?'))void saveValue({...value,deleted:true}).catch(e=>setError(String(e)));}}>Delete</button>}</div></form>
    {kind==='trip'&&(routeApi||!!value.planned_route)&&<TripRoute key={value.id} trip={value} api={routeApi||(()=>Promise.reject(Error('This drive has no saved route.')))}/>}
    {split&&<details><summary>Split this trip</summary><p>This version splits mileage proportionally and labels both child records as estimates. Raw observations remain with the original trip.</p><label>First portion (0–1)<input value={fraction} onChange={e=>setFraction(e.target.value)} type="number" min="0.000001" max="0.999999" step="0.000001"/></label><button className="secondary" onClick={()=>{if(Number(fraction)<=0||Number(fraction)>=1){setError('Enter a fraction between 0 and 1.');return;}void split(fraction).catch(e=>{setError(String(e));onError(String(e));});}}>Split with estimate label</button></details>}
  </Modal>;
}
createRoot(document.getElementById('root')!).render(<App/>);
if('serviceWorker' in navigator&&import.meta.env.PROD)window.addEventListener('load',()=>{void navigator.serviceWorker.register(`${import.meta.env.BASE_URL}sw.js`).catch(()=>{});});
