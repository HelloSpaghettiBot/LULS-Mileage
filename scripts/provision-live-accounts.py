"""Read initial owner/manager credentials from stdin; never store a credential file."""
import json, os, sys, re
from uuid import uuid4
from sqlalchemy import create_engine, select
from sqlalchemy.orm import Session
from app import models as M
from app.main import hash_password
payload=json.load(sys.stdin)
engine=create_engine(os.environ['DATABASE_URL'])
with Session(engine) as session:
    if session.scalar(select(M.Account.id).limit(1)): raise SystemExit('Accounts already exist; refusing to replace credentials')
    owner_id=str(uuid4())
    for role in ['owner','manager']:
        values=payload[role]; username=values['username'].strip().casefold(); password=values['password']
        if not re.fullmatch(r'[a-z0-9][a-z0-9_.-]{2,63}',username) or not 8<=len(password)<=256: raise SystemExit('Invalid account input')
        session.add(M.Account(id=owner_id if role=='owner' else str(uuid4()), email=username,
            password_hash=hash_password.hash(password),role=role,managed_owner_id=None if role=='owner' else owner_id))
    session.commit()
engine.dispose()
print('Live owner and company accounts created; passwords stored only as Argon2 hashes.')
