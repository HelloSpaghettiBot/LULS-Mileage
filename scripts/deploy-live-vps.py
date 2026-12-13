"""Install the explicitly authorized live API/DB in isolated project directories.
Run on the 403 VPS in the required CPU/memory scope. No supplied account credentials
belong in this file; provision them separately through stdin.
"""
from pathlib import Path
import os, subprocess, shutil, secrets, time
root=Path.home()/'luls-mileage-dev'; source=root/'source'; tools=root/'tools'
live=Path.home()/'luls-mileage-live'; live.mkdir(mode=0o700,exist_ok=True)
for name in ['private','run','data','releases']:
    (live/name).mkdir(mode=0o700,exist_ok=True)
release=live/'releases/0.1.1'; release.mkdir(exist_ok=True)
shutil.copytree(source/'backend',release/'backend',dirs_exist_ok=True,ignore=shutil.ignore_patterns('tests','__pycache__','*.db','*.sqlite*'))
if not (live/'venv/bin/python').exists():
    subprocess.run(['python3','-m','venv',str(live/'venv')],check=True)
    subprocess.run([str(live/'venv/bin/pip'),'install','-r',str(source/'backend/requirements.lock')],check=True)
current=live/'current'
if current.is_symlink(): current.unlink()
elif current.exists(): raise RuntimeError('Refusing to replace a real current directory')
current.symlink_to(release)
binary=tools/'pg-root/usr/lib/postgresql/16/bin'; libs=tools/'pg-root/usr/lib/x86_64-linux-gnu'
env=dict(os.environ,LD_LIBRARY_PATH=str(libs))
if not (live/'data/PG_VERSION').exists():
    subprocess.run([str(binary/'initdb'),'-D',str(live/'data'),'--auth-local=peer','--auth-host=scram-sha-256','--no-locale','-E','UTF8'],env=env,check=True)
    with (live/'data/postgresql.conf').open('a') as f:
        f.write("\nlisten_addresses = ''\nport = 5680\nunix_socket_directories = '"+str(live/'run')+"'\nunix_socket_permissions = 0700\nshared_buffers = 64MB\nmax_connections = 20\n")
    with (live/'data/pg_ident.conf').open('a') as f: f.write('\nmileage PwrUser mileage_app\n')
    hba=live/'data/pg_hba.conf'; hba.write_text('local mileage mileage_app peer map=mileage\n'+hba.read_text())
private=live/'private/server.env'
if not private.exists():
    private.write_text('ENVIRONMENT=production\nCOOKIE_SECURE=true\nCOOKIE_PATH=/mileage/api/v1\nWEB_ORIGINS=https://luls.lol\nSESSION_SECRET='+secrets.token_urlsafe(64)+'\nBOOTSTRAP_TOKEN=\nDATABASE_URL=postgresql+psycopg://mileage_app@/mileage?host='+str(live/'run')+'&port=5680\n')
    private.chmod(0o600)
dbunit=f"""[Unit]
Description=LULS Mileage private PostgreSQL
After=network.target
[Service]
User=PwrUser
Environment=LD_LIBRARY_PATH={libs}
ExecStart={binary}/postgres -D {live}/data
Restart=on-failure
TimeoutStopSec=60
KillSignal=SIGINT
CPUQuota=25%
MemoryMax=512M
NoNewPrivileges=true
PrivateTmp=true
PrivateIPC=true
TemporaryFileSystem=/dev/shm:rw,nosuid,nodev,noexec,size=64M,mode=1777
ProtectSystem=strict
ReadWritePaths={live}/data {live}/run
[Install]
WantedBy=multi-user.target
"""
apiunit=f"""[Unit]
Description=LULS Mileage live API
Requires=luls-mileage-db.service
After=luls-mileage-db.service network.target
[Service]
User=PwrUser
WorkingDirectory={live}/current/backend
EnvironmentFile={private}
Environment=PYTHONDONTWRITEBYTECODE=1
ExecStart={live}/venv/bin/python -m uvicorn app.main:create_app --factory --host 127.0.0.1 --port 8767 --workers 1 --no-access-log --proxy-headers --forwarded-allow-ips=127.0.0.1
Restart=on-failure
CPUQuota=50%
MemoryMax=512M
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
[Install]
WantedBy=multi-user.target
"""
for name,contents in [('luls-mileage-db.service',dbunit),('luls-mileage-api.service',apiunit)]:
    p=live/(name+'.pending'); p.write_text(contents)
    subprocess.run(['sudo','-n','install','-m','644',str(p),'/etc/systemd/system/'+name],check=True)
subprocess.run(['sudo','-n','systemctl','daemon-reload'],check=True)
subprocess.run(['sudo','-n','systemctl','enable','--now','luls-mileage-db.service'],check=True)
for attempt in range(60):
    if subprocess.run([str(binary/'pg_isready'),'-q','-h',str(live/'run'),'-p','5680'],env=env).returncode == 0: break
    time.sleep(1)
else: raise RuntimeError('Private PostgreSQL did not become ready')
args=[str(binary/'psql'),'-h',str(live/'run'),'-p','5680','-d','postgres','-v','ON_ERROR_STOP=1']
exists=subprocess.check_output(args+['-Atc',"SELECT 1 FROM pg_roles WHERE rolname='mileage_app'"],env=env,text=True).strip()
if not exists: subprocess.run(args+['-c','CREATE ROLE mileage_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION'],env=env,check=True)
exists=subprocess.check_output(args+['-Atc',"SELECT 1 FROM pg_database WHERE datname='mileage'"],env=env,text=True).strip()
if not exists: subprocess.run([str(binary/'createdb'),'-h',str(live/'run'),'-p','5680','mileage'],env=env,check=True)
admin='postgresql+psycopg://PwrUser@/mileage?host='+str(live/'run')+'&port=5680'
subprocess.run([str(live/'venv/bin/alembic'),'upgrade','head'],cwd=release/'backend',env=dict(env,DATABASE_URL=admin,PYTHONPATH=str(release/'backend')),check=True)
subprocess.run([str(binary/'psql'),'-h',str(live/'run'),'-p','5680','-d','mileage','-v','ON_ERROR_STOP=1','-c','REVOKE ALL ON DATABASE mileage FROM PUBLIC; GRANT CONNECT ON DATABASE mileage TO mileage_app; GRANT USAGE ON SCHEMA public TO mileage_app; GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO mileage_app; GRANT USAGE,SELECT ON ALL SEQUENCES IN SCHEMA public TO mileage_app;'],env=env,check=True)
print('Live project environment and database ready; provision accounts before starting the API.')
