# AfterFrame v2 Stabilization & Release Closeout Plan

| Field | Value |
| --- | --- |
| Document ID | AF-C (closeout plan); phases AF-C00–AF-C09 |
| Status | Draft for owner review, written 2026-12-10 |
| Baseline | `main` at `bb818af` (PR #174); staging at https://afterframefilm.com |
| Tracking | [Issue #175](https://github.com/22sandwich/AfterFrame/issues/175) |
| Related | [AGENTS.md](../AGENTS.md), [AF-01](01-project-charter.md)–[AF-05](05-data-sources-and-compliance.md), [AF-V2-PRD](06-v2-product-requirements.md), [Local development](local-development.md) |

## 1. Purpose

AfterFrame's main product functionality is in place across films, TV series, anime, and documentaries. This plan moves the project from feature work into **stabilization and release closeout**. The goal is a stable, secure, maintainable product with evidence-backed engineering quality, suitable for presentation as a Japanese new-graduate (新卒) portfolio.

This plan **does not** add product features. A change belongs here only if it fixes a defect, closes a security or privacy gap, improves recommendation correctness, improves measured performance, adds missing tests, or improves operability and documentation.

## 2. Ground rules

1. **Workflow per phase:** Issue → branch → implementation → test → PR → review → merge. One Issue may produce several small PRs; each PR references its Issue and phase ID.
2. **Owner approval gates.** The following always wait for explicit owner approval:
   - merging any PR;
   - deploying to Railway, or changing Railway, Resend, DNS, or provider settings;
   - any write to the staging/production database outside an approved Flyway migration shipped by a merged PR;
   - adding paid services or raising usage tiers;
   - rewriting Git history (force-push, rebase of published branches).
3. **Preserve:** all existing features, the current visual design, the three UI languages (English, Simplified Chinese, Mexican Spanish), and all live user data. Flyway migrations are additive and backward-compatible with the running release.
4. **No over-engineering.** No new frameworks, services, or infrastructure unless a phase shows a concrete need that cannot be met by the existing stack (Spring Boot, Spring Security, JdbcClient, Flyway, PostgreSQL, React, Vite, Caddy).
5. **Evidence only.** Every phase records the commands actually run and their results. A skipped or unavailable check is reported as skipped, with a reason, never as passed.
6. **Secrets.** No credentials, tokens, or personal data in commits, PR bodies, logs, or reports.
7. **Language.** Code, Issues, PRs, and documents are in English. Owner-facing explanations are in Chinese.

## 3. Baseline observations (2026-12-10)

Observed directly from the repository, not from the README:

| Area | Observation | Phase |
| --- | --- | --- |
| Security model | Session cookie `AFSESSION`, CSRF via `HttpSessionCsrfTokenRepository`, default `denyAll()` with an explicit allow-list, admin routes under `hasRole("ADMIN")`, auth rate limiting, BCrypt passwords, SHA-256 token hashing. A strong base; ownership checks inside each controller still need systematic verification. | C02 |
| Object-level authorization | ~25 member endpoints accept path IDs (`{friendId}`, `{id}`, `{movieId}`, `{userId}`, `{otherUserId}`). Ownership is enforced in service code, not by the filter chain. | C02 |
| Backend tests | `mvnw -B -ntp clean verify` on Windows: BUILD SUCCESS, 87 tests, 0 failures, 0 skipped, 62 s wall time. 12 test classes for 78 main source files. No dedicated tests for Collections, Friends, Movie Match, Film Compatibility, Cinematic DNA, Taste Grids, Series progress, Director affinity, or most admin controllers. | C02, C05 |
| Frontend tests | None. `npm run build` (type-check + bundle) is the only automated frontend check. | C05 |
| Frontend bundle | Single JS chunk of 543.75 kB (150.58 kB gzip); Vite warns above 500 kB. `App.tsx` is 56 kB. | C06 |
| Dependencies | `npm audit --omit=dev`: 0 vulnerabilities. No Dependabot or automated dependency updates configured. Maven dependencies not yet audited. | C01 |
| Database | 36 Flyway migrations; ~100k titles; `CatalogQueries.java` holds the largest hand-written SQL (1,003 lines). Movie Match was previously fixed for timeouts (PR #160); other hot paths are unmeasured. | C04 |
| CI | Frontend build plus backend `clean verify` and standalone health check on PRs to `main`. No dependency or secret scanning. | C01, C07 |
| Operations | Railway Hobby (`web` Caddy, `api` Java 21, PostgreSQL 18). Manual logical backup verified 2026-12-10 (16.89 MB dump). Admin recovery-evidence flow exists. | C07 |
| Local build hygiene | A stale read-only Git object store under `backend/target/admin-stack-review` broke `mvnw clean` on Windows; removed locally (ignored path, no repository change). | C00 |

## 4. Priority order

Phases are numbered for traceability. Execution follows risk priority:

```mermaid
flowchart LR
    C00["C00 Baseline"] --> C01["C01 Dependencies and secrets"]
    C01 --> C02["C02 Security and authorization"]
    C02 --> C03["C03 Privacy and data lifecycle"]
    C03 --> C04["C04 Database performance"]
    C04 --> C05["C05 Recommendation accuracy and tests"]
    C05 --> C06["C06 Frontend quality"]
    C06 --> C07["C07 Operations and release readiness"]
    C07 --> C08["C08 Documentation and portfolio"]
    C08 --> C09["C09 Closeout report"]
```

C02–C05 are the critical path (security, privacy, database performance, recommendation accuracy). C06–C08 may proceed in parallel with later C05 work once C02 and C03 are merged.

## 5. Phases

Each phase lists: objective, scope, exclusions, deliverables, verification, and exit criteria.

### AF-C00 — Baseline and inventory

- **Objective:** establish a measured starting point so later improvements are evidence-backed.
- **Scope:** repository/branch state; open Issues and PRs; backend `clean verify` result, test count, and duration; frontend `npm ci && npm run build` result and bundle size; packaged JAR health check; endpoint inventory (method, path, auth requirement, owning controller); migration inventory.
- **Exclusions:** no code changes.
- **Deliverables:** baseline section in the closeout report working file; endpoint inventory table (used by C02).
- **Verification:** real command output captured.
- **Exit:** baseline recorded; every member/admin endpoint listed with its expected access rule.

### AF-C01 — Dependency and secret hygiene

- **Objective:** remove known-vulnerable dependencies and confirm no secrets are tracked.
- **Scope:**
  - Maven dependency review (versions vs. current Spring Boot BOM; known CVEs via a one-off OWASP/`mvn` report or GitHub advisories); `npm audit` including dev dependencies.
  - Secret scan of the working tree and Git history (read-only, e.g. `git log -p` grep patterns or `gitleaks` run locally without installing into the project).
  - Add a minimal `.github/dependabot.yml` (Maven, npm, GitHub Actions; weekly; grouped minor/patch).
  - Confirm `.env` / credential files are git-ignored and examples use placeholders.
- **Exclusions:** major-version framework upgrades unless required by a security fix. History rewrite is not performed; a leaked secret is reported to the owner for rotation instead.
- **Exit:** no known high/critical vulnerabilities in runtime dependencies, or each one documented with a mitigation; no tracked secrets; Dependabot configured.

### AF-C02 — Security and authorization review (highest priority)

- **Objective:** verify and enforce that every request is authorized by server-side identity, aligned with AF-02 privacy rules.
- **Scope:**
  - **Object-level authorization (IDOR):** for each endpoint with a path ID, verify that a member cannot read or change another member's records, ratings, notes, collections, taste grids, DNA profile, invitations, or friendship state, and that friend-only data requires an accepted friendship plus the friend's sharing/consent settings.
  - **Admin boundaries:** admins do not gain automatic access to private member notes/ratings; sensitive admin actions keep recent-sign-in confirmation and audit logging.
  - **Session and CSRF:** session fixation protection, cookie flags (`HttpOnly`, `Secure`, `SameSite`), logout invalidation, disabled-account session revocation.
  - **Input handling:** SQL built with bound parameters only (review dynamic `ORDER BY`/filters in `CatalogQueries`), request size/page-size caps, safe error bodies (no stack traces or SQL).
  - **Invitations and tokens:** unpredictability, hashing, single use, expiry, atomic redemption (existing tests extended where missing).
  - **Rate limits:** auth endpoints (exists) plus cost-bearing AI endpoints (quota exists; verify per-user enforcement).
  - **HTTP security headers** at Caddy: HSTS, `X-Content-Type-Options`, `Referrer-Policy`, `frame-ancestors`/`X-Frame-Options`, and a Content-Security-Policy compatible with TMDB/Wikimedia images.
  - **AI boundary:** model output cannot select user identities or bypass tool authorization; prompt-injection text in catalog data is treated as data.
- **Deliverables:** fixes for any confirmed finding; an `@SpringBootTest` authorization test suite (negative tests: other member, unauthenticated, non-friend, revoked consent, non-admin); a security review table (finding, severity, status, evidence).
- **Exclusions:** penetration testing of Railway infrastructure; third-party paid scanners.
- **Exit:** every endpoint in the C00 inventory has at least one negative authorization test or a documented reason; no open high/critical findings.

### AF-C03 — Privacy and data lifecycle

- **Objective:** close the AF-00 "privacy operations" open decision with implemented, verifiable behavior.
- **Scope:**
  - Logs: no emails, tokens, passwords, notes, or prompts at INFO level; AI request logs store only what is needed for quotas and cost.
  - Account deletion / data export path: verify what exists; if missing, propose the minimal flow as a Proposal Issue for the owner (not implemented without approval because it changes product behavior).
  - Retention of expired verification/reset tokens, sessions, and AI usage rows: define and, if approved, implement scheduled cleanup.
  - `/privacy` notice accuracy versus actual processing (Resend, OpenAI, Railway, TMDB images).
- **Exclusions:** legal advice; GDPR/APPI certification claims.
- **Exit:** logging review complete with fixes; retention rules documented; privacy notice matches the code.

### AF-C04 — Database performance

- **Objective:** measured, indexed, predictable query performance on the ~100k-title catalog.
- **Scope:**
  - Restore the 2026-12-10 backup into a **local** PostgreSQL 18 container (never staging) and capture `EXPLAIN (ANALYZE, BUFFERS)` for hot paths: catalog browse/search (all media types, sort orders), recommendation candidates, curated recommendations, AI ask candidate retrieval, Movie Match preview/full, Film Compatibility, Cinematic DNA refresh, library and collection listing, homepage status badges.
  - Add missing indexes through additive Flyway migrations (use `CREATE INDEX` that is safe for the data volume; note lock impact).
  - Fix N+1 patterns and unbounded result sets.
  - Record p50/p95 latency before/after for each hot path using a small repeatable script.
- **Targets (proposed):** p95 ≤ 300 ms for browse/search/library; ≤ 1.5 s for recommendation and match endpoints excluding external AI latency.
- **Exclusions:** caching layers (Redis etc.), read replicas, partitioning.
- **Exit:** every hot path measured; regressions none; migrations verified on an empty database and on the restored dataset, with a restart to confirm Flyway history.

### AF-C05 — Recommendation accuracy and test coverage

- **Objective:** lock in recommendation correctness with automated regression tests.
- **Scope:**
  - Hard-constraint tests: watched/dropped titles excluded; media-type scope respected (films never mixed into series results and vice versa); runtime limits with unknown runtime not satisfying a limit; year/country/genre constraints; insufficient-evidence result returned rather than padding.
  - Cinematic DNA uses film data only (owner decision).
  - Ranking explanations reference real evidence (rated director, matched feature), and generic labels stay deprioritized (PR #169).
  - AI parse fallback: deterministic behavior when the provider is unavailable or returns malformed JSON; quota exhaustion path.
  - A fixed evaluation set (the 15 prompts verified in PRs #170–#171 plus anime/series/documentary cases) run against a local dataset with stub AI responses, asserting precision on expected titles.
  - Backend tests for currently untested modules: Collections, Friends, Movie Match, Film Compatibility, Taste Grids, Series progress, Director affinity, onboarding.
  - Frontend: decide in this phase whether a minimal Vitest setup for pure helpers (pagination, media labels, i18n key parity across the three locales) is justified; i18n key parity may instead be a build-time TypeScript check.
- **Exit:** all hard constraints covered by tests; evaluation set passes; coverage report attached (JaCoCo, informational, no arbitrary threshold).

### AF-C06 — Frontend quality and maintainability

- **Objective:** improve load performance and maintainability without visual changes.
- **Scope:**
  - Route-level code splitting with `React.lazy` for admin console and heavy pages to bring the initial chunk under Vite's 500 kB warning.
  - Split `App.tsx` along existing page boundaries only where it reduces coupling; no redesign.
  - Accessibility pass: labels, focus states, keyboard reachability of poster-card actions and drag-reorder alternatives, color contrast on badges, `alt` text.
  - Error and loading states for network failures; no unhandled promise rejections.
  - Translation completeness check for English, Chinese, and Spanish.
- **Exclusions:** new UI library, state management library, or visual redesign.
- **Exit:** no Vite chunk warning; manual smoke on desktop and mobile widths recorded with screenshots; build passes.

### AF-C07 — Operations and release readiness

- **Objective:** make the deployment reproducible, observable, and recoverable.
- **Scope:**
  - Backup runbook: promote the local `pg_dump` script into `scripts/` with documentation (no secrets), plus a documented restore drill.
  - Health/readiness: Actuator exposure limited to health; no component details leaked publicly.
  - Configuration inventory: every environment variable documented with purpose and whether secret (values never written).
  - CI additions where cheap: `npm audit --audit-level=high`, and a Flyway migration check against a PostgreSQL service container.
  - Release checklist and rollback procedure (redeploy previous Railway deployment; migrations are additive).
  - Version tag proposal (e.g. `v2.0.0`) for the owner to approve.
- **Exclusions:** paid monitoring/APM, multi-region, autoscaling changes.
- **Exit:** runbooks merged; CI green with new checks; release checklist ready for owner sign-off.

### AF-C08 — Documentation and portfolio presentation

- **Objective:** make the project easy to evaluate by Japanese engineering reviewers within a few minutes.
- **Scope:**
  - README (all four language versions, including Japanese): architecture diagram, tech stack rationale, key engineering decisions (security model, recommendation pipeline, query optimization), test and CI evidence, live demo access policy (invite-only).
  - Short architecture decision records for 4–6 key decisions (modular monolith, session + CSRF over JWT, hand-written SQL via JdbcClient, deterministic ranking with AI reranking, data-source rights handling).
  - Update AF-00/AF-04/`docs/README.md` status to reflect the closeout stage, preserving IDs and history.
- **Exclusions:** marketing copy that claims unverified metrics.
- **Exit:** documentation links and anchors checked; every claim in README is backed by code or test evidence.

### AF-C09 — Closeout report

- **Objective:** a single, honest record of release readiness.
- **Deliverable:** `docs/AfterFrame_v2_Closeout_Report.md` containing completion status per phase, test results (counts, durations, CI links), performance before/after, security review table, remaining risks and known limitations, and a release-readiness checklist with items awaiting owner action.
- **Exit:** owner reviews the report; release/tag decision left to the owner.

## 6. Risks for the closeout itself

| Risk | Mitigation |
| --- | --- |
| A security fix changes behavior members rely on | Negative tests first; fix minimal; call out behavior changes in the PR. |
| Index migrations lock large tables on staging | Measure on the restored local dataset first; schedule deployment with the owner. |
| Test suite grows slow | Reuse Spring context; keep evaluation fixtures small. |
| Scope creep into features | Anything changing product behavior becomes a Proposal Issue for the owner. |

## 7. Open decisions for the owner

1. Approve the proposed latency targets in C04.
2. Whether account deletion / data export is required for this release (C03).
3. Whether to tag a release (`v2.0.0`) after C09.
