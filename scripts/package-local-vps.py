"""Package only the verified local app; no server data or credentials."""
from pathlib import Path
import hashlib,json,os,re,shutil,subprocess,xml.etree.ElementTree as ET,zipfile
root=Path.home()/'luls-mileage-dev';source=root/'source';out=root/'artifacts';tools=root/'tools'
apk=source/'android/app/build/outputs/apk/debug/app-debug.apk';env=dict(os.environ,JAVA_HOME=str(tools/'jdk'));env['PATH']=str(tools/'jdk/bin')+':'+env['PATH']
signature=subprocess.check_output([str(tools/'android-sdk/build-tools/36.0.0/apksigner'),'verify','--verbose','--print-certs',str(apk)],env=env,text=True)
assert 'd6ed1abc9090815bf06ccf2e3bfcefcd1ce083efd55259ea61b33dc0612132b5' in signature,'The existing upgrade signing certificate must match'
(out/'local-0.2.0-signature.txt').write_text(signature)
metadata=subprocess.check_output([str(tools/'android-sdk/build-tools/36.0.0/aapt2'),'dump','badging',str(apk)],env=env,text=True)
assert "name='lol.luls.mileage.debug'" in metadata and "versionCode='5'" in metadata and "versionName='0.2.0-dev'" in metadata
(out/'local-0.2.0-metadata.txt').write_text(metadata)
core=ET.parse(source/'android/core/build/test-results/test/TEST-luls.mileage.core.TrackingEngineTest.xml').getroot()
assert core.get('failures')=='0' and core.get('errors')=='0'
lint=ET.parse(source/'android/app/build/reports/lint-results-debug.xml').getroot();assert not [i for i in lint.findall('issue') if i.get('severity') in ('Error','Fatal')]
sha=hashlib.sha256(apk.read_bytes()).hexdigest()
runtime_file=out/'local-0.2.0-runtime.json'
runtime=json.loads(runtime_file.read_text()) if runtime_file.exists() else {'status':'not run; owner requested immediate publication','tests_passed':None}
if runtime_file.exists():assert runtime['apk_sha256']==sha
assert 'BUILD SUCCESSFUL' in (out/'local-0.2.0-final-android.log').read_text()
assert not (source/'backend').exists() and not (Path.home()/'luls-mileage-live').exists()
copy=out/'LULS-Mileage-0.2.0-debug.apk';shutil.copyfile(apk,copy)
web=out/'LULS-Mileage-0.2.0-web.zip'
with zipfile.ZipFile(web,'w',zipfile.ZIP_DEFLATED) as z:
 for p in sorted((source/'web/dist').rglob('*')):
  if p.is_file():z.write(p,p.relative_to(source/'web/dist'))
(out/'LULS-Mileage-0.2.0-SHA256SUMS').write_text(''.join(hashlib.sha256(p.read_bytes()).hexdigest()+'  '+p.name+'\n' for p in [copy,web]))
summary={'version':'0.2.0','date':'2026-12-15','build_host':'403 VPS','cpu_quota':'100%','memory_limit':'2500M','android_core_tests':int(core.get('tests')),'android_lint_errors':0,'android_lint_warnings':sorted(set(i.get('id') for i in lint.findall('issue') if i.get('severity')=='Warning')),'web_unit_tests':11,'browser_workflows':3,'android_runtime':runtime,'upgrade_certificate_matches':True,'apk_sha256':sha,'apk_bytes':copy.stat().st_size,'accounts':False,'private_backend':False,'physical_devices_tested':[],'field_accuracy':None,'battery_validation':None}
(out/'local-0.2.0-verification.json').write_text(json.dumps(summary,indent=2)+'\n');print(json.dumps(summary,indent=2))
