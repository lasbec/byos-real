#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/snapshot.sh"

[[ $# == 1 || ( $# == 2 && $2 =~ ^run-[1-9][0-9]*$ ) ]] && [[ -n $1 ]] ||
    fail "Usage: $0 BACKUP_DIRECTORY [run-N]"
prepare "$1"

if [[ -n ${BYOS_LOCK_FD:-} ]]; then
    exec 9<&"$BYOS_LOCK_FD"
    [[ /proc/self/fd/9 -ef . ]] || fail "Invalid project lock."
else
    exec 9< .
fi
flock -n 9 || fail "An update is already running for this project." 75

export BYOS_TAG=${2:-latest}
overlays=(-f compose.release.yaml)
if [[ -f compose.updater.yaml ]]; then
    overlays+=(-f compose.updater.yaml)
fi

release() {
    compose "${overlays[@]}" "$@"
}

release pull --policy always server || fail "Image pull failed. The running installation was left untouched." 2
trap 'exit 1' ERR
(backup stop)
trap - ERR
release run --pull never --rm --no-deps -T server migrate ||
    fail "Migration failed. The server remains stopped. Check the error and backup in $snapshot." 3
release up --pull never --no-build --no-deps -d --wait --wait-timeout 120 server ||
    fail "Server did not become healthy. Check docker compose logs server and the backup in $snapshot." 4
echo "Server updated and healthy."
