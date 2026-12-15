#!/bin/sh
set -eu

export MYSQL_PWD="${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD is required}"

mysql_exec() {
    mysql --host=127.0.0.1 --port=3306 --user=root \
        --default-character-set=utf8mb4 --batch --skip-column-names "$@"
}

mysqldump_exec() {
    mysqldump --host=127.0.0.1 --port=3306 --user=root \
        --default-character-set=utf8mb4 "$@"
}

ROW_COUNT_SQL="
SELECT 'sales_order', COUNT(*) FROM sales_order
UNION ALL SELECT 'order_operation', COUNT(*) FROM order_operation
UNION ALL SELECT 'work_report', COUNT(*) FROM work_report
UNION ALL SELECT 'schedule_run', COUNT(*) FROM schedule_run
UNION ALL SELECT 'schedule_task', COUNT(*) FROM schedule_task
UNION ALL SELECT 'app_user', COUNT(*) FROM app_user
UNION ALL SELECT 'audit_log', COUNT(*) FROM audit_log;
"

write_counts() {
    db_name="$1"
    output_file="$2"
    mysql_exec "$db_name" -e "$ROW_COUNT_SQL" > "$output_file"
}

lookup_count() {
    count_file="$1"
    table_name="$2"
    while IFS="$(printf '\t')" read -r name value extra; do
        if [ "$name" = "$table_name" ]; then
            printf '%s\n' "$value"
            return 0
        fi
    done < "$count_file"
    return 1
}
