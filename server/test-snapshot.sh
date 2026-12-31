#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"

work=$(mktemp -d)
project=byos-test-$(openssl rand -hex 8)
unset DB_PASSWORD ADMIN_TOKEN COMPOSE_FILE
export LOCAL_PORT=0 COMPOSE_PROJECT_NAME=$project
cp -r .dockerignore compose.yaml Dockerfile *.go go.mod go.sum admin migrations snapshot.sh "$work"
cd "$work"
echo "DB_PASSWORD=$(openssl rand -hex 32)" > .env

cleanup() {
    export DB_PASSWORD=unused
    for name in "$project" "$project-copy"; do
        docker compose -p "$name" down --volumes --rmi local || echo "Check test project $name" >&2
    done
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
./snapshot.sh restore snapshot
cmp original.env .env
login
request "$api/memories" | jq -e --arg id "$id" '.[0].post.id == $id'
for camera in front rear; do
    request "$api/photos/$id/$camera" | cmp - "$camera.original"
done
echo "Recovered the account, post and both photos in a fresh project."
