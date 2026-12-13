from decimal import Decimal
from uuid import uuid4
import io
import json
import os
import pytest
from fastapi.testclient import TestClient
from app.main import create_app, Settings
from app import models as M
from app.reports import reimbursement_minor, effective_m

@pytest.fixture
def setup(tmp_path):
    database_url = os.getenv('TEST_POSTGRES_URL', 'sqlite:///' + str(tmp_path / 'test.db'))
    if database_url.startswith('postgresql'):
        assert database_url.endswith('/mileage_test'), 'Refusing to clear any database except mileage_test'
        from sqlalchemy import create_engine
        temporary = create_engine(database_url); M.Base.metadata.drop_all(temporary); temporary.dispose()
    cfg = Settings(database_url=database_url, secret='test-only-secret-' * 4,
                   bootstrap_token='test-bootstrap-token', secure_cookie=False, development=True)
    app = create_app(cfg); owner = TestClient(app)
    assert owner.post('/api/v1/auth/register', headers={'X-Bootstrap-Token': cfg.bootstrap_token}, json={'email': 'owner@example.test', 'password': 'test-only-password!'}).status_code == 201
    data = owner.post('/api/v1/auth/login', json={'email': 'owner@example.test', 'password': 'test-only-password!'}).json()
    headers = {'X-CSRF-Token': data['csrf']}
    yield app, owner, headers
    app.state.engine.dispose()

def trip(**patch):
    return {'id': str(uuid4()), 'source': 'manual', 'started_at': '2026-01-01T12:00:00Z',
            'ended_at': '2026-01-01T12:30:00Z', 'timezone': 'UTC', 'measured_m': '16093.44',
            'estimated_m': '0', 'rate': '.725', 'origin': 'Start', 'destination': 'End',
            'classification': 'business', 'provenance': 'user', **patch}

def push(client, headers, payload, base=0, operation=None, kind='trip'):
    body = {'operations': [{'operation_id': operation or str(uuid4()), 'kind': kind, 'id': payload['id'], 'base_revision': base, 'payload': payload}]}
    return client.post('/api/v1/sync/push', headers=headers, json=body)

def manager(setup):
    app, client, headers = setup
    invite = client.post('/api/v1/manager/invitation', headers=headers).json()['token']
    other = TestClient(app)
    assert other.post('/api/v1/auth/accept-invite', json={'token': invite, 'email': 'manager@example.test', 'password': 'manager-test-password'}).status_code == 201
    data = other.post('/api/v1/auth/login', json={'email': 'manager@example.test', 'password': 'manager-test-password'}).json()
    return other, {'X-CSRF-Token': data['csrf']}

def report(setup, payload=None):
    _, client, headers = setup; data = payload or trip(); assert push(client, headers, data).status_code == 200
    response = client.post('/api/v1/reports', headers=headers, json={'title': 'January', 'trip_ids': [data['id']]})
    assert response.status_code == 201, response.text
    return response.json(), data

def test_bootstrap_and_single_owner(setup):
    _, client, _ = setup
    data = {'email': 'second@example.test', 'password': 'second-test-password'}
    assert client.post('/api/v1/auth/register', json=data).status_code == 403
    assert client.post('/api/v1/auth/register', headers={'X-Bootstrap-Token': 'test-bootstrap-token'}, json=data).status_code == 409

def test_csrf_required_and_origin_checked(setup):
    _, client, headers = setup
    assert client.post('/api/v1/manager/invitation').status_code == 403
    assert client.post('/api/v1/manager/invitation', headers=headers | {'Origin': 'https://evil.example'}).status_code == 403

def test_login_and_cookie_security(setup):
    _, client, _ = setup
    assert client.post('/api/v1/auth/login', json={'email': 'owner@example.test', 'password': 'wrong-long-password'}).status_code == 401
    response = client.post('/api/v1/auth/login', json={'email': 'owner@example.test', 'password': 'test-only-password!'})
    assert 'HttpOnly' in response.headers['set-cookie']; assert 'SameSite=strict' in response.headers['set-cookie']
    assert 'access_token' not in response.json()

def test_sync_replay_and_operation_collision(setup):
    _, client, headers = setup; data = trip(); op = str(uuid4())
    first = push(client, headers, data, operation=op); second = push(client, headers, data, operation=op)
    assert first.json() == second.json()
    assert len(client.get('/api/v1/records/trip').json()) == 1
    assert len(client.get('/api/v1/sync/pull').json()['changes']) == 1
    assert push(client, headers, data | {'purpose': 'Changed'}, operation=op).status_code == 409

def test_concurrent_revision_conflict_preserves_explicit_classification(setup):
    _, client, headers = setup; data = trip(); push(client, headers, data)
    stale = push(client, headers, data | {'classification': 'personal'}, base=0).json()['results'][0]
    assert stale['status'] == 'conflict'; assert stale['server']['classification'] == 'business'
    automatic = push(client, headers, data | {'classification': 'personal', 'provenance': 'schedule'}, base=1).json()['results'][0]
    assert automatic['status'] == 'conflict'

def test_tombstones_and_cursor_pagination(setup):
    _, client, headers = setup; a = trip(); b = trip(); push(client, headers, a); push(client, headers, b)
    page = client.get('/api/v1/sync/pull?limit=1').json(); assert page['has_more']
    next_page = client.get('/api/v1/sync/pull', params={'cursor_value': page['cursor'], 'limit': 1}).json()
    assert len(next_page['changes']) == 1 and next_page['changes'][0]['id'] != page['changes'][0]['id']
    push(client, headers, a | {'deleted': True}, base=1)
    last = client.get('/api/v1/sync/pull', params={'cursor_value': next_page['cursor']}).json()
    assert last['changes'][0]['payload']['deleted'] is True
    assert client.get('/api/v1/sync/pull?cursor_value=tampered').status_code == 400

def test_manager_cannot_access_personal_records_routes_or_devices(setup):
    _, client, headers = setup; private = trip(classification='personal', notes='SECRET', origin='HOME-SECRET'); push(client, headers, private)
    reviewer, mh = manager(setup)
    for path in ['/api/v1/sync/pull', '/api/v1/records/trip', '/api/v1/devices', f"/api/v1/trips/{private['id']}/route"]:
        assert reviewer.get(path).status_code == 403
    assert push(reviewer, mh, trip()).status_code == 403
    assert 'HOME-SECRET' not in reviewer.get('/api/v1/me/export').text
    assert 'SECRET' not in reviewer.get('/api/v1/reports').text

def test_manager_only_sees_submitted_business_snapshot(setup):
    _, client, headers = setup; r, data = report(setup, trip(notes='PRIVATE-NOTES'))
    reviewer, mh = manager(setup)
    assert reviewer.get('/api/v1/reports').json() == []
    assert reviewer.get(f"/api/v1/reports/{r['id']}/download").status_code == 404
    assert client.post(f"/api/v1/reports/{r['id']}/submit", headers=headers).status_code == 200
    shared = reviewer.get('/api/v1/reports').json()
    assert len(shared) == 1; assert 'PRIVATE-NOTES' not in json.dumps(shared)
    assert shared[0]['snapshot']['total_minor'] == 725
    assert reviewer.post(f"/api/v1/reports/{r['id']}/review", headers=mh, json={'decision': 'approved', 'note': 'Approved'}).status_code == 200
    assert reviewer.post(f"/api/v1/reports/{r['id']}/review", headers=mh, json={'decision': 'rejected'}).status_code == 409
    assert push(client, headers, data | {'corrected_m': '999'}, base=1).status_code == 200
    assert reviewer.get('/api/v1/reports').json()[0]['snapshot']['total_minor'] == 725

def test_owner_can_revoke_manager_without_deleting_reports(setup):
    _, client, headers = setup; r, _ = report(setup); reviewer, _ = manager(setup)
    client.post(f"/api/v1/reports/{r['id']}/submit", headers=headers)
    assert client.delete('/api/v1/manager', headers=headers).status_code == 200
    assert reviewer.get('/api/v1/me').status_code == 401
    assert len(client.get('/api/v1/reports').json()) == 1
    assert client.post('/api/v1/manager/invitation', headers=headers).status_code == 200

def test_report_rejects_personal_and_duplicate_records(setup):
    _, client, headers = setup; data = trip(classification='personal'); push(client, headers, data)
    body = {'title': 'Wrong', 'trip_ids': [data['id']]}
    assert client.post('/api/v1/reports', headers=headers, json=body).status_code == 422
    assert client.post('/api/v1/reports', headers=headers, json=body | {'trip_ids': [data['id'], data['id']]}).status_code == 422

def test_report_export_formats_and_formula_injection(setup):
    _, client, _ = setup; r, _ = report(setup, trip(origin='=HYPERLINK("bad")'))
    csv = client.get(f"/api/v1/reports/{r['id']}/download?format=csv")
    assert "'=HYPERLINK" in csv.text
    assert client.get(f"/api/v1/reports/{r['id']}/download?format=pdf").content.startswith(b'%PDF')
    data = client.get(f"/api/v1/reports/{r['id']}/download?format=xlsx").content
    from openpyxl import load_workbook
    book = load_workbook(io.BytesIO(data)); assert book.active['B2'].data_type == 's'
    assert client.get(f"/api/v1/reports/{r['id']}/download?format=json").json()['snapshot']['total_minor'] == 725

def test_device_revocation_and_session_rotation(setup):
    app, client, headers = setup; device = str(uuid4())
    native = TestClient(app); data = native.post('/api/v1/auth/login', json={'email': 'owner@example.test', 'password': 'test-only-password!', 'device_id': device}).json()
    auth = {'Authorization': 'Bearer ' + data['access_token']}
    assert native.get('/api/v1/sync/pull', headers=auth).status_code == 200
    assert client.post(f'/api/v1/devices/{device}/revoke', headers=headers).status_code == 200
    assert native.get('/api/v1/sync/pull', headers=auth).status_code == 401
    renewed = client.post('/api/v1/auth/refresh', headers=headers).json()
    assert renewed['csrf'] != headers['X-CSRF-Token']
    assert client.post('/api/v1/auth/logout', headers={'X-CSRF-Token': renewed['csrf']}).status_code == 200
    assert client.get('/api/v1/me').status_code == 401

def test_route_upload_idempotency_and_validation(setup):
    _, client, headers = setup; data = trip(); push(client, headers, data)
    point = {'id': str(uuid4()), 'utcMs': 1000, 'elapsedMs': 1000, 'lat': 0, 'lon': 0, 'accuracy': 5}
    path = f"/api/v1/trips/{data['id']}/route"
    for _ in range(2): assert client.post(path, headers=headers, json={'points': [point]}).status_code == 200
    assert len(client.get(path).json()['points']) == 1
    assert client.post(path, headers=headers, json={'points': [point | {'lat': 1}]}).status_code == 409
    assert client.post(path, headers=headers, json={'points': [point | {'lat': 91}]}).status_code == 422

def test_split_merge_conserve_mileage_and_expenses(setup):
    _, client, headers = setup; data = trip(corrected_m='17000.000001', parking_minor=101, tolls_minor=99); push(client, headers, data)
    body = {'operation_id': str(uuid4()), 'revision': 1, 'fraction': '.333333'}
    response = client.post(f"/api/v1/trips/{data['id']}/split", headers=headers, json=body)
    assert response.status_code == 200, response.text
    ids = response.json()['trip_ids']
    assert client.post(f"/api/v1/trips/{data['id']}/split", headers=headers, json=body).json() == response.json()
    rows = {r['id']: r for r in client.get('/api/v1/records/trip').json()}
    parts = [rows[id]['payload'] for id in ids]
    assert sum((effective_m(t) for t in parts), Decimal(0)) == Decimal(data['corrected_m'])
    assert sum(t['parking_minor'] for t in parts) == 101
    merge = client.post('/api/v1/trips/merge', headers=headers, json={'operation_id': str(uuid4()), 'trip_ids': ids, 'revisions': [1, 1]})
    assert merge.status_code == 200, merge.text
    active = [r['payload'] for r in client.get('/api/v1/records/trip').json() if not r['payload'].get('deleted')]
    assert len(active) == 1; assert effective_m(active[0]) == Decimal(data['corrected_m'])
    restore = push(client, headers, data | {'deleted': False}, base=2).json()['results'][0]
    assert restore['status'] == 'conflict'
    assert 'descendants' in restore['reason']

def test_invalid_trip_and_foreign_vehicle(setup):
    _, client, headers = setup
    assert push(client, headers, trip(measured_m='-1')).status_code == 422
    assert push(client, headers, trip(ended_at='2025-01-01T12:00:00Z')).status_code == 422
    assert push(client, headers, trip(vehicle_id=str(uuid4()))).status_code == 404

def test_deletion_cascades_server_history(setup):
    app, client, headers = setup; report(setup); reviewer, _ = manager(setup)
    assert client.delete('/api/v1/me', headers=headers).status_code == 200
    assert client.get('/api/v1/me').status_code == 401
    assert reviewer.get('/api/v1/me').status_code == 401
    with app.state.sessions() as db:
        from sqlalchemy import select
        assert db.scalars(select(M.Record)).all() == []
        assert db.scalars(select(M.Report)).all() == []

def test_decimal_calculation_golden():
    assert reimbursement_minor('16093.44', '.725') == 725
    assert reimbursement_minor('1609.344', '.005') == 1

def test_verified_rate_effective_dates_do_not_assume_future_rates(setup):
    _, client, _ = setup
    first = client.get('/api/v1/rates?effective_on=2026-06-30&category=business').json()
    second = client.get('/api/v1/rates?effective_on=2026-07-01&category=business').json()
    assert first['rates'][0]['usd_per_mile'] == '0.725'
    assert second['rates'][0]['usd_per_mile'] == '0.76'
    assert client.get('/api/v1/rates?effective_on=2027-01-01').json()['rates'] == []

def test_production_configuration_rejects_insecure_storage():
    with pytest.raises(RuntimeError): create_app(Settings(secret='x' * 64))


def test_username_login_and_mounted_cookie_path(setup):
    app, client, _ = setup
    from app.main import hash_password
    from sqlalchemy import select
    with app.state.sessions() as session:
        owner = session.scalar(select(M.Account).where(M.Account.role == 'owner'))
        owner.email = 'sampledriver'; owner.password_hash = hash_password.hash('DemoPwd8')
        session.commit()
    response = client.post('/api/v1/auth/login', json={'email':'SampleDriver','password':'DemoPwd8'})
    assert response.status_code == 200 and response.json()['role'] == 'owner'
    assert client.post('/api/v1/auth/login', json={'email':'sampledriver','password':'wrong'}).status_code == 401
    assert client.post('/api/v1/auth/login', json={'email':'sample driver','password':'DemoPwd8'}).status_code == 422
    cfg = Settings(database_url=app.state.engine.url.render_as_string(hide_password=False), secret='fixture-secret-'*4,
        secure_cookie=False, development=True, cookie_path='/mileage/api/v1')
    mounted = create_app(cfg)
    try:
        login = TestClient(mounted).post('/api/v1/auth/login', json={'email':'sampledriver','password':'DemoPwd8'})
        assert login.status_code == 200
        assert 'Path=/mileage/api/v1' in login.headers['set-cookie']
    finally: mounted.state.engine.dispose()


def test_map_search_auth_cache_and_owner_only(setup, monkeypatch):
    app, client, headers = setup
    calls = []
    def provider(url):
        calls.append(url)
        return {'features':[{'geometry':{'coordinates':[-115.141,36.171]},'properties':{'name':'Synthetic Library','city':'Test City','country':'Test Country'}}]}
    monkeypatch.setattr(app.state.maps, '_fetch', provider)
    assert TestClient(app).post('/api/v1/maps/search', json={'query':'Library Test City'}).status_code == 401
    assert client.post('/api/v1/maps/search', json={'query':'Library Test City'}).status_code == 403
    result = client.post('/api/v1/maps/search', headers=headers, json={'query':'Library Test City'})
    assert result.status_code == 200
    assert result.json()['places'][0]['label'] == 'Synthetic Library, Test City, Test Country'
    assert client.post('/api/v1/maps/search', headers=headers, json={'query':'library test city'}).status_code == 200
    assert len(calls) == 1
    reviewer, mh = manager(setup)
    assert reviewer.post('/api/v1/maps/search', headers=mh, json={'query':'Library Test City'}).status_code == 403
    assert len(calls) == 1
    assert client.post('/api/v1/maps/search', headers=headers, json={'query':'  '}).status_code == 422


def test_road_round_trip_uses_separate_return_leg_sync_and_private_geometry(setup, monkeypatch):
    app, client, headers = setup
    calls = []
    def provider(url):
        calls.append(url)
        return {'code':'Ok','routes':[{'distance':1609.344 if len(calls)==1 else 2011.68,'duration':180 if len(calls)==1 else 220,
            'geometry':{'coordinates':[[-115.141,36.171],[-115.14,36.172]] if len(calls)==1 else [[-115.14,36.172],[-115.142,36.170],[-115.141,36.171]]}}]}
    monkeypatch.setattr(app.state.maps, '_fetch', provider)
    payload = {'origin':{'label':'Synthetic Start','lat':36.171,'lon':-115.141},'destination':{'label':'Synthetic Destination','lat':36.172,'lon':-115.14},'round_trip':True}
    result = client.post('/api/v1/maps/route', headers=headers, json=payload)
    assert result.status_code == 200, result.text
    data = result.json(); plan = data['planned_route']
    assert Decimal(data['distance_m']) == Decimal('3621.024')
    assert Decimal(plan['outbound_m']) == Decimal('1609.344') and Decimal(plan['return_m']) == Decimal('2011.680')
    assert plan['duration_s'] == 400 and plan['geometry'][0] == plan['geometry'][-1]
    assert len(calls) == 2 and '-115.140000,36.172000;-115.141000,36.171000' in calls[1]
    repeated = client.post('/api/v1/maps/route', headers=headers, json=payload)
    assert repeated.status_code == 200 and len(calls) == 2
    estimated = trip(source='estimated', measured_m='0', estimated_m=data['distance_m'], planned_route=plan)
    assert push(client, headers, estimated).status_code == 200
    stored = client.get('/api/v1/records/trip').json()[0]['payload']
    assert stored['planned_route'] == plan and stored['source'] == 'estimated' and Decimal(stored['measured_m']) == 0
    assert client.get('/api/v1/trips/'+estimated['id']+'/route').json()['points'] == []
    r = client.post('/api/v1/reports', headers=headers, json={'title':'Estimated business route','trip_ids':[estimated['id']]}).json()
    assert r['snapshot']['rows'][0]['source'] == 'estimated' and r['snapshot']['rows'][0]['round_trip'] is True
    assert 'geometry' not in json.dumps(r['snapshot']) and 'planned_route' not in json.dumps(r['snapshot'])
    csv = client.get('/api/v1/reports/'+r['id']+'/download?format=csv').text
    assert 'round_trip' in csv and 'estimated' in csv
    split = client.post('/api/v1/trips/'+estimated['id']+'/split', headers=headers,json={'operation_id':str(uuid4()),'revision':1,'fraction':'0.5'})
    assert split.status_code == 200
    for row in client.get('/api/v1/records/trip').json():
        if row['id'] != estimated['id']: assert not row['payload'].get('planned_route')


def test_route_failures_and_input_validation_never_invent_distance(setup, monkeypatch):
    app, client, headers = setup
    payload = {'origin':{'label':'Start','lat':0,'lon':0},'destination':{'label':'End','lat':0.1,'lon':0.1}}
    monkeypatch.setattr(app.state.maps, '_fetch', lambda url: {'code':'NoRoute','routes':[]})
    assert client.post('/api/v1/maps/route', headers=headers, json=payload).status_code == 422
    assert client.get('/api/v1/records/trip').json() == []
    assert client.post('/api/v1/maps/route', headers=headers, json=payload|{'destination':payload['origin']}).status_code == 422
    assert client.post('/api/v1/maps/route', headers=headers, json=payload|{'destination':{'label':'bad','lat':91,'lon':0}}).status_code == 422
    app.state.maps.cache.clear()
    def unavailable(url): raise OSError('private query must never be echoed')
    monkeypatch.setattr(app.state.maps, '_fetch', unavailable)
    response = client.post('/api/v1/maps/route', headers=headers, json=payload)
    assert response.status_code == 503 and 'private query' not in response.text
    reviewer, mh = manager(setup)
    assert reviewer.post('/api/v1/maps/route', headers=mh, json=payload).status_code == 403


def test_map_rate_gate_and_bounded_geometry(setup, monkeypatch):
    app, client, headers = setup
    waits=[];now=[100.0]
    monkeypatch.setattr(app.state.maps, 'clock', lambda:now[0])
    monkeypatch.setattr(app.state.maps, 'sleep', lambda seconds:(waits.append(seconds),now.__setitem__(0,now[0]+seconds)))
    geometry=[[i/100000,0] for i in range(10000)]
    monkeypatch.setattr(app.state.maps, '_fetch', lambda url:{'code':'Ok','routes':[{'distance':10000,'duration':1000,'geometry':{'coordinates':geometry}}]})
    payload={'origin':{'label':'Start','lat':0,'lon':0},'destination':{'label':'End','lat':0,'lon':0.1},'round_trip':True}
    response=client.post('/api/v1/maps/route', headers=headers, json=payload)
    assert response.status_code==200
    assert len(response.json()['planned_route']['geometry'])<=4000 and max(waits)>=1.09
    app.state.maps.lock.acquire()
    try: assert client.post('/api/v1/maps/search', headers=headers, json={'query':'Test City'}).status_code==429
    finally: app.state.maps.lock.release()
