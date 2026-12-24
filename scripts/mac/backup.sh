#!/usr/bin/env bash
# Nightly backup of the live database and uploaded files (launchd: com.bhramankaro.backup).
#   BACKUP_DIR=/Volumes/Disk/bhramankaro scripts/mac/backup.sh    # another place
# Restore: createdb -O safar NEW && pg_restore -d NEW --no-owner --role=safar FILE.dump
set -euo pipefail
umask 077
export PATH="/opt/homebrew/bin:/usr/bin:/bin"
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
dest="${BACKUP_DIR:-$HOME/BhramanKaro-backups}"
mkdir -p "$dest/files"

file="$dest/safar-$(date +%F-%H%M).dump"
pg_dump -Fc -d safar -f "$file.part"
pg_restore --list "$file.part" >/dev/null   # unreadable dump: stop here, keep the old ones
mv "$file.part" "$file"

# Files are only ever added, so a photo deleted by mistake can still be recovered.
for d in services/media-service/uploads services/listing-service/uploads pic; do
  mkdir -p "$dest/files/$d"
  rsync -a "$d/" "$dest/files/$d/"
done

# Only reached after a good backup: drop dumps older than 14 days.
find "$dest" -maxdepth 1 -name 'safar-*.dump' -mtime +14 -delete
echo "$(date '+%F %T') ok $(basename "$file") $(du -h "$file" | cut -f1)"
