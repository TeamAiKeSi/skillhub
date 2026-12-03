#!/usr/bin/env bash
# Run from any directory after building the backend JAR and web/dist.
set -euo pipefail
umask 077
repo=$(cd "$(dirname "$0")/../../.." && pwd)
jar="$repo/server/skillhub-app/target/skillhub-app-0.1.0.jar"
test -f "$jar" && test -f "$repo/web/dist/index.html" || { echo 'Build the app JAR and web/dist first.' >&2; exit 1; }
run_dir=$(mktemp -d)
pg_id=''
redis_id=''
backend_pid=''
frontend_pid=''
stop_backend() {
    if [[ -n "$backend_pid" ]]; then
        kill "$backend_pid" 2>/dev/null || true
        wait "$backend_pid" 2>/dev/null || true
        backend_pid=''
    fi
}
cleanup() {
    stop_backend
    if [[ -n "$frontend_pid" ]]; then kill "$frontend_pid" 2>/dev/null || true; fi
    if [[ -n "$pg_id" ]]; then docker rm -fv "$pg_id" >/dev/null; fi
    if [[ -n "$redis_id" ]]; then docker rm -fv "$redis_id" >/dev/null; fi
    rm -rf "$run_dir"
}
trap cleanup EXIT
# Do not send test traffic to existing services.
node --input-type=module <<'JS'
import net from 'node:net'
for (const port of [58180, 58181, 58182]) {
    const server = net.createServer()
    await new Promise((resolve, reject) => server.once('error', reject).listen(port, '127.0.0.1', resolve))
    await new Promise(resolve => server.close(resolve))
}
JS
pg_password=$(openssl rand -hex 24)
pg_id=$(docker run -d -p 127.0.0.1::5432 -e POSTGRES_USER=skillhub -e POSTGRES_DB=skillhub -e POSTGRES_PASSWORD="$pg_password" postgres:16-alpine)
redis_id=$(docker run -d -p 127.0.0.1::6379 redis:7-alpine)
pg_port=$(docker port "$pg_id" 5432/tcp)
redis_port=$(docker port "$redis_id" 6379/tcp)
export SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:${pg_port##*:}/skillhub" SPRING_DATASOURCE_USERNAME=skillhub SPRING_DATASOURCE_PASSWORD="$pg_password"
export SPRING_DATA_REDIS_HOST=127.0.0.1 SPRING_DATA_REDIS_PORT="${redis_port##*:}" SPRING_DATA_REDIS_PASSWORD=''
export SPRING_PROFILES_ACTIVE=local SERVER_ADDRESS=127.0.0.1 SERVER_PORT=58180
export SKILLHUB_BUILTIN_SKILLS_ENABLED=false SKILLHUB_SECURITY_SCANNER_ENABLED=false STORAGE_BASE_PATH="$run_dir/storage"
export OAUTH2_VOLCENGINE_SUPABASE_CLIENT_ID=fixture-client OAUTH2_VOLCENGINE_SUPABASE_PROJECT_URL=http://127.0.0.1:58182
export OAUTH2_VOLCENGINE_SUPABASE_REDIRECT_URI=http://127.0.0.1:58181/login/oauth2/code/volcengine-supabase
OAUTH2_VOLCENGINE_SUPABASE_CLIENT_SECRET=$(openssl rand -hex 24)
OAUTH2_VOLCENGINE_SUPABASE_API_KEY=$(openssl rand -hex 24)
export OAUTH2_VOLCENGINE_SUPABASE_CLIENT_SECRET OAUTH2_VOLCENGINE_SUPABASE_API_KEY

cat > "$run_dir/vite.config.mjs" <<'JS'
export default {
    preview: {
        host: '127.0.0.1',
        port: 58181,
        strictPort: true,
        proxy: Object.fromEntries(['/api/', '/oauth2/', '/login/oauth2/'].map(prefix => [prefix, { target: 'http://127.0.0.1:58180', changeOrigin: false }])),
    },
}
JS
cd "$repo/web"
node node_modules/vite/bin/vite.js preview --config "$run_dir/vite.config.mjs" >"$run_dir/frontend.log" 2>&1 &
frontend_pid=$!
start_backend() {
    java -Xmx750m -jar "$jar" >"$run_dir/backend.log" 2>&1 &
    backend_pid=$!
    for _ in $(seq 1 150); do
        if curl -fsS http://127.0.0.1:58181/api/v1/auth/local/capabilities >/dev/null 2>&1 &&
            docker exec "$pg_id" psql -U skillhub -Atc "select id from user_account where id = 'local-admin'" 2>/dev/null | grep -qx local-admin; then
            return
        fi
        kill -0 "$backend_pid" && kill -0 "$frontend_pid" || break
        sleep 1
    done
    echo 'Disposable SkillHub failed to start.' >&2
    return 1
}
unset SPRING_PROFILES_INCLUDE
start_backend
docker exec -i "$pg_id" psql -U skillhub -v ON_ERROR_STOP=1 < "$repo/scripts/fixtures/volcengine-supabase/seed.sql"
node scripts/volcengine-oauth-fixture.mjs --disabled
stop_backend
export SPRING_PROFILES_INCLUDE=volcengine-supabase
start_backend
node scripts/volcengine-oauth-fixture.mjs
counts=$(docker exec "$pg_id" psql -U skillhub -Atc "SELECT count(*), count(DISTINCT user_id) FROM identity_binding WHERE provider_code='volcengine-supabase'")
[[ "$counts" == '2|2' ]]
echo 'PASS persisted bindings: two subjects, two accounts after three logins'
