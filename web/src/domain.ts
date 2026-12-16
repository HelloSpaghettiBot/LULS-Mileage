export type Kind = 'trip'|'vehicle'|'location'|'schedule'|'rule';
export type Classification = 'business'|'personal'|'unclassified';
export interface Resource {id:string; [key:string]:unknown}
export interface Trip extends Resource {
  source:string; started_at:string; ended_at:string; timezone:string; origin:string; destination:string;
  measured_m:string; estimated_m:string; corrected_m?:string; classification:Classification; provenance:string;
  purpose:string; notes?:string; rate:string; deleted:boolean; vehicle_id?:string; gap_count?:number;
  parking_minor?:number; tolls_minor?:number; planned_route?:import('./maps').PlannedRoute;
}
export interface LocalRecord {key:string;kind:Kind;id:string;revision:number;payload:Resource}
export const distance = (t:Resource):number => t.corrected_m != null ? Number(t.corrected_m) : Number(t.measured_m||0)+Number(t.estimated_m||0);
export const miles = (m:number):string => (m/1609.344).toLocaleString(undefined,{maximumFractionDigits:2});
export function localDateKey(iso:string,timeZone=Intl.DateTimeFormat().resolvedOptions().timeZone):string {
  const parts=new Intl.DateTimeFormat('en-US',{timeZone,year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(new Date(iso));
  const part=(name:string)=>parts.find(p=>p.type===name)!.value;return `${part('year')}-${part('month')}-${part('day')}`;
}
export function distanceDecimal(t:Resource):string {
  if(t.corrected_m!=null)return String(t.corrected_m);
  const micros=(value:unknown)=>{const [n,d]=fraction(String(value||'0'));return n*1_000_000n/d;};
  const total=micros(t.measured_m)+micros(t.estimated_m);const whole=total/1_000_000n,part=(total%1_000_000n).toString().padStart(6,'0').replace(/0+$/,'');
  return whole.toString()+(part?'.'+part:'');
}
function fraction(value:string):[bigint,bigint] {
  if(!/^\d+(\.\d{1,6})?$/.test(value)) throw Error('Enter a nonnegative decimal with up to six decimal places.');
  const [whole, decimal=''] = value.split('.'); return [BigInt(whole+decimal), 10n**BigInt(decimal.length)];
}
export function reimbursementMinor(meters:string, rate:string):number {
  const [m,ms]=fraction(meters),[r,rs]=fraction(rate);const n=m*r*100_000n,d=ms*rs*1_609_344n;
  return Number((n*2n+d)/(d*2n));
}
export function decimal(value:unknown, maximum=100_000_000):string {
  const text=String(value).trim(); fraction(text);
  if(Number(text)>maximum) throw Error(`Value must be at most ${maximum}.`);return text;
}
export function milesToMeters(value:unknown):string {
  const text=decimal(value,62137.119),[n,d]=fraction(text);
  const micros=(n*1609344000n*2n+d)/(d*2n),whole=micros/1000000n,part=(micros%1000000n).toString().padStart(6,'0').replace(/0+$/,'');
  return whole.toString()+(part?'.'+part:'');
}
export function newTrip():Trip {
  const now=new Date().toISOString();return {id:crypto.randomUUID(),source:'manual',started_at:now,ended_at:now,
    timezone:Intl.DateTimeFormat().resolvedOptions().timeZone,origin:'',destination:'',measured_m:'0',estimated_m:'0',
    corrected_m:'0',classification:'unclassified',provenance:'user',purpose:'',notes:'',rate:'0',deleted:false};
}
export function csvCell(value:unknown):string {
  let s=String(value??'');if(/^[\s]*[=+\-@\t\r]/.test(s))s="'"+s;return '"'+s.replaceAll('"','""')+'"';
}
export function tripsCSV(trips:Trip[]):string {
  const cols=['started_at','origin','destination','classification','purpose','distance_m','rate','reimbursement_minor','parking_minor','tolls_minor','source','round_trip'];
  return [cols,...trips.map(t=>[t.started_at,t.origin,t.destination,t.classification,t.purpose,distanceDecimal(t),t.rate,
    t.classification==='business'?reimbursementMinor(distanceDecimal(t),t.rate):0,t.parking_minor||0,t.tolls_minor||0,t.source,t.planned_route?.round_trip||false])].map(row=>row.map(csvCell).join(',')).join('\r\n');
}
export function parseCSV(text:string):string[][] {
  if(text.length>1_048_576)throw Error('CSV limit is 1 MiB.');
  const rows:string[][]=[];let row:string[]=[],field='',quoted=false;
  for(let i=0;i<text.length;i++) {
    const c=text[i]; if(c==='"') {if(quoted&&text[i+1]==='"'){field+='"';i++;} else if(quoted||!field)quoted=!quoted;else throw Error('Invalid CSV quote.');}
    else if(!quoted&&(c===','||c==='\n'||c==='\r')){row.push(field);field='';if(c!==','){if(c==='\r'&&text[i+1]==='\n')i++;rows.push(row);row=[];}}
    else field+=c;
  }
  if(quoted)throw Error('Unclosed CSV quote.');if(field||row.length){row.push(field);rows.push(row);}
  if(rows.length>5001)throw Error('CSV limit is 5,000 trips.');return rows.filter(r=>r.some(v=>v.trim()));
}
export async function importCSV(text:string):Promise<Trip[]> {
  const [header,...rows]=parseCSV(text.replace(/^\uFEFF/,''));
  if(!header)throw Error('The CSV is empty.');for(const required of ['started_at','distance_m'])if(!header.includes(required))throw Error(`Missing ${required} column.`);
  const seen=new Set<string>();const result:Trip[]=[];
  for(const [index,row]of rows.entries()) {
    const fields=Object.fromEntries(header.map((h,i)=>[h,row[i]||'']));
    const dt=Date.parse(fields.started_at);if(!Number.isFinite(dt)||!/(Z|[+-]\d\d:\d\d)$/.test(fields.started_at))throw Error(`Row ${index+2}: use an ISO timestamp with timezone.`);
    const m=decimal(fields.distance_m);const signature=JSON.stringify([new Date(dt).toISOString(),m,fields.origin||'',fields.destination||'']);
    const bytes=new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(signature)));
    bytes[6]=(bytes[6]&15)|80;bytes[8]=(bytes[8]&63)|128;
    const hex=Array.from(bytes.slice(0,16),b=>b.toString(16).padStart(2,'0')).join('');const id=`${hex.slice(0,8)}-${hex.slice(8,12)}-${hex.slice(12,16)}-${hex.slice(16,20)}-${hex.slice(20)}`;
    if(seen.has(id))continue;seen.add(id);
    result.push({...newTrip(),id,source:'import',started_at:new Date(dt).toISOString(),ended_at:new Date(dt).toISOString(),
      corrected_m:m,origin:fields.origin||'',destination:fields.destination||'',purpose:fields.purpose||'',
      classification:['business','personal'].includes(fields.classification)?fields.classification as Classification:'unclassified',
      rate:fields.rate?decimal(fields.rate,100):'0'});
  }return result;
}
export function scheduleMatches(trip:Trip,s:Resource):boolean {
  const parts=new Intl.DateTimeFormat('en-US',{timeZone:String(s.timezone),weekday:'short',hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).formatToParts(new Date(trip.started_at));
  const part=(type:string)=>parts.find(p=>p.type===type)?.value||'';
  const day=['Mon','Tue','Wed','Thu','Fri','Sat','Sun'].indexOf(part('weekday'));const t=part('hour')+':'+part('minute');
  const start=String(s.start),end=String(s.end),days=s.days as number[];
  return start<end?days.includes(day)&&t>=start&&t<end:(days.includes(day)&&t>=start)||(days.includes((day+6)%7)&&t<end);
}
