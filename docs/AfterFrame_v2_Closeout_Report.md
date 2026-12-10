# AfterFrame v2 Stabilization & Release Closeout Report

| Field | Value |
| --- | --- |
| Document ID | AF-C09 (working closeout report; updated incrementally from AF-C00 through AF-C09) |
| Plan | [AfterFrame_v2_Closeout_Plan.md](AfterFrame_v2_Closeout_Plan.md) |
| Baseline commit | `a5609df` on `main` (2026-12-10, after PRs #176 and #178) |
| Live staging | https://afterframefilm.com (Railway Hobby: `web`, `api`, `Postgres`) |
| Status | **In progress — AF-C00 merged; AF-C01 in review; AF-C02–AF-C09 pending** |

---

## 1. Phase Status Summary

| Phase | Scope | Issue | PR(s) | Status |
| --- | --- | --- | --- | --- |
| **AF-C00** | Baseline and inventory | [#179](https://github.com/22sandwich/AfterFrame/issues/179) | [#180](https://github.com/22sandwich/AfterFrame/pull/180) | **Done** |
| **AF-C01** | Dependency and secret hygiene | [#183](https://github.com/22sandwich/AfterFrame/issues/183) | Pending | **In review** |
| **AF-C02** | Security and authorization review | — | — | Pending |
| **AF-C03** | Privacy and data lifecycle | — | — | Pending |
| **AF-C04** | Database performance | — | — | Pending |
| **AF-C05** | Recommendation accuracy and tests | — | — | Pending |
| **AF-C06** | Frontend quality and maintainability | — | — | Pending |
| **AF-C07** | Operations and release readiness | — | — | Pending |
| **AF-C08** | Documentation and portfolio presentation | — | — | Pending |
| **AF-C09** | Final closeout report and release decision | — | — | Pending |

---

## 2. AF-C00 — Baseline Measurements & Inventory

### 2.1 Repository & CI Baseline (2026-12-10)

| Metric | Measured Baseline | Command / Source |
| --- | --- | --- |
| Default branch | `main` at `a5609df` (synced with `origin/main`, clean working tree) | `git status --short --branch` |
| Open Issues / Open PRs | 0 open issues (before [#179](https://github.com/22sandwich/AfterFrame/issues/179)) · 0 open PRs | GitHub repository |
| Tracked files | 218 files (78 backend main `.java`, 12 backend test `.java`, 36 Flyway `.sql`, 39 frontend source files) | `git ls-files` |
| Backend build & unit/integration tests | **PASS** — 87 tests run, 0 failures, 0 errors, 0 skipped, 62 s wall time | `backend/mvnw.cmd -B -ntp clean verify` |
| Frontend install & build | **PASS** — `tsc --noEmit && vite build` in 122 ms; `index.js` = **544.59 kB** (**150.78 kB** gzip, Vite >500 kB warning); `index.css` = 31.89 kB (6.57 kB gzip) | `frontend/npm ci && npm run build` |
| Frontend runtime audit | **0 vulnerabilities** (`--omit=dev`) | `frontend/npm audit --omit=dev` |
| Packaged JAR health smoke check | **PASS** — `HTTP 200`, `{"groups":["liveness","readiness"],"status":"UP"}` (no component details exposed) | `java -jar backend/target/afterframe-backend-0.0.1-SNAPSHOT.jar --server.port=18089` → `GET /actuator/health` |
| CI checks on `main` | `Frontend build` (11 s) + `Backend build and health` (1 m 28 s) | `.github/workflows/ci.yml` |

#### Backend Test Suite Breakdown (Baseline: 87 tests across 12 classes)

| Test Class | Tests | Time |
| --- | ---: | ---: |
| `CatalogApiTest` | 8 | 7.56 s |
| `RecommendationMetadataImportTest` | 2 | 2.55 s |
| `TmdbDirectorPortraitImportTest` | 1 | 2.30 s |
| `TmdbPosterImportTest` | 1 | 2.23 s |
| `WikidataFilmTest` | 6 | 0.01 s |
| `WikidataImportTest` | 4 | 0.01 s |
| `AuthRateLimitFilterTest` | 3 | 0.01 s |
| `EmailRegistrationTest` | 8 | 3.72 s |
| `IdentitySchemaTest` | 4 | 4.29 s |
| `InvitationServiceTest` | 5 | 2.45 s |
| `MemberSessionTest` | 41 | 12.41 s |
| `OpenAiRecommendationInterpreterTest` | 4 | 8.08 s |
| **Total** | **87** | **62 s (full build)** |

---

### 2.2 Complete HTTP Endpoint Inventory (122 endpoints across 30 controllers + Security/Actuator)

Security filter chain (`IdentitySecurity.memberFilterChain`, profile `local-db & !wikidata-import`) enforces default `.anyRequest().denyAll()`, CSRF via `HttpSessionCsrfTokenRepository`, session cookie `AFSESSION`, `AuthRateLimitFilter`, `MemberSessionValidityFilter`, and `MaintenanceModeFilter`.

> **IDOR Review Column:** marks endpoints accepting resource/user IDs that require server-side ownership, friendship, or consent checks in AF-C02.

#### A. Public & Auth Endpoints (17)

| Method | Path | Security Rule | Owning Component | Notes / AF-C02 Focus |
| --- | --- | --- | --- | --- |
| `GET`/`HEAD` | `/actuator/health` | `permitAll` | Spring Actuator | Must not leak datasource/component details |
| `GET`/`HEAD` | `/api/site/status` | `permitAll` | `SiteSettingsController` | Public status + announcement |
| `GET`/`HEAD` | `/api/movies/browse` | `permitAll` | `CatalogController` | Public catalog browse (page/size caps) |
| `GET`/`HEAD` | `/api/movies` | `permitAll` | `CatalogController` | Public catalog search |
| `GET`/`HEAD` | `/api/movies/{id}` | `permitAll` | `CatalogController` | Public film detail |
| `GET`/`HEAD` | `/api/movies/{movieId}/series` | `permitAll` | `SeriesProgressController` | Public series seasons metadata |
| `GET`/`HEAD` | `/api/directors/{id}/movies` | `permitAll` | `CatalogController` | Public director collected films |
| `GET`/`HEAD` | `/api/directors/{id}/portrait` | `permitAll` | `DirectorArtworkController` | Verified reusable portrait only |
| `GET`/`HEAD` | `/api/directors/{id}/portrait/{assetId}` | `permitAll` | `DirectorArtworkController` | Verified reusable portrait asset |
| `GET` | `/api/auth/csrf` | `permitAll` | `MemberSessionController` | Issues CSRF token |
| `POST` | `/api/auth/login` | `permitAll` | `MemberSessionController` | Rate-limited; session fixation rotation |
| `POST` | `/api/auth/logout` | `permitAll` | Spring Security Logout | Deletes `AFSESSION` cookie |
| `POST` | `/api/auth/register/verify-email` | `permitAll` | `RegistrationController` | Rate-limited; hashed token |
| `POST` | `/api/auth/register` | `permitAll` | `RegistrationController` | Rate-limited; atomic single-use invite |
| `POST` | `/api/auth/password-reset/request` | `permitAll` | `PasswordRecoveryController` | Rate-limited; no account enumeration |
| `POST` | `/api/auth/password-reset/confirm` | `permitAll` | `PasswordRecoveryController` | Rate-limited; hashed single-use token |
| `GET` | `/api/auth/session` | `authenticated` | `MemberSessionController` | Current authenticated member |

#### B. Authenticated Member Endpoints (69)

| Method | Path | Security Rule | Owning Controller | IDOR / Ownership Check Target (AF-C02) |
| --- | --- | --- | --- | --- |
| `PUT` | `/api/auth/onboarding` | `authenticated` | `MemberSessionController` | Self only |
| `GET` | `/api/me/profile` | `authenticated` | `MemberProfileController` | Self only |
| `PUT` | `/api/me/profile` | `authenticated` | `MemberProfileController` | Self only |
| `GET` | `/api/me/profile/avatar` | `authenticated` | `MemberProfileController` | Self only |
| `PUT` | `/api/me/profile/avatar` | `authenticated` | `MemberProfileController` | Self only; file size/type validation |
| `DELETE` | `/api/me/profile/avatar` | `authenticated` | `MemberProfileController` | Self only |
| `PUT` | `/api/me/profile/locale` | `authenticated` | `MemberProfileController` | Self only |
| `GET` | `/api/me/movies` | `authenticated` | `ViewingRecordController` | Self private library |
| `GET` | `/api/me/movies/statuses` | `authenticated` | `ViewingRecordController` | Self statuses; `ids` list cap |
| `GET` | `/api/me/directors/{id}/movies` | `authenticated` | `ViewingRecordController` | Self viewing statuses overlay |
| `GET` | `/api/me/movies/{movieId}` | `authenticated` | `ViewingRecordController` | Self private viewing record |
| `PUT` | `/api/me/movies/{movieId}` | `authenticated` | `ViewingRecordController` | Self private viewing record |
| `DELETE` | `/api/me/movies/{movieId}` | `authenticated` | `ViewingRecordController` | Self private viewing record |
| `GET` | `/api/me/movies/{movieId}/journal` | `authenticated` | `ViewingRecordController` | Self private rating + note |
| `PUT` | `/api/me/movies/{movieId}/rating` | `authenticated` | `ViewingRecordController` | Self private rating (0.5–5.0) |
| `DELETE` | `/api/me/movies/{movieId}/rating` | `authenticated` | `ViewingRecordController` | Self private rating |
| `PUT` | `/api/me/movies/{movieId}/note` | `authenticated` | `ViewingRecordController` | Self private note |
| `DELETE` | `/api/me/movies/{movieId}/note` | `authenticated` | `ViewingRecordController` | Self private note |
| `GET` | `/api/me/movies/{movieId}/series-progress` | `authenticated` | `SeriesProgressController` | Self series progress |
| `PUT` | `/api/me/movies/{movieId}/series-progress` | `authenticated` | `SeriesProgressController` | Self series progress |
| `PUT` | `/api/me/seasons/{seasonId}` | `authenticated` | `SeriesProgressController` | Self season progress |
| `DELETE` | `/api/me/seasons/{seasonId}` | `authenticated` | `SeriesProgressController` | Self season progress |
| `GET` | `/api/me/director-affinity` | `authenticated` | `DirectorAffinityController` | Self affinity |
| `PUT` | `/api/me/director-affinity/preferences` | `authenticated` | `DirectorAffinityController` | Self preferences |
| `GET` | `/api/me/cinematic-dna` | `authenticated` | `CinematicDnaController` | Self DNA (films only) |
| `POST` | `/api/me/cinematic-dna/refresh` | `authenticated` | `CinematicDnaController` | Self DNA refresh |
| `PUT` | `/api/me/cinematic-dna/settings` | `authenticated` | `CinematicDnaController` | Self DNA settings |
| `GET` | `/api/me/recommendations/candidates` | `authenticated` | `RecommendationCandidateController` | Self candidates |
| `GET` | `/api/me/recommendations/curated` | `authenticated` | `RecommendationCandidateController` | Self AI curated picks |
| `POST` | `/api/me/recommendations/curated/refresh` | `authenticated` | `RecommendationCandidateController` | Self; AI quota enforced |
| `POST` | `/api/me/recommendations/ask` | `authenticated` | `RecommendationCandidateController` | Self; AI quota enforced |
| `GET` | `/api/me/recommendations/interpret` | `authenticated` | `RecommendationCandidateController` | Self; AI quota enforced |
| `POST` | `/api/me/recommendations/interpret` | `authenticated` | `RecommendationCandidateController` | Self; AI quota enforced |
| `GET` | `/api/me/invitations` | `authenticated` | `MemberInvitationController` | Self issued invitations only |
| `POST` | `/api/me/invitations` | `authenticated` | `MemberInvitationController` | Requires member invite permission |
| `POST` | `/api/me/invitations/{id}/revoke` | `authenticated` | `MemberInvitationController` | **IDOR:** must verify issuer == caller |
| `GET` | `/api/me/collections` | `authenticated` | `CollectionsController` | Own + shared collections only |
| `POST` | `/api/me/collections` | `authenticated` | `CollectionsController` | Self as owner |
| `GET` | `/api/me/collections/{id}` | `authenticated` | `CollectionsController` | **IDOR:** owner or invited member only |
| `PUT` | `/api/me/collections/{id}` | `authenticated` | `CollectionsController` | **IDOR:** owner only |
| `DELETE` | `/api/me/collections/{id}` | `authenticated` | `CollectionsController` | **IDOR:** owner only |
| `POST` | `/api/me/collections/{id}/items` | `authenticated` | `CollectionsController` | **IDOR:** owner or editor collaborator only |
| `DELETE` | `/api/me/collections/{id}/items/{movieId}` | `authenticated` | `CollectionsController` | **IDOR:** owner or editor collaborator only |
| `PUT` | `/api/me/collections/{id}/items/order` | `authenticated` | `CollectionsController` | **IDOR:** owner or editor collaborator only |
| `PUT` | `/api/me/collections/{id}/members` | `authenticated` | `CollectionsController` | **IDOR:** owner only; target must be friend |
| `DELETE` | `/api/me/collections/{id}/leave` | `authenticated` | `CollectionsController` | **IDOR:** collaborator leaving own membership |
| `DELETE` | `/api/me/collections/{id}/members/{userId}` | `authenticated` | `CollectionsController` | **IDOR:** owner removing collaborator |
| `GET` | `/api/me/movies/{movieId}/collections` | `authenticated` | `CollectionsController` | Own/editable collections only |
| `GET` | `/api/me/taste-grids` | `authenticated` | `TasteGridController` | Self grids only |
| `POST` | `/api/me/taste-grids` | `authenticated` | `TasteGridController` | Self only |
| `GET` | `/api/me/taste-grids/{id}` | `authenticated` | `TasteGridController` | **IDOR:** owner only (unless shared policy) |
| `PUT` | `/api/me/taste-grids/{id}` | `authenticated` | `TasteGridController` | **IDOR:** owner only |
| `DELETE` | `/api/me/taste-grids/{id}` | `authenticated` | `TasteGridController` | **IDOR:** owner only |
| `GET` | `/api/me/friends` | `authenticated` | `FriendsController` | Self friendships/requests only |
| `PUT` | `/api/me/friends/sharing` | `authenticated` | `FriendsController` | Self sharing preference |
| `GET` | `/api/me/movies/{movieId}/friend-ratings` | `authenticated` | `FriendsController` | **IDOR:** accepted friends with sharing enabled only; never notes |
| `GET` | `/api/me/friends/search` | `authenticated` | `FriendsController` | Must not leak emails or private fields |
| `POST` | `/api/me/friends/requests` | `authenticated` | `FriendsController` | Self as requester; no self-friend |
| `POST` | `/api/me/friends/requests/{otherUserId}/accept` | `authenticated` | `FriendsController` | **IDOR:** caller must be recipient |
| `POST` | `/api/me/friends/requests/{otherUserId}/decline` | `authenticated` | `FriendsController` | **IDOR:** caller must be recipient |
| `DELETE` | `/api/me/friends/requests/{otherUserId}` | `authenticated` | `FriendsController` | **IDOR:** caller must be requester |
| `DELETE` | `/api/me/friends/{otherUserId}` | `authenticated` | `FriendsController` | **IDOR:** caller must be party to friendship |
| `GET` | `/api/members/{id}` | `authenticated` | `FriendsController` | **IDOR:** verify what non-friends vs friends can see |
| `GET` | `/api/members/{id}/avatar` | `authenticated` | `FriendsController` | **IDOR:** verify avatar visibility rules |
| `GET` | `/api/me/friends/{friendId}/compatibility` | `authenticated` | `FilmCompatibilityController` | **IDOR:** accepted friend + sharing consent |
| `GET` | `/api/me/friends/{friendId}/match` | `authenticated` | `MovieMatchController` | **IDOR:** accepted friend + match consent |
| `PUT` | `/api/me/friends/{friendId}/match/consent` | `authenticated` | `MovieMatchController` | **IDOR:** accepted friend; updates caller's consent only |
| `GET` | `/api/me/friends/{friendId}/match/preview` | `authenticated` | `MovieMatchController` | **IDOR:** accepted friend + mutual consent |
| `POST` | `/api/me/friends/{friendId}/match` | `authenticated` | `MovieMatchController` | **IDOR:** accepted friend + mutual consent |

#### C. Admin Endpoints (36 — all under `/api/admin/**` → `hasRole("ADMIN")`)

| Method | Path | Owning Controller | Notes / AF-C02 Focus |
| --- | --- | --- | --- |
| `GET` | `/api/admin/session` | `AdminSessionController` | Admin session check |
| `GET` | `/api/admin/overview` | `AdminOverviewController` | Aggregate counts only (no private notes) |
| `GET` | `/api/admin/audit-logs` | `AdminOperationsController` | Paginated audit trail |
| `POST` | `/api/admin/confirmations` | `AdminOperationsController` | Recent-sign-in confirmation token |
| `GET` | `/api/admin/invitations` | `AdminInvitationController` | Admin invitation listing |
| `POST` | `/api/admin/invitations` | `AdminInvitationController` | Issue invitation |
| `POST` | `/api/admin/invitations/{id}/revoke` | `AdminInvitationController` | Revoke invitation + audit |
| `GET` | `/api/admin/users` | `AdminUsersController` | User directory (no private notes/ratings) |
| `GET` | `/api/admin/users/{id}` | `AdminUsersController` | User detail (verify no private journal leakage) |
| `POST` | `/api/admin/users/{id}/disable` | `AdminUsersController` | Confirmation + audit + session invalidation |
| `POST` | `/api/admin/users/{id}/restore` | `AdminUsersController` | Confirmation + audit |
| `PUT` | `/api/admin/users/{id}/ai-quota` | `AdminUsersController` | Quota update + audit |
| `PUT` | `/api/admin/users/{id}/invite-permission` | `AdminUsersController` | Permission update + audit |
| `GET` | `/api/admin/ai-usage` | `AdminAiUsageController` | Usage aggregates (verify no private prompts leaked) |
| `POST` | `/api/admin/ai-usage/policy` | `AdminAiUsageController` | Policy update + confirmation + audit |
| `GET` | `/api/admin/assets/coverage` | `AdminAssetController` | Artwork rights coverage |
| `GET` | `/api/admin/assets` | `AdminAssetController` | Asset register list |
| `GET` | `/api/admin/assets/{id}` | `AdminAssetController` | Asset detail |
| `POST` | `/api/admin/assets` | `AdminAssetController` | Register asset |
| `POST` | `/api/admin/assets/{id}/approve` | `AdminAssetController` | Approve asset + audit |
| `POST` | `/api/admin/assets/{id}/withdraw` | `AdminAssetController` | Withdraw asset + audit |
| `GET` | `/api/admin/catalog/movies` | `AdminCatalogController` | Catalog movie list |
| `GET` | `/api/admin/catalog/directors` | `AdminCatalogController` | Catalog director list |
| `GET` | `/api/admin/catalog/movies/{id}` | `AdminCatalogController` | Movie edit detail |
| `GET` | `/api/admin/catalog/directors/{id}` | `AdminCatalogController` | Director edit detail |
| `PATCH` | `/api/admin/catalog/movies/{id}` | `AdminCatalogController` | Edit movie + audit |
| `PATCH` | `/api/admin/catalog/directors/{id}` | `AdminCatalogController` | Edit director + audit |
| `GET` | `/api/admin/catalog/imports` | `AdminCatalogImportController` | Import job list |
| `GET` | `/api/admin/catalog/imports/{id}` | `AdminCatalogImportController` | Import job detail |
| `POST` | `/api/admin/catalog/imports` | `AdminCatalogImportController` | Start import job |
| `POST` | `/api/admin/catalog/imports/{id}/resume` | `AdminCatalogImportController` | Resume import job |
| `POST` | `/api/admin/catalog/imports/{id}/apply` | `AdminCatalogImportController` | Apply import job + confirmation |
| `GET` | `/api/admin/system` | `AdminSystemController` | Health, mail delivery, backup/recovery evidence |
| `POST` | `/api/admin/system/recovery-evidence` | `AdminSystemController` | Record evidence + confirmation (5-min recent sign-in) |
| `GET` | `/api/admin/settings` | `SiteSettingsController` | Site settings |
| `POST` | `/api/admin/settings` | `SiteSettingsController` | Update settings + confirmation + audit |

---

### 2.3 Flyway Migration Inventory (V1–V36)

| Version | Migration File | Area |
| --- | --- | --- |
| V1 | `V1__create_film_catalog.sql` | Core movies & directors catalog |
| V2 | `V2__add_wikidata_import_metadata.sql` | Wikidata QIDs & source metadata |
| V3 | `V3__create_users_and_invitations.sql` | Users & hashed single-use invitations |
| V4 | `V4__create_registration_verifications.sql` | Email verification tokens |
| V5 | `V5__create_password_resets.sql` | Password reset tokens |
| V6 | `V6__create_user_movies.sql` | Personal viewing status records |
| V7 | `V7__create_private_ratings_and_notes.sql` | Private half-star ratings & notes |
| V8 | `V8__create_openai_request_usage.sql` | Per-user AI request quota tracking |
| V9 | `V9__track_member_onboarding.sql` | Member onboarding flag |
| V10 | `V10__add_private_member_profile.sql` | Profile display name & avatar |
| V11 | `V11__create_admin_audit_and_confirmations.sql` | Admin audit logs & confirmation tokens |
| V12 | `V12__track_catalog_edits.sql` | Catalog edit history |
| V13 | `V13__create_catalog_import_jobs.sql` | Async catalog import jobs |
| V14 | `V14__create_catalog_asset_rights_register.sql` | Artwork rights & review register |
| V15 | `V15__record_ai_usage_and_policy.sql` | AI usage policy & telemetry |
| V16 | `V16__record_system_health_evidence.sql` | Backup & recovery evidence records |
| V17 | `V17__add_site_settings.sql` | Registration/maintenance/announcement settings |
| V18 | `V18__create_recommendation_metadata_tables.sql` | Wikidata features & IMDb ratings tables |
| V19 | `V19__create_ai_recommendation_cache.sql` | Curated AI recommendation cache |
| V20 | `V20__create_movie_posters_table.sql` | Movie poster URLs |
| V21 | `V21__add_catalog_search_trgm_indexes.sql` | `pg_trgm` catalog title search indexes |
| V22 | `V22__add_user_ai_daily_limit.sql` | Per-user daily AI limit override |
| V23 | `V23__create_director_portraits_table.sql` | Director portraits |
| V24 | `V24__add_locale_preferences_and_cache_locale.sql` | User locale & localized AI cache |
| V25 | `V25__add_director_affinity_preferences.sql` | Director affinity nav/visibility settings |
| V26 | `V26__create_friendships_table.sql` | Friend requests & accepted friendships |
| V27 | `V27__add_ratings_share_preference.sql` | Friend ratings sharing opt-in |
| V28 | `V28__add_movie_match_consent.sql` | Per-friend Movie Match mutual consent |
| V29 | `V29__add_director_search_trgm_index.sql` | `pg_trgm` director search index |
| V30 | `V30__create_director_name_variants.sql` | Multilingual director name aliases |
| V31 | `V31__allow_zh_cn_locale.sql` | `zh-CN` locale constraint update |
| V32 | `V32__add_member_invite_permission.sql` | Member invite issuance permission |
| V33 | `V33__create_collections_tables.sql` | Personal & collaborative collections |
| V34 | `V34__create_cinematic_dna_tables.sql` | Cinematic DNA profile & settings |
| V35 | `V35__create_taste_grids_tables.sql` | Taste Grid (3x3 / 5x5) tables |
| V36 | `V36__add_series_anime_documentary_support.sql` | Media types, `series_details`, seasons & progress |

---

## 3. AF-C01 — Dependency & Secret Hygiene

| Check | Scope | Result |
| --- | --- | --- |
| `npm audit` (all dependencies, incl. dev) | `frontend/package-lock.json` | **0 vulnerabilities** |
| Maven dependency & BOM review | `backend/pom.xml` | `spring-boot-starter-parent` **4.1.3** + `spring-ai-bom` **2.0.3**; all 12 dependencies are BOM-managed with zero unpinned or shadowed versions |
| Working-tree secret scan | All tracked text files (`git ls-files`) | **0 hits** (OpenAI, Resend, GitHub, AWS, private key, and live Postgres credential patterns) |
| Full Git history secret scan | `git log --all -E -G` across all commits | **0 hits** across all 6 credential patterns |
| Environment & config hygiene | `.gitignore`, `.env.example`, `backend/src/main/resources/application*.properties` | `.env` / `.env.*` git-ignored; `.env.example` uses placeholder only; `application-local-db.properties` uses `${POSTGRES_PASSWORD:}` |
| GitHub Actions pinning | `.github/workflows/ci.yml` | All third-party actions pinned by full 40-char commit SHA; `permissions: contents: read` |
| Automated dependency updates | `.github/dependabot.yml` | Configured weekly for `maven` (`/backend`), `npm` (`/frontend`), and `github-actions` (`/`) with grouped minor/patch updates |

> **Note:** Full NVD/OWASP CVE scanning for transitive Maven JARs was not run via an external scanner locally; ongoing vulnerability monitoring is delegated to GitHub Dependabot (`.github/dependabot.yml`) on the current Spring Boot 4.1.3 / Spring AI 2.0.3 BOMs.
