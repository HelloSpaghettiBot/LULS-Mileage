import {spawn} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {mkdir,unlink} from 'node:fs/promises';
const root='/home/PwrUser/luls-mileage-dev',source=root+'/source',artifacts=root+'/artifacts';
await mkdir(artifacts,{recursive:true});
const database=artifacts+'/browser-test-'+Date.now()+'.db';
const env={...process.env,SESSION_SECRET:randomBytes(48).toString('hex'),BOOTSTRAP_TOKEN:randomBytes(32).toString('hex'),ENVIRONMENT:'development',COOKIE_SECURE:'false',WEB_ORIGINS:'http://127.0.0.1:5173',DATABASE_URL:'sqlite:///'+database,PLAYWRIGHT_BROWSERS_PATH:root+'/tools/playwright',MILEAGE_ARTIFACTS:artifacts};
const api=spawn(source+'/.venv/bin/uvicorn',['app.main:create_app','--factory','--host','127.0.0.1','--port','8765','--no-access-log'],{cwd:source+'/backend',env,stdio:['ignore','ignore','inherit']});
let exited=false;api.once('exit',()=>{exited=true;});
try{
  let ready=false;for(let i=0;i<60;i++){if(exited)throw Error('The owned test API failed to start.');try{const r=await fetch('http://127.0.0.1:8765/api/v1/health');if(r.ok){ready=true;break;}}catch{}await new Promise(r=>setTimeout(r,500));}
  if(!ready)throw Error('Test API readiness timeout');
  const test=spawn('npm',['run','e2e'],{cwd:source+'/web',env:{...env,E2E_BOOTSTRAP:env.BOOTSTRAP_TOKEN},stdio:'inherit'});
  const code=await new Promise(resolve=>test.once('exit',resolve));if(code!==0)process.exitCode=1;
}finally{
  if(!exited){api.kill('SIGTERM');await new Promise(resolve=>api.once('exit',resolve));}
  await unlink(database).catch(()=>{});
}
