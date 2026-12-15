#!/bin/sh
set -eu
. /opt/yimu/common.sh

if [ ! -d /backups ]; then
    echo "/backups is not mounted. Check compose.yaml." >&2
    exit 1
fi

timestamp="$(date +%Y%m%d-%H%M%S)"
backup_file="/backups/${MYSQL_DATABASE}-${timestamp}.sql"
counts_file="${backup_file}.counts.txt"

if [ -e "$backup_file" ] || [ -e "$counts_file" ]; then
    echo "Backup already exists: $backup_file" >&2
    exit 1
fi

echo "Backing up ${MYSQL_DATABASE} ..."
mysqldump_exec \
    --single-transaction \
    --quick \
    --routines \
    --triggers \
    --hex-blob \
    --no-tablespaces \
    --set-gtid-purged=OFF \
    --result-file="$backup_file" \
    "$MYSQL_DATABASE"

if [ ! -s "$backup_file" ]; then
    echo "Backup file is empty: $backup_file" >&2
    exit 1
fi

write_counts "$MYSQL_DATABASE" "$counts_file"

echo "BACKUP_FILE=$(basename "$backup_file")"
echo "COUNTS_FILE=$(basename "$counts_file")"
cat "$counts_file"
echo "Backup completed inside the container-mounted backups directory."
