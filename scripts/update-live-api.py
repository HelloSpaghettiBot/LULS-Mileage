"""Publish an authorized backend-only update; preserve the private DB/environment.
Run on the 403 VPS. No migration is needed for JSON route-plan metadata.
"""
from pathlib import Path
import argparse, re, shutil, subprocess, time
p=argparse.ArgumentParser();p.add_argument('version');a=p.parse_args()
assert re.fullmatch(r'\d+\.\d+\.\d+',a.version)
source=Path.home()/'luls-mileage-dev/source/backend'
live=Path.home()/'luls-mileage-live'
release=live/'releases'/a.version
if release.exists():raise SystemExit('Release already exists; use a new version')
assert (live/'current').is_symlink() and (live/'private/server.env').exists()
release.mkdir(mode=0o700)
shutil.copytree(source,release/'backend',ignore=shutil.ignore_patterns('tests','__pycache__','.pytest_cache','.env','*.db','*.sqlite*'))
previous=(live/'current').resolve()
pending=live/'current.pending'
if pending.is_symlink():pending.unlink()
pending.symlink_to(release);pending.replace(live/'current')
subprocess.run(['sudo','-n','systemctl','restart','luls-mileage-api.service'],check=True)
time.sleep(2)
if subprocess.run(['systemctl','is-active','--quiet','luls-mileage-api.service']).returncode:
    pending.symlink_to(previous);pending.replace(live/'current')
    subprocess.run(['sudo','-n','systemctl','restart','luls-mileage-api.service'],check=True)
    raise SystemExit('API failed to start; previous release restored')
print('Published API '+a.version+'; private database/environment retained.')
