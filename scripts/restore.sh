#!/usr/bin/env bash
set -euo pipefail
: "${RESTORE_DATABASE_URL:?Use a NEW empty PostgreSQL database for restoration}"
: "${AGE_IDENTITY_FILE:?Private age identity path, outside the repository}"
backup_file="${1:?Pass the encrypted dump filename}"
umask 077
age --decrypt --identity "$AGE_IDENTITY_FILE" "$backup_file" | pg_restore --dbname="$RESTORE_DATABASE_URL" --no-owner --no-acl --exit-on-error
printf 'Restored into the explicitly selected empty database. Verify application records before switching traffic.\n'
