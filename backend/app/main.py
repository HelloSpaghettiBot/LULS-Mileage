import base64
from collections import defaultdict, deque
from dataclasses import dataclass
from datetime import datetime, timezone, date
from pathlib import Path
from decimal import Decimal
import hashlib
import hmac
import json
import os
import secrets
import time
from uuid import UUID, uuid4
from zoneinfo import ZoneInfo

from argon2 import PasswordHasher
from argon2.exceptions import VerificationError
from fastapi import FastAPI, Depends, HTTPException, Request, Response, Query
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from sqlalchemy import create_engine, select, delete, event, text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import sessionmaker, Session as DBSession
from pydantic import BaseModel, Field
from . import models as M, schemas as S
from .reports import snapshot, export, effective_m
from .maps import MapProvider

@dataclass
class Settings:
    database_url: str = 'sqlite:///./mileage-dev.db'
    secret: str = ''
    bootstrap_token: str = ''
    origins: tuple[str, ...] = ('http://127.0.0.1:5173',)
    secure_cookie: bool = True
    development: bool = False
    cookie_path: str = "/api/v1"
    map_search_url: str = "https://photon.komoot.io/api"
    map_route_url: str = "https://routing.openstreetmap.de/routed-car/route/v1/driving"
    @classmethod
    def environment(cls):
        return cls(os.getenv('DATABASE_URL', cls.database_url), os.getenv('SESSION_SECRET', ''),
                   os.getenv('BOOTSTRAP_TOKEN', ''), tuple(os.getenv('WEB_ORIGINS', 'http://127.0.0.1:5173').split(',')),
                   os.getenv('COOKIE_SECURE', 'true') == 'true', os.getenv('ENVIRONMENT') == 'development', os.getenv('COOKIE_PATH', '/api/v1'), os.getenv('MAP_SEARCH_URL', cls.map_search_url), os.getenv('MAP_ROUTE_URL', cls.map_route_url))

hash_password = PasswordHasher(time_cost=3, memory_cost=65536, parallelism=1)
def digest(value): return hashlib.sha256(value.encode()).hexdigest()
def canonical(value): return json.dumps(value, sort_keys=True, separators=(',', ':'))

def create_app(settings=None):
    cfg = settings or Settings.environment()
    if len(cfg.secret) < 32: raise RuntimeError('SESSION_SECRET must contain at least 32 random characters')
    if not cfg.development and (not cfg.secure_cookie or not cfg.database_url.startswith('postgresql') or any(not o.startswith('https://') for o in cfg.origins)):
        raise RuntimeError('Production requires PostgreSQL, HTTPS origins and secure cookies')
    db_engine = create_engine(cfg.database_url, **({'connect_args': {'check_same_thread': False}} if cfg.database_url.startswith('sqlite') else {}))
    if cfg.database_url.startswith('sqlite'):
        @event.listens_for(db_engine, 'connect')
        def foreign_keys(connection, _): connection.execute('PRAGMA foreign_keys=ON')
    if cfg.development: M.Base.metadata.create_all(db_engine)
    app = FastAPI(title='LULS Mileage', version='0.1.3')
    app.state.maps = MapProvider(cfg.map_search_url, cfg.map_route_url)
    app.state.engine = db_engine
    app.state.sessions = sessionmaker(db_engine, expire_on_commit=False)
    app.add_middleware(CORSMiddleware, allow_origins=list(cfg.origins), allow_credentials=True,
                       allow_methods=['GET', 'POST', 'PUT', 'DELETE'], allow_headers=['Content-Type', 'X-CSRF-Token', 'Authorization', 'X-Bootstrap-Token'])
    attempts = defaultdict(deque)
    dummy_password = hash_password.hash(secrets.token_urlsafe(24))

    @app.middleware('http')
    async def boundary(request: Request, call_next):
        if request.method in {'POST', 'PUT', 'DELETE'}:
            body = bytearray()
            async for chunk in request.stream():
                body.extend(chunk)
                if len(body) > 2_097_152: return JSONResponse({'detail': 'Request exceeds 2 MiB'}, status_code=413)
            request._body = bytes(body)
        if request.url.path.startswith('/api/v1/auth/') and request.method == 'POST':
            key = digest((request.client.host if request.client else 'unknown') + request.url.path)
            now = time.monotonic()
            if len(attempts) >= 4096 and key not in attempts: return JSONResponse({'detail': 'Try again later'}, status_code=429)
            q = attempts[key]
            while q and q[0] < now - 900: q.popleft()
            if len(q) >= 20: return JSONResponse({'detail': 'Try again later'}, status_code=429)
            q.append(now)
        response = await call_next(request)
        response.headers.update({'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff',
                                 'Referrer-Policy': 'no-referrer', 'Content-Security-Policy': "default-src 'none'; frame-ancestors 'none'"})
        return response

    def db():
        with app.state.sessions() as session:
            yield session

    def authenticated(request: Request, session: DBSession = Depends(db)):
        authorization = request.headers.get('authorization', '')
        bearer = authorization.startswith('Bearer ')
        token = authorization[7:] if bearer else request.cookies.get('mileage_session', '')
        login = session.get(M.Session, digest(token))
        if not login or login.expires <= int(time.time()): raise HTTPException(401, 'Sign in required')
        account = session.get(M.Account, login.account_id)
        if not account: raise HTTPException(401, 'Account unavailable')
        if bearer and not login.device_id: raise HTTPException(401, 'Device token required')
        if login.device_id:
            device = session.get(M.Device, login.device_id)
            if not device or device.revoked: raise HTTPException(401, 'Device revoked')
            device.last_seen = M.now()
        if not bearer and request.method not in {'GET', 'HEAD', 'OPTIONS'}:
            if not hmac.compare_digest(request.headers.get('x-csrf-token', ''), login.csrf): raise HTTPException(403, 'CSRF token required')
            origin = request.headers.get('origin')
            if origin and origin not in cfg.origins: raise HTTPException(403, 'Origin not allowed')
        request.state.login = login
        return account

    def owner(account: M.Account = Depends(authenticated)):
        if account.role != 'owner': raise HTTPException(403, 'Mileage owner access required')
        return account

    def locked(session, account):
        session.execute(select(M.Account).where(M.Account.id == account.id).with_for_update()).scalar_one()

    def record(session, account, kind, id):
        row = session.get(M.Record, (account.id, kind, str(id)))
        if not row: raise HTTPException(404, 'Record not found')
        return row

    def change(session, account, kind, id, payload, revision):
        row = session.get(M.Record, (account.id, kind, str(id)))
        if row:
            row.payload = payload; row.revision = revision; row.deleted = payload.get('deleted', False)
        else:
            row = M.Record(owner_id=account.id, kind=kind, id=str(id), revision=revision, payload=payload, deleted=payload.get('deleted', False)); session.add(row)
        session.add(M.Change(owner_id=account.id, kind=kind, resource_id=str(id), revision=revision, payload=payload))
        session.flush()
        return row

    def cursor(account_id, seq):
        value = f'{account_id}:{seq}'
        signature = hmac.new(cfg.secret.encode(), value.encode(), hashlib.sha256).hexdigest()
        return base64.urlsafe_b64encode(f'{value}:{signature}'.encode()).decode()

    def decode_cursor(account_id, value):
        if not value: return 0
        try:
            user_id, seq, signature = base64.urlsafe_b64decode(value).decode().split(':')
            expected = hmac.new(cfg.secret.encode(), f'{user_id}:{seq}'.encode(), hashlib.sha256).hexdigest()
            if user_id != account_id or not hmac.compare_digest(expected, signature) or int(seq) < 0: raise ValueError()
            return int(seq)
        except Exception: raise HTTPException(400, 'Invalid sync cursor')

    def issue_session(session, response, account, device_id=None):
        token = secrets.token_urlsafe(48); csrf = secrets.token_urlsafe(32)
        session.add(M.Session(token_hash=digest(token), account_id=account.id, csrf=csrf, expires=int(time.time()) + 7 * 86400, device_id=device_id))
        session.commit()
        if not device_id:
            response.set_cookie('mileage_session', token, secure=cfg.secure_cookie, httponly=True, samesite='strict', max_age=7 * 86400, path=cfg.cookie_path)
        return {'id': account.id, 'email': account.email, 'role': account.role, 'csrf': csrf, **({'access_token': token} if device_id else {})}

    @app.post('/api/v1/maps/search')
    def map_search(data: S.MapSearch, account: M.Account = Depends(owner)):
        return app.state.maps.search(account.id, data.query)

    @app.post('/api/v1/maps/reverse')
    def map_reverse(data: S.MapReverse, account: M.Account = Depends(owner)):
        return app.state.maps.reverse(account.id, data)

    @app.post('/api/v1/maps/route')
    def map_route(data: S.MapRouteRequest, account: M.Account = Depends(owner)):
        return app.state.maps.route(account.id, data)

    @app.get('/api/v1/health')
    def health(): return {'status': 'ok', 'version': '0.1.3'}

    @app.get('/api/v1/ready')
    def ready(session: DBSession = Depends(db)):
        session.execute(select(M.Account.id).limit(1)); return {'status': 'ready'}

    @app.get('/api/v1/rates')
    def rates(effective_on: date | None = None, category: str | None = Query(None, pattern='^(business|medical|charity|moving_eligible)$')):
        table = json.loads(Path(__file__).with_name('us-tax-rates.v1.json').read_text())
        table['rates'] = [r for r in table['rates'] if (not category or r['category'] == category) and
                          (not effective_on or r['effective_from'] <= effective_on.isoformat() <= r['effective_through'])]
        return table

    @app.post('/api/v1/auth/register', status_code=201)
    def register(data: S.Credentials, request: Request, session: DBSession = Depends(db)):
        if not cfg.bootstrap_token or not hmac.compare_digest(request.headers.get('x-bootstrap-token', ''), cfg.bootstrap_token): raise HTTPException(403, 'Owner bootstrap token required')
        if session.scalar(select(M.Account).where(M.Account.role == 'owner')): raise HTTPException(409, 'The mileage owner already exists')
        user = M.Account(id=str(uuid4()), email=data.email, password_hash=hash_password.hash(data.password), role='owner')
        session.add(user)
        try: session.commit()
        except IntegrityError: session.rollback(); raise HTTPException(409, 'Account already exists')
        return {'id': user.id, 'role': user.role}

    @app.post('/api/v1/auth/login')
    def login(data: S.LoginCredentials, response: Response, session: DBSession = Depends(db)):
        user = session.scalar(select(M.Account).where(M.Account.email == data.email))
        try: hash_password.verify(user.password_hash if user else dummy_password, data.password)
        except VerificationError: raise HTTPException(401, 'Username or password is incorrect')
        if not user: raise HTTPException(401, 'Username or password is incorrect')
        device_id = str(data.device_id) if data.device_id else None
        if device_id:
            if user.role != 'owner': raise HTTPException(403, 'Only the mileage owner may pair a recorder')
            device = session.get(M.Device, device_id)
            if device and (device.owner_id != user.id or device.revoked): raise HTTPException(403, 'Device unavailable')
            if not device: session.add(M.Device(id=device_id, owner_id=user.id, label='Android recorder'))
            else: device.last_seen = M.now()
        return issue_session(session, response, user, device_id)

    @app.get('/api/v1/me')
    def me(request: Request, account: M.Account = Depends(authenticated)):
        return {'id': account.id, 'email': account.email, 'role': account.role, 'csrf': request.state.login.csrf}

    @app.post('/api/v1/auth/logout')
    def logout(request: Request, response: Response, account: M.Account = Depends(authenticated), session: DBSession = Depends(db)):
        session.delete(request.state.login); session.commit(); response.delete_cookie('mileage_session', path=cfg.cookie_path); return {'ok': True}

    @app.post('/api/v1/auth/refresh')
    def refresh(request: Request, response: Response, account: M.Account = Depends(authenticated), session: DBSession = Depends(db)):
        device = request.state.login.device_id; session.delete(request.state.login)
        return issue_session(session, response, account, device)

    @app.post('/api/v1/manager/invitation')
    def invitation(account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        locked(session, account)
        if session.scalar(select(M.Account).where(M.Account.role == 'manager')): raise HTTPException(409, 'Manager account already exists')
        session.execute(delete(M.Invitation)); token = secrets.token_urlsafe(32)
        session.add(M.Invitation(token_hash=digest(token), expires=int(time.time()) + 86400, owner_id=account.id)); session.commit()
        return {'token': token, 'expires_in': 86400}

    class AcceptInvite(S.Credentials):
        token: str = Field(min_length=20, max_length=100)

    @app.delete('/api/v1/manager')
    def remove_manager(account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        locked(session, account)
        manager = session.scalar(select(M.Account).where(M.Account.role == 'manager', M.Account.managed_owner_id == account.id))
        if manager: session.delete(manager)
        session.execute(delete(M.Invitation).where(M.Invitation.owner_id == account.id))
        session.commit(); return {'ok': True, 'reports_retained': True}

    @app.post('/api/v1/auth/accept-invite', status_code=201)
    def accept_invitation(data: AcceptInvite, session: DBSession = Depends(db)):
        invite = session.execute(select(M.Invitation).where(M.Invitation.token_hash == digest(data.token)).with_for_update()).scalar_one_or_none()
        if not invite or invite.expires < int(time.time()): raise HTTPException(400, 'Invitation expired or invalid')
        user = M.Account(id=str(uuid4()), email=data.email, password_hash=hash_password.hash(data.password), role='manager', managed_owner_id=invite.owner_id)
        session.add(user); session.delete(invite)
        try: session.commit()
        except IntegrityError: session.rollback(); raise HTTPException(409, 'Account already exists')
        return {'id': user.id, 'role': user.role}

    @app.post('/api/v1/sync/push')
    def push(data: S.Push, account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        locked(session, account); results = []
        for op in data.operations:
            key = str(op.operation_id); fingerprint = digest(canonical(op.model_dump(mode='json')))
            prior = session.get(M.Operation, (account.id, key))
            if prior:
                if prior.fingerprint != fingerprint: raise HTTPException(409, 'Operation ID reused with different data')
                results.append(prior.result); continue
            row = session.get(M.Record, (account.id, op.kind, str(op.id)))
            revision = row.revision if row else 0
            if op.base_revision != revision:
                result = {'operation_id': key, 'id': str(op.id), 'status': 'conflict', 'revision': revision, 'server': row.payload if row else None}
            else:
                payload = op.payload
                lineage_blocked = False
                if op.kind == 'trip' and row and row.deleted and not payload.get('deleted'):
                    library = {r.id: r for r in session.scalars(select(M.Record).where(M.Record.owner_id == account.id, M.Record.kind == 'trip'))}
                    def contains_parent(id, seen):
                        if id in seen: return False
                        seen.add(id); node = library.get(id)
                        parents = node.payload.get('lineage', []) if node else []
                        return str(op.id) in parents or any(contains_parent(p, seen) for p in parents)
                    lineage_blocked = any(not r.deleted and contains_parent(r.id, set()) for r in library.values())
                if lineage_blocked:
                    result = {'operation_id': key, 'id': str(op.id), 'status': 'conflict', 'reason': 'Active descendants prevent restoring this parent', 'revision': revision, 'server': row.payload}
                elif op.kind == 'trip' and row and row.payload.get('provenance') == 'user' and payload.get('provenance') != 'user' and payload.get('classification') != row.payload.get('classification'):
                    result = {'operation_id': key, 'id': str(op.id), 'status': 'conflict', 'revision': revision, 'server': row.payload}
                else:
                    if op.kind == 'trip' and payload.get('vehicle_id'):
                        vehicle = record(session, account, 'vehicle', payload['vehicle_id'])
                        if vehicle.deleted: raise HTTPException(422, 'Vehicle is deleted')
                    change(session, account, op.kind, str(op.id), payload, revision + 1)
                    result = {'operation_id': key, 'id': str(op.id), 'status': 'committed', 'revision': revision + 1}
            session.add(M.Operation(owner_id=account.id, id=key, fingerprint=fingerprint, result=result)); session.flush(); results.append(result)
        session.commit(); return {'results': results}

    @app.get('/api/v1/sync/pull')
    def pull(cursor_value: str = '', limit: int = Query(200, ge=1, le=500), account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        after = decode_cursor(account.id, cursor_value)
        rows = session.scalars(select(M.Change).where(M.Change.owner_id == account.id, M.Change.seq > after).order_by(M.Change.seq).limit(limit + 1)).all()
        more = len(rows) > limit; rows = rows[:limit]
        session.commit()
        return {'changes': [{'kind': r.kind, 'id': r.resource_id, 'revision': r.revision, 'payload': r.payload} for r in rows],
                'cursor': cursor(account.id, rows[-1].seq if rows else after), 'has_more': more}

    @app.get('/api/v1/records/{kind}')
    def records(kind: str, limit: int = Query(100, ge=1, le=500), offset: int = Query(0, ge=0), account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        if kind not in S.KINDS: raise HTTPException(404, 'Unknown resource kind')
        rows = session.scalars(select(M.Record).where(M.Record.owner_id == account.id, M.Record.kind == kind).order_by(M.Record.id).limit(limit).offset(offset)).all()
        return [{'id': row.id, 'revision': row.revision, 'payload': row.payload} for row in rows]

    @app.get('/api/v1/trips/{trip_id}/route')
    def route(trip_id: UUID, offset: int = Query(0, ge=0), limit: int = Query(1000, ge=1, le=1000), account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        record(session, account, 'trip', trip_id)
        points = session.scalars(select(M.RoutePoint).where(M.RoutePoint.owner_id == account.id, M.RoutePoint.trip_id == str(trip_id)).order_by(M.RoutePoint.payload['elapsedMs'].as_integer(), M.RoutePoint.id).limit(limit).offset(offset)).all()
        return {'points': sorted([p.payload for p in points], key=lambda p: p['elapsedMs']), 'count': len(points)}

    @app.post('/api/v1/trips/{trip_id}/route')
    def upload_route(trip_id: UUID, data: S.RouteBatch, account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        locked(session, account); record(session, account, 'trip', trip_id)
        for p in data.points:
            existing = session.get(M.RoutePoint, (account.id, str(p.id))); payload = p.model_dump(mode='json', exclude_none=True)
            if existing and (existing.trip_id != str(trip_id) or existing.payload != payload): raise HTTPException(409, 'Point identity collision')
            if not existing: session.add(M.RoutePoint(owner_id=account.id, id=str(p.id), trip_id=str(trip_id), payload=payload))
            session.flush()
        session.commit(); return {'accepted': len(data.points)}

    @app.get('/api/v1/devices')
    def devices(account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        return [{'id': d.id, 'label': d.label, 'last_seen': d.last_seen, 'revoked': d.revoked} for d in session.scalars(select(M.Device).where(M.Device.owner_id == account.id))]

    @app.post('/api/v1/devices/{id}/revoke')
    def revoke(id: UUID, account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        d = session.get(M.Device, str(id))
        if not d or d.owner_id != account.id: raise HTTPException(404, 'Device not found')
        d.revoked = True; session.execute(delete(M.Session).where(M.Session.device_id == str(id))); session.commit(); return {'ok': True}

    def report_visible(session, account, id):
        r = session.get(M.Report, str(id))
        if not r or (account.role == 'owner' and r.owner_id != account.id) or (account.role == 'manager' and (r.status == 'draft' or r.owner_id != account.managed_owner_id)):
            raise HTTPException(404, 'Report not found')
        return r

    def report_json(r):
        return {'id': r.id, 'title': r.title, 'created_at': r.created_at, 'status': r.status, 'snapshot': r.snapshot, 'review_note': r.review_note}

    @app.post('/api/v1/reports', status_code=201)
    def create_report(data: S.ReportCreate, account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        locked(session, account)
        if len(set(data.trip_ids)) != len(data.trip_ids): raise HTTPException(422, 'Duplicate trip IDs')
        trips = []
        for id in data.trip_ids:
            row = record(session, account, 'trip', id)
            if row.deleted or row.payload['classification'] != 'business': raise HTTPException(422, 'Reports accept active business trips only')
            trips.append((row.payload, row.revision))
        report = M.Report(id=str(uuid4()), owner_id=account.id, title=data.title, snapshot=snapshot(trips))
        session.add(report); session.commit(); return report_json(report)

    @app.get('/api/v1/company/drives')
    def company_drives(from_date: date | None = None, through_date: date | None = None,
                       timezone_name: str = Query('UTC', max_length=100), q: str = Query('', max_length=200),
                       offset: int = Query(0, ge=0), limit: int = Query(200, ge=1, le=500),
                       account: M.Account = Depends(authenticated), session: DBSession = Depends(db)):
        # Sync commits make active business rows visible immediately. No report step.
        owner_id = account.id if account.role == 'owner' else account.managed_owner_id
        if not owner_id: raise HTTPException(403, 'Linked company account required')
        try: zone = ZoneInfo(timezone_name)
        except Exception: raise HTTPException(422, 'Unknown timezone') from None
        if from_date and through_date and from_date > through_date: raise HTTPException(422, 'From date must precede through date')
        fields = ('started_at','origin','destination','purpose','vehicle_id','source','measured_m','estimated_m','corrected_m','rate','parking_minor','tolls_minor','gap_count')
        # Project only business-report fields. Never select notes or route geometry.
        query = select(M.Record.id, M.Record.revision, *[M.Record.payload[k].as_string().label(k) for k in fields],
                       M.Record.payload['planned_route']['round_trip'].as_boolean().label('round_trip')).where(
                       M.Record.owner_id == owner_id, M.Record.kind == 'trip', M.Record.deleted.is_(False),
                       M.Record.payload['classification'].as_string() == 'business').order_by(M.Record.payload['started_at'].as_string().desc(), M.Record.id)
        trips = []
        for row in session.execute(query).mappings():
            day = datetime.fromisoformat(row['started_at'].replace('Z','+00:00')).astimezone(zone).date()
            if (from_date and day < from_date) or (through_date and day > through_date): continue
            if q and q.casefold() not in ' '.join(str(row[k] or '') for k in ('origin','destination','purpose')).casefold(): continue
            payload = {'id':row['id'], **{key:row[key] for key in fields if row[key] is not None},
                       'planned_route':{'round_trip':bool(row['round_trip'])}}
            for key in ('parking_minor','tolls_minor','gap_count'): payload[key] = int(payload.get(key) or 0)
            trips.append((payload,row['revision']))
        data = snapshot(trips)
        count = len(data['rows']); data['rows'] = data['rows'][offset:offset+limit]
        return {'snapshot':data, 'total_count':count, 'has_more':offset+limit<count, 'offset':offset, 'updated_at':M.now()}

    @app.get('/api/v1/reports')
    def reports(account: M.Account = Depends(authenticated), session: DBSession = Depends(db)):
        query = select(M.Report).order_by(M.Report.created_at.desc())
        query = query.where(M.Report.owner_id == account.id) if account.role == 'owner' else query.where(M.Report.status != 'draft', M.Report.owner_id == account.managed_owner_id)
        return [report_json(r) for r in session.scalars(query)]

    @app.post('/api/v1/reports/{id}/submit')
    def submit_report(id: UUID, account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        report = report_visible(session, account, id)
        if report.status != 'draft': raise HTTPException(409, 'Report already submitted')
        report.status = 'submitted'; session.add(M.Audit(account_id=account.id, action='report_submit', resource_id=str(id))); session.commit()
        return report_json(report)

    @app.post('/api/v1/reports/{id}/review')
    def review_report(id: UUID, data: S.Review, account: M.Account = Depends(authenticated), session: DBSession = Depends(db)):
        if account.role != 'manager': raise HTTPException(403, 'Manager access required')
        report = session.execute(select(M.Report).where(M.Report.id == str(id)).with_for_update()).scalar_one_or_none()
        if not report or report.status == 'draft' or report.owner_id != account.managed_owner_id: raise HTTPException(404, 'Report not found')
        if report.status != 'submitted': raise HTTPException(409, 'Report already reviewed')
        report.status = data.decision; report.review_note = data.note
        session.add(M.Audit(account_id=account.id, action='report_' + data.decision, resource_id=str(id))); session.commit(); return report_json(report)

    @app.get('/api/v1/reports/{id}/download')
    def download(id: UUID, format: str = Query('csv', pattern='^(csv|json|pdf|xlsx)$'), account: M.Account = Depends(authenticated), session: DBSession = Depends(db)):
        report = report_visible(session, account, id)
        data, mime = (json.dumps(report_json(report)).encode(), 'application/json') if format == 'json' else export(report, format)
        return Response(data, media_type=mime, headers={'Content-Disposition': f'attachment; filename="luls-mileage-{id}.{format}"'})

    class Merge(S.Strict):
        operation_id: UUID
        trip_ids: list[UUID] = Field(min_length=2, max_length=20)
        revisions: list[int] = Field(min_length=2, max_length=20)

    class Split(S.Strict):
        operation_id: UUID
        revision: int = Field(ge=1)
        fraction: Decimal = Field(gt=0, lt=1, max_digits=8, decimal_places=6)

    def lineage_op(session, account, op_id, body, run):
        locked(session, account); fingerprint = digest(canonical(body)); prior = session.get(M.Operation, (account.id, str(op_id)))
        if prior:
            if fingerprint != prior.fingerprint: raise HTTPException(409, 'Operation ID reused')
            return prior.result
        result = run(); session.add(M.Operation(owner_id=account.id, id=str(op_id), fingerprint=fingerprint, result=result)); session.commit(); return result

    @app.post('/api/v1/trips/merge')
    def merge(data: Merge, account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        def run():
            if len(set(data.trip_ids)) != len(data.trip_ids) or len(data.trip_ids) != len(data.revisions): raise HTTPException(422, 'Unique trips and matching revisions required')
            rows = [record(session, account, 'trip', id) for id in data.trip_ids]
            if any(r.deleted or r.revision != v for r, v in zip(rows, data.revisions)): raise HTTPException(409, 'Trip changed; sync and retry')
            rows.sort(key=lambda r: r.payload['started_at'])
            for a, b in zip(rows, rows[1:]):
                gap = (datetime.fromisoformat(b.payload['started_at']) - datetime.fromisoformat(a.payload['ended_at'])).total_seconds()
                if not 0 <= gap <= 3600: raise HTTPException(422, 'Merge requires adjacent non-overlapping trips within an hour')
            if any(r.payload.get('vehicle_id') != rows[0].payload.get('vehicle_id') or r.payload.get('rate') != rows[0].payload.get('rate') for r in rows): raise HTTPException(422, 'Vehicle and rate must agree')
            merged = dict(rows[0].payload, id=str(uuid4()), source='estimated', ended_at=rows[-1].payload['ended_at'], destination=rows[-1].payload.get('destination', ''), lineage=[r.id for r in rows], version=1, server_revision=0)
            merged.pop('planned_route', None)
            for key in ['measured_m', 'estimated_m']: merged[key] = str(sum((Decimal(r.payload.get(key, '0')) for r in rows), Decimal(0)))
            if any(r.payload.get('corrected_m') is not None for r in rows): merged['corrected_m'] = str(sum((effective_m(r.payload) for r in rows), Decimal(0)))
            for key in ['parking_minor', 'tolls_minor', 'gap_count']: merged[key] = sum(r.payload.get(key, 0) for r in rows)
            for r in rows: change(session, account, 'trip', r.id, dict(r.payload, deleted=True), r.revision + 1)
            change(session, account, 'trip', merged['id'], merged, 1)
            return {'trip_ids': [merged['id']]}
        return lineage_op(session, account, data.operation_id, data.model_dump(mode='json'), run)

    @app.post('/api/v1/trips/{id}/split')
    def split(id: UUID, data: Split, account: M.Account = Depends(owner), session: DBSession = Depends(db)):
        def run():
            row = record(session, account, 'trip', id)
            if row.deleted or row.revision != data.revision: raise HTTPException(409, 'Trip changed; sync and retry')
            a = dict(row.payload, id=str(uuid4()), source='estimated', lineage=[row.id], split_estimated=True, version=1, server_revision=0)
            a.pop('planned_route', None)
            b = dict(a, id=str(uuid4()))
            start = datetime.fromisoformat(row.payload['started_at']); end = datetime.fromisoformat(row.payload['ended_at'])
            middle = start + (end - start) * float(data.fraction)
            a['ended_at'] = middle.isoformat(); b['started_at'] = middle.isoformat()
            a['destination'] = 'Estimated split point'; b['origin'] = 'Estimated split point'
            for key in ['measured_m', 'estimated_m', 'corrected_m']:
                if row.payload.get(key) is not None:
                    total = Decimal(row.payload[key]); first = (total * data.fraction).quantize(Decimal('.000001'))
                    a[key] = str(first); b[key] = str(total - first)
            for key in ['parking_minor', 'tolls_minor', 'gap_count']:
                total = row.payload.get(key, 0); a[key] = int(Decimal(total) * data.fraction); b[key] = total - a[key]
            change(session, account, 'trip', row.id, dict(row.payload, deleted=True), row.revision + 1)
            for p in [a, b]: change(session, account, 'trip', p['id'], p, 1)
            return {'trip_ids': [a['id'], b['id']], 'split_estimated': True}
        return lineage_op(session, account, data.operation_id, {'trip_id': str(id), **data.model_dump(mode='json')}, run)

    @app.get('/api/v1/me/export')
    def export_account(account: M.Account = Depends(authenticated), session: DBSession = Depends(db)):
        data = {'format': 'luls-mileage-account', 'version': 1, 'account': {'email': account.email, 'role': account.role}}
        if account.role == 'owner':
            data['records'] = [{'kind': r.kind, 'id': r.id, 'revision': r.revision, 'payload': r.payload} for r in session.scalars(select(M.Record).where(M.Record.owner_id == account.id))]
            data['points'] = [p.payload | {'trip_id': p.trip_id} for p in session.scalars(select(M.RoutePoint).where(M.RoutePoint.owner_id == account.id))]
        data['reports'] = reports(account, session)
        return data

    @app.delete('/api/v1/me')
    def delete_account(account: M.Account = Depends(authenticated), session: DBSession = Depends(db)):
        session.delete(account); session.commit(); return {'ok': True, 'local_android_history': 'unchanged'}

    return app
