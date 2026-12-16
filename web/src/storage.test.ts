import 'fake-indexeddb/auto';
import {afterEach,describe,it,expect} from 'vitest';
import {MileageDB,save} from './storage';
import {newTrip,parseCSV,importCSV,reimbursementMinor,scheduleMatches,csvCell,localDateKey,milesToMeters} from './domain';
const databases:MileageDB[]=[];
const db=()=>{const d=new MileageDB(crypto.randomUUID());databases.push(d);return d;};
afterEach(async()=>{for(const d of databases.splice(0))await d.delete();});
describe('calculations and import',()=>{
  it('converts edited miles with exact decimal rounding',()=>{expect(milesToMeters('10')).toBe('16093.44');expect(milesToMeters('0.000001')).toBe('0.001609');});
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
describe('local records',()=>{
  it('saves and edits without queuing any server operations',async()=>{
    const a=db(),trip=newTrip();await save(a,'trip',trip);await save(a,'trip',{...trip,purpose:'Changed'});
    expect(await a.outbox.count()).toBe(0);expect((await a.records.get('trip:'+trip.id))?.payload.purpose).toBe('Changed');
  });
  it('prevents restoring a merged ancestor while a descendant is active',async()=>{
    const a=db(),original={...newTrip(),deleted:true},child={...newTrip(),deleted:true,lineage:[original.id]},grandchild={...newTrip(),lineage:[child.id]};
    await save(a,'trip',original);await save(a,'trip',child);await save(a,'trip',grandchild);
    await expect(save(a,'trip',{...original,deleted:false})).rejects.toThrow('descendants');expect((await a.records.get('trip:'+original.id))?.payload.deleted).toBe(true);
  });
});
