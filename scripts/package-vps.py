"""Package verified development artifacts, without private data or signing keys."""
from pathlib import Path
import hashlib
import json
import os
import re
import secrets
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

root = Path.home() / 'luls-mileage-dev'; source = root / 'source'; out = root / 'artifacts'
apk = source / 'android/app/build/outputs/apk/debug/app-debug.apk'
assert not (root / 'android-next').exists(), 'An Android source revision still awaits verification'
env = dict(os.environ, JAVA_HOME=str(root / 'tools/jdk'))
env['PATH'] = str(root / 'tools/jdk/bin') + ':' + env['PATH']
signing = subprocess.check_output([str(root / 'tools/android-sdk/build-tools/36.0.0/apksigner'), 'verify', '--verbose', '--print-certs', str(apk)], env=env, text=True)
(out / 'apk-signature.txt').write_text(signing)
badging = subprocess.check_output([str(root / 'tools/android-sdk/build-tools/36.0.0/aapt2'), 'dump', 'badging', str(apk)], env=env, text=True)
(out / 'apk-metadata.txt').write_text(badging)
assert "name='lol.luls.mileage.debug'" in badging
assert "targetSdkVersion:'36'" in badging and "sdkVersion:'29'" in badging

def passed(name):
    log = (out / name).read_text()
    clean = re.sub(r'\x1b\[[0-9;]*m', '', log)
    if re.search(r'\b[1-9]\d* failed\b', clean): raise RuntimeError('Failures found in ' + name)
    matches = re.findall(r'(\d+) passed', clean)
    if not matches: raise RuntimeError('No successful test summary in ' + name)
    return int(matches[-1])

core = ET.parse(source / 'android/core/build/test-results/test/TEST-luls.mileage.core.TrackingEngineTest.xml').getroot()
assert core.get('failures') == '0' and core.get('errors') == '0'
assert any(t.get('name') == 'finishingWhilePausedNeverResumesCollection' for t in core.findall('testcase'))
lint = ET.parse(source / 'android/app/build/reports/lint-results-debug.xml').getroot()
issues = lint.findall('issue')
assert not [issue for issue in issues if issue.get('severity') in ('Error', 'Fatal')]
assert 'BUILD SUCCESSFUL' in (out / 'android-final.log').read_text()
assert 'All final automated checks passed.' in (out / 'final-pipeline.log').read_text()
assert 'Encrypted age backup/restore' in (out / 'postgres-final.log').read_text()
assert 'BUILD SUCCESSFUL' in (out / 'android-runtime-build.log').read_text()
runtime = json.loads((out / 'android-runtime.json').read_text())
assert runtime['instrumentation_passed'] == 9
with apk.open('rb') as stream:
    assert runtime['apk_sha256'] == hashlib.file_digest(stream, 'sha256').hexdigest(), 'Packaged APK differs from the runtime-tested APK'


import sys
sys.path.insert(0, str(source / 'backend'))
from app.main import create_app, Settings
with tempfile.TemporaryDirectory(prefix='openapi-', dir=root / 'tools') as private:
    app = create_app(Settings('sqlite:///' + private + '/schema.db', secrets.token_urlsafe(48), development=True))
    (source / 'contracts/openapi.json').write_text(json.dumps(app.openapi(), indent=2, sort_keys=True) + '\n')
    app.state.engine.dispose()

summary = {'release': '0.1.1-dev', 'date': '2026-12-12', 'build_host': '403 VPS / 192.236.168.86',
           'cpu_quota': '100%', 'memory_limit': '2500M', 'android_core_passed': int(core.get('tests')),
           'api_sqlite_passed': passed('backend-final.log'), 'api_postgresql_passed': passed('postgres-final.log'),
           'web_unit_passed': passed('web-final.log'), 'chromium_e2e_passed': passed('browser-final.log'),
           'android_lint_errors': 0, 'android_lint_warnings': [i.get('id') for i in issues if i.get('severity') == 'Warning'],
           'encrypted_postgresql_restore': 'passed with ephemeral test key and synthetic fixtures',
           'android_runtime': runtime, 'physical_devices_tested': [], 'battery_benchmark': None, 'field_accuracy': None,
           'production_signed': False, 'published': {'debug_apk': True, 'apps_url': 'https://luls.lol/apps/#luls-mileage', 'api': True, 'pwa': True, 'dashboard_url': 'https://luls.lol/mileage/'}}
(out / 'verification.json').write_text(json.dumps(summary, indent=2) + '\n')
(source / 'docs/verification').mkdir(exist_ok=True)
(source / 'docs/verification/2026-12-12.json').write_text(json.dumps(summary, indent=2) + '\n')
shutil.copy2(apk, out / 'LULS-Mileage-0.1.1-debug.apk')
shutil.copy2(source / 'android/app/build/reports/lint-results-debug.html', out / 'android-lint.html')

with zipfile.ZipFile(out / 'LULS-Mileage-0.1.1-web.zip', 'w', zipfile.ZIP_DEFLATED) as archive:
    for path in sorted((source / 'web/dist').rglob('*')):
        if path.is_file(): archive.write(path, path.relative_to(source / 'web/dist'))

exclude = {'.git', '.venv', '.gradle', 'node_modules', 'build', 'dist', 'artifacts', '__pycache__', '.pytest_cache', 'test-results', 'playwright-report'}
with zipfile.ZipFile(out / 'LULS-Mileage-0.1.1-source.zip', 'w', zipfile.ZIP_DEFLATED) as archive:
    for folder, directories, files in os.walk(source):
        directories[:] = [d for d in directories if d not in exclude]
        for name in sorted(files):
            path = Path(folder) / name
            if path.is_symlink() or name == '.env' or name.endswith(('.db', '.sqlite', '.keystore', '.jks', '.pem', '.agekey')): continue
            archive.write(path, path.relative_to(source))

lines = []
for name in ['LULS-Mileage-0.1.1-debug.apk', 'LULS-Mileage-0.1.1-web.zip', 'LULS-Mileage-0.1.1-source.zip']:
    with (out / name).open('rb') as stream: checksum = hashlib.file_digest(stream, 'sha256').hexdigest()
    lines.append(checksum + '  ' + name)
(out / 'SHA256SUMS').write_text('\n'.join(lines) + '\n')
print(json.dumps(summary, indent=2))
