import 'fake-indexeddb/auto';
import {afterEach,describe,it,expect} from 'vitest';
import {MileageDB,save,synchronize,resolve} from './storage';
import {newTrip,parseCSV,importCSV,reimbursementMinor,scheduleMatches,csvCell,localDateKey} from './domain';
const databases:MileageDB[]=[];
const db=()=>{const d=new MileageDB(crypto.randomUUID());databases.push(d);return d;};
afterEach(async()=>{for(const d of databases.splice(0))await d.delete();});
describe('calculations and import',()=>{
  it('uses exact decimal reimbursement with half-up rounding',()=>{expect(reimbursementMinor('16093.44','0.725')).toBe(725);expect(reimbursementMinor('1609.344','0.005')).toBe(1);});
  it('escapes spreadsheet formulas including whitespace',()=>{expect(csvCell(' =HYPERLINK(1)')).toBe('"\' =HYPERLINK(1)"');});
  it('parses quoted commas, quotes and newlines',()=>{expect(parseCSV('a,b\r\n"a,b","c""d\ne"')).toEqual([['a','b'],['a,b','c"d\ne']]);expect(()=>parseCSV('"unfinished')).toThrow();});
  it('previews imports with deterministic duplicate identities',async()=>{
    const csv='started_at,distance_m,origin\n2026-01-01T12:00:00Z,1609.344,"Somewhere, WA"';const a=await importCSV(csv),b=await importCSV(csv);
    expect(a[0].id).toBe(b[0].id);expect(a[0].source).toBe('import');expect(a[0].corrected_m).toBe('1609.344');
    await expect(importCSV('started_at,distance_m\ninvalid,-10')).rejects.toThrow();
  });
  it('handles overnight schedules on the preceding weekday',()=>{
    const s={id:'a',timezone:'UTC',days:[0],start:'22:00',end:'06:00'};
    expect(scheduleMatches({...newTrip(),started_at:'2026-01-06T02:00:00Z'},s)).toBe(true);
    expect(scheduleMatches({...newTrip(),started_at:'2026-01-06T07:00:00Z'},s)).toBe(false);
  });
  it('uses the reporting device timezone at midnight and year boundaries',()=>{
    expect(localDateKey('2026-01-01T00:15:00Z','America/Los_Angeles')).toBe('2025-12-31');
    expect(localDateKey('2026-07-01T00:15:00Z','America/Los_Angeles')).toBe('2026-06-30');
    expect(localDateKey('2026-07-01T00:15:00Z','Asia/Tokyo')).toBe('2026-07-01');
  });
});
describe('durable offline outbox',()=>{
  it('coalesces unsent edits and separates accounts',async()=>{
    const a=db(),b=db(),trip=newTrip();await save(a,'trip',trip);await save(a,'trip',{...trip,purpose:'Changed'});
    expect(await a.outbox.count()).toBe(1);expect((await a.outbox.toArray())[0].payload.purpose).toBe('Changed');expect(await b.records.count()).toBe(0);
  });
  it('replays the identical operation after a lost acknowledgment',async()=>{
    const a=db(),trip=newTrip();await save(a,'trip',trip);const ops:string[]=[];let fail=true;
    const api=async(path:string,init?:RequestInit)=>{
      if(path==='/sync/push'){const op=JSON.parse(String(init?.body)).operations[0];ops.push(op.operation_id);if(fail){fail=false;throw Error('Lost response');}return {results:[{status:'committed',revision:1}]};}
      return {changes:[],cursor:'next',has_more:false};
    };
    await expect(synchronize(a,api)).rejects.toThrow();await synchronize(a,api);expect(ops[0]).toBe(ops[1]);expect(await a.outbox.count()).toBe(0);
  });
  it('freezes attempted operation payloads when a newer edit is queued',async()=>{
    const a=db(),trip=newTrip();await save(a,'trip',trip);const first=(await a.outbox.toArray())[0];await a.outbox.update(first.operation_id,{sent:true});
    await save(a,'trip',{...trip,purpose:'Newer'});const queue=await a.outbox.orderBy('created').toArray();expect(queue).toHaveLength(2);
    expect(queue[0].payload.purpose).toBe('');expect(queue[1].base_revision).toBe(1);
  });
  it('allows correcting a request explicitly rejected before commit',async()=>{
    const a=db(),trip=newTrip();await save(a,'trip',trip);
    await expect(synchronize(a,async()=>{throw Object.assign(Error('Invalid request'),{status:422});})).rejects.toThrow();
    await save(a,'trip',{...trip,rate:'0.7'});const queue=await a.outbox.toArray();expect(queue).toHaveLength(1);expect(queue[0].sent).toBe(false);expect(queue[0].payload.rate).toBe('0.7');
  });
  it('keeps conflicts until explicitly resolved',async()=>{
    const a=db(),trip=newTrip();await save(a,'trip',trip);
    const api=async(path:string)=>path==='/sync/push'?{results:[{status:'conflict',revision:2,server:{...trip,purpose:'Server'}}]}:{changes:[{kind:'trip',id:trip.id,revision:2,payload:{...trip,purpose:'Server'}}],cursor:'next',has_more:false};
    await synchronize(a,api);expect(await a.conflicts.count()).toBe(1);expect((await a.records.get('trip:'+trip.id))?.payload.purpose).toBe('');
    await resolve(a,'trip:'+trip.id,'local');expect(await a.conflicts.count()).toBe(0);expect((await a.outbox.toArray())[0].base_revision).toBe(2);
  });
  it('persists tombstones and cursor in the same pull transaction',async()=>{
    const a=db(),trip=newTrip();await synchronize(a,async()=>({changes:[{kind:'trip',id:trip.id,revision:1,payload:{...trip,deleted:true}}],cursor:'end',has_more:false}));
    expect((await a.records.get('trip:'+trip.id))?.payload.deleted).toBe(true);expect((await a.meta.get('cursor'))?.value).toBe('end');
  });
  it('prevents restoring a merged ancestor while a descendant is active',async()=>{
    const a=db(),original={...newTrip(),deleted:true},child={...newTrip(),deleted:true,lineage:[original.id]},grandchild={...newTrip(),lineage:[child.id]};
    await save(a,'trip',original);await save(a,'trip',child);await save(a,'trip',grandchild);
    await expect(save(a,'trip',{...original,deleted:false})).rejects.toThrow('descendants');expect((await a.records.get('trip:'+original.id))?.payload.deleted).toBe(true);
  });
});
