#!/bin/sh
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
CREATE USER mumu_slot1_user WITH PASSWORD '${MUMU_SLOT1_DB_PASSWORD:-change_me_slot1_db_password}';
CREATE DATABASE mumu_slot1 OWNER mumu_slot1_user;
REVOKE ALL ON DATABASE mumu_slot1 FROM PUBLIC;

CREATE USER mumu_slot2_user WITH PASSWORD '${MUMU_SLOT2_DB_PASSWORD:-change_me_slot2_db_password}';
CREATE DATABASE mumu_slot2 OWNER mumu_slot2_user;
REVOKE ALL ON DATABASE mumu_slot2 FROM PUBLIC;

CREATE USER mumu_slot3_user WITH PASSWORD '${MUMU_SLOT3_DB_PASSWORD:-change_me_slot3_db_password}';
CREATE DATABASE mumu_slot3 OWNER mumu_slot3_user;
REVOKE ALL ON DATABASE mumu_slot3 FROM PUBLIC;
EOSQL
