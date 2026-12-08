# Local Development Environment

This guide covers the React frontend, the Spring Boot backend, and the local PostgreSQL service. The backend starts in standalone mode by default. Use the `local-db` profile to check PostgreSQL connectivity.

## Module boundaries

- `frontend/` owns the browser UI and calls the backend over HTTP for application data.
- `backend/` is one Spring Boot application. Group feature code by domain under `com.afterframe.backend`. The backend owns API contracts, access rules, PostgreSQL access, and external data adapters.
- The repository root holds the shared Compose configuration and development documentation. PostgreSQL schema changes belong in versioned Flyway migrations in the backend.

## Prerequisites

- Docker Desktop running with Linux containers and its WSL 2 backend.
- Docker CLI and Docker Compose available in the terminal. After a new Docker installation, reopen the terminal or IDE so it picks up the updated PATH.
- Free local port 5432, or a different `POSTGRES_PORT` in `.env`.

The verified host environment uses Java 21.0.9, Node.js 24.13.1 selected through nvm-windows, and npm 11.8.0. These observations do not install or pin the future application dependencies.

## Configure local credentials

From the repository root, if `.env` does not already exist:

```powershell
Copy-Item .env.example .env
```

Replace the example password with a unique local password before starting the database. Preserve an existing `.env`; do not overwrite working credentials. The initial setup in this workspace generated a random password directly in the ignored `.env` without printing it. `.env.example` contains placeholders only and is intended for version control.

Compose reads `.env` for interpolation. Use `docker compose config --quiet` to validate configuration without printing resolved credentials. Avoid sharing full configuration output, container environment output, or `.env` contents.

The image's `POSTGRES_USER` creates a local bootstrap superuser. This account is for this development setup; it is not a production or final application role. Introduce a restricted application role when backend/database access is designed.

## Start and inspect

```powershell
docker compose config --quiet
docker compose up -d --wait --wait-timeout 120 postgres
docker compose ps
```

The project name is `afterframe-local`; the only service is `postgres`. It uses the official PostgreSQL 18.6 image pinned to a digest in `compose.yaml`. Review version/digest updates deliberately; do not switch major versions against an existing data volume without an upgrade plan.

The health check uses `pg_isready` for readiness. Readiness alone does not prove that a password-authenticated client can run queries; initial setup verification also checks that path separately.

## Connect

| Setting | Default |
| --- | --- |
| Host | `127.0.0.1` |
| Port | `5432` (override with `POSTGRES_PORT`) |
| Database | `afterframe` (override with `POSTGRES_DB`) |
| User | `afterframe` (override with `POSTGRES_USER`) |
| Password | Local `.env`; never committed |

The port binds only to IPv4 loopback, not all network interfaces. A host-side GUI client can use these settings. No host PostgreSQL installation is required: the container includes `psql`. For the default database/user, an interactive local container session is:

```powershell
docker compose exec postgres psql -U afterframe -d afterframe
```

If you changed the database/user in `.env`, use those values instead. This command uses the container's local socket; it is distinct from testing password authentication over TCP. The official image also trusts the container's own loopback connections by default. Connections through the container network and the published host port use its password-authentication rule. Leave psql with `\q`.

## Stop and preserve data

```powershell
docker compose stop postgres
docker compose start --wait postgres
```

The named volume `afterframe-local_postgres_data` stores the PostgreSQL cluster at `/var/lib/postgresql`, following the PostgreSQL 18+ official-image layout. Container recreation keeps the named volume. `docker compose down` removes this project's containers/network but retains the volume; adding `--volumes` would delete the database data. A persistent volume is not a backup.

Initialization variables create the database/user/password only when the volume is empty. Editing `.env` later does not change the stored password or rename an existing database/user. Plan any credential change in PostgreSQL and update the local environment consistently; do not delete the volume as a routine password fix.

## Initial verification

Verified locally on 2026-11-09:

- Compose configuration validates without printing resolved environment values.
- PostgreSQL reports version 18.6 and the container is healthy.
- TCP SQL through the `postgres` service hostname succeeds using the configured password; an intentionally wrong password is rejected. This exercises the container network's SCRAM rule, rather than its trusted local socket/loopback paths.
- A temporary-table transaction can write and read a probe, then roll back.
- The Windows host can reach `127.0.0.1:5432`; Docker publishes no other address for this service.
- Force-recreating the container changes its container ID but retains the same PostgreSQL cluster identifier and named volume.
- The `afterframe` database has zero public business tables after verification. No application migrations have been applied.

The container is left running for local development. These checks validate the local database setup, not application functionality, a backup/restore procedure, or all M0 exit criteria.

## Run the frontend

Use Node.js 24 and npm. From the repository root:

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run dev
```

Open [the local homepage](http://127.0.0.1:5173/). The dev server binds to loopback and uses port 5173 by default. If that port is busy, pass a free port with `npm.cmd run dev -- --port 5174` and open the URL shown in the terminal. Stop the server with Ctrl+C.

From `frontend/`, run `npm.cmd run build` to type-check and write the static bundle to `dist/`, then `npm.cmd run preview` to open the built page locally at port 4173. On macOS/Linux, use `cd frontend` and replace `npm.cmd` with `npm`.

To browse the catalog, [import a few films](#import-films-from-wikidata) and leave the [backend running with the PostgreSQL profile](#connect-the-backend-to-postgresql). Search by a film title, open a result, and follow a director's name to the collected films. Use the frontend URL above to access the pages.

Both Vite servers forward same-origin `/api/` requests to `http://127.0.0.1:8080` by default. If the backend uses a different port, set `AFTERFRAME_API_ORIGIN` before starting Vite. Production hosting will need to route `/api/` to the backend and serve the frontend entry point on direct film and director links.

## Run the same-origin trial containers

Use [compose.trial.yaml](../compose.trial.yaml) to rehearse the hosted layout with a separate local database and Caddy serving HTTPS on loopback. Set `AFTERFRAME_TRIAL_DB_PASSWORD` in the current shell before starting the containers. Keep the same password when restarting an existing trial volume. Use `AFTERFRAME_TRIAL_PORT` to override the default host port of `8443`.

```powershell
docker compose -f compose.trial.yaml config --quiet
docker compose -f compose.trial.yaml up -d --build
docker compose -f compose.trial.yaml ps
```

This trial stack starts with an empty catalog and database. Use fixture accounts and films for deployment rehearsals. Caddy issues a local certificate. Export its public root certificate and provide it to a client for this environment only.

```powershell
$trialCertificate = Join-Path $env:TEMP 'afterframe-trial-root.crt'
docker compose -f compose.trial.yaml exec -T web cat /data/caddy/pki/authorities/local/root.crt |
    Set-Content -LiteralPath $trialCertificate -Encoding ascii
curl.exe --cacert $trialCertificate https://localhost:8443/healthz
docker compose -f compose.trial.yaml exec -T web wget -qO- http://api:8080/actuator/health
```

The HTTPS endpoint is the only published port. It serves frontend links and assets, forwards `/api/` on the same origin, and rejects public Actuator requests. The web health endpoint checks Caddy. The private Actuator request also checks the backend and database. To stop the rehearsal while preserving its data, run `docker compose -f compose.trial.yaml down`.

For a hosted rehearsal, build the API from [backend/Dockerfile](../backend/Dockerfile) and the web service from [frontend/Dockerfile](../frontend/Dockerfile) with their respective directories as build roots. Use the host's public HTTPS termination in front of Caddy. Its default listener is HTTP port `8080`. Set `AFTERFRAME_BACKEND_UPSTREAM` to the private API address, such as `api.railway.internal:8080` for a service named `api`. Give the API one private replica. The container binds to `::` to accept private-network traffic. Configure `SPRING_PROFILES_ACTIVE=local-db`, the PostgreSQL JDBC settings, and `AFTERFRAME_SESSION_COOKIE_SECURE=true`. The hosted route, request throttling, and trial settings still need staging verification. [Railway Docker builds](https://docs.railway.com/builds/dockerfiles) · [Railway private networking](https://docs.railway.com/networking/private-networking)

With the `local-db` backend running, use [Sign in](http://127.0.0.1:5173/sign-in) for an existing member. To create a test account, configure [registration email](#configure-registration-email), then choose **Use an invitation** and copy the token from the test inbox. The site header shows the signed-in member and provides **Sign out**.

After signing in, open a film and use **My viewing record** to save it as **Watched** or **Watchlist**. **My films** in the header shows your saved films and status filters.

## Run the backend

Use JDK 21. The Maven Wrapper pins Maven 3.10.2 and downloads it on first use as needed. Spring Boot 4.1.3 provides Spring MVC and Actuator.

From the repository root in PowerShell:

```powershell
Set-Location backend
.\mvnw.cmd -B -ntp clean verify
java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar
```

On macOS/Linux, use `cd backend` and `sh ./mvnw -B -ntp clean verify` for the first two commands. If port 8080 is occupied, append `--server.port=8081` to the Java command and use that port when checking health.

In a second terminal, check the running backend:

```powershell
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
```

Expect HTTP 200 with `status` set to `UP`. The backend listens on IPv4 loopback and omits component details from Actuator health responses. The default profile checks application health. Stop the process with Ctrl+C in the first terminal.

## Connect the backend to PostgreSQL

From the repository root, prepare the local `.env` as described above, then run:

```powershell
docker compose up -d --wait --wait-timeout 120 postgres
Set-Location backend
.\mvnw.cmd -B -ntp verify
java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local-db
```

On macOS/Linux, use `cd backend` and `sh ./mvnw -B -ntp verify`. Run the JAR from `backend/` so the profile finds the repository root's `.env`. It reads `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PORT`, and `POSTGRES_PASSWORD` as Java properties. Use plain, unquoted values without Compose interpolation. For credentials that require other syntax, supply `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` through the launch environment.

On startup, Flyway applies pending migrations from `backend/src/main/resources/db/migration/` and records them in `flyway_schema_history`. V1 creates the catalog tables without loading catalog data. On restart, Flyway validates the recorded migration and applies only pending versions. Add a new version for later changes to an applied migration. Standalone mode keeps Flyway disabled.

After startup, open [the backend health endpoint](http://127.0.0.1:8080/actuator/health). With `local-db` enabled, HTTP 200 with `UP` confirms that Actuator could obtain a database connection. If Flyway cannot connect or apply a migration during boot, the application exits. Check the startup log and fix the database or migration before restarting. If PostgreSQL becomes unavailable after startup, the running application's health reports HTTP 503 with `DOWN`. The current database role is the local bootstrap account described above.

## Import films from Wikidata

Build the backend and start local PostgreSQL as above. From `backend/`, set a descriptive User-Agent with a contact URL or email reachable by Wikimedia operators, then run the one-off import:

```powershell
$env:AFTERFRAME_WIKIDATA_USER_AGENT = 'AfterFrameCatalog/0.1 (maintainer@example.org)'
java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local-db,wikidata-import --film-qids=Q25188,Q13417189
```

Replace the example email with your own contact. On macOS/Linux, use `export AFTERFRAME_WIKIDATA_USER_AGENT='AfterFrameCatalog/0.1 (maintainer@example.org)'` and the same Java command. The import applies pending Flyway migrations, runs without an HTTP server, and exits after reporting the result. The inline option accepts up to ten explicit QIDs. Launch the backend with `local-db` alone for normal development.

The import accepts direct Wikidata film, animated short film, and anime film classifications. The command fetches structured facts in serial batches, requests compressed responses, and stores each completed batch in PostgreSQL for offline reuse. It fetches only director labels, once per director per batch. A repeat run explicitly refreshes the selected facts. Each request has a timeout, and transient errors receive bounded retries with backoff.

The import keeps stable internal IDs matched by Wikidata QID and links directors by QID. It stores available English (`en`), Chinese (`zh`, `zh-*`), and Spanish (`es`, `es-*`) labels and aliases, plus Wikidata original-title claims (`P1476`). Missing localized names stay absent. Rerun the same QID batches to refresh variants for existing films. Search matches stored titles case-insensitively and preserves accent distinctions, so use a spelling present in the data.

When the English label is absent, the display title uses Wikidata's default label (`mul`) before falling back to title claims and existing title variants. Spanish labels and aliases are used for search. The importer uses the earliest available Gregorian publication year from the selected statement rank. Missing years and missing or ambiguous whole-minute runtimes remain empty. IMDb identifiers are stored as external references. A conflicting identifier rolls back the batch.

V2 adds `movie_title_variants` and `wikidata_catalog_sources`. Each imported movie or director can be joined to its source record by QID to find the canonical page, license, and retrieval time. The sample is for local verification. See the [source register](05-data-sources-and-compliance.md#wikidata-catalog-import) for the admitted data scope.

## Enrich recommendation metadata (Wikidata features & IMDb noncommercial ratings)

Flyway V18 adds `movie_features` (Wikidata CC0 genres `P136`, countries `P495`, original languages `P364`, screenwriters `P58`, and top 5 cast `P161`) and `movie_imdb_ratings` (IMDb Non-Commercial Datasets `title.ratings.tsv.gz` matched by `imdb` external ID).

1. **Wikidata feature enrichment** (resumable; skips films already in `movie_features` unless `--refresh-all` is passed):

```powershell
$env:AFTERFRAME_WIKIDATA_USER_AGENT = 'AfterFrameCatalog/0.1 (maintainer@example.org)'
java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local-db,wikidata-features-import --batch-size=50
```

2. **IMDb noncommercial ratings import** (download `title.ratings.tsv.gz` directly from [IMDb Non-Commercial Datasets](https://developer.imdb.com/non-commercial-datasets/) for personal/noncommercial use only; never redistribute or expose a bulk download endpoint):

```powershell
java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local-db,imdb-ratings-import --imdb-ratings-file=C:\path\to\title.ratings.tsv.gz
```

Both commands apply pending Flyway migrations, run without an HTTP server, and exit after reporting counts.

### Expand the preview catalog

Load the [24-film trial seed](trial-catalog.md#import-rehearsal) first. Run the importer from `backend/` with the [346-film expansion manifest](catalog-expansion-qids.txt) and the database settings for the selected preview environment.

```text
java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local-db,wikidata-import --film-qids-file=../docs/catalog-expansion-qids.txt
```

The UTF-8 manifest accepts one film QID per line, blank lines, and `#` comments. The importer validates the whole list before requests and deduplicates QIDs. It defaults to ten films per transaction. For manifest imports, `--film-batch-size` accepts 1 to 50 and can reduce repeated Wikidata requests for large lists. If a batch fails, earlier batches remain committed and the log identifies the failed batch. After addressing the error, rerun the same manifest. Existing film IDs and member records are retained.

The proposed expansion covers multiple decades, regions, and languages. Wikipedia page metadata was used to locate candidate QIDs, and Wikidata supplies the imported film data. The selected items have the direct film classification expected by the importer, a display title, a release year, and a director. Posters and director photos have their own rights review.

In the local rehearsal, the seed and expansion produced 370 films linked to 147 directors. Reimporting 11 selected QIDs preserved the total and the internal IDs. The catalog API matched English, Chinese, Spanish, and original titles. In Edge, the homepage displayed six film cards, and searching for Oppenheimer led to the film details and Christopher Nolan's collected works.

### Preview reviewed catalog artwork

The [reviewed Nolan and Bong Joon-ho portraits](05-data-sources-and-compliance.md#first-reviewed-catalog-artwork) ship with the frontend and match their director page IDs through Wikidata. The homepage shows up to six recent films with text covers while film poster display is paused.

### Preview and apply Wikidata imports in the Admin Console

Open **Admin Console → Catalog → Wikidata imports**. A job accepts up to 500 Wikidata film QIDs separated by whitespace or commas. Each unique QID gets one result, including the number of times a duplicate was entered. Malformed inputs are rejected before the job is queued.

The worker persists the preview and checks canonical QIDs, direct film classification and usable source labels. The preview does not write movies or directors. After reviewing the per-film results, approve the eligible items with a recent administrator sign-in and the confirmation dialog. This queues the saved preview and records the approval in Audit Logs. Apply preserves stable catalog IDs and reviewed metadata. A newer import supersedes an older snapshot. A conflict in one film rolls back its writes and records a failure while the rest of the job continues.

The worker processes one item at a time across application instances using a PostgreSQL advisory lock. An interrupted item rolls back and can be picked up again after restart. If the source is unavailable, the preview pauses with a retry time and can be resumed from the job page. Completed items keep their status.

Jobs are disabled by default. To enable them for an approved environment, set `AFTERFRAME_CATALOG_IMPORT_ENABLED=true` and set `AFTERFRAME_WIKIDATA_USER_AGENT` to the app name, version, and a maintainer contact. The worker uses the fixed Wikidata entity endpoint with `maxlag=5` and observes `Retry-After`. Review the [Wikimedia API access policy](https://www.mediawiki.org/wiki/Wikimedia_APIs/Access_policy) and [maxlag guidance](https://www.mediawiki.org/wiki/Manual:Maxlag_parameter) before enabling hosted jobs. These jobs import structured film and director data. See [AF-05](05-data-sources-and-compliance.md) for separate asset rules.

The admin-only API uses `/api/admin/catalog/imports` as its base. Writes require the session's CSRF token.

| Method and path | Input | Success |
| --- | --- | --- |
| `GET /` | Optional `beforeId` cursor | Jobs, feature availability, and the next cursor |
| `POST /` | JSON `{"qids":["Q25188"]}` | HTTP 201 with the job ID |
| `GET /{id}` | Job ID | Job state and per-QID results |
| `POST /{id}/resume` | Job ID | HTTP 202 after the provider cooldown |
| `POST /{id}/apply` | JSON `{"token":"<confirmation token>"}` | HTTP 202 and an audit record |

Create the apply token using `POST /api/admin/confirmations` with the action `APPLY_CATALOG_IMPORT` and the job ID as `targetId`. Invalid inputs return HTTP 400, detail requests for missing jobs return 404, conflicting state or expired confirmations return 409, and writes in a disabled environment return 503 after authorization and confirmation checks.

## Try the catalog API

After importing films, start the backend with the `local-db` profile. In a second terminal, search for a film and use the returned internal IDs to follow its director:

```powershell
$results = Invoke-RestMethod 'http://127.0.0.1:8080/api/movies?query=Inception'
$film = Invoke-RestMethod "http://127.0.0.1:8080/api/movies/$($results.items[0].id)"
Invoke-RestMethod "http://127.0.0.1:8080/api/directors/$($film.movie.directors[0].id)/movies"
```

See the [API contract](03-architecture-and-data.md#m1-catalog-read-api) for the year filter, pagination, and error responses. With Docker running, backend `clean verify` also runs the catalog HTTP tests against a disposable PostgreSQL instance. These tests use local fixtures and skip when Docker is unavailable.

## Configure registration email

Registration is opt-in in the `local-db` web profile. Start a test SMTP inbox or supply a dedicated SMTP provider. Set `AFTERFRAME_REGISTRATION_ENABLED=true`, `AFTERFRAME_REGISTRATION_FROM`, `SPRING_MAIL_HOST`, and `SPRING_MAIL_PORT` in the backend launch environment. Configure SMTP authentication and TLS as required by the provider. `AFTERFRAME_REGISTRATION_VERIFICATION_LIFETIME` accepts an ISO 8601 duration such as `PT30M`. Keep mail credentials in the backend environment.

Once an administrator has issued an invitation, send the code and recipient address to `POST /api/auth/register/verify-email`. Use the token from that inbox with a password at `POST /api/auth/register`. See the [request fields and outcomes](03-architecture-and-data.md#m2-invitation-registration-api).

Keep the same HTTP client cookie jar through the flow. Fetch `GET /api/auth/csrf` and include the returned header and token on the registration requests. A registered member can use the [login and session API](03-architecture-and-data.md#m2-member-session-api). On HTTPS, set `AFTERFRAME_SESSION_COOKIE_SECURE=true` in the backend environment.

## Configure password reset

Start the frontend and use the same mail transport as for registration. In the backend launch environment, set `AFTERFRAME_PASSWORD_RESET_ENABLED=true`. The sender defaults to `AFTERFRAME_REGISTRATION_FROM` and can be set separately with `AFTERFRAME_PASSWORD_RESET_FROM`. Set `AFTERFRAME_PASSWORD_RESET_FRONTEND_ORIGIN` to the frontend origin if it differs from `http://127.0.0.1:5173`. Use HTTPS outside loopback. The optional `AFTERFRAME_PASSWORD_RESET_LIFETIME` uses an ISO 8601 duration such as `PT30M`.

Open [the local password reset page](http://127.0.0.1:5173/reset-password), submit an active member's verified address, and open the link from the test inbox. The [API contract](03-architecture-and-data.md#m2-password-reset-api) describes the status codes and CSRF requirement.

### Use Resend for account email

In environments without outbound SMTP, set `AFTERFRAME_MAIL_RESEND_ENABLED=true` and supply `AFTERFRAME_RESEND_API_KEY` through the backend secret store or launch environment. Enable registration and password reset with the existing settings above. Set their sender addresses on a verified Resend domain, and set the password reset frontend origin to the deployed HTTPS address.

Both flows send plain-text email through the [Resend HTTPS endpoint](https://resend.com/docs/api-reference/emails/send-email). If delivery fails, verification offers a retry and password reset keeps its generic accepted response. Leave Resend disabled for local SMTP. The backend integration tests use a loopback HTTP fixture with disposable PostgreSQL, so they exercise the Resend transport without a real key or mail delivery.

## Bootstrap the first administrator

Start PostgreSQL and build the backend. From `backend/`, run this one-off command as the trusted local operator. Enter an email address whose ownership you have already verified and a password of 8 to 128 characters. The operator's verification is the basis for marking the first administrator's email verified.

```powershell
$bootstrapCredential = Get-Credential -Message 'Enter the verified email address and password for the first administrator'
$env:AFTERFRAME_BOOTSTRAP_ADMIN_EMAIL = $bootstrapCredential.UserName
$env:AFTERFRAME_BOOTSTRAP_ADMIN_PASSWORD = $bootstrapCredential.GetNetworkCredential().Password
try {
    java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local-db,bootstrap-admin
} finally {
    Remove-Item Env:AFTERFRAME_BOOTSTRAP_ADMIN_EMAIL, Env:AFTERFRAME_BOOTSTRAP_ADMIN_PASSWORD
    Remove-Variable bootstrapCredential
}
```

The command exits after the operation and refuses to create another administrator or promote an existing account. Start the backend with `local-db` for normal use. Sign in with the administrator account and choose [Invitations](http://127.0.0.1:5173/admin/invitations). Copy the code immediately after creation and share it privately with the intended recipient. The history shows status and expiry.

## Verify the member journey

Use a disposable local database, a test SMTP inbox, and test accounts. Load a catalog film with a director, then start the [frontend](#run-the-frontend) and [backend with PostgreSQL](#connect-the-backend-to-postgresql). Enable [registration mail](#configure-registration-email) and [password reset](#configure-password-reset).

1. Sign in as the [local administrator](#bootstrap-the-first-administrator). Open **Invitations**, create an invitation, copy the code, and sign out.
2. Open **Use an invitation** from the sign-in page. Submit the code and a test email address, enter the verification token from the inbox, and create the member account. Sign in and confirm the member cannot access `/admin/invitations`.
3. Open the film detail page, save **Watched** with a date, rate the film **3.5 / 5 stars**, and save a private note. Verify the film appears under **My films** and the director's **Watched** filter.
4. Request a password reset for the verified address and follow the link from the test inbox. Change the password while the member session is active. Verify the old session and password can no longer access private records, then sign in with the new password and check that the date, rating, and note persist.
5. Sign in as the administrator again. Verify the invitation is **Redeemed** and the member's rating and note are absent from the administrator's view of the same film.

## Try baseline recommendations

Sign in and open [Recommendations](http://127.0.0.1:5173/recommendations). Set a maximum runtime in minutes and choose **Apply filter**. Film cards list the release year, runtime, and directors and link to the film detail page. Choose **Clear filter** to include films with unknown runtime again.

To check the watched exclusion, open a recommended film, save it as **Watched**, and return to **Recommendations**. The film should be absent. For a meaningful ranking check, use a development catalog with several eligible films and give a high rating to another film by the same director.

### M3 development sample

Run the command below from `backend/` after [configuring the importer User-Agent](#import-films-from-wikidata). It adds six films to the two-film sample. The sample includes multiple directors and runtimes on both sides of the 120-minute limit. Use the fixed PostgreSQL fixtures for repeatable checks that require an exact runtime or deliberately unknown facts.

```powershell
java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local-db,wikidata-import --film-qids=Q166262,Q163872,Q21935651,Q189540,Q104123,Q165325
```

With the original sample, rate **Inception** and **Pulp Fiction** using a test account, then compare **Dunkirk** and **Kill Bill: Volume 1** at a 120-minute limit. The two pairs provide separate director signals. The formal release seed list remains open.

### Repeat the M3 acceptance checks

Use a disposable database with the eight-film sample and two fresh member accounts. Start the [backend with PostgreSQL](#connect-the-backend-to-postgresql) and [frontend](#run-the-frontend).

1. Open **Recommendations** as a guest and check for the sign-in prompt. Sign in to the first test account, set **Maximum runtime (minutes)** to **120**, and check that **Dunkirk** and **Kill Bill: Volume 1** both appear.
2. Rate **Inception** five stars and **Pulp Fiction** one star. Return to the filtered recommendations and confirm **Dunkirk** ranks first. Follow its card and mark the film **Watched**. Confirm that it disappears and **Kill Bill: Volume 1** remains.
3. Set the limit to **100** and check the empty state. Choose **Clear filter** and confirm that other films return while **Dunkirk** stays excluded.
4. Switch to the second account and reverse the two ratings. With the **120** limit, confirm that **Kill Bill: Volume 1** ranks first and **Dunkirk** appears again.

## Try simulated recommendation requests

Sign in and open [Recommendations](http://127.0.0.1:5173/recommendations). Under **Ask for films (simulation)**, enter **Recommend unwatched films within 120 minutes** and choose **Find films**. The page applies a 120-minute filter and shows eligible unwatched films. With the [eight-film sample](#m3-development-sample) and a fresh test account, the results are **Dunkirk** and **Kill Bill: Volume 1**.

Use **Recommend unwatched films within 100 minutes** to verify the empty state, or append **only comedies** to the 120-minute request to see the unsupported-request message. The simulator also accepts **Recommend unwatched films within two hours** and **推荐两小时以内、我没看过的电影**. The manual runtime filter remains available.

## Try GPT-6 Luna

Create a project key in the [OpenAI API dashboard](https://platform.openai.com/api-keys), enable API billing for that project, and stop the old backend before rebuilding. From `backend/`, use the following PowerShell commands. Enter the key at the masked prompt.

```powershell
.\mvnw.cmd -B -ntp -DskipTests package
if ($LASTEXITCODE -ne 0) { throw 'Backend build failed.' }
$key = Read-Host 'OpenAI API key' -AsSecureString
$env:OPENAI_API_KEY = [pscredential]::new('openai', $key).GetNetworkCredential().Password
try {
    java -jar target/afterframe-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=local-db,openai
} finally {
    Remove-Item Env:OPENAI_API_KEY
    Remove-Variable key
}
```

Keep the frontend running, sign in again, and look for **Ask for films (GPT-6 Luna)** on [Recommendations](http://127.0.0.1:5173/recommendations). Try **Find a film I haven't watched that fits within an hour and a half** and confirm the filter reads **90**. Compare with a request for a film **under 90 minutes**, which should set **89**. This live mode sends the entered request to OpenAI and uses the existing member filters for the results. Start with the `local-db` profile alone for the simulator.

For a local quota test, set `$env:AFTERFRAME_OPENAI_DAILY_REQUEST_LIMIT = '2'` before starting the backend and use a test account. Its two live requests consume the day's allowance. A third should show the quota message, and **Apply filter** should still work. The counter advances at 00:00 UTC. Set the value to zero or clear the variable to disable the cap. The rollout limit is a separate configuration decision.

## Review AI usage and policy

**Admin Console → AI Usage** shows live requests recorded since V15, provider outcomes, and the token counts the provider supplied. Overview shows today's admitted live requests. The UTC month and day drive usage reporting and enforcement. Historical per-account quota counters do not backfill the ledger.

Estimates use the versioned GPT-6 Luna standard uncached input and output prices checked on 2026-12-08. Each live request reserves an estimate based on 8,192 input tokens and the model's 128-token completion ceiling. Reported usage reconciles that hold. In-flight, interrupted, or incomplete usage retains its hold for the request's original UTC month. The displayed estimate covers reported usage and can differ from the provider's bill. [GPT-6 Luna standard pricing](https://developers.openai.com/api/docs/models/gpt-6-luna)

The live switch pauses the configured model and returns the interpreter to simulation. Daily quota defaults to the deployment's existing quota. A monthly budget of zero disables the application cap. A budget or quota rejection happens before contacting the model, and the manual runtime filter remains available. The ledger stores model, timing, result, token counts, and estimates without account identifiers or prompt text.

Policy writes are off by default. Confirm the retention policy and rollout budget and quota values before setting `AFTERFRAME_AI_POLICY_WRITES_ENABLED=true` in a deployment. Previously saved policies remain effective if writes are switched off. The console does not configure the provider profile, credentials, or provider billing settings.

The admin-only API uses `GET /api/admin/ai-usage` for the current policy and UTC summary. Updating via `POST /api/admin/ai-usage/policy` requires CSRF, the current revision, and a recent administrator confirmation for `CHANGE_AI_POLICY` with target ID `1`. Supply `liveEnabled`, `dailyLimit` (null for the deployment default), `monthlyBudgetCents`, and the confirmation `token`. Invalid values return HTTP 400, changed revisions or invalid confirmations return 409, and disabled policy editing returns 503.

## Review system status and recovery evidence

Open **Admin Console → System**. Application liveness and database health use the same Spring Boot contributors as Actuator. The admin endpoint returns only a normalized health status. If PostgreSQL is unreachable, the server cannot revalidate administrator sessions and returns HTTP 503 for authenticated admin requests. Use the separately protected operational health probe to diagnose that outage. Public Actuator remains status-only.

Account email shows the configured transport and separate last-send outcomes for registration and password reset. An accepted observation confirms the transport accepted the request. Inbox delivery needs separate provider evidence. Enabled flows without an observation show **Unknown**, and observations become stale after 24 hours. Loading the status makes no provider call. Mail observations store the transport, flow, result, and timestamp.

Record backup or restore evidence only after checking the source. Include the observed time and the result. Backup evidence becomes stale after 48 hours and isolated restore evidence after 30 days. The newest observed entry determines each status. Confirmation and audit distinguish an operator's reported evidence from an automatic provider check. To prove recovery, restore a PostgreSQL logical dump into a separate database and verify schema history, sign-in, journal preservation, and account isolation before recording a passed drill.

The admin API is `GET /api/admin/system`. Record evidence via `POST /api/admin/system/recovery-evidence` with `source`, ISO-8601 `observedAt` including an offset, boolean `succeeded`, and confirmation `token`. Obtain a token for `RECORD_RECOVERY_EVIDENCE` with target ID `1` for `RAILWAY_VOLUME_BACKUP` or `POSTGRES_LOGICAL_BACKUP`, or `2` for `ISOLATED_POSTGRES_RESTORE`. Writes require CSRF. Success returns 201 with an evidence ID, invalid input returns 400, and duplicate evidence or invalid confirmations return 409.

## Manage site settings

Open **Admin Console → Settings**. An administrator can pause invitation registration, turn on read-only maintenance, and publish a site announcement of up to 500 characters. A recent sign-in and a confirmation are required, and each saved revision produces an audit event. Blank announcement text clears the notice.

Pausing invitation registration blocks verification requests and account creation. Existing verification tokens age normally and can be used after reopening if still valid. Reopening only allows invitations when registration email is enabled in the deployment. Maintenance pauses registration, changes to member data, onboarding submissions, and natural-language model requests. Catalog and account reads, manual film filters, sign-in, password recovery, and admin operations remain available. Requests admitted before enabling maintenance may finish.

The public `GET /api/site/status` response contains only invitation availability, the maintenance flag, and announcement text. Pages render announcements as text. Administrators read or update `/api/admin/settings`; writes require CSRF, the current `revision`, both boolean flags, optional `announcement`, and a `token` from `/api/admin/confirmations` for `CHANGE_SITE_SETTINGS` with target ID equal to `revision + 1`. Stale revisions and invalid confirmations return 409. Policy blocks return 503 for affected account operations.

## Source references

- [Official PostgreSQL image](https://hub.docker.com/_/postgres): initialization variables and PostgreSQL 18+ volume layout.
- [PostgreSQL version policy](https://www.postgresql.org/support/versioning/): supported major/minor versions and upgrade boundaries.

The local database configuration is an M0 engineering choice. It does not select a cloud database provider or change the product requirements.
