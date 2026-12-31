#!/usr/bin/env bash
set -euo pipefail
umask 077

fail() {
    echo "$1" >&2
    exit "${2:-1}"
}

prepare() {
    snapshot=$(realpath -m -- "$1")
    cd "$(dirname "$0")"
    unset DB_PASSWORD ADMIN_TOKEN
    settings=.env
}

compose() {
    docker compose -f compose.yaml --env-file "$settings" "$@"
}

checksums() {
    (cd "$snapshot" && sha256sum .env byos.dump photos.tar)
}

check_space() {
    local database photos settings_bytes available required
    database=$(compose exec -T db psql -U byos -Atc "SELECT pg_database_size('byos')")
    photos=$(compose exec -T server du -sk /photos | cut -f1)
    settings_bytes=$(stat -c %s .env)
    available=$(df -B1 --output=avail "$snapshot" | tail -1 | tr -d ' ')
    [[ $database =~ ^[0-9]+$ && $photos =~ ^[0-9]+$ && $available =~ ^[0-9]+$ ]] ||
        fail "Cannot estimate backup space."
    required=$(( (database + photos * 1024 + settings_bytes) * 11 / 10 + 16 * 1024 * 1024 ))
    (( available >= required )) ||
        fail "Insufficient backup space. Need about $required bytes, have $available."
}

backup() {
    [[ -f .env ]] || fail "Keep the server settings in .env before backing up."
    running=$(compose ps --status running --services)
    grep -Fxq db <<< "$running" && grep -Fxq server <<< "$running" ||
        fail "Start the database and server before backing up."
    container=$(compose ps --quiet server)
    image=$(docker inspect --format '{{.Image}}' "$container")
    mkdir -m 700 -- "$snapshot"
    check_space
    cat .env > "$snapshot/.env"
    trap 'compose start --wait server' EXIT
    trap 'exit 1' INT TERM
    compose stop server
    compose exec -T db pg_dump -U byos -Fc byos > "$snapshot/byos.dump"
    docker run --rm --volumes-from "$container:ro" --entrypoint tar "$image" -C /photos -cf - . > "$snapshot/photos.tar"
    if [[ $1 == restart ]]; then
        compose start --wait server
        trap - EXIT INT TERM
    fi
    checksums > "$snapshot/SHA256SUMS.partial"
    mv "$snapshot/SHA256SUMS.partial" "$snapshot/SHA256SUMS"
    trap - EXIT INT TERM
    echo "Backup complete in $snapshot"
}

restore() {
    checksums | cmp - "$snapshot/SHA256SUMS" || fail "Incomplete or damaged snapshot."
    settings="$snapshot/.env"
    if [[ -e .env ]]; then
        cmp -s .env "$settings" || fail "Refusing to overwrite a different .env file."
    fi
    containers=$(compose ps --all --quiet)
    [[ -z $containers ]] || fail "Restore requires a fresh Compose project."
    volumes=$(compose config --format json | jq -er '.volumes.database.name, .volumes.photos.name')
    existing=$(docker volume ls -q)
    while IFS= read -r volume; do
        if grep -Fxq "$volume" <<< "$existing"; then
            fail "Volume $volume already exists. Choose a new COMPOSE_PROJECT_NAME."
        fi
    done <<< "$volumes"
    compose build server
    if [[ ! -e .env ]]; then
        (set -C; cat "$settings" > .env)
    fi
    compose up -d --wait db
    compose exec -T db pg_restore -U byos --single-transaction -d byos < "$snapshot/byos.dump"
    compose run --rm --no-deps -T --entrypoint tar server -C /photos -xf - < "$snapshot/photos.tar"
    compose up -d --wait server
    echo "Restored database and photos. Verify the app before routing traffic to this server."
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then
    [[ $# == 2 && ( $1 == backup || $1 == restore ) && -n $2 ]] ||
        fail "Usage: $0 backup|restore DIRECTORY"
    prepare "$2"
    if [[ $1 == backup ]]; then
        backup restart
    else
        restore
    fi
fi
