import Dexie,{type Table} from 'dexie';
import {type Resource,type LocalRecord,type Kind} from './domain';
export interface Operation {operation_id:string;key:string;kind:Kind;id:string;base_revision:number;payload:Resource;created:number;sent:boolean}
export interface Conflict {key:string;revision:number;server:Resource;local:Resource}
export class MileageDB extends Dexie {
  records!:Table<LocalRecord,string>;outbox!:Table<Operation,string>;meta!:Table<{key:string;value:unknown},string>;conflicts!:Table<Conflict,string>;
  constructor(public namespace:string,public synced=namespace!=='guest') {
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
    if(db.synced) {
      const queue=(await db.outbox.where('key').equals(key).toArray()).sort((a,b)=>a.created-b.created);
      const unsent=queue.findLast(op=>!op.sent);
      if(unsent)await db.outbox.update(unsent.operation_id,{payload});
      else await db.outbox.add({operation_id:crypto.randomUUID(),key,kind,id:payload.id,base_revision:queue.length?queue[queue.length-1].base_revision+1:revision,
        payload,created:Date.now()+queue.length/100,sent:false});
    }
    await db.records.put({key,kind,id:payload.id,revision,payload});
  });
}
export type Api = (path:string,init?:RequestInit)=>Promise<any>;
export async function synchronize(db:MileageDB,api:Api):Promise<{pending:number;conflicts:number}> {
  if(!db.synced)return {pending:0,conflicts:0};
  const blocked=new Set((await db.conflicts.toArray()).map(c=>c.key));
  for(const op of await db.outbox.orderBy('created').toArray()) {
    if(blocked.has(op.key))continue;
    await db.outbox.update(op.operation_id,{sent:true});
    const {key,created,sent,...wire}=op;let reply;
    try{reply=await api('/sync/push',{method:'POST',body:JSON.stringify({operations:[wire]})});}
    catch(error){
      // These API responses prove the transaction was not accepted. Allow correction.
      if([400,404,413,422].includes(Number((error as {status?:number}).status)))await db.outbox.update(op.operation_id,{sent:false});
      throw error;
    }
    const result=reply.results[0];
    await db.transaction('rw',db.outbox,db.records,db.conflicts,async()=>{
      if(result.status==='committed'){
        await db.outbox.delete(op.operation_id);await db.records.update(op.key,{revision:result.revision});
      }else{
        const local=await db.records.get(op.key);await db.conflicts.put({key:op.key,revision:result.revision,server:result.server,local:local?.payload||op.payload});blocked.add(op.key);
      }
    });
  }
  let more=true;
  while(more){
    const previous=await db.meta.get('cursor');const page=await api('/sync/pull?cursor_value='+encodeURIComponent(String(previous?.value||'')));
    await db.transaction('rw',db.records,db.outbox,db.meta,async()=>{
      for(const change of page.changes){const key=change.kind+':'+change.id;
        if(!await db.outbox.where('key').equals(key).count())await db.records.put({key,kind:change.kind,id:change.id,revision:change.revision,payload:change.payload});
      }await db.meta.put({key:'cursor',value:page.cursor});
    });more=page.has_more;
  }
  await db.meta.put({key:'lastSync',value:new Date().toISOString()});
  return {pending:await db.outbox.count(),conflicts:await db.conflicts.count()};
}
export async function resolve(db:MileageDB,key:string,choice:'local'|'server') {
  await db.transaction('rw',db.records,db.outbox,db.conflicts,async()=>{
    const conflict=await db.conflicts.get(key);if(!conflict)return;
    const record=await db.records.get(key);if(!record)return;
    await db.outbox.where('key').equals(key).delete();
    const payload=choice==='local'?conflict.local:conflict.server;
    if(payload)await db.records.put({...record,revision:conflict.revision,payload});else await db.records.delete(key);
    await db.conflicts.delete(key);
    if(choice==='local')await save(db,record.kind,payload);
  });
}
