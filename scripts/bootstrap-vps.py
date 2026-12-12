#!/usr/bin/env python3
"""Install only project-owned Android tools; run on the authorized build VPS."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tarfile
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

root = Path.home() / 'luls-mileage-dev'
tools = root / 'tools'
tools.mkdir(parents=True, exist_ok=True)
receipt_file = root / 'artifacts/toolchain.json'
receipts = json.loads(receipt_file.read_text()) if receipt_file.exists() else {}

def fetch(url, name, checksum=None, algorithm='sha256'):
    path = tools / name
    if not path.exists():
        print('Downloading', name, flush=True)
        with urllib.request.urlopen(url, timeout=120) as response, path.open('wb') as out:
            while data := response.read(1024 * 1024):
                out.write(data)
    digest = hashlib.new(algorithm, path.read_bytes()).hexdigest()
    if checksum and digest != checksum:
        raise RuntimeError(f'Checksum mismatch for {name}; remove this project download and retry')
    receipts[name] = {'url': url, algorithm: digest}
    return path

def extract_zip(path, target):
    with zipfile.ZipFile(path) as archive:
        archive.extractall(target)
        for info in archive.infolist():
            mode = info.external_attr >> 16
            if mode & 0o111:
                (target / info.filename).chmod(0o755)

if not (tools / 'jdk').exists():
    jdk_url = 'https://corretto.aws/downloads/latest/amazon-corretto-17-x64-linux-jdk.tar.gz'
    checksum = urllib.request.urlopen('https://corretto.aws/downloads/latest_sha256/amazon-corretto-17-x64-linux-jdk.tar.gz').read().decode().split()[0]
    path = fetch(jdk_url, 'jdk17.tar.gz', checksum)
    with tarfile.open(path) as archive:
        top = archive.getmembers()[0].name.split('/')[0]
        archive.extractall(tools, filter='data')
    (tools / top).rename(tools / 'jdk')

sdk = tools / 'android-sdk'
if not (sdk / 'cmdline-tools/latest/bin/sdkmanager').exists():
    repository = ET.fromstring(urllib.request.urlopen('https://dl.google.com/android/repository/repository2-1.xml').read())
    package = next(p for p in repository.findall('remotePackage') if p.get('path') == 'cmdline-tools;latest')
    archive = next(a for a in package.findall('.//archive') if a.findtext('host-os') == 'linux')
    relative = archive.findtext('complete/url')
    path = fetch('https://dl.google.com/android/repository/' + relative, 'cmdline-tools.zip', archive.findtext('complete/checksum'), 'sha1')
    extract_zip(path, sdk)
    (sdk / 'cmdline-tools').rename(sdk / 'extracted-tools')
    (sdk / 'cmdline-tools').mkdir()
    (sdk / 'extracted-tools').rename(sdk / 'cmdline-tools/latest')

if not (tools / 'gradle-9.6.0').exists():
    url = 'https://services.gradle.org/distributions/gradle-9.6.0-bin.zip'
    checksum = urllib.request.urlopen(url + '.sha256').read().decode().strip()
    extract_zip(fetch(url, 'gradle.zip', checksum), tools)

env = dict(os.environ, JAVA_HOME=str(tools / 'jdk'), ANDROID_HOME=str(sdk))
env['PATH'] = str(tools / 'jdk/bin') + ':' + env['PATH']
manager = str(sdk / 'cmdline-tools/latest/bin/sdkmanager')
subprocess.run([manager, '--licenses'], input='y\n' * 150, text=True, env=env, check=True)
subprocess.run([manager, 'platforms;android-36', 'build-tools;36.0.0', 'platform-tools'], env=env, check=True)
if not (sdk / 'platforms/android-36/android.jar').exists():
    raise RuntimeError('Android SDK platform installation did not finish')
(root / 'artifacts/toolchain.json').write_text(json.dumps(receipts, indent=2))
print('Project toolchain ready.', flush=True)
