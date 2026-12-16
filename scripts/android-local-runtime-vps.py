"""Disposable local-only Android runtime checks. Run after building, in project scope."""
from pathlib import Path
import os,subprocess,time,json,hashlib
root=Path.home()/'luls-mileage-dev';tools=root/'tools';out=root/'artifacts';source=root/'source';sdk=tools/'android-sdk'
env=dict(os.environ,ANDROID_HOME=str(sdk),ANDROID_AVD_HOME=str(tools/'avd'),ANDROID_ADB_SERVER_PORT='5038',ADB_SERVER_SOCKET='tcp:localhost:5038',ANDROID_I_WANT_MY_TCG='yes',LD_LIBRARY_PATH=str(tools/'browser-root/usr/lib/x86_64-linux-gnu'))
adb=[str(sdk/'platform-tools/adb'),'-P','5038'];device=adb+['-s','emulator-5554']
def run(args,**kw):return subprocess.run(args,env=env,check=True,timeout=kw.pop('timeout',120),**kw)
log=(out/'local-0.2.0-emulator.log').open('w');emulator=None
try:
 run(adb+['start-server'],stdout=subprocess.DEVNULL)
 emulator=subprocess.Popen([str(sdk/'emulator/emulator'),'-avd','mileage-api29','-accel','off','-gpu','swiftshader','-feature','-Vulkan','-no-window','-wipe-data','-noaudio','-no-boot-anim','-no-snapshot','-memory','1536','-cores','1','-camera-back','none','-camera-front','none','-port','5554'],env=env,stdout=log,stderr=subprocess.STDOUT)
 print('Booting isolated API-29 Android emulator, one core / 1536 MiB...',flush=True)
 start=time.monotonic();last=0
 while True:
  if emulator.poll() is not None:raise RuntimeError('Emulator exited; inspect owned emulator log')
  try:
   result=run(device+['shell','getprop','sys.boot_completed'],capture_output=True,text=True,timeout=10)
   if result.stdout.strip()=='1':break
  except (subprocess.SubprocessError,OSError):pass
  elapsed=int(time.monotonic()-start)
  if elapsed>1200:raise RuntimeError('Emulator boot timeout')
  if elapsed-last>=30:print('Android boot progress: '+str(elapsed)+'s',flush=True);last=elapsed
  time.sleep(5)
 print('Android booted; installing the exact built APK and local tests.',flush=True)
 run(device+['shell','settings','put','global','window_animation_scale','0'])
 run(device+['shell','settings','put','global','transition_animation_scale','0'])
 run(device+['shell','settings','put','global','animator_duration_scale','0'])
 run(device+['install','-r',str(source/'android/app/build/outputs/apk/debug/app-debug.apk')],timeout=300)
 run(device+['install','-r',str(source/'android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')],timeout=300)
 run(device+['logcat','-c'])
 print('Running local storage, backup, multipage PDF and real OpenStreetMap WebView checks...',flush=True)
 with (out/'local-0.2.0-instrumentation.log').open('w') as testlog:
  run(device+['shell','am','instrument','-w','-r','lol.luls.mileage.debug.test/androidx.test.runner.AndroidJUnitRunner'],stdout=testlog,stderr=subprocess.STDOUT,timeout=900)
 result=(out/'local-0.2.0-instrumentation.log').read_text();print(result,flush=True)
 assert 'OK (4 tests)' in result,'Android runtime checks failed'
 run(device+['shell','am','start','-W','-n','lol.luls.mileage.debug/luls.mileage.MainActivity'])
 time.sleep(5)
 with (out/'local-0.2.0-android-home.png').open('wb') as image:run(device+['exec-out','screencap','-p'],stdout=image)
 (out/'local-0.2.0-runtime.json').write_text(json.dumps({'api':29,'tests_passed':4,'physical_device':False,'live_osm_tile':True,'apk_sha256':hashlib.sha256((source/'android/app/build/outputs/apk/debug/app-debug.apk').read_bytes()).hexdigest()},indent=2))
finally:
 if emulator is not None and emulator.poll() is None:
  emulator.terminate()
  try:emulator.wait(timeout=30)
  except subprocess.TimeoutExpired:emulator.kill();emulator.wait()
 subprocess.run(adb+['kill-server'],env=env,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=10)
 log.close()
