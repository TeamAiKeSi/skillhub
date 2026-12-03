# Direct OAuth browser fixture

Build the current checkout with Java 21 and the repository's frontend toolchain. From its root run:

```sh
(cd server && ./mvnw -pl skillhub-app -am package -DskipTests)
(cd web && pnpm install --frozen-lockfile && pnpm build && pnpm exec playwright install chromium)
FIXTURE_EVIDENCE_DIR=/tmp/skillhub-oauth-evidence scripts/fixtures/volcengine-supabase/run.sh
```

Run on a local development machine with Docker, OpenSSL, curl, Node and disposable ports 58180–58182. To use an installed Chromium set `CHROMIUM_PATH` to its executable. Use a clean shell without deployment-specific Spring or SkillHub overrides. The runner uses its own Postgres and Redis containers, generates temporary client credentials and binds all services to loopback. The browser uses the built frontend and the packaged backend. Only the upstream OAuth service is simulated.

The runner opens the 1.0.0 page for a seeded skill whose latest release is 2.0.0 and clicks **Login** in the header. With the adapter disabled it checks the provider catalog, signs up and signs in with a password. With the adapter enabled it opens three fresh browser sessions. Each exchange uses Basic client authentication and an S256 verifier, receives an access token without an ID token, and presents both the project API key and Bearer token at UserInfo. Each callback returns to the original historical version. The browser checks its authenticated identity and expects HTTP 403 for a published skill in another team's space. Two subjects using the same verified email produce two database bindings after three logins.

The output directory contains screenshots of the login page with the adapter disabled and enabled, and of the historical skill after authentication. The fixture uses synthetic account and skill data. The hosted Volcengine service requires separate acceptance in a dedicated project.

## Recorded fixture run

On 2026-12-03 the runner passed with Chromium, Java 21, PostgreSQL 16 and Redis 7. The provider and header builds matched commits `991b4038` and `8378d35f`. All three browser sessions passed the callback and namespace checks. PostgreSQL reported two provider bindings and two distinct bound users. With the profile disabled both password registration and subsequent login passed. [Disabled login](evidence/disabled-login.png) · [Enabled login](evidence/login.png) · [Historical version after login](evidence/historical-version.png).

### Cancelled and expired authorizations

The DStack joint browser run used an isolated real Supabase Auth instance and a simulated Volcengine OAuth service. With the same test user already signed in to SkillHub, a short-lived authorization code expired before callback processing. The earlier build redirected through login and silently displayed the old resource. The corrected build stays on the existing login page, shows a retry notice, and preserves the pinned return target. A separate test declined first consent, observed the signed-out session and the same notice, then retried explicitly and returned to the historical version. [Login after an expired code](evidence/expired-code-retry.png).
