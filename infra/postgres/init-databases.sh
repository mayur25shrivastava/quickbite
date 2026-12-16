#!/bin/bash
# Runs once, the first time the Postgres container initialises its data directory.
# Creates one database per service (database-per-service pattern).
set -e

DATABASES="auth_db catalog_db orders_db payment_db delivery_db notification_db search_db ai_db"

for db in $DATABASES; do
  echo "Creating database: $db"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "postgres" -c "CREATE DATABASE $db"
done

# pgvector is used by the search and AI services (later phases)
for db in search_db ai_db; do
  echo "Enabling pgvector in: $db"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$db" -c "CREATE EXTENSION IF NOT EXISTS vector"
done
