import Dexie,{type Table} from 'dexie';
import {type Resource,type LocalRecord,type Kind} from './domain';
export interface Operation {operation_id:string;key:string;kind:Kind;id:string;base_revision:number;payload:Resource;created:number;sent:boolean}
export interface Conflict {key:string;revision:number;server:Resource;local:Resource}
export class MileageDB extends Dexie {
  records!:Table<LocalRecord,string>;outbox!:Table<Operation,string>;meta!:Table<{key:string;value:unknown},string>;conflicts!:Table<Conflict,string>;
  constructor(public namespace:string,public synced=false) {
    super('luls-mileage-v1-'+namespace);this.version(1).stores({records:'key,kind,id',outbox:'operation_id,key,created',meta:'key',conflicts:'key'});
  }
}
export async function save(db:MileageDB,kind:Kind,payload:Resource):Promise<void> {
  const key=kind+':'+payload.id;
  await db.transaction('rw',db.records,db.outbox,async()=>{
    const existing=await db.records.get(key);const revision=existing?.revision||0;
    if(kind==='trip'&&existing?.payload.deleted&&!payload.deleted){
      const library=await db.records.where('kind').equals('trip').toArray(),map=new Map(library.map(r=>[r.id,r]));
      const contains=(id:string,seen:Set<string>):boolean=>{if(seen.has(id))return false;seen.add(id);const parents=map.get(id)?.payload.lineage;return Array.isArray(parents)&&(parents.includes(payload.id)||parents.some(p=>contains(String(p),seen)));};
      if(library.some(r=>!r.payload.deleted&&contains(r.id,new Set())))throw Error('This trip has active merge/split descendants. Resolve those trips before restoring the parent to avoid double counting.');
    }
    await db.records.put({key,kind,id:payload.id,revision,payload});
  });
}
export type Api = (path:string,init?:RequestInit)=>Promise<any>;
