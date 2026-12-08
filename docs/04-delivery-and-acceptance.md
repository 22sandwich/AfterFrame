# AF-04 Delivery Plan and Acceptance

Source: `04_AfterFrame_实施计划与验收方案_v1.0.docx` · v1.0 · 2026-10-09 · Design baseline for review.
English Markdown adaptation: 2026-11-09. Milestone and acceptance IDs are preserved. See the [reading index](README.md) for the current authorized work slice.

## 01 Delivery strategy

Deliver in short iterations, with continuous integration and vertical feature slices. Each milestone calls for a runnable demonstration environment, reproducible tests, and a product-scope review. Sequence expresses dependencies, not fixed calendar promises.

| Milestone | Scope and outputs | Exit criteria |
| --- | --- | --- |
| M0 | Engineering foundation: repository, environment configuration, module conventions, Spring Boot/React foundations, CI. | Reproducible builds, configuration/secrets separation, passing health checks. |
| M1 | Film catalog: Wikidata integration, Movie/Director normalization, film/director details and lists. | Same-title disambiguation, collected-film director pages, explicit failure messages. |
| M2 | Member records: invitation registration/login, viewing status, ratings, private notes. | Cross-user isolation, no concurrent invitation reuse, passing CRUD tests. |
| M3 | Baseline recommendations: personalized candidates, director weighting, watched exclusion, cards. | Verifiable constraints pass on fixed test data; works without Metatake. |
| M4 | AI and external enrichment: compliant Metatake integration, Spring AI tools, explanations/sources. | Validated constraints/sources, spoiler-avoidance baseline, over-quota limits. |
| M5 | Launch trial: hosting, monitoring, backups, invited-friend UAT. | Release gates pass; initial 5–10 friends complete core flows. |
| M6 | Later v2.0: friends, Movie Match, director film-rating rankings, separate navigation/sharing controls. | Separate PRD and review; must not delay v1.0 release. |

### M0 acceptance record

The 2026-12-01 audit found that the M0 exit criteria are met on `main` at `ed8cfc0`. The [local development guide](local-development.md) describes the component boundaries and how to run the build and health checks.

| Exit criterion | Evidence |
| --- | --- |
| Reproducible build setup | GitHub Actions installed dependencies with `npm ci` on Node 24 and built the frontend. The backend built with Java 21 and Maven Wrapper. Both jobs passed in the [main CI run](https://github.com/22sandwich/AfterFrame/actions/runs/46633095885). |
| Configuration and secrets separated | Git tracks `.env.example` with placeholders. Git ignore checks cover real `.env` files at the repository root and in both applications. The PostgreSQL profile reads local configuration at runtime. |
| Health checks pass | The main CI run started the packaged backend and verified standalone Actuator health. With the local PostgreSQL profile, valid credentials returned HTTP 200 (`UP`). Wrong credentials and an unreachable port returned HTTP 503 (`DOWN`). [Local database verification](https://github.com/22sandwich/AfterFrame/pull/6) |

### First M1 slice

Start with the PostgreSQL schema for catalog films, directors, and their relationships. Use Flyway and the AF-03 logical model. Keep internal identifiers separate from source QIDs, allow an unknown year or runtime, and support multiple directors per film.

Verify the migration against a clean PostgreSQL database and confirm that rerunning Flyway applies no duplicate migrations. This prepares storage for FR-03–FR-05. The Wikidata adapter, search, and detail pages will supply the remaining behavior for AT-03 and AT-04.

V1 adds `movies`, `directors`, `movie_directors`, and `movie_external_ids`. The film runtime is stored in minutes, and the film title is deliberately non-unique. For source IDs other than Wikidata QIDs, provider and external ID form the unique key.

### M1 Wikidata import

The [local import command](local-development.md#import-films-from-wikidata) takes explicit film QIDs and stores film and director facts, title variants, and source metadata. This supports FR-03–FR-05. The sample QIDs and per-run limit are development choices. The release seed list and final language coverage remain open. Search and detail endpoints and pages are required before AT-03 and AT-04 can be exercised.

### M1 catalog API

The [catalog read API](03-architecture-and-data.md#m1-catalog-read-api) exposes film search, film details, and a director's collected films. Its database integration tests cover same-title disambiguation, multilingual search, missing facts, and director links.

### M1 English catalog pages

The [local frontend](local-development.md#run-the-frontend) connects search, film details, and director pages to the catalog API. AT-03 covers searching for same-title films, using the year filter, and preserving unknown facts. The catalog portion of AT-04 covers following director links to collected films. Member watched and watchlist checks require M2.

Local browser verification used a production frontend build, the packaged API, and disposable PostgreSQL fixtures. It covered same-title films, the year filter, a Chinese title alias, source links, unknown facts, the director's collected films, empty results, missing records, and recovery after a backend restart.

### First M2 slice

Flyway V3 establishes verified email accounts and stored invitation digests for FR-01 and FR-02. The schema enforces case-insensitive email uniqueness and consistent invitation timestamps and redemption references. The migration creates no staff accounts or invitations.

### M2 invitation service

The internal service issues and revokes invitations for active administrators. It returns a randomly generated code at issuance and stores its digest. A caller supplies the expiry. Revocation applies to unused, unexpired invitations.

The redemption operation takes a previously verified email and an encoded password from the trusted registration flow. It locks the invitation, creates the member account, and records use in a single transaction. PostgreSQL integration tests cover concurrent redemption, reused and revoked codes, and rollback after a write fails. AT-02 requires authenticated member records and ownership checks.

### M2 email verification and registration

The [registration API](03-architecture-and-data.md#m2-invitation-registration-api) sends a single-use verification token to the supplied email and consumes it when account creation and invitation redemption succeed. Integration tests use a test inbox and PostgreSQL to exercise registration, expiry and revocation, token replacement, and replay prevention. The trial rollout still needs a deployed SMTP configuration.

### M2 member sessions

The [session API](03-architecture-and-data.md#m2-member-session-api) implements email/password login, session lookup, and logout for FR-02. HTTP integration tests exercise session ID rotation, CSRF refresh, logout invalidation, generic invalid-credential responses, and public catalog access. AT-02 also requires private member record endpoints and ownership tests.

### M2 password recovery

The [password reset flow](03-architecture-and-data.md#m2-password-reset-api) uses a time-limited link delivered to the account's verified email. The API updates the password and invalidates old sessions, and the English reset page handles requests and links. The trial still needs a mail provider, a deployed frontend origin, and public request throttling.

### M2 English account pages

The [local frontend](local-development.md#run-the-frontend) lets invited visitors request a verification token, create an account, sign in, and sign out. It links to the existing password reset flow and keeps the catalog accessible to guests.

### M2 administrator invitations

The [administrator page and API](03-architecture-and-data.md#m2-administrator-invitation-api) support issuance, status history, and revocation for FR-01 and the invitation portion of FR-12. Regular members are denied access. The first administrator is provisioned by a trusted local operator. Private viewing records and AI quota enforcement are separate slices.

### M2 private viewing status

The [viewing records API](03-architecture-and-data.md#m2-private-viewing-records-api) and English pages deliver status and optional viewing dates for FR-06. Integration tests cover status changes, record removal, guest denial, and isolation between a regular member and an administrator. This covers the viewing-record portions of AT-02 and AT-05.

### M2 director viewing filters

The director page adds **All**, **Watched**, and **Watchlist** views for signed-in members. The [member director endpoint](03-architecture-and-data.md#member-director-films) reads only the current member's records and filters films before pagination. The public page remains available to guests. This completes the member viewing-state portion of AT-04.

### M2 private ratings and notes

The English film detail page and [journal API](03-architecture-and-data.md#m2-private-ratings-and-notes-api) support FR-07. Integration tests cover half-star validation, independent save/edit/clear operations, and isolation from guests and other accounts, including administrators. These checks apply to the rating and note portions of AT-02 and AT-05.

### M2 local acceptance record

Local verification on 2026-12-02 used the [M2 implementation through PR #23](https://github.com/22sandwich/AfterFrame/pull/23) at `2e4cbdd`. The build passed 30 backend tests without skips and bundled the frontend. The [browser walkthrough](local-development.md#verify-the-member-journey) used Edge, the packaged backend, disposable PostgreSQL, and a loopback SMTP inbox.

| Exit criterion | Evidence |
| --- | --- |
| Invitation registration and single use (AT-01) | The administrator issued an invitation in the browser. A new member verified their email, registered, and signed in. The administrator history showed the invitation as redeemed. PostgreSQL integration tests cover missing, expired, revoked, reused, and concurrently redeemed invitations and assert that concurrent redemption creates only one account. |
| Account isolation (AT-02) | The new member could not open the administrator invitation manager. An administrator viewing the same film did not see the member's rating or note. HTTP integration tests also cover owner-only writes and guest denial. |
| Personal status, rating, and note CRUD (AT-05) | The new member saved a viewing date, a 3.5-star rating, and a note. Signed-in views reflected the saved status, including the director's Watched filter (AT-04). Integration tests cover updates and independent removal of the three fields. |
| Password recovery (FR-02) | The new member followed the reset email in the same browser. The old session and password were rejected. Signing in with the new password restored access to the existing records. |

The packaged backend reported healthy in standalone and database modes. The V6-to-V7 upgrade preserved existing viewing data, and restarting recorded V7 only once. PRs #13–#24 were integrated on `main` through [PR #24](https://github.com/22sandwich/AfterFrame/pull/24) at `1333bc3`, with [main branch CI](https://github.com/22sandwich/AfterFrame/actions/runs/46830306428) passing. Production mail delivery, hosted frontend configuration, and public request throttling remain trial rollout work.

### First M3 slice

The [candidate eligibility API](03-architecture-and-data.md#m3-candidate-eligibility-api) filters the local catalog against the signed-in member's watched films and an optional maximum runtime. This covers the watched and runtime checks from AT-06 and the local candidate fallback portion of FR-08. Fixed PostgreSQL fixtures exercise the 120-minute boundary, unknown runtimes, empty results, pagination, and two accounts with different viewing histories.

### M3 baseline ranking

The same API now [ranks eligible films](03-architecture-and-data.md#m3-baseline-ranking) from the current member's ratings and shared directors for FR-08. PostgreSQL checks cover averaging, multiple directors, films without rating evidence, eligibility before pagination, and account isolation. Notes as a preference signal remain a separate slice.

### M3 recommendation cards

The [member recommendation page](local-development.md#try-baseline-recommendations) shows ranked local catalog films in text-cover cards with film and director links. It accepts an optional maximum runtime, retains that filter across pages, and explains when no eligible film remains. This exercises the watched and runtime flow from AT-06 and the local text-cover fallback from AT-07.

### M3 development catalog check

On 2026-12-03, the [M3 development sample](local-development.md#m3-development-sample) expanded a local database from two films to eight, with three directors. The import preserved both original film IDs and attached Wikidata source records to all eight films. The packaged API returned **The Dark Knight** from an English title search and five collected films for Christopher Nolan. **Dunkirk** and **Kill Bill: Volume 1** have known runtimes within 120 minutes and give the manual recommendation walkthrough two different director signals. Fixed fixtures remain the acceptance checks for rating isolation and missing runtimes.

### M3 local acceptance record

On 2026-12-03, the [M3 implementation through PR #28](https://github.com/22sandwich/AfterFrame/pull/28) at `092f3d9` passed the baseline recommendation walkthrough in Edge with the production frontend build, packaged backend, and a disposable PostgreSQL copy of the eight-film catalog. The database copy contained only catalog tables and two new test accounts.

| Check | Evidence |
| --- | --- |
| Preferences and cold start (FR-08) | With a 120-minute limit, a new account saw **Kill Bill: Volume 1** before **Dunkirk**. Rating **Inception** five stars and **Pulp Fiction** one star reversed the order. An account with opposite ratings saw **Kill Bill: Volume 1** first. |
| Runtime and watched exclusion (AT-06) | The 120-minute filter returned the two short films. Marking **Dunkirk** Watched removed it only for that account. A 100-minute limit showed an empty state, and clearing the filter preserved the watched exclusion. Fixed PostgreSQL tests cover the exact 120-minute boundary and unknown runtimes. |
| Local fallback (AT-07) | The same flow rendered linked text-cover cards using the catalog and existing member records. Guests received a sign-in prompt. |

The packaged backend reported healthy in standalone and database modes, 34 backend tests passed, and the frontend build passed for this implementation. The recommendation PR stack was pending integration at local acceptance. Using private notes as a preference signal and verifying the later AI and external enrichment scenarios remain open.

### First M4 slice

The [simulated recommendation request](03-architecture-and-data.md#m4-simulated-recommendation-requests) exercises the FR-10 path from a supported natural-language request to a typed runtime limit and the existing member recommendation results. The [local walkthrough](local-development.md#try-simulated-recommendation-requests) covers the 120-minute request, the empty state, and a request with an unsupported condition. This slice covers the runtime and watched-film checks from AT-06. The [opt-in GPT-6 Luna setup](local-development.md#try-gpt-6-luna) uses the same contract. The owner verified the 90-minute inclusive request and unsupported genre handling during [PR #31](https://github.com/22sandwich/AfterFrame/pull/31).

### M4 recommendation card reasons

The [recommendation evidence](03-architecture-and-data.md#m4-recommendation-evidence) explains an applicable runtime limit or why the member's own director preferences helped rank a film. The cards use local facts and link to the director to support checking the evidence. This is the fact-based explanation portion of FR-10. Explanations using external sources remain open.

### M4 live-model quota

The [configurable daily quota](03-architecture-and-data.md#m4-live-model-request-quota) implements the over-quota portion of FR-12 and AT-08 for live recommendation requests. Verification covers the UTC rollover, concurrent requests, different account allowances, and the 429 response before a provider call. Deployment limits and the remaining AT-08 scenarios are separate checks.

### M4 local recommendation acceptance record

On 2026-12-03, the [implementation through PR #34](https://github.com/22sandwich/AfterFrame/pull/34) at `31f816f` passed a joint check in Edge against the built frontend, the packaged backend, and disposable PostgreSQL. The database contained a copy of the public development catalog and two dedicated test accounts. The `local-db,openai` profile sent requests to an HTTP test server on the same machine.

- **FR-10 / AT-06.** After the first account rated **Inception** five stars, a natural-language request for unwatched films within two hours applied a 120-minute limit. **Dunkirk** ranked first and showed both the runtime fit and the account's rating history for Christopher Nolan films. The other account saw the runtime reason without that director preference. An unsupported comedy request preserved the previous filter and results.
- **FR-12 / AT-08 (over-quota case).** With a daily limit of two, two attempts reached the test server and the third displayed the quota message without reaching it. The manual runtime filter still worked, and the second account could submit its own request.
- **Build and database checks.** All 38 backend tests passed, the frontend production build succeeded, and the packaged backend reported healthy in standalone and database modes. Flyway upgraded V7 to V8, and a restart preserved the catalog and per-account usage counts. The simulator continued to work with the first account's live allowance exhausted.

On 2026-12-03, a separate smoke test sent one real GPT-6 Luna request from the same packaged implementation. The browser applied the 120-minute filter, ranked **Dunkirk** first, and displayed both the runtime and director rating reasons. The local HTTP test server supplied the over-quota evidence above.

#### AT-08 provider timeout

The backend regression test holds the provider response open and verifies HTTP 502 recovery guidance after a single request. In the browser check, a local provider delayed the response for a 90-minute request by 12 seconds. The page kept its applied 120-minute filter and results, displayed the retry and manual-filter guidance, and re-enabled the request form. The failed request consumed one of the test account's two daily attempts, and manual filtering remained available after the quota was exhausted. This check used a disposable database and made no paid model requests.

#### AT-08 recommendation input and permission boundary

A local integration test runs the live interpretation path against a simulated provider and two signed-in fixture accounts with different private notes, ratings, and viewing statuses. The provider receives the extraction instructions and the submitted prompt without the accounts' emails, session IDs, or notes. The request declares no tools. The endpoint returns only the typed runtime on success and rejects a provider reply that adds a viewing-status field with HTTP 502 and manual-filter guidance. Both accounts retain their original notes, ratings, and viewing statuses.

This exercises the application boundary for untrusted model output using fixture data. Live-model behavior on adversarial prompts, external enrichment, and rollout limits remain open.

#### Live unsupported-request smoke test

On 2026-12-03, Edge ran the production frontend and packaged backend against disposable PostgreSQL and GPT-6 Luna. The test first applied a 120-minute limit manually, then submitted “Recommend unwatched comedies within 90 minutes.” The page displayed the supported-request guidance and re-enabled the form. The active limit stayed at 120, and **Dunkirk** and **Kill Bill: Volume 1** remained in the same order with their existing reasons. The account used one model attempt. This covers the unsupported-genre case of FR-10 using a fixture account and one real model request.

### Proposed trial model limits

For the first invite-only trial, start with five model attempts per account per UTC day, including the operator account. Set `AFTERFRAME_OPENAI_DAILY_REQUEST_LIMIT=5` on the trial backend when enabling the `openai` profile. Attempts that reach the provider count even when the provider returns an error or the request uses an unsupported condition. Manual runtime filtering remains available. The trial values are proposed and the deployment configuration remains pending.

Use a dedicated AfterFrame trial project with a proposed **USD 1 monthly spend alert** and **USD 5 monthly hard spend limit** at project level. The alert gives the operator time to check usage. The hard limit returns upstream HTTP 429 once enforced, and spending can exceed the setting while enforcement propagates. Verify the project's actual settings before enabling the profile. Review any spending above the alert against the project usage and model settings. [OpenAI spend-limit guide](https://developers.openai.com/api/docs/guides/spend-limits)

With ten invited friends and one operator, five attempts every day for a 31-day month gives up to 1,705 model attempts in this scenario. Using 2,000 uncached input tokens per request as an estimate and the current 128-token output ceiling, the projected model usage is about **USD 0.45** at standard rates as checked on 2026-12-03. This estimate covers the current runtime interpreter only. The input assumption should be compared with observed usage during the trial. [GPT-6 Luna pricing](https://developers.openai.com/api/docs/models/gpt-6-luna)

To pause live calls, restart the backend with `local-db` and omit the `openai` profile, following the [local setup notes](local-development.md#try-gpt-6-luna). The simulator and manual filters remain available. Recheck costs and fallback if the request payload or model changes.

On 2026-12-03, Edge verified the proposed daily value using the production frontend build, packaged backend, disposable PostgreSQL, and a loopback provider. The first account used five attempts, including a simulated provider spend-limit response that produced manual-filter guidance and preserved the existing results. The sixth attempt showed the application quota message and did not reach the provider. Manual filtering still worked, a second account retained its own allowance, and the simulator worked after restarting without the `openai` profile. No live billing settings were used for this check.

### Readiness for the invited trial

The local acceptance records support the core journey on development data. Before inviting participants, verify the following against the trial environment.

| Area | Pending work and evidence |
| --- | --- |
| Hosting and HTTPS (AT-09) | Choose hosting, deploy the frontend, backend, and database, then verify HTTPS, secure session cookies, monitoring, and a redeployment. |
| Catalog (AT-03 / AT-04) | Load and verify the [pre-launch catalog manifest](trial-catalog.md#m5-pre-launch-catalog-expansion) in the hosted database before inviting participants. Count unique films and check title search and director links. |
| Invitations and account recovery (AT-01) | Configure the trial mail provider and public request throttling. Exercise invitation redemption, verification, sign-in, and password reset against the trial URLs. |
| Database recovery and privacy (AT-02 / AT-09) | Restore a backup into a separate database and verify the core journey, including isolation between accounts, against the restored data. Finalize the privacy notice, retention, and deletion procedure. |
| Recommendations (AT-06 / AT-07 / AT-08) | Confirm the trial model mode and apply the [proposed limits](#proposed-trial-model-limits) if live calls are enabled. [Metatake access](05-data-sources-and-compliance.md#metatake-admission-review) is pending provider clarification; any trial with baseline recommendations and text covers needs an explicit scope decision. Confirm how the trial presents source attribution and unavailable fields. |
| Invited-user acceptance | After operational checks pass, have 5–10 invited participants complete the core journey and record outcomes before closing M5. |

Confirm the [proposed trial hosting and mail configuration](#proposed-hosting-and-mail-for-the-invited-trial) before verifying HTTPS, invitation delivery, and recovery together in staging.

### Spoiler-free baseline acceptance

On 2026-12-03, Edge verified AT-06 using the production frontend build, packaged backend, local simulator, and disposable PostgreSQL populated with the eight-film development sample. An account added a synthetic spoiler to its private note for **Dunkirk**, then requested unwatched films within two hours. **Dunkirk** showed the 120-minute fit and a reason based on ratings of another Christopher Nolan film. The candidate response contained the film's catalog summary and structured director evidence. The synthetic spoiler was absent from the response and from both accounts' recommendation pages.

After the first account marked **Dunkirk** watched, the film disappeared from its recommendation results. The second account still saw it and both accounts used text covers. This verifies the local spoiler-avoidance and AT-07 fallback paths. External review excerpts and any recommendations based on them remain outside this check.

### Pre-trial homepage, onboarding, and ranking scope

On 2026-12-03, the owner confirmed three additions before opening the M5 invited trial to 5–10 friends. The checks below define the first delivery slices. The catalog size and ranking rule are proposed starting points.

| Slice | First delivery and acceptance |
| --- | --- |
| Homepage film cards (FR-03, FR-11, AT-07) | Keep search prominent and make the full catalog browsable in pages of 18, ordered by release year descending with unknown years last and film ID as the tie-breaker. Show total results, numbered pages and direct page entry for catalog and search. A new search starts on page one, and its page links retain title and year. Each card links to film details and falls back to a text cover. Use licensed posters only after individual verification and attribution. Signed-in members see up to three recently updated Watched entries from their own records and can open Recommendations. Guests see the public cards. A search shows results in place of the browse and recent sections. |
| Trial seed (FR-03, FR-04) | Propose 24 distinct films for the first trial seed, including at least six with a confirmed title, release year, and linked director. Review the seed before inviting participants. The development sample can exercise the homepage layout now. Poster availability is tracked separately under [AF-05](05-data-sources-and-compliance.md#02-engineering-constraints-and-asset-lifecycle). |
| Skippable onboarding (FR-01, FR-06, FR-07, AT-02, AT-05) | Show the optional flow after the first successful sign-in of a newly registered member. Offer catalog search and suggest selecting three to five films. A film has at most one status. Watched supports an optional 0.5–5.0 rating in half-star steps. Watchlist records interest. Verify that finishing saves only the explicit choices, declared errors allow a retry, and skipping changes no viewing records. Completion and skip are account-specific and suppress the prompt on later sign-ins. Existing members proceed directly to their normal destination. |
| Watchlist ranking experiment (FR-08, AT-06) | Apply watched exclusion and hard runtime limits first. For equal baseline rating scores, prefer a film sharing a director with another film on that member's Watchlist. A tie still resolves by film ID. For example, adding **Inception** to Watchlist may move eligible **Dunkirk** ahead of a tied eligible film by a different director. Adding it under another account has no effect. Verify that the watched, over-limit, and unknown-runtime cases remain excluded when applicable. Show a watchlist-based reason only when the signal affected ranking. |

The first homepage slice was verified locally with an empty database and the eight-film development sample. Edge showed six public text-cover cards, search results in place of the homepage rows, and recent watched entries only for the account that saved them. Film links and the existing recommendation reasons remained usable.

The onboarding slice passed the local first-sign-in walkthrough with two new accounts and an existing account carried through Flyway V8 to V9. A new member saved watched, rating, and watchlist choices together. A second member skipped without saving a draft selection. Both returned to the homepage on later sign-ins. The API regression checks cover transaction rollback for unavailable films, guest and CSRF rejection, duplicate choices, and safe retries.

The watchlist ranking experiment passed local checks for FR-08 and AT-06. Adding Inception to a test account's watchlist moved Dunkirk from second to first within the 120-minute limit and displayed the shared-director reason. A separate account retained the original order. Backend tests cover watched-film and runtime exclusions, baseline score precedence, and reasons across pages. All 43 backend tests and the frontend build passed, and the recommendation flow was verified in Edge against the packaged backend and PostgreSQL.

The [24-film trial seed review](trial-catalog.md) records the proposed QIDs, title/year/director checks, import batches, and individual poster screening. Approval of the trial seed, poster activation, and the invited trial remain pending.

### M5 local pre-trial rehearsal

On 2026-12-04, the local rehearsal used `main` at `2d8d995`. All 45 backend tests passed, including invitation, verification and recovery with fixture mail, member isolation, and recommendation limits. The frontend production build passed. Local checks used a disposable PostgreSQL database and synthetic accounts.

| Area | Local result |
| --- | --- |
| Catalog and homepage (AT-03 / AT-04 / AT-07) | The HTTPS preview returned six homepage films from the 24-film trial catalog and matched English, Chinese, Spanish, and original-title searches. Direct links and the same-origin API worked with text covers. |
| Member journey (AT-01 / AT-02 / AT-05) | Edge verified first-sign-in film search, saving watched and watchlist selections with a rating, skipping, and repeat sign-ins. The HTTPS API confirmed that one member could not see another member's viewing records. |
| Recommendations (AT-06 / AT-07 / AT-08) | Baseline candidates excluded watched films and respected the requested 120-minute limit. Automated checks exercised model quota and failure paths with a fixture provider. |
| Local deployment (AT-09) | The packaged backend reported healthy. Both trial images built. The local Caddy certificate, secure session cookie, private backend and database ports, and health routing passed. An API restart invalidated the old session and retained saved records after sign-in. |
| Local database recovery (AT-02 / AT-09) | A logical backup restored into a separate local database. The restored database retained the 24 films, Flyway V9 history, and the expected record ownership. After reconnecting the API to the restored database, the fixture member signed in and retrieved the saved watched and watchlist entries. |

M5 remains open. Staging still needs a confirmed hosting and mail setup, trusted public HTTPS, real verification and reset messages, public request throttling, monitoring and recovery checks. Before inviting participants, record the trial recommendation scope and privacy operations, then collect feedback from 5–10 invited participants using the core journey.

### M5 expanded-catalog local acceptance

On 2026-12-05, the local preview used application commit `14dbd6a` and 371 catalog films. The packaged backend was healthy with PostgreSQL, all 50 backend tests passed, and the production frontend build passed. Browser checks used Edge and temporary test accounts.

| Area | Result |
| --- | --- |
| Catalog and search (AT-03) | Confirmed 21 pages, jumped to the last page, and reloaded it. Search kept the title when paging and returned to page one when the year changed. The API matched English, Chinese, and Spanish titles for Inception and the Korean original title for Parasite. |
| Director pages (AT-04) | Spielberg's director page listed 17 collected films over two pages. Signed-in tests kept the Watched filter when paging and returned to page one when switching to Watchlist. |
| Private profile and saved films (AT-02 / AT-05) | Uploaded an avatar through the English file picker. A test account with 27 Watched records saw two pages under that filter, and a second account saw an empty list. |
| Recommendations (AT-06) | Numbered links and direct jumps kept the 120-minute limit. Applying a new limit reset the page. An empty result displayed an explanation. |
| Text covers and source credit (AT-07) | The homepage showed 18 text-cover cards. Big Buck Bunny remained searchable without its poster. Nolan's reviewed portrait loaded with attribution on the director page. |

Paging, direct jumps, and layout were also checked at a 320px viewport. This local run used the simulator and covered application behavior. Staging and invited-user acceptance remain open.

### Invited-trial participant walkthrough

After the [trial readiness checks](#readiness-for-the-invited-trial) pass, give each of the 5–10 invited participants their own invitation. Use the walkthrough below on the trial URL. Let participants choose films they are comfortable logging and use a dummy note for the privacy check.

1. Redeem the invitation, verify the email address, and sign in. Complete or skip the first-sign-in film selection. Confirm it stays dismissed on the next sign-in.
2. Search for a film by title, open its details, and follow the director link. On a director with multiple pages, use a numbered link or **Go to page**. Confirm any viewing-status filter stays selected while paging.
3. Mark a film **Watched**, save a rating and a dummy note, and put another film on **Watchlist**. Confirm both entries appear in their respective **My films** views. Edit and remove the dummy note.
4. In **Recommendations**, apply a 120-minute limit. Confirm that films marked **Watched** are excluded, the displayed runtimes fit, and any next page keeps the same limit.
5. Sign out, complete password recovery with the trial email, and sign in again. Confirm the viewing records remain available. Use a second account to confirm its **My films** view contains only its own records.

Record the test date, trial build, a participant code, browser and device, pass or fail by step, and issue links for failures. Leave email addresses, invite codes, reset links, and private notes out of the evidence.

### M5 Admin Console delivery

The owner approved the [Admin Console scope](02-product-requirements.md#m5-admin-console) as an M5 operations extension on 2026-12-07. Deliver it through the existing React app and Spring Boot API.

- Start with the [console entry and permissions](https://github.com/22sandwich/AfterFrame/issues/66), then add [audit and confirmation](https://github.com/22sandwich/AfterFrame/issues/67) before [invitation management](https://github.com/22sandwich/AfterFrame/issues/68), [account operations](https://github.com/22sandwich/AfterFrame/issues/69), and [summary metrics](https://github.com/22sandwich/AfterFrame/issues/70).
- Add [catalog operations](https://github.com/22sandwich/AfterFrame/issues/71), [Wikidata imports](https://github.com/22sandwich/AfterFrame/issues/72), [asset rights](https://github.com/22sandwich/AfterFrame/issues/73), [AI usage](https://github.com/22sandwich/AfterFrame/issues/74), and [system status](https://github.com/22sandwich/AfterFrame/issues/75) in dependency order. Finish with [site settings](https://github.com/22sandwich/AfterFrame/issues/76).
- Verify each slice independently. The first slice uses AT-02 for server-side access and privacy regression checks and AT-09 for HTTPS direct navigation.

### M5 staging acceptance record

Staging verification on 2026-12-09 covered Railway staging (`web` public HTTPS + private `api` and `Postgres`) deployed through `main` at `d452ad1` (including the 5,000-film catalog PR #62, Admin Console PRs #77–#87, numbered Admin Catalog pagination [PR #89](https://github.com/22sandwich/AfterFrame/pull/89), and public auth rate limiting + `/privacy` [PR #91](https://github.com/22sandwich/AfterFrame/pull/91); 73 backend tests and the production frontend build passed).

| Area | Staging result |
| --- | --- |
| Hosting, HTTPS, and Admin Console (AT-09 / FR-12) | Public HTTPS (`web-staging-189e9299.up.railway.app`) and private `api`/`Postgres` networking are active. All Admin Console read views (`Overview`, `Users`, `Invitations`, `Catalog`, `Wikidata imports`, `Assets`, `AI Usage`, `System`, `Settings`, `Audit Logs`) verified healthy; anonymous access to admin APIs returned `401`, member access returned `403`. |
| 5,000-film catalog and pagination (AT-03 / AT-04) | Staging holds 5,000 films and 2,956 directors. Public catalog verified at 278 pages (18/page), including last page and English/Chinese/Spanish searches for **Inception**; Recommendations verified at 834 pages. Admin Catalog Films verified at `5,000 films · Page 1 of 200` (first/last page, `Go to page` jump to 42 with reload persistence, `Missing runtime` filtered paging `561 films · Page 1 of 23` and filter reset, plus 375×812 mobile viewport); Admin Catalog Directors verified at `2,956 directors · Page 1 of 119` (first/last page). |
| Invitations and account recovery mail (AT-01 / FR-01 / FR-02) | Live Resend verification email, invitation redemption, member sign-in, live password-reset email, new-password login, and old-password `401` rejection passed on staging. |
| Auth throttling and privacy notice (AT-01 / AT-02 / AF-05) | Per-IP sliding-window throttling (`AuthRateLimitFilter`) and the public `/privacy` notice page (plus site footer link) deployed in [PR #91](https://github.com/22sandwich/AfterFrame/pull/91). Staging `/privacy` returned HTTP 200 with all privacy, recommendation-usage, retention, and deletion sections rendered. |
| Backup and isolated restore drill (AT-02 / AT-09) | Inspected Railway staging Postgres (`ghcr.io/railwayapp-templates/postgres-ssl:18`): Railway Hobby does not include Volume Backups (0 snapshots). Ran a logical `pg_dump` (`2026-12-08T18:46:40Z` UTC, closing the temporary public TCP proxy immediately afterward) and restored into an isolated local `ghcr.io/railwayapp-templates/postgres-ssl:18` container (`2026-12-08T18:48:09Z` UTC; note: restore requires the matching `postgres-ssl:18` image because older local `postgres:18` digests reject `pg_attver`). Verified Flyway 17/17 migrations with zero duplicates on boot, 5,000 films / 2,956 directors, `UP` health, public browse (`5,000` / `278` pages), and synthetic two-member login + cross-account viewing/rating/note isolation (`204`/`0`/`403`). Recorded both `POSTGRES_LOGICAL_BACKUP` and `ISOLATED_POSTGRES_RESTORE` in Staging Admin `System`, where both now show `Recent · Passed`. |

M5 remains open pending the remaining pre-trial and launch items:

- Enable `AFTERFRAME_AUTH_RATE_LIMIT_TRUST_FORWARDED_FOR=true` on the Railway staging `api` service (behind Caddy) and confirm Railway/Resend operational alerting.
- Complete a live-staging two-test-account cross-isolation check with approved test accounts and synthetic viewing records (supplementing the restored-database isolation drill above).
- Verify any remaining Admin Console write operations needed online (maintenance mode, account disable/re-enable, asset withdrawal, and audit trails) in a controlled test window and restore staging defaults afterward.
- Run the [invited-trial participant walkthrough](#invited-trial-participant-walkthrough) with 5–10 invited friends and record outcomes.
- Confirm pre-launch scope with the owner: expanding from 5,000 to ~10,000 films, cutting over to `afterframefilm.com`, enabling live AI model quotas/budgets, and clearing the remaining [AF-05 Go / No-Go checklist](05-data-sources-and-compliance.md#03-pre-release-go--no-go-checklist) items.

### Planned recommendation engine upgrade

On 2026-12-09, the owner confirmed upgrading the recommendation engine from director-only ordering to a multi-signal, diversity-controlled noncommercial ranking pipeline (not yet implemented). Deliver in bounded slices:

1. **Data foundation & compliance review (PR 1 — FR-03, FR-04, FR-08, AF-05):** Verify current [IMDb Non-Commercial Datasets](https://developer.imdb.com/non-commercial-datasets/) terms and record the noncommercial internal-prior boundary in [AF-05](05-data-sources-and-compliance.md#01-external-source-admission-matrix). Add Flyway migrations and one-off importers to enrich the 5,000-film catalog with Wikidata (CC0) genres (`P136`), countries (`P495`), original languages (`P364`), and key credits (`P58`/`P161`), plus IMDb `title.ratings.tsv.gz` (`averageRating`, `numVotes`) matched by `P345` IMDb ID.
2. **Multi-signal ranking, diversity capping & reasons (PR 2 — FR-08, AT-02, AT-06):** Upgrade `CatalogQueries` recommendation ranking to combine personal multi-feature preferences (35% experimental weight across genre/decade/country/language/credits), Bayesian-smoothed director rating averages (25%), IMDb Bayesian quality prior (20%, replacing the disabled Metatake slot for the noncommercial trial), and watchlist/era signals (20%) with missing-signal weight redistribution and per-page director diversity capping (limiting consecutive/per-page dominance by a single director). Preserve watched exclusion, hard runtime validation, deterministic tie-breaking, and cross-account isolation, and display multi-factor traceable reasons on recommendation cards.
3. **Expanded natural-language constraints & watchlist confirmation (PR 3, optional follow-up — FR-10, AT-08):** Extend the GPT-6 Luna interpreter and UI to support structured genre/decade/region constraints and explicit confirmation before saving recommended films to the watchlist.

## 02 Definition of Done for each feature

- Unique requirement ID, inputs/outputs, permissions, and failure states; approval record for added scope.
- Formatting/static checks pass; key business behavior has automated tests; database changes use Flyway migrations.
- API documentation includes requests, responses, and error codes; integrations include timeouts, backoff, rate limiting, and fallback.
- Development/demo environments verified; no committed secrets or personal sensitive data.
- UI covers empty, error, and loading states; no unauthorized images; citations/attribution are traceable.
- PR review and acceptance cases pass; risks/known issues are recorded in Release Notes.

## 03 v1.0 acceptance matrix

| ID | Scenario | Expected outcome |
| --- | --- | --- |
| AT-01 | Registration with missing, expired, revoked, reused, or concurrently redeemed invitations. | Invalid attempts fail; concurrency creates at most one account. |
| AT-02 | A accesses/modifies B's records or reviews. | Server rejects without revealing existence or content. |
| AT-03 | Same-title film search, missing data, unknown runtime. | Disambiguate or clearly report uncertainty; invent no year/runtime. |
| AT-04 | Film → director → collected films. | Correct relationships and watched/watchlist state; no claim of a complete filmography. |
| AT-05 | Create/update/delete personal status, ratings, notes. | Correct persistence; modify only the owner's data. |
| AT-06 | Request: within two hours, exclude watched films, no spoilers. | Satisfy verifiable constraints; do not claim unknown constraints are met. |
| AT-07 | Metatake disconnected/no match; no reusable poster. | Baseline recommendations/fallback cover work; UI does not crash. |
| AT-08 | Agent prompt injection, exhausted quota, service timeout. | No privacy leak or unauthorized tool execution; bounded costs and recoverable errors. |
| AT-09 | Production HTTPS, database recovery drill, redeployment. | Clear operational records, recoverability, working core journey. |

## 04 External-data release gates

The following rights descriptions preserve the 2026-10-09 baseline and have not been revalidated during Markdown conversion. See [AF-05](05-data-sources-and-compliance.md) for original links.

| Source | Baseline admission boundary | Before release |
| --- | --- | --- |
| Wikidata | Structured data under CC0; service rules still apply. | Confirm fields, source labeling, caching, API/WDQS request frequency. |
| Wikipedia | Article prose has different licensing from Wikidata structured data. | Meet attribution and applicable share-alike obligations for used passages. |
| Wikimedia Commons | Per-image licenses; some require author attribution and license links. | Record author, license, source page, modifications, and review status per image. |
| Metatake | Source states original reviews/TakeScore use CC BY-NC 4.0, requiring noncommercial use, attribution, and access-policy compliance. | Recheck API scope, caching, attribution/backlinks; do not reuse TMDB images through it. |
| TMDB | Source describes public AI/ML-use restrictions. | No integration without applicable written authorization. |
| MovieLens | 25M use/redistribution restrictions. | Offline-research candidate only; explicit clearance before any online use. |

## 05 Risks and open decisions

| Risk | Priority | Resolution or mitigation |
| --- | --- | --- |
| Low reusable-poster coverage | High | Sample 30 films across eras; record reusable-image hit rate; complete a default image-free design. |
| Metatake coverage/API stability | Medium | Validate familiar-film samples, errors, call limits; retain independent fallback. |
| Email verification and account recovery delivery | High | Implement the confirmed email/password flow, choose a mail provider, and complete verification and password reset testing. |
| AI quality, cost, spoilers | High | Fixed samples, quota caps, evidence, tool limits, manual UAT. |
| Privacy and operations | High | Privacy notice, retention, deletion, backup/recovery strategy. |
| Unvalidated recommendation performance | Medium | Compare baseline against Metatake enrichment before launch; record user feedback. |

Pending approval: authentication email delivery, default supported languages, AI model/budget, Metatake enablement conditions, hosting provider, and v2.0 ranking sample threshold. Keep designs replaceable until decided. English-first UI is confirmed. Search-language coverage remains a separate decision.

### Proposed hosting and mail for the invited trial

Reviewed 2026-12-03 for M5 and AT-09. The proposal covers a trial with 5–10 invited friends and one operator. Provider accounts, billing, and deployment remain pending.

| Component | Proposed setup | Reason and validation |
| --- | --- | --- |
| Public web service | Build the React app and serve it from a small reverse proxy on Railway Hobby. Use the Railway HTTPS hostname for the trial. | The proxy serves frontend routes and forwards `/api/` to the private backend under the same public origin. Verify direct film links, signed-in requests, the `Secure` session cookie, and CSRF. Apply public request throttling to sign-in, registration verification, and password recovery. [Railway networking](https://docs.railway.com/networking) |
| API and database | Deploy one private Spring Boot instance and one private PostgreSQL 18 instance in the same Railway environment and region. Singapore is the first region to evaluate. | One backend instance matches the current in-memory sessions. Keep the database on the private network, apply Flyway, and treat session loss on redeploy as a condition to verify and communicate. [Railway regions](https://docs.railway.com/deployments/regions) · [Railway PostgreSQL](https://docs.railway.com/databases/postgresql) |
| Account mail | Use the Resend free tier with a verified sender domain and its HTTPS email API. | Railway Hobby blocks SMTP egress. The backend needs an HTTPS delivery adapter for the existing verification and reset flows, with local SMTP available for development. Verify a sender domain the owner controls, keep the sending key on the backend, and exercise delivery and reset-link completion with test mailboxes. Resend currently lists 100 messages per day and 3,000 per month on Free. [Railway outbound networking](https://docs.railway.com/networking/outbound-networking) · [Resend pricing](https://resend.com/pricing) · [Resend sender domains](https://resend.com/docs/dashboard/domains/introduction) |
| Recovery | Enable Railway volume backups for the database and make a separate PostgreSQL logical backup for an isolated restore drill. | Railway restores volume backups within the same project and environment, so use the logical backup to prove recovery into a separate database with test data. Verify Flyway, sign-in, and account isolation after the restore. [Railway volume backups](https://docs.railway.com/volumes/backups) |

Railway Hobby starts at USD 5 per month and includes USD 5 of measured resource usage. Extra CPU, memory, storage, backups, and egress can raise the bill. Review resource use after a controlled staging run. Sender-domain registration, if needed, and any live model spend are separate. [Railway plans](https://docs.railway.com/pricing/plans) · [Model spend proposal](#proposed-trial-model-limits)

Cloudflare Pages with Neon remains an alternative. It separates static hosting and PostgreSQL billing, and it needs a production same-origin API proxy plus a separate database connection and recovery setup. Railway Pro would let the current SMTP transport run, with a USD 20 monthly starting price. For this trial, keeping the application services together and adding HTTPS mail avoids that subscription increase. [Cloudflare Pages pricing](https://developers.cloudflare.com/pages/functions/pricing/) · [Neon pricing](https://neon.com/pricing) · [Railway bill](https://docs.railway.com/pricing/understanding-your-bill)

Prepare the mail adapter and deployment packaging locally with fixture accounts. Then deploy a staging environment and prove HTTPS, direct links, registration, sign-in, password reset, logs and health checks, backup restore, and redeployment before inviting participants. Use the baseline recommendation mode for the first staging checks.
