@echo off
rem Copy this file to config\local-env.cmd, then replace the values.
rem config\local-env.cmd is ignored by Git and must never be committed.
rem In this CMD file, double any percent character used in a password.

set "APS_DB_HOST=127.0.0.1"
set "APS_DB_PORT=3306"
set "APS_DB_NAME=yimu_aps"
set "APS_DB_USERNAME=yimu_app"
set "APS_DB_PASSWORD=REPLACE_WITH_A_STRONG_DATABASE_PASSWORD"
set "APS_DB_URL=jdbc:mysql://%APS_DB_HOST%:%APS_DB_PORT%/%APS_DB_NAME%?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"

rem Keep loopback until PC/mobile firewall and account checks are complete.
set "APS_SERVER_ADDRESS=127.0.0.1"
set "APS_SERVER_PORT=8080"

rem true is for a fresh fictional-data trial. Set both false before real master data.
set "APS_SEED_DEMO=true"
set "APS_SEED_DEMO_USERS=true"
rem Explicit risk acknowledgement required when APS_SEED_DEMO_USERS=true.
set "APS_CONFIRM_INSECURE_DEMO=true"
rem Required only when no active ADMIN exists; 8-72 characters. Never commit local-env.cmd.
set "APS_ADMIN_INITIAL_PASSWORD="
set "APS_PRODUCTION_NO_PREFIX=APS-DEMO-"

rem Optional if MySQL is not on PATH.
set "APS_MYSQL_BIN=C:\Program Files\MySQL\MySQL Server 8.0\bin"

rem Optional for build.cmd test. This MUST be an independent test schema, never yimu_aps.
rem set "APS_TEST_DB_URL=jdbc:mysql://127.0.0.1:3306/yimu_aps_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
rem set "APS_TEST_DB_USERNAME=yimu_app"
rem set "APS_TEST_DB_PASSWORD=REPLACE_WITH_TEST_DATABASE_PASSWORD"
