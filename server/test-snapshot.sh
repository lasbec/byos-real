#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"

work=$(mktemp -d)
project=byos-test-$(openssl rand -hex 8)
registry=
image=
unset DB_PASSWORD ADMIN_TOKEN COMPOSE_FILE
export LOCAL_PORT=0 COMPOSE_PROJECT_NAME=$project
cp -r .dockerignore compose*.yaml Dockerfile *.go go.mod go.sum admin migrations snapshot.sh update.sh "$work"
cd "$work"
echo "DB_PASSWORD=$(openssl rand -hex 32)" > .env

cleanup() {
    export DB_PASSWORD=unused
    for name in "$project" "$project-copy"; do
        docker compose -p "$name" down --volumes --rmi local || echo "Check test project $name" >&2
    done
    if [[ -n ${registry:-} ]]; then docker stop "$registry" >/dev/null; fi
    if [[ -n ${image:-} ]]; then docker image rm "$image" >/dev/null || true; fi
    rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 1' INT TERM

login() {
    api=http://$(docker compose port server 8080)/api/v1
    token=$(curl -fsS -H 'Content-Type: application/json' -d '{"username":"alice","password":"demo password"}' \
        "$api/session" | jq -er .token)
}

request() {
    curl -fsS -H "Authorization: Bearer $token" "$@"
}

expect_failure() {
    if "$@"; then
        echo "Unexpected success: $*" >&2
        exit 1
    fi
}

verify() {
    login
    request "$api/memories" | jq -e --arg id "$id" '.[0].post.id == $id'
    for camera in front rear; do
        request "$api/photos/$id/$camera" | cmp - "$camera.original"
    done
}

sql() {
    docker compose exec -T db psql -v ON_ERROR_STOP=1 -At -U byos -c "$1"
}

docker compose up -d --build --wait
docker compose exec -T server byosreal create-user alice <<< 'demo password'
login
python3 - <<'PY'
from PIL import Image
for camera, color in [('front', 'red'), ('rear', 'blue')]:
    Image.new('RGB', (32, 24), color).save(camera + '.jpg')
PY
prompt=$(request "$api/updates" | jq -er .current.start)
id=$(request -F front=@front.jpg -F rear=@rear.jpg "$api/posts/$prompt" | jq -er .id)
for camera in front rear; do
    request "$api/photos/$id/$camera" > "$camera.original"
    test -s "$camera.original"
done
./snapshot.sh backup snapshot
login
test "$(stat -c %a snapshot)" = 700
expect_failure ./snapshot.sh backup snapshot

registry=$(docker run --rm -d -p 127.0.0.1::5000 registry:3)
image=$(docker port "$registry" 5000/tcp)/"$project":latest
sed -i "s|ghcr.io/lasbec/byos-real:latest|$image|" compose.release.yaml
docker build --label byosreal.test="$project" -t "$image" .
docker push "$image"
docker image rm "$image"
expect_failure ./update.sh snapshot
verify
sql 'INSERT INTO schema_migrations(version) VALUES (999999)'
expect_failure ./update.sh rejected
test -s rejected/SHA256SUMS
test -z "$(docker compose ps --status running -q server)"
sql 'DROP TABLE schema_migrations'
docker compose start --wait server
sql 'DROP TABLE schema_migrations'
./update.sh upgrade
cmp upgrade/.env .env
test "$(sql 'SELECT min(version) FROM schema_migrations')" = 1
test "$(docker inspect --format '{{.Config.Image}}' "$(docker compose ps -q server)")" = "$image"
verify
echo "Updated a source build to a registry image with the same account, post and photos."

docker compose down --rmi local
mv .env original.env
expect_failure ./snapshot.sh restore snapshot
test ! -e .env
export COMPOSE_PROJECT_NAME=$project-copy
echo "DB_PASSWORD=other" > .env
expect_failure ./snapshot.sh restore snapshot
grep -Fxq 'DB_PASSWORD=other' .env
mv .env other.env
cp -r snapshot damaged
echo bad >> damaged/photos.tar
expect_failure ./snapshot.sh restore damaged
test ! -e .env
./snapshot.sh restore upgrade
cmp original.env .env
verify
echo "Recovered the account, post and both photos in a fresh project."
