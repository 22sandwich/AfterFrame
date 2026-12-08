# AF-03 System Architecture and Data Design

Source: `03_AfterFrame_系统架构与数据设计_v1.0.docx` · v1.0 · 2026-10-09 · Design baseline for review.
English Markdown adaptation: 2026-11-09. See the [reading index](README.md) for decision status. Logical models, suggested tools, and draft APIs below do not constitute implemented schemas or frozen contracts.

## 01 Architecture and technology baseline

Use a modular monolith. The React frontend calls only the Spring Boot API; the backend owns authentication, business rules, and third-party access. PostgreSQL persists shared film facts and account-private records. v1.0 does not use microservices, a message bus, or a vector database.

| Layer | Recommended components | Responsibility |
| --- | --- | --- |
| Web | React / TypeScript / Vite | Pages, routing, form validation, interaction; no server secrets. |
| API | Java 21 / Spring Boot | REST, authentication, transactions, recommendation orchestration, authorization. |
| Data | PostgreSQL / Spring Data JPA / Flyway | Relationships, indexes, migrations, necessary audit fields. |
| Agent | Spring AI / one LLM | Language understanding, tool selection, explanations; no direct database access or permission decisions. |
| External | Wikidata / Metatake / Wikimedia | Film facts, limited review enrichment, verified reusable images respectively. |
| Runtime | Docker / selected hosting platform | Environment isolation, secret injection, monitoring, automatic deployment, backups. Hosting is not selected yet. |

Call path: Web → REST Controllers → Movie / Director / Library / Identity / Recommendation Services → Repositories (PostgreSQL).

External adapters: `WikidataProvider`, `MetatakeClient`, `PosterProvider`. The Agent calls existing services through a restricted Tool Adapter and never bypasses authorization.

## 02 v1.0 logical domain model

| Entity/table | Logical fields | Constraints and relationships |
| --- | --- | --- |
| `users` | `id`, `email`, `password_hash`, `email_verified_at`, `role`, `status`, `created_at` | Finalized accounts require a verified email and a password hash. Email uniqueness is case-insensitive. |
| `invitations` | `id`, `code_hash`, `created_by`, `created_at`, `expires_at`, `used_at`, `used_by`, `revoked_at` | Store unique SHA-256 digests of high-entropy codes. Redemption and account creation share one transaction. |
| `registration_verifications` | `invitation_id`, `email`, `token_hash`, `requested_at`, `expires_at` | At most one pending verification per invitation. The token digest is unique, and account creation consumes it in the same transaction. |
| `password_resets` | `user_id`, `token_hash`, `requested_at`, `expires_at` | At most one pending reset per account. The token digest is unique. A successful reset consumes it and advances the user's credential version in the same transaction. |
| `movies` | `id`, `wikidata_qid`, `title`, `original_title`, `year`, `runtime` | Internal primary key; Wikidata QID unique when present. |
| `movie_external_ids` | `movie_id`, `provider`, `external_id` | Composite uniqueness; changing providers must not contaminate the internal key. |
| `directors` | `id`, `wikidata_qid`, `display_name` | Wikidata QID unique when present. |
| `movie_directors` | `movie_id`, `director_id` | Many-to-many; composite key or uniqueness. |
| `user_movies` | `user_id`, `movie_id`, `status`, `watched_on` | Unique per user/film; service layer defines status and viewing date rules. |
| `movie_ratings` | `user_id`, `movie_id`, `half_stars` | Unique per user/film; integer values 1–10 represent 0.5–5 stars. |
| `reviews` | `user_id`, `movie_id`, `body` | One owner-only note per user/film. Sharing is a future concern. |
| `movie_assets` | `movie_id`, `uri`, `source`, `author`, `license`, `license_url`, `review_state` | Only `VERIFIED` real images may be displayed; retain attribution/rights. |
| `recommendation_events` | `id`, `user_id`, `request`, `candidate_ids`, `cost`, `created_at` | Minimize storage and bound retention; omit unnecessary sensitive raw text. |

Suggested indexes: `movies(wikidata_qid)`, `movie_external_ids(provider, external_id)`, `movie_directors(director_id, movie_id)`, `user_movies(user_id, status)`, `reviews(user_id, movie_id)`. Final indexes depend on query plans.

## 03 Services and external data contracts

### 3.1 Wikidata and film normalization

- Use Wikidata QID as an external identity and `movies.id` as the internal key. Read directors from P57 and optional IMDb IDs from P345.
- Store available English, Chinese, and Spanish labels and aliases as searchable title variants alongside the original-title claims. For Chinese and Spanish, keep regional language tags supplied by Wikidata. Leave absent variants empty.
- Disambiguate using multilingual aliases, release year, and director. Multiple candidates or low confidence require manual confirmation or an explicit message, never a forced merge.
- Support batch preloading and on-demand caching; respect query-service traffic/timeouts and retain sources and update times.

### 3.2 Optional Metatake enrichment

- Use REST to search film slugs and retrieve film records, TakeScore, and Kindred Films. Consume only content within the original-content permission scope and retain backlinks and authorization information.
- Cross-check title + year + director. Do not treat Metatake or TMDB-derived images/metadata as independently authorized resources.
- Use strict timeouts, backoff, rate limits, and short-term caching. Fall back on failure, no match, or uncleared rights. No systematic full mirroring.

### 3.3 Poster resources

`PosterService`: verified Commons/other licensed assets → self-owned text cover. Retain author, source page, license, and display-review status for each asset. Block unknown rights. Do not copy Wikipedia fair-use posters by default or call the TMDB image CDN.

These are source-baseline integration constraints, not a current license verification; see [AF-05](05-data-sources-and-compliance.md).

## 04 Recommendation engine and Agent

1. Use the authenticated principal to obtain personal watched films, ratings, and preferences. A new user may supply 3–5 favorite films for cold start.
2. Generate candidates from collected film/director information and available Metatake Kindred Films, with a baseline strategy when external data is missing.
3. Backend services validate hard constraints (watched films, runtime, excluded genres), rank by preferences/director/relatedness, and control diversity.
4. Spring AI tools read candidates and sources, then produce 3–5 recommendations with reasons, evidence/uncertainty, and spoiler restrictions. Saving to the watchlist requires user confirmation.

Experimental weights: personal preference 35%, director 25%, Metatake 20%, other 20%. This is a hypothesis for testing, not an approved formula. Missing features should not automatically score zero; redistribute available signals and record fallback behavior.

On 2026-12-09, the owner confirmed an updated noncommercial ranking plan while Metatake remains disabled (not yet implemented): enrich catalog films from Wikidata (CC0) with genres (`P136`), countries (`P495`), original languages (`P364`), and key credits (`P58`/`P161`); import IMDb Non-Commercial Datasets (`title.ratings.tsv.gz`) strictly as an internal Bayesian quality prior; apply Bayesian smoothing to director rating averages; redistribute weights when signals are missing; and apply per-page director diversity capping so one director cannot dominate the first page. Weights remain experimental and replaceable, and watched exclusion, hard-constraint validation, and server-side ownership isolation remain unchanged.

### Suggested restricted tool contracts

| Tool | Input → output | Security constraint |
| --- | --- | --- |
| `getMyViewingProfile` | Current session → watched films, ratings, authorized note summaries | Derive user from server authentication context; model cannot choose arbitrary `userId`. |
| `findMovieCandidates` | Constraints/seed films → candidate IDs/sources | Allowlisted fields, bounded output size. |
| `getMovieEvidence` | Candidate IDs → facts/review evidence | Treat external text as untrusted; expose no credentials to the model. |
| `saveToWatchlist` | Film ID → status | In v1.0, execute only after explicit interaction confirmation. |

## 05 Draft APIs and security

| Draft endpoint | Purpose or access |
| --- | --- |
| `POST /api/auth/register` | Invitation registration; visitor-accessible with strict rate limiting. |
| `POST /api/auth/login`, `POST /api/auth/logout` | Establish an email/password session or end it. The source abbreviates the second route as `logout`. |
| `GET /api/movies?query=` | Film search; return only permitted data. |
| `GET /api/movies/{id}` | Film facts, director links, image authorization status. |
| `GET /api/directors/{id}/movies`, `GET /api/me/directors/{id}/movies` | Public collected films and the authenticated member's filtered collection with viewing status. |
| `PUT /api/me/movies/{movieId}` | Watched/watchlist status and viewing date. |
| `GET /api/me/movies/{movieId}/journal`, `PUT` / `DELETE` on `/rating` and `/note` | Read and manage the authenticated member's private film rating and note. |
| `GET /api/me/recommendations/candidates` | List eligible catalog films for the authenticated member. |
| `POST /api/me/recommendations/interpret` | Interpret a supported request in the local simulator and return a runtime constraint. |
| `POST /api/me/recommendations` | Personal recommendations with request/cost caps. |
| `POST /api/admin/invitations` | Administrator issues random invitation codes; server-side RBAC. |

- Session cookies use `Secure`, `HttpOnly`, and `SameSite`. Cookie-based authentication requires CSRF protection. Use HTTPS, a CORS allowlist, and login/registration/Agent rate limits.
- Database credentials and LLM keys remain server-side; redact logs. Automated tests cover registration, invitations, permissions, deletion, and budget overruns.
- CI runs unit tests, database integration tests, migration validation, and builds. Deployment retains rollback and recoverable backups.

### M2 invitation registration API

These endpoints are opt-in in the local database web profile. [Local configuration](local-development.md#configure-registration-email) describes SMTP setup. The service checks the invitation in both steps, and only the token recipient can finish registration.

| Route | JSON request | Outcome |
| --- | --- | --- |
| `POST /api/auth/register/verify-email` | `invitationCode`, `email` | Returns 202 for an eligible, unavailable, or recently used invitation code. An eligible request sends a token. Invalid email returns 400. Mail delivery failure returns 503. |
| `POST /api/auth/register` | `verificationToken`, `password` | Creates a member account and returns 201. A password outside 8–128 characters or an invalid token returns 400. An existing account for the verified address returns 409. |

Each invitation allows at most one send attempt per minute. An accepted resend replaces the previous token. Tokens expire at the earlier of the configured verification lifetime or the invitation expiry. The local default is 30 minutes. Passwords use versioned PBKDF2-HMAC-SHA-256 hashes. Registration returns no session. Deployment still needs request throttling at the public boundary and cleanup of expired verification records.

### M2 member session API

The local database web profile supports server-side member sessions. The film and director read endpoints remain public.

| Route | Outcome |
| --- | --- |
| `GET /api/auth/csrf` | Returns `headerName` and `token` for the session. Send that header on login, registration, and logout POST requests. A missing or invalid token returns 403. |
| `POST /api/auth/login` | Accepts `email` and `password`. Returns the member's `id`, `email`, and `role`, rotates the session ID, and clears the previous CSRF token. Invalid credentials or a disabled account return 401. |
| `GET /api/auth/session` | Returns the current member's `id`, `email`, `role`, and `onboardingPending`. Login returns the same shape. A missing or expired session returns 401. |
| `PUT /api/auth/onboarding` | Complete the optional first-sign-in flow with `{"selections":[{"movieId":1,"status":"WATCHED","rating":4.5}]}`, or skip with an empty selection list. Requires the current member session and CSRF token. Returns 204 on completion, skip, or a replay after completion. |
| `POST /api/auth/logout` | Invalidates the current session, clears the session cookie, and returns 204. |

Fetch a fresh CSRF token after signing in or out. Sessions expire after 30 minutes of inactivity and are kept in the local application process. The `AFSESSION` cookie uses `HttpOnly` and `SameSite=Lax`. Loopback HTTP uses the development cookie setting. HTTPS deployments must enable the secure cookie setting and configure request throttling at the public boundary.

Flyway V9 gives existing accounts a completed onboarding state. Accounts created through a verified invitation start pending. The server clears that flag and saves the selections in the same transaction. A duplicate selection or invalid rating produces 400, and an unavailable film produces 404. A failed save lets the member retry without partial records. The pending flag is durable per account.

### M5 private account profile

`GET /api/me/profile` returns the authenticated member's optional `displayName` and `hasAvatar` flag. The member session returns the same profile for the account navigation. `PUT /api/me/profile` sets or clears the name. Profile requests never take a target member ID.

`GET /api/me/profile/avatar` returns a private, non-cacheable PNG, or 404 when no avatar exists. `PUT` on the same route accepts a JPEG or PNG body of up to 2 MiB and 4096 pixels per side. The backend validates and decodes the image, then stores a PNG with a longest edge up to 192 pixels without the upload's original metadata. `DELETE` clears it. Writes require the member's session and CSRF token. Flyway V10 adds nullable fields to existing accounts.

### M2 password reset API

Both POST requests require the same session cookie and CSRF header as registration. The reset feature is opt-in using the [local email configuration](local-development.md#configure-password-reset).

| Route | JSON request | Outcome |
| --- | --- | --- |
| `POST /api/auth/password-reset/request` | `email` | Returns 202 with an empty body for syntactically valid addresses. Active members receive mail at the stored verified address. The request queues delivery and does not indicate account existence or delivery success. |
| `POST /api/auth/password-reset/confirm` | `token`, `password` | Returns 204 after changing the password. An invalid, expired, or used token or a password outside 8–128 characters returns 400. |

Each account allows at most one reset email per minute. An accepted resend replaces the previous token. The local validity default is 30 minutes. The link uses the configured frontend origin and carries its token in the URL fragment. The page clears the fragment and submits the token in the confirmation body. A password change does not create a session. Existing sessions are rejected on their next request when their credential version no longer matches.

### M5 Admin Console access

The existing React app serves `/admin` and `/admin/overview`, with `/admin/invitations` retaining its existing route. The console checks `GET /api/admin/session` before rendering its navigation. An active administrator receives an empty 204 response with `Cache-Control: no-store`. Guests receive 401 and signed-in members receive 403.

The Spring Security member chain requires the ADMIN role for the entire `/api/admin` namespace. The validity filter checks the active status, credential version, and current role against PostgreSQL. If any of these no longer match, the session is invalidated. Administrator controllers are available only in the database-backed web runtime and the standalone security chain denies the administrator namespace. Existing session-based CSRF protection applies to writes. Account-private queries continue to derive ownership from the signed-in account.

### M5 Admin Console audit and confirmations

`GET /api/admin/audit-logs` lists up to 25 events at a time, newest ID first. Optional filters are `action`, `actorId`, inclusive UTC calendar dates `from` and `to`, and the `beforeId` cursor. The response contains numbered actor and target IDs, an allowlisted action and result, a server request ID, and timestamp. It carries no account emails, credentials, invitation codes, request bodies, or journal content.

`POST /api/admin/confirmations` accepts an allowlisted `action` and positive `targetId`, and returns a token and expiry. The server derives the change from the action. It stores token and session digests and accepts each token once, for that administrator, session, target, and change. Confirmation expires in two minutes. A new confirmation replaces the previous one in the session and clears expired rows. Disabling an account requires sign-in within five minutes. The action handler remains responsible for authorization and checking the current target state before mutation.

Flyway V11 creates the audit and confirmation tables. Write handlers consume confirmation, apply the mutation, and record success in one transaction. PostgreSQL rejects ordinary updates, deletes, and truncation of audit events. The audit retention policy remains open for review before broader rollout. The console shows new invitation issuance and revocation events from [Issue #68](https://github.com/22sandwich/AfterFrame/issues/68) onward.

### M5 administrator overview

`GET /api/admin/overview` returns total, active, and disabled accounts, film and director counts, and the exact count of rows with `WATCHED` status. Account totals include administrators. Following the owner's approval for [Issue #70](https://github.com/22sandwich/AfterFrame/issues/70), the watched total is visible even to an administrator of a small trial. The endpoint accepts no filters, returns only site-wide counts, and sends `Cache-Control: no-store`. AI usage reports `UNAVAILABLE` until reliable metering is delivered.

### M5 administrator catalog

The English Catalog section lists films and directors over `GET /api/admin/catalog/movies` and `/directors`. Lists accept a literal search and `beforeId` cursor and return up to 25 entries. Film search includes stored title variants. The film `quality` filter finds missing year, missing runtime, missing director links, or a matching normalized title and known year on another film. Possible duplicates stay separate for review.

GET and PATCH on the respective item routes use the internal ID. A PATCH includes the current revision and changed fields after review. Films allow title, original title, year, and runtime edits. Directors allow name edits. Optional fields can be explicitly set to unknown. Stale edits return 409. Successful changes preserve internal IDs and relationships and record an audit event in the same transaction.

Flyway V12 records edited fields and the last edit time alongside existing source metadata. The Wikidata importer updates unedited fields and source facts while preserving manual corrections, including values explicitly set to unknown.

### M2 administrator invitation API

The service checks the authenticated account's current administrator role for all invitation operations. Issuance and revocation require CSRF protection. The [local administrator setup](local-development.md#bootstrap-the-first-administrator) documents the one-off first-account command.

| Route | Outcome |
| --- | --- |
| `GET /api/admin/invitations` | Lists invitation IDs, timestamps, and current status. Pages contain up to 25 items. Pass the response's `nextBeforeId` as `beforeId` to load older entries. |
| `POST /api/admin/invitations` | Accepts positive whole-number `expiresInHours`. Returns 201 with `id`, `code`, and `expiresAt`. The code is returned only in this response. |
| `POST /api/admin/invitations/{id}/revoke` | Accepts the `token` returned by `POST /api/admin/confirmations` for action `REVOKE_INVITATION` and this invitation ID. Returns 204 when revoked, or 409 if the confirmation is invalid or the invitation is inactive. |

Guest requests to the list return 401. Signed-in members without administrator permission receive 403. A successful issue or revocation is stored with numeric invitation and administrator IDs in the same database transaction as the invitation change. The database calculates status as active, redeemed, revoked, or expired.

### M5 administrator user directory

The `/admin/users` directory calls `GET /api/admin/users`. It supports a case-insensitive literal email fragment or an exact numeric account ID in `query`, an optional `ACTIVE` or `DISABLED` status, and `beforeId` paging with up to 25 results. `GET /api/admin/users/{id}` returns the same limited fields: account ID, email, role, status, registration time, and email verification time.

`POST /api/admin/users/{id}/disable` and `/restore` accept the corresponding confirmation `token`. Only member accounts can change state. Confirmations bind to the target account's credential version, so a token from before a disable and restore cycle cannot change the account again. Each transition increments the version, invalidating older sessions. Disable clears pending password reset credentials. The confirmation, status change, any reset deletion, and audit record commit together. A conflicting transition returns 409.

### M2 private viewing records API

The authenticated session supplies the owner for every read and write, including administrator sessions. A member has at most one record per catalog film. A record is either `WATCHED` or `WATCHLIST`. A viewing date is optional for `WATCHED`, and switching to `WATCHLIST` clears it.

| Route | Outcome |
| --- | --- |
| `GET /api/me/movies` | Lists the current member's records and film titles, most recently changed first. Optional parameters are `status` and zero-based `page`. Pages contain up to 25 films. The response includes `items`, `page`, `hasMore`, `totalItems`, and `totalPages`. Totals reflect only the member's records that match the filter. |
| `GET /api/me/movies/{movieId}` | Returns the member's record or 204 when no owned record exists. |
| `PUT /api/me/movies/{movieId}` | Accepts `status` and an optional ISO date `watchedOn`. Returns the saved record, 400 for invalid input, or 404 for a film absent from the catalog. |
| `DELETE /api/me/movies/{movieId}` | Removes the member's record if present and returns 204. |

Guests receive 401 when reading private records. Changes require a valid CSRF header and an authenticated session. Public catalog responses do not include member records.

My films supports numbered links and direct page jumps. Navigation keeps the active viewing-status filter, and selecting another filter opens page one.

#### Member director films

`GET /api/me/directors/{id}/movies` returns the same director facts and collected-film page as the public route, plus a `viewingStatuses` map keyed by film ID. The map contains only the current member's saved statuses for that page. The optional `status` filter accepts `WATCHED` or `WATCHLIST` and applies before calculating totals and selecting the page. The response covers films collected by AfterFrame. Guests use the public route.

Both routes include `totalItems` and `totalPages` inside `collectedFilms`. The director page displays up to 12 collected films and supports numbered links and direct page jumps. Navigation retains the current viewing-status filter. Changing the filter opens page one.

### M2 private ratings and notes API

Flyway V7 stores ratings and notes separately from viewing status. Each is keyed by the current session's user ID and film ID. Removing a viewing record leaves both journal fields intact. A member with the administrator role can access only their own journal entries.

| Route | Outcome |
| --- | --- |
| `GET /api/me/movies/{movieId}/journal` | Returns `{rating, note}` with null for an unset field, or 204 when both are unset. |
| `PUT /api/me/movies/{movieId}/rating` | Accepts `{"rating": 3.5}` and returns 204. The allowed range is 0.5–5 in increments of 0.5. |
| `PUT /api/me/movies/{movieId}/note` | Accepts `{"note": "Worth revisiting."}` and returns 204. Stores nonblank plain text of up to 10,000 Unicode characters. |
| `DELETE /api/me/movies/{movieId}/rating` or `/note` | Clears just the applicable field and returns 204, including when the field was already unset. |

Writes require CSRF protection. Invalid IDs or input return 400, saving an unknown catalog film returns 404, and guest reads return 401. Private responses disallow caching. Public catalog responses omit both fields.

### M3 candidate eligibility API

`GET /api/me/recommendations/candidates` requires a member session and uses its owner ID. It excludes the member's Watched films before pagination. Watchlist films remain eligible. The optional `maxRuntimeMinutes` query parameter is a positive whole number. When set, a film must have a known runtime at or below that limit. Omitting the parameter permits unknown runtimes.

The response uses the catalog film page shape with `items`, `page`, `size`, `hasMore`, `totalItems`, and `totalPages`. Totals reflect the signed-in member's eligible films after the viewing-status and runtime filters. It contains film facts and director links. The page is zero-based and defaults to 0. Size defaults to 25 and accepts values from 1 to 100. An empty page returns 200 with `items: []` and `hasMore: false`. Invalid parameters return 400 and guests receive 401. Private responses disallow caching.

The Recommendations page shows six films per page. Members can use Previous and Next, select a numbered page, or enter a page number. Navigation retains the active runtime limit and fetches candidates without another model request. Applying a new runtime limit opens the first page.

#### M3 baseline ranking

Eligible films are sorted before pagination using the current member's ratings of other films. For each candidate director, average the member's ratings of that director's other films. For a film with several directors, use the highest available average. A film with no rating evidence uses the scale midpoint (2.75 stars) for ordering. Equal scores are sorted by internal film ID. The API returns film facts and director links and keeps ratings and preference scores on the server.

This provisional rule uses local catalog data, viewing status, and ratings. The [pre-trial experiment](04-delivery-and-acceptance.md#pre-trial-homepage-onboarding-and-ranking-scope) breaks equal rating-based scores by whether a candidate shares a director with another film on the current member's Watchlist. Film ID resolves further ties. The existing rating-based score remains the primary sort key. The broader 35/25/20/20 hypothesis remains open.

#### M4 recommendation evidence

The candidate page also returns `maxRuntimeMinutes` (null when no limit is active) and a `directorEvidence` map for the current page. Each entry maps a film ID to the director ID and count of other films whose ratings support that candidate's above-midpoint preference score. A tie between directors uses the lower director ID. Evidence comes from the same query and member session that determine the ranking. Rating values and preference scores stay on the server.

Cards verify the film's known runtime against the active limit and link to the director when there is rating evidence. If an older candidate response omits the applied limit, the page checks the returned runtime against the limit submitted with the query. A card without more specific evidence labels the film unwatched in the member's records. These explanations use local facts and viewing data, with no plot text.

The recommendation page also returns `watchlistEvidence`, a map from a displayed film ID to a matching director ID. An entry appears only when that candidate moves ahead of an eligible film with the same baseline score and a lower film ID. This comparison happens before pagination. The card says that another film by the linked director is on the member's Watchlist. Only the director ID is used in the response.

### M4 simulated recommendation requests

`POST /api/me/recommendations/interpret` requires a signed-in member and a valid CSRF header. It accepts `{"prompt":"Recommend unwatched films within 120 minutes."}` and returns `{"maxRuntimeMinutes":120}`. The local simulator recognizes the full request for a positive whole number of minutes, the English two-hour example, and its Chinese equivalent. Empty, oversized, or unsupported requests return 400 with a recovery message. Guest requests with a valid CSRF token return 401, and requests without a valid CSRF token return 403.

The browser forwards only the interpreted runtime in the URL and uses the existing [candidate API](#m3-candidate-eligibility-api) for results. The candidate query derives ownership from the session and enforces the watched exclusion and runtime limit. With `local-db` alone, local Java code interprets the prompt.

Adding the `openai` profile switches interpretation to GPT-6 Luna through Spring AI. The request carries the typed prompt and extraction instructions. Account identity, ratings, viewing history, and private notes stay in the application. The model extracts the stated duration and quotes the phrase defining the boundary. The backend checks that the phrase occurs in the request and computes the whole-minute limit. An inclusive 90-minute bound keeps 90, and a strictly shorter bound yields 89. Unsupported requests return 400, and unusable provider responses return 502. Requests time out after eight seconds, have a 128-token completion ceiling, and use zero SDK retries. Authenticated `GET /api/me/recommendations/interpret` reports the active mode for the UI.

#### M4 live-model request quota

Set `AFTERFRAME_OPENAI_DAILY_REQUEST_LIMIT` to a positive integer to cap live requests per signed-in member and UTC calendar day. The default, zero, leaves the cap disabled. The server checks basic request validity and then reserves quota in PostgreSQL before it calls the model. Concurrent requests share the same counter. Attempts count once dispatched, including provider errors and unsupported replies. Flyway V8 stores the latest day and count per member.

When the cap is reached, the endpoint returns 429 with the UTC reset time and points the member to the manual runtime filter. Manual filtering and simulation use their existing paths. The application counts requests and the provider tracks spending separately.

### M1 catalog read API

The `local-db` web profile serves the read-only catalog over loopback. The M1 implementation returns stored catalog facts and source records, with no member data or image assets.

| Route | Request and response |
| --- | --- |
| `GET /api/movies?query=title` | Require a trimmed search term of 1–120 characters. Match a case-insensitive literal substring of the title, original title, or any stored title variant. An optional positive `year` filters by exact year. Return a film page with `totalItems` and `totalPages` for the filtered results. |
| `GET /api/movies/browse` | Return a public catalog page ordered by release year descending, with unknown years last and film ID breaking ties. Accept zero-based `page` and a `size` from 1 to 100. The omitted size defaults to six for existing clients. The homepage requests 18, and the response includes `totalItems` and `totalPages`. |
| `GET /api/movies/{id}` | Return `movie` and `sources` for the positive internal film ID. |
| `GET /api/directors/{id}/movies` | Return `director`, `sources`, and `collectedFilms` for the positive internal director ID. `collectedFilms` is a film page of titles collected by AfterFrame. |

Film pages have `items`, `page`, `size`, and `hasMore`. Pass `page` from 0 and `size` from 1 to 100. Defaults are page 0 and size 25. Search places exact display-title matches first, then newer known years, then internal IDs. Collected films sort by newest known year, title, and ID.

Each film item has `id`, `title`, `originalTitle`, `year`, `runtimeMinutes`, and `directors`. The director links contain `id` and `name`. Unknown original titles, years, and runtimes are JSON `null`. Source arrays contain available provider, item ID, canonical URL, rights holder, license, license URL, and retrieval time.

An empty page returns HTTP 200 with an empty `items` array. Invalid input returns 400. Unknown film or director IDs return 404. A database connection failure returns 503. These errors use `application/problem+json` with an English detail.

## 06 v2.0 extensibility boundary

v2.0 introduces `friendship_requests` / `friendships`, shared-recommendation requests/results, and user-level director-ranking display preferences. Rankings aggregate each member's ratings and rated-film count by director using `movie_ratings` × `movie_directors`, with independent `nav_visible` and `share_visible` controls. v1.0 must not create these feature tables or add empty UI buttons for them.
