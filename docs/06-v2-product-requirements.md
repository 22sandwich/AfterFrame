# AfterFrame — Version 2 Product Requirements Document (PRD)

| Field | Value |
| --- | --- |
| Document ID | AF-V2-PRD |
| Document revision | 0.1 |
| Date | 2026-12-09 |
| Status | Draft for owner review and engineering planning |
| Product | AfterFrame |
| Website | https://afterframefilm.com/ |
| Repository | https://github.com/22sandwich/AfterFrame |
| Intended reader | Product owner, Codex, and other AI coding agents |

## 1. Purpose and product direction

AfterFrame is an invitation-only film journal and explainable AI-powered film recommendation application. Version 2 extends the personal film experience into a private, consent-based social cinema experience. It should help users discover their cinematic tastes, share selected film experiences, and find films they can enjoy together.

The owner reports that v1 is online, the catalog contains approximately 5,000 films, poster permission has been obtained, and the existing recommendation experience is being tested by users. These statements establish planning context, not independently verified production acceptance. Inspect the current repository, deployment configuration, and permission records before relying on implementation details.

Continue to use the existing React + TypeScript + Vite, Java 21 + Spring Boot, PostgreSQL, Flyway, and GitHub workflow unless a separate architecture decision is approved. Reuse the current recommendation pipeline and authorized poster integration. Do not introduce an additional application, server, paid dependency, or recommendation model without justification and approval.

### 1.1 Relationship to existing requirements

This document supplements, rather than replaces, the existing AF-00 through AF-05 requirements. Original v2 requirements `V2-01` through `V2-04` remain traceable. Version 1 requirements, security guarantees, and acceptance tests remain in force.

- **Original approved v2 scope:** friends, Movie Match, director-work ranking, and independent ranking navigation/sharing preferences.
- **Owner-requested addition on 2026-12-09:** English/Spanish language switching and AI recommendation explanations in the selected language.
- **Additional feature proposals:** taste profile, collections, compatibility, shareable grid, annual report, activity feed, and group recommendations. These are planning candidates, not approval to implement everything now.
- **Proposed engineering priorities:** P0, P1 and P2 below describe a suggested release sequence; confirm it with the owner before committing to a release scope.

An administration console was discussed separately as operational work. It is not implicitly included in this PRD. Integrate with existing administration and cost-control capabilities where appropriate.

## 2. Release scope and feature register

P0 = recommended core release; P1 = next expansion after core flows; P2 = later expansion. All identifiers in this table are requirement identifiers, not GitHub issue numbers.

| ID | Feature | Priority | Status | Proposed release |
| --- | --- | --- | --- | --- |
| AF2-01 | Internationalization and language switcher | P0 | Owner-requested | 2.0 |
| AF2-02 | Multilingual AI recommendations and explanations | P0 | Owner-requested | 2.0 |
| AF2-03 | Friends and member profiles | P0 | Original V2-01; profile details proposed | 2.0 |
| AF2-04 | Movie Match (two-person recommendations) | P0 | Original V2-02 | 2.0 |
| AF2-05 | Director Affinity (director-work ratings ranking) | P0 | Original V2-03/V2-04 | 2.0 |
| AF2-06 | Cinematic DNA (AI taste profile) | P1 | Proposal | 2.1 |
| AF2-07 | Personal and shared collections | P1 | Proposal | 2.1 |
| AF2-08 | Film Compatibility (taste comparison) | P1 | Proposal | 2.1 |
| AF2-09 | Movie Taste Grid (shareable film collage) | P1 | Proposal; rights gate | 2.2 |
| AF2-10 | AfterFrame Wrapped (annual film report) | P2 | Proposal | 2.2 |
| AF2-11 | Friends' activity feed | P2 | Proposal | 2.2 |
| AF2-12 | Group Movie Match | P2 | Proposal | Later 2.x |

The proposed 2.x roadmap includes every feature above. P1/P2 work must not block or silently expand the 2.0 core release. The owner may reprioritize after reviewing the plan.

## 3. Functional requirements

### AF2-01 — Internationalization and language switcher (P0)

**Goal:** Allow users to experience AfterFrame in English or Spanish, beginning with Spanish suitable for Mexican and wider Latin American users.

Requirements:

- English remains the existing default and fallback. Initial supported locales are proposed as `en` and `es-MX`; confirm the exact locale identifiers before implementation.
- Add an accessible language selector in the main navigation or account settings, also usable on mobile and before sign-in.
- Persist the selected locale for guests locally and for signed-in members as an account preference. Define how local and account preferences are reconciled at sign-in; propose a consistent rule for approval.
- Translate user-facing navigation, pages, buttons, labels, validation messages, loading/empty/error states, and new v2 features. Include account flows and transactional email templates (verification and password reset) in the localization plan; select the email locale at request time or from the saved preference as appropriate.
- Use a centralized translation-resource architecture. `i18next` / `react-i18next` is a candidate, not a mandatory dependency. Backend errors should expose stable machine-readable codes and localizable parameters rather than forcing the client to parse English prose.
- Prefer an available localized film title for display; fall back to the existing English title or original title when absent. Preserve canonical movie IDs, proper names, original metadata, and source provenance. Do not fabricate localized titles or automatically translate private user-authored content.
- Keep display language separate from film search coverage, film spoken-language filters, and the language of a user's free-text input. Preserve existing supported search behavior; changing the interface locale must not restrict search or alter stored film records.
- Format dates and numbers consistently with the selected locale. Keep internal data and timestamps language-neutral.

Acceptance criteria:

1. Switching English/Spanish updates the supported UI without signing out or losing data; navigating and reloading preserve the preference according to the approved persistence rule.
2. A signed-in user can recover the saved preference in another session. Guest preference works independently.
3. Missing translations fall back safely, without exposing raw translation keys or breaking the layout. Both locales pass mobile and desktop checks, including longer Spanish strings and keyboard access.
4. Film details use the available localized title or defined fallback; search works independently of UI language. Existing records, IDs and recommendation filters remain unchanged.
5. Registration and password-reset workflows show understandable localized messages; emails use their defined locale. Test both locales and the fallback path.

### AF2-02 — Multilingual AI recommendations and explanations (P0)

**Goal:** Preserve the existing recommendation quality and return AI-generated explanations in the user's selected interface language, even when the query is written in another supported language.

Requirements:

- Accept natural-language recommendation requests in English and Spanish. Preserve existing supported input languages and structured constraints; do not regress existing Chinese input support if present in the current implementation.
- Pass an allowlisted response locale to the backend and explanation-generation logic. The locale is a presentation preference, not a film-language constraint. A Spanish query can return English explanations when the UI is English, and vice versa.
- Generate explanations directly in the target language where the model is already used; do not add a translation call to every recommendation by default. Any deterministic explanation templates and fallback text must also be localized.
- Retain server-side constraint validation, watched-film exclusion, ranking, candidate identity checks, and evidence/source rules. The model must not override them, fabricate metadata, or invent films outside the validated candidate set.
- Localize Movie Match and, if approved, Cinematic DNA and group recommendation explanations using the same mechanism.
- When the user switches languages after obtaining recommendations, keep the same candidates, ordering, filters, and user records. Reuse a valid locale-specific cached explanation if available; otherwise regenerate only the explanation or use a localized deterministic fallback. Regeneration must be bounded by existing quota and budget rules and must not cause repeated automatic paid requests on rapid toggles.
- Cache only when compatible with privacy and source rights. If caching is implemented, isolate results by user/authorized participant set, relevant preference/candidate version, and locale; invalidate stale explanations or consent-dependent results.
- Preserve current AI cost limits and fallback behavior. Do not pass poster assets, restricted TMDB data, credentials, or another user's private content to the model. Reassess provider usage and data handling if the existing AI design changes.

Acceptance criteria:

1. The same valid request and fixed candidate fixture produce equivalent parsed constraints for English and Spanish inputs. For example, `a romantic film under two hours` and `una película romántica de menos de dos horas` enforce the same duration and genre conditions when supported.
2. The final explanation and fallback text are English in English mode and natural Latin American Spanish in Spanish mode. Mixed input/response locales work correctly.
3. Switching language on an existing result does not change film IDs or ranking, bypass filters, or issue an unbounded number of paid requests.
4. Unsupported locale, provider error, quota exhaustion, malformed output, and unavailable metadata have safe localized handling. Existing recommendation regression tests still pass.

### AF2-03 — Friends and member profiles (P0; V2-01)

**Goal:** Establish private, reciprocal friendship relationships between existing invited members.

Requirements:

- Search for eligible members using an approved discoverability mechanism (e.g., username or public display handle); do not expose email addresses in member search results.
- Send, accept, decline, cancel, and remove friendship requests/relationships. Prevent self-friending and duplicate reciprocal or pending relationships. Requests and acceptance must be authenticated and authorized on the server.
- Provide a member profile showing approved profile fields and optional favorites/film statistics. The owner must be able to configure which film information is visible to friends. Do not make private viewing history, ratings, notes, or profile statistics public by default.
- Provide a way to manage incoming/outgoing requests and remove a friend. After removal or revoked visibility, access to protected profile information and shared recommendations must be reevaluated immediately.
- Rate-limit search and requests as needed; minimize user enumeration. Decide blocking and in-app notifications before implementation rather than creating an unapproved messaging system.

Acceptance criteria:

1. Two distinct members can send and accept a request and see a single reciprocal friendship; decline, cancel, duplicate, concurrent and self-request cases behave consistently.
2. A visitor or unrelated member cannot access friendship management or private profile data. A user cannot accept requests addressed to someone else.
3. Friendship alone does not disclose private records. Visibility changes and unfriending are enforced by the backend, not merely hidden in the UI.

### AF2-04 — Movie Match: two-person recommendations (P0; V2-02)

**Goal:** Recommend films that two consenting users can enjoy together.

Requirements:

- Select an eligible friend and obtain explicit permission from both users for the defined shared recommendation scope. Friendship is not permission to process or disclose private viewing data. Define consent lifecycle, revocation, and eligibility before coding.
- Reuse the existing individual recommendation service to obtain candidate signals for each participant, using only permitted preference data. Do not expose one participant's raw private records, notes, or individual ratings to the other.
- The backend excludes films already watched by either participant and validates all requested hard constraints (duration, genre, film language, release period, etc., according to existing support). Missing data must not be represented as satisfying a hard constraint.
- Compute a transparent joint ranking with a balance/fairness mechanism that avoids consistently favoring one participant. The exact normalization, score combination, diversity rules, and minimum preference evidence are engineering proposals to be tested and approved; do not lock arbitrary weights or present scores as calibrated probabilities.
- Return joint recommendations and safe, localized explanations based on allowed shared signals. Retain evidence, uncertainty and no-spoiler rules. If evidence is sparse, return a suitable limited result or an explicit explanation of insufficient data.
- Balanced mode is the initial proposed experience. Discovery and Date Night are optional later modes; they must be separately scoped and must retain consent and hard-filter rules.
- Adding a result to a personal or shared list must remain an explicit user action and obey that list's access controls.

Acceptance criteria:

1. Without both users' active consent, neither can execute the shared recommendation or retrieve a previous protected result.
2. With consent, eligible fixture candidates are ranked using both preference profiles; films watched by either member are excluded. Tests cover hard constraints, ties, sparse preferences, no results, and a clear imbalance between users' interests.
3. Responses do not reveal another user's private ratings or notes or allow arbitrary user ID substitution. Revocation and unfriending block future access and invalidate protected cached results.
4. English and Spanish explanations work; provider failure and exhausted AI budget still permit an appropriate deterministic recommendation or clear fallback.

### AF2-05 — Director Affinity (P0; V2-03 and V2-04)

**Goal:** Rank directors by the user's ratings of their films, not by opinions about the directors as people.

Requirements:

- Aggregate the current user's eligible film ratings by director and compute average rating and rated-film count using the existing catalog relationship model.
- A co-directed film may contribute once to each associated director; it must not be counted twice for the same director. Unrated films do not affect the average. Handle edited/deleted ratings consistently.
- Show average rating, rated-film count and a link to the director/collected works. Define ordering, ties, and rounding so output is reproducible.
- A minimum sample threshold (e.g., three rated films) remains a proposal. Show sample size and avoid misleading certainty for small samples; confirm threshold and behavior before implementing.
- Provide a dedicated navigation entry and two independent user settings: `nav_visible` and `share_visible` (illustrative names). Hiding the user's navigation link must not change friend-sharing permissions. Sharing is off by default and may only expose the approved aggregate view.

Acceptance criteria:

1. Fixed fixture ratings produce the expected averages and counts, including co-directed films and rating updates/deletions; tie handling is deterministic.
2. Empty, unrated and small-sample states are clearly presented in both locales.
3. Navigation visibility and sharing can be independently changed. Unrelated users and friends without permission cannot access the ranking via a direct URL/API call.
4. No AI invocation is needed for calculation; the UI describes this as a rating of works rather than an assessment of the director personally.

### AF2-06 — Cinematic DNA / AI taste profile (P1 proposal)

**Goal:** Help users understand their cinematic preferences and how those preferences change over time.

Requirements:

- Build evidence-based summaries from the user's own ratings, watched films, director/genre preferences and explicitly permitted notes. Do not infer a user's personality, sensitive traits, or emotional/psychological status from film taste.
- Offer understandable taste tags and optional charts (e.g., storytelling, visual style, emotional depth, suspense, realism, experimental cinema). Use a dimension only if supporting data and a documented scoring method exist; otherwise show insufficient evidence rather than inventing numeric precision.
- Provide an AI-written summary in the selected locale and optional period comparisons if the available history supports them. Identify the relevant date range and evidence, and allow the user to refresh within budget or disable AI-based analysis.
- Prefer deterministic aggregates and bounded generation; cache summaries safely and invalidate them when preferences, consent or relevant history change. Private by default; any sharing requires a separate explicit action.

Acceptance criteria: fixture-derived aggregates and tags are consistent; insufficient evidence produces a clear state; both locales are supported; AI output is grounded in permitted inputs; a revoked permission or deleted record is no longer used on recomputation; provider errors do not break access to basic statistics.

### AF2-07 — Personal and shared film collections (P1 proposal)

**Goal:** Create curated film lists beyond Watched and Watchlist, including a jointly maintained list for friends or couples.

Requirements:

- Create, rename, describe, reorder, and delete personal collections; add/remove existing catalog movies without modifying their personal watched/rating status.
- Support private lists by default and optional friend-visible or explicitly collaborative lists. Define owner/editor/viewer permissions and invitation/removal behavior. Sharing a collection does not share private journal entries.
- Prevent duplicates within a list, enforce authorization per operation, handle concurrent edits, and specify what happens when a relationship or collaboration permission ends.

Acceptance criteria: owner CRUD and list ordering work; duplicates and concurrent conflicts are handled; viewers cannot edit; editors cannot exceed their approved permissions; revoked collaborators cannot continue accessing private shared data; existing viewing records remain unchanged.

### AF2-08 — Film Compatibility (P1 proposal)

**Goal:** Compare the cinematic tastes of consenting friends or partners without confusing film similarity with personal relationship compatibility.

Requirements:

- Use approved shared aggregates for genre, director, common-film ratings and other supported taste signals. Require bilateral consent and friendship/eligibility rules consistent with Movie Match.
- Define reproducible similarity metrics, sample thresholds and normalization before implementation. Distinguish common-rated films from films only one participant has watched.
- Display evidence/sample counts, uncertainty or an insufficient-data state. Avoid a precise percentage when it would imply unsupported accuracy. Never interpret this as the quality or future of a personal relationship.
- Explain similarities and differences without disclosing underlying private notes or individual ratings unless expressly permitted. Use deterministic calculation; optional AI prose is not required.

Acceptance criteria: identical, divergent and sparse fixture profiles yield explainable results; unauthorized comparisons fail; revocation invalidates results; no private data leaks; bilingual presentation is consistent.

### AF2-09 — Movie Taste Grid (P1 proposal; rights gate)

**Goal:** Let users create and share a visually attractive collage of their selected films.

Requirements:

- Choose films and categories such as Favorite Film, Best Visuals, Best Story, Most Moving, Best Soundtrack and Most Romantic. Allow users to change selections, order and supported layout. Use the approved existing film identity model.
- Preview the result and, if legally permitted, export a static shareable image with AfterFrame branding, appropriate attribution and no private content by default. No automatic publication to social media.
- The owner reports receiving poster permission for AfterFrame. That permission must be reviewed for image compositing, downloading, caching and redistribution on third-party platforms; do not assume permission for on-site display also covers export. Disable poster-based export until the applicable scope is confirmed. A text-only grid or separately authorized artwork is a possible fallback.
- Consider browser-based rendering only if the authorized image source and cross-origin rules support it. Do not bypass CDN restrictions or proxy images without permission.

Acceptance criteria: selections and preview work with missing artwork; export uses only approved assets or a text fallback; output has required attribution and no unauthorized personal data; preview/export works on intended devices; no prohibited image redistribution occurs.

### AF2-10 — AfterFrame Wrapped (P2 proposal)

**Goal:** Provide a personal annual film summary, with optional shareable highlights.

Requirements:

- Show watched-film count, total known runtime, average rating, most-watched directors, genre/language distribution and selected highlights for a calendar year where data supports them.
- Define the year boundary/timezone and how watched dates, undated records, repeated viewings and incomplete runtimes are handled. Do not claim exact total hours when runtime or history is incomplete. If the current schema does not record repeated viewings, avoid inventing them.
- Calculate core statistics from database queries; optional localized AI commentary uses existing budget limits and evidence. Default private; share only user-selected aggregate content, subject to asset rights.

Acceptance criteria: year-boundary, missing-date/runtime, unrated and empty-history fixtures produce consistent reports; displayed counts match definitions; no other user's data appears; optional AI failure does not prevent the report.

### AF2-11 — Friends' activity feed (P2 proposal)

**Goal:** Let members see selected film-related activities shared by friends.

Requirements:

- Support opt-in sharing of defined event types (e.g., watched-film activity, shared list updates, optional ratings). No private note sharing by default. Specify per-event visibility, notification behavior and retention before implementation.
- Return a paginated, chronological feed restricted to currently eligible friends and authorized events. Respect changes to privacy settings, deleted source records and unfriending. Do not treat existing private historical records as implicitly shared.
- Do not build a public feed, direct messaging, comments or public review community under this requirement without separate approval.

Acceptance criteria: approved activities appear only for eligible friends; private activity, revoked visibility and removed friendships are enforced server-side; ordering and pagination are stable; empty states work in both languages.

### AF2-12 — Group Movie Match (P2 proposal)

**Goal:** Extend Movie Match to a small group of consenting members.

Requirements:

- Define group size, participant eligibility, invitation/acceptance, expiry and withdrawal before implementation. Every participant must explicitly consent before the group's preferences are processed.
- Reuse the two-person matching architecture and validated candidates. Initial proposed behavior excludes films watched by any participant and balances preferences rather than simply maximizing one member's score.
- Handle incompatible preferences and insufficient candidates transparently. Do not reveal individual private preference data in the group's explanation. Apply per-user and group/global request limits to avoid multiplied API costs.

Acceptance criteria: the group cannot run until all required participants consent; withdrawal or permission changes invalidate protected results; fixture tests cover watched exclusion, fairness, no result, duplicate participants and unauthorized access; both supported locales and safe AI fallback work.

## 4. Cross-cutting requirements

### 4.1 Privacy and security

- Keep invitation-only registration and current server-side authorization, account isolation, and session security intact. Do not introduce public registration or public-by-default profiles.
- Apply authorization to every read/write, including direct API access, search, pagination, generated assets and cached results. Derive the current identity from the authenticated session rather than trusting client/model-supplied user IDs.
- Separate friendship, profile visibility, list collaboration, ranking sharing, feed sharing, and recommendation consent. Each must have explicit scope and revocation behavior. The default is private.
- Administrators retain operational access only; no default access to members' private ratings, viewing history, notes or AI prompts. Retain current CSRF defenses for cookie-based sessions, secure credentials handling, rate limits and least-privilege checks.
- Define retention, cleanup and deletion for social relationships, consents, activity and derived AI data. Minimize stored personal data. Avoid logging raw notes, prompts, credentials or sensitive tokens. Test concurrent and unauthorized operations.

### 4.2 Data, recommendation and asset integrity

- Keep internal film/director IDs stable and reuse existing data sources and catalog queries. Do not reset or reimport the production database in a way that breaks existing member records.
- AI interprets language and explains validated results; the backend remains the authority on user identity, candidate eligibility, hard constraints, ranking, permissions and persistence.
- Use only permitted external fields in each context. The reported TMDB poster permission is not automatically permission to use TMDB data for AI, training, ranking or redistribution; inspect AF-05 and the actual written permission for permitted usage. Keep restricted assets isolated from model inputs.
- Add versioned Flyway migrations for schema changes; do not edit already-applied migrations. Plan data backfill, compatibility, validation and rollback/recovery for production upgrades.

### 4.3 Performance, accessibility and cost

- Reuse the existing frontend/backend deployment. Prefer database aggregation and deterministic calculations for rankings, reports, compatibility and filters.
- Keep paginated/bounded queries and avoid loading all films or all private histories into an LLM prompt. Test with approximately the current catalog size and realistic fixtures; set measurable latency targets after measuring v1 baseline, not arbitrary guarantees.
- Preserve existing global/user API budgets, request quotas and safe fallbacks. Check quota and reserve cost before paid calls, including regeneration and multiplayer requests. Maintain aggregate usage records without unnecessary prompt retention. Do not introduce a paid model or service without approval.
- Continue responsive mobile/desktop support and keyboard-accessible controls. Use consistent loading, empty, denied, and error states in English and Spanish. No unimplemented navigation links should appear in the released UI.

## 5. Engineering planning guidance (proposals, not fixed contracts)

The agent must inspect the current repository before finalizing routes, tables, DTOs, packages or dependencies. Existing code and API contracts take precedence over illustrative names in this section.

| Area | Possible design direction |
| --- | --- |
| Localization | Translation resources, locale preference, stable API error codes, response-locale parameter |
| Friends | Canonical member-pair relationship and request state transitions with database uniqueness and transactional validation |
| Shared recommendations | Scoped consent records, existing candidate services, joint ranker and localized explanations |
| Director Affinity | SQL aggregation over ratings and film/director relationships; independent navigation/share preferences |
| Collections | Collection, item and collaboration records with role-based authorization |
| Taste profile/compatibility | Deterministic preference aggregates with minimal cached derived results, subject to consent and invalidation |
| Activity | Explicit opt-in event records or authorized derived events with stable pagination |
| Sharing | Browser-rendered previews; export only within verified image rights |

Keep application modules separated by domain, reuse existing services instead of duplicating business logic, and preserve existing API compatibility. Any new migration, route or API should have a clear requirement reference and acceptance test. Do not create placeholder tables or UI for deferred features.

## 6. Suggested implementation order and GitHub work items

These are proposed work items, not existing issue numbers. Do not create or implement them all automatically.

| Work item | Scope | Depends on |
| --- | --- | --- |
| V2-PLAN | Read current code/docs, compare v1 behavior, record open decisions and approve the v2 core | None |
| V2-I18N-01 | Localization foundation, guest/account preference, language switcher | V2-PLAN |
| V2-I18N-02 | Localized existing member/auth screens, errors, emails and title presentation | V2-I18N-01 |
| V2-I18N-03 | Multilingual AI parsing/explanations, locale switching, quota and fallback tests | V2-I18N-01; existing recommendation service |
| V2-SOCIAL-01 | Friendship state model, APIs and authorization tests | V2-PLAN |
| V2-SOCIAL-02 | Localized friends/profile UI and privacy controls | V2-SOCIAL-01, V2-I18N-01 |
| V2-MATCH-01 | Bilateral consent and lifecycle | V2-SOCIAL-01 |
| V2-MATCH-02 | Joint candidate filtering, ranking and deterministic tests | V2-MATCH-01 |
| V2-MATCH-03 | Localized Movie Match UI/explanations and integration tests | V2-MATCH-02, V2-I18N-03 |
| V2-DIRECTOR-01 | Director aggregation and independent visibility settings | V2-PLAN |
| V2-DIRECTOR-02 | Localized ranking UI, friend visibility and end-to-end tests | V2-DIRECTOR-01, V2-SOCIAL-02, V2-I18N-01 |
| V2-RELEASE | P0 regression, authorization, localization, mobile, migration and deployment acceptance | All approved P0 work items |

After the owner approves each optional feature, create separate bounded issues for AF2-06 through AF2-12. Compatibility/group matching depend on consent and Movie Match; collections/feed depend on the approved social privacy model; shareable collage/report export depends on verified source rights. Split larger work items further if needed for reviewability.

### GitHub workflow

1. Start with a reviewed requirement and a GitHub Issue referencing its AF2 identifier and the applicable acceptance criteria.
2. Synchronize with `main` and create a dedicated feature/fix branch for the issue.
3. Before editing code, explain the design, changed files, Spring Boot/React concepts, risks and tests to the owner.
4. Implement only the agreed issue scope. Use existing conventions, test locally, and record actual commands/results and limitations.
5. Commit, push, and open a PR linked to the Issue (e.g., `Closes #<issue-number>` when appropriate).
6. Review the diff, run CI, and require owner approval before merging. Keep `main` deployable; delete the merged branch according to repository policy.
7. Update requirement/decision records and release notes. Do not mark an entire milestone complete just because an individual issue is closed.

## 7. Release acceptance gates

The following gates supplement the per-feature acceptance criteria and existing AF-04 tests. Verify against actual code and environment; record passed, failed, skipped and not-run tests separately.

| Gate | Required evidence |
| --- | --- |
| Core functionality | Approved P0 flows pass end-to-end tests in both supported locales. |
| Regression | Existing invitation registration, sign-in/out, password reset, catalog/search, journal, recommendation, and authorization tests remain passing. |
| Privacy | Tests include guest access, unrelated member, friend without consent, cross-user ID substitution, revocation, and independent visibility controls. |
| AI correctness | Fixed fixtures prove hard filtering, candidate grounding, locale-correct explanations, safe fallback, and bounded request/cost behavior. |
| Data migration | Existing v1 accounts, IDs, ratings, notes and viewing records remain intact after the upgrade. Migrations are validated; backup and recovery are rehearsed. |
| User experience | English and Spanish, mobile and desktop, keyboard navigation, loading/empty/error states, and locale persistence are checked. |
| Rights | Actual data/asset permission and attribution are reviewed for newly introduced uses. Export remains disabled where rights are not verified. |
| Production | CI passes, deployment health is verified, budget limits remain active, and the owner approves the rollout. |
| Trial | Collect feedback from the invited trial users, including a Spanish-speaking user where available; fix release-blocking issues. |

## 8. Open decisions for owner review

| Decision | Proposed starting point / issue to resolve |
| --- | --- |
| Release allocation | Core 2.0 = AF2-01 through AF2-05; approve or reprioritize 2.1/2.2/later proposals. |
| Locale contract | English default, Latin American Spanish (proposed `es-MX`); define guest/account precedence and email locale policy. |
| Localized explanations | Choose regeneration vs localized deterministic fallback on switching an existing result; establish cache and budget policies. |
| Profile and discovery | Choose display handle, discoverability, shared profile fields, notifications and whether blocking is part of the first release. |
| Consent | Define Movie Match scope, duration, per-use vs durable consent, revocation and handling previously shared results. |
| Joint ranking | Define score normalization, fairness, sparse-data policy and supported modes; approve test fixtures. |
| Director Affinity | Choose minimum rated-film threshold, rounding, tie-breaks and sharing granularity. |
| Taste and compatibility | Approve evidence sources, scoring dimensions, sample minimums and whether AI may use explicitly authorized notes. |
| Collections/feed | Approve collaborator permissions, event visibility and retention, including unfriending behavior. |
| Poster rights | Confirm written permission scope for display, composition, export and social redistribution; preserve attribution and disable unapproved uses. |
| Group matching | Decide group-size cap, invitation/withdrawal process, joint scoring and budget rules. |
| Release quality | Establish performance targets after baseline measurement and decide rollout/recovery strategy. |

## 9. Initial instructions for the AI agent

This PRD is a planning input, not authorization to execute all features. Begin with read-only analysis.

- Read root `AGENTS.md`, `docs/README.md`, the current AF-00 through AF-05 documents, and existing code/tests related to localization, authentication, catalog, recommendations, privacy, AI quotas, and deployment. Compare current implementation with this PRD; report any divergence or unsupported assumptions.
- Identify what can be reused, what is missing, and what requires a product or architecture decision. Verify current library compatibility and provider/asset rules if relevant. Do not infer permission from technical accessibility.
- Return an engineering proposal containing recommended milestone boundaries, the dependency order, bounded GitHub issues with acceptance criteria, proposed APIs/data changes, test strategy, privacy/cost risks, and a production migration/rollback plan.
- Explain the first issue in beginner-friendly terms, including the relevant Spring Boot and React concepts and request/data flow. The owner is learning Spring Boot through real project work.
- Wait for the owner's approval before changing repository files, creating issues, adding dependencies, using paid services, or deploying. After approval, implement one issue at a time on its own branch. Never merge without owner approval.

## 10. Source and change notes

- Original baseline: AF-00 project handoff; AF-01 project charter; AF-02 product requirements (including V2-01–V2-04); AF-03 architecture and data design; AF-04 delivery and acceptance; AF-05 source rights and compliance. The originally supplied documents were dated 2026-10-09; use current repository versions for implementation.
- Product discussion on 2026-12-09: proposed social and cinematic-identity roadmap (Friends, Movie Match, Director Affinity, Cinematic DNA, Movie Taste Grid, Wrapped, Collections, Film Compatibility, friends' activity and group recommendations).
- Owner addition on 2026-12-09: Spanish language switching and corresponding-language AI recommendation explanations.
- This draft assigns AF2 identifiers and suggests acceptance tests, privacy boundaries and implementation sequence to make the discussion actionable. These additions require review; they are not claims about already implemented behavior.
