#!/usr/bin/env python3
"""Rootless disposable PostgreSQL; no apt installation or existing service changes."""
from pathlib import Path
import os
import subprocess
import sys
root = Path.home() / 'luls-mileage-dev'
tools = root / 'tools'
packages = tools / 'pg-packages'; packages.mkdir(exist_ok=True)
extracted = tools / 'pg-root'; extracted.mkdir(exist_ok=True)
binary = extracted / 'usr/lib/postgresql/16/bin'
if not (binary / 'postgres').exists():
    subprocess.run(['apt-get', 'download', 'postgresql-16', 'libpq5'], cwd=packages, check=True)
    for path in packages.glob('*.deb'): subprocess.run(['dpkg-deb', '-x', str(path), str(extracted)], check=True)
if not (binary / 'createdb').exists():
    subprocess.run(['apt-get', 'download', 'postgresql-client-16'], cwd=packages, check=True)
    for path in packages.glob('postgresql-client-16*.deb'): subprocess.run(['dpkg-deb', '-x', str(path), str(extracted)], check=True)
env = dict(os.environ, LD_LIBRARY_PATH=str(extracted / 'usr/lib/x86_64-linux-gnu'))
data = tools / 'pg-test-data'; socket = tools / 'pg-socket'; socket.mkdir(exist_ok=True)
if not (data / 'PG_VERSION').exists(): subprocess.run([str(binary / 'initdb'), '-D', str(data), '--auth=trust', '--no-locale', '-E', 'UTF8'], env=env, check=True)
subprocess.run([str(binary / 'pg_ctl'), '-D', str(data), '-l', str(root / 'artifacts/postgres.log'), '-o', f'-p 5679 -h 127.0.0.1 -k {socket}', '-w', 'start'], env=env, check=True)
try:
    subprocess.run([str(binary / 'createdb'), '-h', str(socket), '-p', '5679', 'mileage_test'], env=env, check=False)
    env['TEST_POSTGRES_URL'] = 'postgresql+psycopg://PwrUser@127.0.0.1:5679/mileage_test'
    subprocess.run([str(root / 'source/.venv/bin/python'), '-m', 'pytest', '-q'], cwd=root / 'source/backend', env=env, check=True)
    if '--backup-drill' in sys.argv:
        env['PYTHONPATH'] = str(root / 'source/backend')
        subprocess.run([str(root / 'source/.venv/bin/python'), str(root / 'source/scripts/backup-drill.py')], env=env, check=True)
finally:
    subprocess.run([str(binary / 'pg_ctl'), '-D', str(data), '-m', 'fast', '-w', 'stop'], env=env, check=True)
