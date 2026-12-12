#!/usr/bin/env bash
set -euo pipefail
: "${DATABASE_URL:?Set PostgreSQL connection URI (without SQLAlchemy +psycopg)}"
: "${AGE_RECIPIENT:?Set the age public recipient}"
: "${BACKUP_DIR:?Set a private backup destination}"
umask 077
mkdir -p "$BACKUP_DIR"
backup_name="mileage-$(date -u +%Y%m%dT%H%M%SZ).dump.age"
pg_dump --format=custom --no-owner --no-acl "$DATABASE_URL" | age --recipient "$AGE_RECIPIENT" > "$BACKUP_DIR/$backup_name"
sha256sum "$BACKUP_DIR/$backup_name" > "$BACKUP_DIR/$backup_name.sha256"
printf 'Encrypted backup created: %s\n' "$backup_name"
