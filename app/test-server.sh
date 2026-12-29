#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

work=$(mktemp -d)
cleanup() {
    if [[ -n ${pid:-} ]]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" || true
    fi
    if [[ -n ${db:-} ]]; then docker stop "$db" >/dev/null; fi
    rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 1' INT TERM
unset ADMIN_TOKEN START_HOUR END_HOUR WINDOW_SECONDS TIMEZONE

password=$(openssl rand -hex 24)
db=$(docker run --rm --detach -p 127.0.0.1::5432 -e POSTGRES_PASSWORD="$password" postgres:18-alpine)
address=$(docker port "$db" 5432/tcp)
export DATABASE_URL="postgres://postgres:$password@$address/postgres?sslmode=disable"
export TLS_KEY="$work/server.key" TLS_CERT="$work/server.crt" MEDIA_DIR="$work/photos"
export BYOS_TEST_TRUSTSTORE="$work/truststore" BYOS_TEST_PASSWORD="$password"
export LISTEN="127.0.0.1:${BYOS_TEST_PORT:-18443}" FRIENDS_ONLY=true
export BYOS_TEST_SERVER="https://$LISTEN"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -noenc -days 1 \
    -subj /CN=localhost -addext subjectAltName=IP:127.0.0.1,DNS:localhost -keyout "$TLS_KEY" -out "$TLS_CERT"
keytool -importcert -noprompt -file "$TLS_CERT" -keystore "$BYOS_TEST_TRUSTSTORE" -storepass changeit

(cd ../server && go build -o "$work/byosreal" .)
for try in {1..30}; do
    if docker exec "$db" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
    sleep 1
done
if [[ ${1:-} == --with-server-tests ]]; then
    (cd ../server && go test -count=1 -tags integration ./...)
fi
for name in alice bob screen inviter; do "$work/byosreal" create-user "$name" <<< "$password"; done
docker exec "$db" psql -U postgres -c "UPDATE members SET invitation_right='extended' WHERE name='inviter'"
"$work/byosreal" &
pid=$!
curl --retry 5 --retry-connrefused --fail --silent --cacert "$TLS_CERT" "$BYOS_TEST_SERVER/api/v1/server" >/dev/null
gradle jvmTest
