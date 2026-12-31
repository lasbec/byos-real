#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/snapshot.sh"

[[ $# == 1 && -n $1 ]] || fail "Usage: $0 BACKUP_DIRECTORY"
prepare "$1"

release() {
    compose -f compose.release.yaml "$@"
}

release pull --policy always server || fail "Image pull failed. The running installation was left untouched."
backup stop
release run --pull never --rm --no-deps -T server migrate ||
    fail "Migration failed. The server remains stopped. Check the error and backup in $snapshot."
release up --pull never --no-build --no-deps -d --wait --wait-timeout 120 server ||
    fail "Server did not become healthy. Check docker compose logs server and the backup in $snapshot."
echo "Server updated and healthy."
