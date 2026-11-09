#!/usr/bin/env bash
# Monthly backup of the downloaded data caches to a private S3 bucket, keeping the newest KEEP.
#   backup/s3backup.sh            # back up now
#   backup/s3backup.sh --dry-run  # build the archive and list what would be uploaded/deleted
# The bucket is sunsynk-backup-{account}-{region} (account read from the CLI's credentials, so
# nothing account-specific is in this public repo). Saved sign-in sessions (.session.json) are
# left out: they are live tokens, and E.ON's rotate so a restored one would be useless anyway.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
export AWS_REGION="${AWS_REGION:-eu-west-2}" AWS_PAGER=""
KEEP="${KEEP:-3}"
PREFIX="sunsynk-data-"
DRY=0; [ "${1:-}" = "--dry-run" ] && DRY=1

ACCOUNT="$(aws sts get-caller-identity --query Account --output text)"
BUCKET="${BACKUP_BUCKET:-sunsynk-backup-$ACCOUNT-$AWS_REGION}"

# Everything downloaded or local-only (all git-ignored); missing ones are skipped.
SOURCES=()
for p in inverterData fuseenergydata indraData eonData tariffData weatherData fuelData ovobills config.local.json; do
  [ -e "$p" ] && SOURCES+=("$p")
done

STAMP="$(date +%Y-%m-%d)"
ARCHIVE="${TMPDIR:-/tmp}/$PREFIX$STAMP.tar.xz"
trap 'rm -f "$ARCHIVE"' EXIT
# fuelData/fr/*.xml is unpacked from the .zip next to it, so only the zip is kept.
tar --exclude='.session.json' --exclude='*.swp' --exclude='fuelData/fr/*.xml' \
    -cf - "${SOURCES[@]}" | xz -T0 -6 > "$ARCHIVE"
echo "Archive: $(du -h "$ARCHIVE" | cut -f1) from ${SOURCES[*]}"

if [ "$DRY" = 1 ]; then
  echo "Dry run: would upload to s3://$BUCKET/$PREFIX$STAMP.tar.xz and keep the newest $KEEP"
  exit 0
fi

if ! aws s3api head-bucket --bucket "$BUCKET" 2>/dev/null; then
  echo "Creating bucket $BUCKET"
  aws s3api create-bucket --bucket "$BUCKET" \
    --create-bucket-configuration LocationConstraint="$AWS_REGION" >/dev/null
  aws s3api put-public-access-block --bucket "$BUCKET" --public-access-block-configuration \
    BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
fi

aws s3 cp "$ARCHIVE" "s3://$BUCKET/$PREFIX$STAMP.tar.xz" --only-show-errors
echo "Uploaded s3://$BUCKET/$PREFIX$STAMP.tar.xz"

# Keep the newest KEEP backups (names sort by date).
mapfile -t KEYS < <(aws s3api list-objects-v2 --bucket "$BUCKET" --prefix "$PREFIX" \
  --query 'Contents[].Key' --output text | tr '\t' '\n' | grep -v '^None$' | sort)
if [ "${#KEYS[@]}" -gt "$KEEP" ]; then
  for key in "${KEYS[@]:0:${#KEYS[@]}-KEEP}"; do
    aws s3 rm "s3://$BUCKET/$key" --only-show-errors
    echo "Deleted old backup $key"
  done
fi
echo "Backups now: $(aws s3 ls "s3://$BUCKET/" | awk '{print $4}' | tr '\n' ' ')"
