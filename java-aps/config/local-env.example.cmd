@echo off
rem Copy this file to config\local-env.cmd, then replace the values.
rem config\local-env.cmd is ignored by Git and must never be committed.
rem In this CMD file, double any percent character used in a password.

set "YIMU_DB_HOST=127.0.0.1"
set "YIMU_DB_PORT=3306"
set "YIMU_DB_NAME=yimu_aps"
set "YIMU_DB_USERNAME=yimu_app"
set "YIMU_DB_PASSWORD=REPLACE_WITH_A_STRONG_DATABASE_PASSWORD"
set "YIMU_DB_URL=jdbc:mysql://%YIMU_DB_HOST%:%YIMU_DB_PORT%/%YIMU_DB_NAME%?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"

rem Keep loopback until PC/mobile firewall and account checks are complete.
set "YIMU_SERVER_ADDRESS=127.0.0.1"
set "YIMU_SERVER_PORT=8080"

rem true is for a fresh fictional-data trial. Set false before real master data.
set "YIMU_SEED_DEMO=true"
set "YIMU_PRODUCTION_NO_PREFIX=YM-DEMO-"

rem Optional if MySQL is not on PATH.
set "YIMU_MYSQL_BIN=C:\Program Files\MySQL\MySQL Server 8.0\bin"

rem Optional for build.cmd test. This MUST be an independent test schema, never yimu_aps.
rem set "YIMU_TEST_DB_URL=jdbc:mysql://127.0.0.1:3306/yimu_aps_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
rem set "YIMU_TEST_DB_USERNAME=yimu_app"
rem set "YIMU_TEST_DB_PASSWORD=REPLACE_WITH_TEST_DATABASE_PASSWORD"
