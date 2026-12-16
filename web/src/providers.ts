import type {Api} from './storage';
import type {Place} from './maps';

// Public map services only. Never attach app credentials or send saved drives.
let queue:Promise<unknown>=Promise.resolve(),nextRequest=0;
const cache=new Map<string,{until:number;data:any}>();
async function request(url:string):Promise<any>{
  const task=queue.then(async()=>{
    const cached=cache.get(url);if(cached&&cached.until>Date.now())return structuredClone(cached.data);
    await new Promise(r=>setTimeout(r,Math.max(0,nextRequest-Date.now())));
    try{
      const response=await fetch(url,{credentials:'omit',referrerPolicy:'strict-origin-when-cross-origin',signal:AbortSignal.timeout(25000),headers:{Accept:'application/json'}});
      if(!response.ok)throw Error('Map service unavailable. Try again later or enter mileage manually.');
      const text=await response.text();if(text.length>4194304)throw Error('Map response too large.');const data=JSON.parse(text);
      cache.delete(url);cache.set(url,{until:Date.now()+900000,data:structuredClone(data)});if(cache.size>128)cache.delete(cache.keys().next().value!);return data;
    }finally{nextRequest=Date.now()+1100;}
  });queue=task.catch(()=>{});return task;
}
function point(p:Place):Place{
  if(!p||!Number.isFinite(p.lat)||!Number.isFinite(p.lon)||Math.abs(p.lat)>90||Math.abs(p.lon)>180)throw Error('Invalid map location.');return p;
}
function places(data:any):Place[]{
  return (data.features||[]).slice(0,5).map((f:any)=>{const p=f.properties,c=f.geometry.coordinates;
    const label=[p.name,[p.housenumber,p.street].filter(Boolean).join(' '),p.city||p.town||p.village,p.state,p.postcode,p.country].filter(Boolean).filter((v,i,a)=>a.indexOf(v)===i).join(', ').slice(0,500);
    return point({label,lon:c[0],lat:c[1]});
  }).filter((p:Place)=>p.label);
}
async function leg(a:Place,b:Place){
  point(a);point(b);const coords=(p:Place)=>`${p.lon.toFixed(6)},${p.lat.toFixed(6)}`;
  const data=await request(`https://routing.openstreetmap.de/routed-car/route/v1/driving/${coords(a)};${coords(b)}?overview=full&geometries=geojson&steps=false`);
  if(data.code!=='Ok'||!data.routes?.length)throw Error('No driving route found. Choose nearby road locations or enter miles manually.');
  const r=data.routes[0],meters=Number(r.distance),seconds=Number(r.duration),points:number[][]=r.geometry.coordinates;
  if(!Number.isFinite(meters)||meters<=0||meters>100000000||!Number.isFinite(seconds)||seconds<=0||seconds>31536000||!Array.isArray(points)||points.length<2)throw Error('Invalid driving route.');
  for(const p of points){if(p.length!==2)throw Error('Invalid route geometry.');point({label:'',lon:p[0],lat:p[1]});}
  const stride=Math.max(1,Math.ceil((points.length-1)/1999));const geometry=points.filter((_,i)=>i%stride===0||i===points.length-1);
  return {meters:Math.round(meters*1000),seconds,geometry};
}
export const mapApi:Api=async(path,init)=>{
  const body=JSON.parse(String(init?.body||'{}'));
  if(path==='/maps/search'){
    const query=String(body.query||'').trim();if(query.length<3||query.length>200)throw Error('Enter an address and city (3–200 characters).');
    return {places:places(await request('https://photon.komoot.io/api/?'+new URLSearchParams({q:query,limit:'5',lang:'en'})))};
  }
  if(path==='/maps/route'){
    const a=point(body.origin),b=point(body.destination);if(Math.abs(a.lat-b.lat)+Math.abs(a.lon-b.lon)<0.000001)throw Error('Choose different departure and destination places.');
    const out=await leg(a,b),back=body.round_trip?await leg(b,a):null;
    const total=(out.meters+(back?.meters||0))/1000;if(total>100000000)throw Error('Route too long.');
    return {distance_m:String(total),planned_route:{origin:a,destination:b,round_trip:!!body.round_trip,provider:'OSRM / FOSSGIS',outbound_m:String(out.meters/1000),return_m:String((back?.meters||0)/1000),duration_s:Math.round(out.seconds+(back?.seconds||0)),geometry:[...out.geometry,...(back?.geometry||[])],calculated_at:new Date().toISOString()},attribution:'Driving route: OSRM / FOSSGIS. Data © OpenStreetMap contributors.'};
  }
  throw Error('Unsupported map action.');
};
