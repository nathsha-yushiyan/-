#!/bin/sh
set -eu
. /opt/yimu/common.sh

usage() {
    echo "Usage: docker compose exec -T mysql sh /opt/yimu/restore-test.sh <backup.sql> [yimu_aps_restore_name]" >&2
}

if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
    usage
    exit 2
fi

backup_arg="$(printf '%s' "$1" | tr '\\' '/')"
case "$backup_arg" in
    *..*)
        echo "Backup path must not contain '..'." >&2
        exit 2
        ;;
    /backups/*) backup_file="$backup_arg" ;;
    ./backups/*) backup_file="/backups/${backup_arg#./backups/}" ;;
    backups/*) backup_file="/backups/${backup_arg#backups/}" ;;
    /*)
        echo "Only files under /backups are allowed." >&2
        exit 2
        ;;
    *) backup_file="/backups/$backup_arg" ;;
esac

target_db="${2:-yimu_aps_restore_$(date +%Y%m%d_%H%M%S)}"

if [ ! -f "$backup_file" ]; then
    echo "Backup file not found: $backup_file" >&2
    exit 1
fi

case "$target_db" in
    yimu_aps_restore_*) ;;
    *)
        echo "Target database must start with yimu_aps_restore_." >&2
        exit 2
        ;;
esac
case "$target_db" in
    *[!A-Za-z0-9_]*)
        echo "Target database may contain only letters, digits and underscores." >&2
        exit 2
        ;;
esac
if [ "${#target_db}" -gt 64 ] || [ "$target_db" = "$MYSQL_DATABASE" ]; then
    echo "Invalid or unsafe target database: $target_db" >&2
    exit 2
fi
if [ "$target_db" = "yimu_aps" ] || [ "$target_db" = "yimu_aps_test" ]; then
    echo "Refusing to restore into an application database." >&2
    exit 2
fi

echo "Scanning dump for database-switching statements ..."
if grep -Eiq '^[[:space:]]*(USE|CREATE[[:space:]]+DATABASE|DROP[[:space:]]+DATABASE|ALTER[[:space:]]+DATABASE)\b' "$backup_file"; then
    echo "Refusing restore: dump contains a database selection/statement. Use a backup created by backup.sh." >&2
    exit 2
fi

existing="$(mysql_exec -e "SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = '$target_db';")"
if [ -n "$existing" ]; then
    echo "Target already exists: $target_db. Nothing was overwritten." >&2
    exit 1
fi

echo "Creating empty test schema $target_db ..."
mysql_exec -e "CREATE DATABASE \`$target_db\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

echo "Restoring $backup_file ..."
if ! mysql_exec "$target_db" < "$backup_file"; then
    echo "Restore failed. Partial schema $target_db was kept for inspection and was not dropped." >&2
    exit 1
fi

expected_file="${backup_file}.counts.txt"
expected_temporary=""
actual_temporary="/tmp/yimu-restore-actual-$$.counts"
if [ ! -f "$expected_file" ]; then
    expected_temporary="/tmp/yimu-restore-expected-$$.counts"
    expected_file="$expected_temporary"
    write_counts "$MYSQL_DATABASE" "$expected_file"
    echo "Counts sidecar not found; compared with the current source database."
fi

cleanup() {
    rm -f "$actual_temporary"
    if [ -n "$expected_temporary" ]; then
        rm -f "$expected_temporary"
    fi
}
trap cleanup EXIT HUP INT TERM

write_counts "$target_db" "$actual_temporary"

failed=0
for table_name in sales_order order_operation work_report schedule_run schedule_task app_user audit_log; do
    expected="$(lookup_count "$expected_file" "$table_name" || true)"
    actual="$(lookup_count "$actual_temporary" "$table_name" || true)"
    case "$expected" in
        ''|*[!0-9]*) expected="" ;;
    esac
    case "$actual" in
        ''|*[!0-9]*) actual="" ;;
    esac
    if [ -n "$expected" ] && [ "$expected" = "$actual" ]; then
        printf '%-20s expected=%10s restored=%10s OK\n' "$table_name" "$expected" "$actual"
    else
        printf '%-20s expected=%10s restored=%10s MISMATCH\n' "$table_name" "${expected:-MISSING}" "${actual:-MISSING}"
        failed=1
    fi
done

if [ "$failed" -ne 0 ]; then
    echo "Restore count verification failed. Schema $target_db was kept for inspection." >&2
    exit 1
fi

echo "RESTORE_VERIFIED=$target_db"
echo "No application was switched to this schema."
