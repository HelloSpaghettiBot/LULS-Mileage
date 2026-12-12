"""Exercise actual encrypted dump/restore in the disposable PostgreSQL cluster."""
from pathlib import Path
import json
import os
import secrets
import subprocess
import tempfile
from uuid import uuid4
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, text
from app.main import create_app, Settings
from app.models import Base

root = Path.home() / 'luls-mileage-dev'; source = root / 'source'; tools = root / 'tools'
pg = tools / 'pg-root/usr/lib/postgresql/16/bin'
age_root = tools / 'age-root'; packages = tools / 'pg-packages'
if not (age_root / 'usr/bin/age').exists():
    subprocess.run(['apt-get', 'download', 'age'], cwd=packages, check=True)
    for path in packages.glob('age_*.deb'): subprocess.run(['dpkg-deb', '-x', str(path), str(age_root)], check=True)
env = dict(os.environ)
env['PATH'] = str(age_root / 'usr/bin') + ':' + str(pg) + ':' + env['PATH']
url = 'postgresql+psycopg://PwrUser@127.0.0.1:5679/mileage_test'
engine = create_engine(url); Base.metadata.drop_all(engine)
with engine.begin() as connection: connection.execute(text('DROP TABLE IF EXISTS alembic_version'))
engine.dispose()
env['DATABASE_URL'] = url
subprocess.run([str(source / '.venv/bin/alembic'), 'upgrade', 'head'], cwd=source / 'backend', env=env, check=True)
subprocess.run([str(source / '.venv/bin/alembic'), 'check'], cwd=source / 'backend', env=env, check=True)
password = secrets.token_urlsafe(24); bootstrap = secrets.token_urlsafe(24)
app = create_app(Settings(url, secrets.token_urlsafe(48), bootstrap, secure_cookie=False, development=True))
client = TestClient(app)
assert client.post('/api/v1/auth/register', headers={'X-Bootstrap-Token': bootstrap}, json={'email': 'backup-test@example.test', 'password': password}).status_code == 201
csrf = client.post('/api/v1/auth/login', json={'email': 'backup-test@example.test', 'password': password}).json()['csrf']
headers = {'X-CSRF-Token': csrf}; id = str(uuid4())
trip = {'id': id, 'source': 'manual', 'started_at': '2026-01-01T12:00:00Z', 'ended_at': '2026-01-01T12:30:00Z',
        'timezone': 'UTC', 'measured_m': '16093.44', 'classification': 'business', 'rate': '0.725', 'purpose': 'Synthetic restore fixture'}
assert client.post('/api/v1/sync/push', headers=headers, json={'operations': [{'operation_id': str(uuid4()), 'kind': 'trip', 'id': id, 'base_revision': 0, 'payload': trip}]}).status_code == 200
report = client.post('/api/v1/reports', headers=headers, json={'title': 'Synthetic restore snapshot', 'trip_ids': [id]}).json()
assert report['snapshot']['total_minor'] == 725
with tempfile.TemporaryDirectory(prefix='mileage-backup-drill-', dir=tools) as private:
    private = Path(private); identity = private / 'identity.agekey'
    subprocess.run([str(age_root / 'usr/bin/age-keygen'), '-o', str(identity)], check=True, capture_output=True)
    identity.chmod(0o600)
    recipient = subprocess.check_output([str(age_root / 'usr/bin/age-keygen'), '-y', str(identity)], text=True).strip()
    env.update(DATABASE_URL='postgresql://PwrUser@127.0.0.1:5679/mileage_test', AGE_RECIPIENT=recipient, BACKUP_DIR=str(private / 'backups'))
    subprocess.run(['bash', str(source / 'scripts/backup.sh')], env=env, check=True)
    encrypted = next((private / 'backups').glob('*.dump.age'))
    assert encrypted.read_bytes().startswith(b'age-encryption.org/')
    database = 'mileage_restore_test_' + uuid4().hex[:8]
    subprocess.run([str(pg / 'createdb'), '-h', '127.0.0.1', '-p', '5679', database], env=env, check=True)
    try:
        env.update(RESTORE_DATABASE_URL='postgresql://PwrUser@127.0.0.1:5679/' + database, AGE_IDENTITY_FILE=str(identity))
        subprocess.run(['bash', str(source / 'scripts/restore.sh'), str(encrypted)], env=env, check=True)
        restored = create_app(Settings('postgresql+psycopg://PwrUser@127.0.0.1:5679/' + database, secrets.token_urlsafe(48), secure_cookie=False, development=True))
        restored_client = TestClient(restored)
        assert restored_client.post('/api/v1/auth/login', json={'email': 'backup-test@example.test', 'password': password}).status_code == 200
        actual = restored_client.get('/api/v1/reports').json()
        assert actual[0]['snapshot'] == report['snapshot']
        assert len(restored_client.get('/api/v1/records/trip').json()) == 1
        restored.state.engine.dispose()
    finally:
        subprocess.run([str(pg / 'dropdb'), '-h', '127.0.0.1', '-p', '5679', database], env=env, check=True)
app.state.engine.dispose()
print('Encrypted age backup/restore, PostgreSQL migration and restored login/report verification passed. Synthetic data and ephemeral key only.')
