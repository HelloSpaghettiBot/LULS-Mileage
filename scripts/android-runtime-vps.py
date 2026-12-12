"""Disposable API-29 emulator + private HTTPS API. Run in the required VPS scope."""
from pathlib import Path
import json, os, secrets, shutil, signal, ssl, subprocess, tempfile, time, urllib.request

root = Path.home() / 'luls-mileage-dev'
source = root / 'source'; tools = root / 'tools'; out = root / 'artifacts'
sdk = tools / 'android-sdk'
if (root / 'hold-android').exists(): print('Waiting for the live dashboard deployment before Android verification...', flush=True)
while (root / 'hold-android').exists(): time.sleep(2)
env = dict(os.environ, ANDROID_HOME=str(sdk), ANDROID_AVD_HOME=str(tools / 'avd'),
           ANDROID_ADB_SERVER_PORT='5038', ADB_SERVER_SOCKET='tcp:localhost:5038', ANDROID_I_WANT_MY_TCG='yes')
# Rootless graphics dependencies previously extracted for browser checks.
env['LD_LIBRARY_PATH'] = str(tools / 'browser-root/usr/lib/x86_64-linux-gnu')
adb = [str(sdk / 'platform-tools/adb'), '-P', '5038']
serial = ['-s', 'emulator-5554']
def run(args, **kwargs):
    kwargs.setdefault("timeout", 300)
    return subprocess.run(args, check=True, env=env, **kwargs)
def device(*args, **kwargs):
    return run(adb + serial + list(args), **kwargs)
def booted(timeout=1800):
    until = time.monotonic() + timeout
    last = 0
    while time.monotonic() < until:
        if emulator.poll() is not None: raise RuntimeError('Emulator exited; inspect android-emulator.log')
        try:
            status = subprocess.run(adb + serial + ['shell', 'getprop', 'sys.boot_completed'], env=env, capture_output=True, text=True, timeout=20)
            if status.returncode == 0 and status.stdout.strip() == '1': return
        except subprocess.TimeoutExpired: pass
        if time.monotonic() - last > 30:
            print('Waiting for the software Android emulator to boot...', flush=True); last = time.monotonic()
        time.sleep(5)
    raise TimeoutError('Software emulator did not boot within 30 minutes')

# Apply a queued source revision only after any preceding build has exited.
# This keeps source mutations and builds sequential even in a long VPS pipeline.
pending = root / 'android-next'
if pending.is_dir():
    shutil.copytree(pending, source / 'android', dirs_exist_ok=True)
    shutil.rmtree(pending)
build_env = dict(env, JAVA_HOME=str(tools / 'jdk'), GRADLE_USER_HOME=str(tools / 'gradle-home'))
build_env['PATH'] = str(tools / 'jdk/bin') + ':' + build_env['PATH']
print('Building the exact Android source revision for runtime verification...', flush=True)
with (out / 'android-runtime-build.log').open('w') as build_log:
    subprocess.run(['./gradlew', ':app:assembleDebug', ':app:assembleDebugAndroidTest', ':app:lintDebug', ':core:test',
                    '--write-locks', '--no-daemon'], cwd=source / 'android', env=build_env,
                   stdout=build_log, stderr=subprocess.STDOUT, check=True, timeout=1800)

api = None; emulator = None
with tempfile.TemporaryDirectory(prefix='android-https-', dir=tools) as folder:
    private = Path(folder)
    cert = private / 'cert.pem'; key = private / 'key.pem'
    run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '2', '-subj', '/CN=LULS Mileage isolated emulator fixture',
         '-addext', 'subjectAltName=IP:10.0.2.2,IP:127.0.0.1', '-addext', 'basicConstraints=critical,CA:TRUE',
         '-keyout', str(key), '-out', str(cert)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    cert_hash = subprocess.check_output(['openssl', 'x509', '-subject_hash_old', '-noout', '-in', str(cert)], text=True).strip()
    try:
        run(adb + ['start-server'], stdout=subprocess.DEVNULL)
        log = (out / 'android-emulator.log').open('w')
        emulator = subprocess.Popen([str(sdk / 'emulator/emulator'), '-avd', 'mileage-api29', '-accel', 'off', '-gpu', 'swiftshader', '-feature', '-Vulkan', '-skin', '480x800',
            '-no-window', '-wipe-data', '-noaudio', '-no-boot-anim', '-no-snapshot', '-memory', '1536', '-cores', '1',
            '-camera-back', 'none', '-camera-front', 'none', '-port', '5554'], env=env, stdout=log, stderr=subprocess.STDOUT)
        booted()
        print('Android booted; preparing the isolated test certificate.', flush=True)
        device('root'); time.sleep(3)
        # Keep the private fixture CA in a RAM-only certificate directory.
        # The packaged APK and its production TLS policy remain unchanged.
        device('shell', 'mkdir', '-p', '/data/local/tmp/mileage-cacerts')
        device('shell', 'cp /system/etc/security/cacerts/* /data/local/tmp/mileage-cacerts/')
        device('push', str(cert), '/data/local/tmp/mileage-cacerts/' + cert_hash + '.0', stdout=subprocess.DEVNULL)
        device('shell', 'mount', '-t', 'tmpfs', 'tmpfs', '/system/etc/security/cacerts')
        device('shell', 'cp /data/local/tmp/mileage-cacerts/* /system/etc/security/cacerts/')
        device('shell', 'chmod 644 /system/etc/security/cacerts/*')
        device('shell', 'restorecon', '-RF', '/system/etc/security/cacerts')
        device('shell', 'wm', 'density', '160')
        device('shell', 'settings', 'put', 'global', 'window_animation_scale', '0')
        device('shell', 'settings', 'put', 'global', 'transition_animation_scale', '0')
        device('shell', 'settings', 'put', 'global', 'animator_duration_scale', '0')
        device('shell', 'input', 'keyevent', '82')
        bootstrap = secrets.token_urlsafe(32); password = secrets.token_urlsafe(24); email = 'android-fixture@example.test'
        api_env = dict(env, DATABASE_URL='sqlite:///' + str(private / 'api.db'), ENVIRONMENT='development',
            COOKIE_SECURE='true', SESSION_SECRET=secrets.token_urlsafe(48), BOOTSTRAP_TOKEN=bootstrap, WEB_ORIGINS='https://127.0.0.1:8766')
        api_log = (out / 'android-https-api.log').open('w')
        api = subprocess.Popen([str(source / '.venv/bin/uvicorn'), 'app.main:create_app', '--factory', '--host', '127.0.0.1',
            '--port', '8766', '--no-access-log', '--ssl-keyfile', str(key), '--ssl-certfile', str(cert)], cwd=source / 'backend',
            env=api_env, stdout=api_log, stderr=subprocess.STDOUT)
        tls = ssl.create_default_context(cafile=cert)
        for attempt in range(60):
            try:
                urllib.request.urlopen('https://127.0.0.1:8766/api/v1/health', context=tls, timeout=3).close(); break
            except Exception: time.sleep(1)
        req = urllib.request.Request('https://127.0.0.1:8766/api/v1/auth/register', data=json.dumps({'email':email,'password':password}).encode(),
            headers={'Content-Type':'application/json', 'x-bootstrap-token':bootstrap})
        urllib.request.urlopen(req, context=tls, timeout=30).close()
        device('install', '-r', str(source / 'android/app/build/outputs/apk/debug/app-debug.apk'))
        device('install', '-r', str(source / 'android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'))
        device('shell', 'appops', 'set', 'lol.luls.mileage.debug', 'android:mock_location', 'allow')
        # A real fresh launch must show Android's native location permission dialog.
        device('shell', 'pm', 'clear', 'lol.luls.mileage.debug')
        device('shell', 'am', 'start', '-W', '-n', 'lol.luls.mileage.debug/luls.mileage.MainActivity')
        prompt_xml = ''
        for attempt in range(30):
            time.sleep(2)
            device('shell', 'uiautomator', 'dump', '/sdcard/mileage-startup.xml', stdout=subprocess.DEVNULL)
            prompt_xml = device('shell', 'cat', '/sdcard/mileage-startup.xml', capture_output=True, text=True).stdout
            if ('permissioncontroller' in prompt_xml or 'packageinstaller' in prompt_xml) and 'location' in prompt_xml.lower(): break
        assert ('permissioncontroller' in prompt_xml or 'packageinstaller' in prompt_xml) and 'location' in prompt_xml.lower(), 'Fresh launch did not request Android location permission'
        (out / 'android-startup-permission.xml').write_text(prompt_xml)
        with (out / 'android-startup-permission.png').open('wb') as screenshot:
            device('exec-out', 'screencap', '-p', stdout=screenshot)
        device('shell', 'am', 'force-stop', 'lol.luls.mileage.debug')
        device('shell', 'pm', 'grant', 'lol.luls.mileage.debug', 'android.permission.ACCESS_COARSE_LOCATION')
        device('shell', 'pm', 'grant', 'lol.luls.mileage.debug', 'android.permission.ACCESS_FINE_LOCATION')
        device('logcat', '-c')
        print('Running native UI, SQLite, Keystore and HTTPS sync tests...', flush=True)
        with (out / 'android-instrumentation.log').open('w') as test_log:
            device('shell', 'am', 'instrument', '-w', '-r', '-e', 'apiUrl', 'https://10.0.2.2:8766/api/v1',
                '-e', 'email', email, '-e', 'password', password, 'lol.luls.mileage.debug.test/androidx.test.runner.AndroidJUnitRunner',
                stdout=test_log, stderr=subprocess.STDOUT, timeout=1800)
        result = (out / 'android-instrumentation.log').read_text()
        print(result, flush=True)
        assert 'OK (9 tests)' in result, 'Android instrumentation checks failed'
        device('shell', 'am', 'start', '-W', '-n', 'lol.luls.mileage.debug/luls.mileage.MainActivity')
        time.sleep(15)
        with (out / 'android-home.png').open('wb') as screenshot:
            device('exec-out', 'screencap', '-p', stdout=screenshot)
        logs = device('logcat', '-d', '-v', 'threadtime', capture_output=True, text=True).stdout
        (out / 'android-runtime-logcat.txt').write_text(logs)
        assert 'FATAL EXCEPTION' not in logs, 'Android runtime crashed; inspect logcat'
        (out / 'android-runtime.json').write_text(json.dumps({'api':29, 'abi':'x86_64', 'hardware_acceleration':False,
            'instrumentation_passed':9, 'apk_sha256':__import__('hashlib').file_digest((source / 'android/app/build/outputs/apk/debug/app-debug.apk').open('rb'), 'sha256').hexdigest(), 'https_native_sync':'passed', 'first_launch_location_prompt':'passed', 'physical_device':False}, indent=2) + '\n')
        shutil.copy2(out / 'android-runtime-build.log', out / 'android-final.log')
        print('Android APK installed, launched and passed 9 runtime workflow tests.', flush=True)
    finally:
        if emulator and emulator.poll() is None:
            try:
                logs = subprocess.run(adb + serial + ['logcat', '-d', '-v', 'threadtime'], env=env, capture_output=True, text=True, timeout=20)
                (out / 'android-runtime-logcat.txt').write_text(logs.stdout)
                with (out / 'android-last-screen.png').open('wb') as last_screen:
                    subprocess.run(adb + serial + ['exec-out', 'screencap', '-p'], env=env, stdout=last_screen, stderr=subprocess.DEVNULL, timeout=20)
            except subprocess.TimeoutExpired: pass
        if emulator and emulator.poll() is None:
            subprocess.run(adb + serial + ['emu', 'kill'], env=env, capture_output=True, timeout=20)
            try: emulator.wait(timeout=30)
            except subprocess.TimeoutExpired: emulator.kill(); emulator.wait()
        if api and api.poll() is None:
            api.terminate(); api.wait(timeout=30)
        subprocess.run(adb + ['kill-server'], env=env, capture_output=True, timeout=15)
