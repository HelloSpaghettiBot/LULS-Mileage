"""Publish an owner-authorized public source repository and signed test APK.
Provide GITHUB_TOKEN only through the environment, never a file or command argument.
"""
import argparse, hashlib, json, os, urllib.request, urllib.error, urllib.parse
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--apk',type=Path,required=True);p.add_argument('--version',required=True);p.add_argument('--commit',required=True);p.add_argument('--notes',type=Path,required=True);p.add_argument('--public',action='store_true');a=p.parse_args()
token=os.environ['GITHUB_TOKEN'];repo='HelloSpaghettiBot/LULS-Mileage'
base='https://api.github.com/repos/'+repo
headers={'Authorization':'Bearer '+token,'Accept':'application/vnd.github+json','X-GitHub-Api-Version':'2022-11-28'}
def api(url,body=None,method=None,content_type='application/json'):
    data=body if isinstance(body,bytes) else None if body is None else json.dumps(body).encode()
    req=urllib.request.Request(url,data=data,method=method,headers={**headers,'Content-Type':content_type})
    with urllib.request.urlopen(req,timeout=180) as response:return json.load(response)
metadata={'description':'Android mileage app with visible OpenStreetMap/GPS maps, editable GPS place names and round-trip mileage; automatic synced-business company dashboard, offline storage and FastAPI/PostgreSQL.','homepage':'https://luls.lol/mileage/'}
if a.public: metadata['private']=False
repository=api(base,metadata,'PATCH')
if a.public: assert not repository['private']
tag='v'+a.version
try: release=api(base+'/releases/tags/'+tag)
except urllib.error.HTTPError as e:
    if e.code!=404:raise
    release=api(base+'/releases',{'tag_name':tag,'target_commitish':a.commit,'name':'LULS Mileage '+a.version,'body':a.notes.read_text(),'draft':False,'prerelease':True})
data=a.apk.read_bytes();sha=hashlib.sha256(data).hexdigest();name='LULS-Mileage-'+a.version+'-debug.apk'
existing=next((v for v in release['assets'] if v['name']==name),None)
if existing:
    if existing.get('digest')!='sha256:'+sha:raise RuntimeError('Existing release asset differs; publish a new version')
    asset=existing
else:
    asset=api('https://uploads.github.com/repos/'+repo+'/releases/'+str(release['id'])+'/assets?name='+urllib.parse.quote(name),data,'POST','application/vnd.android.package-archive')
    assert asset['size']==len(data)
    if asset.get('digest'):assert asset['digest']=='sha256:'+sha
print(json.dumps({'repository':repository['html_url'],'public':not repository['private'],'release':release['html_url'],'apk_url':asset['browser_download_url'],'apk_sha256':sha,'bytes':len(data)},indent=2))
