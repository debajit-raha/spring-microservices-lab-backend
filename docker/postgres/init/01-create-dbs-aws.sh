#!/bin/sh
# postgres:17-alpine has no bash - must use POSIX sh.
# Idempotent: this file sorts before 01-create-dbs.sh, so it runs first and
# actually creates the DBs; the other script then no-ops.
set -e

create_db_if_missing() {
  db="$1"
  exists=$(psql -tAc "SELECT 1 FROM pg_database WHERE datname='${db}'" --username "$POSTGRES_USER")
  if [ "$exists" = "1" ]; then
    echo "Database ${db} already exists, skipping"
  else
    echo "Creating database ${db}"
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" -c "CREATE DATABASE ${db}"
  fi
}

create_db_if_missing userdb
create_db_if_missing orderdb
create_db_if_missing batchdb
