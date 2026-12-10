# AfterFrame Requirements Reading Index

AfterFrame is an invite-only film journal with explainable, personalized AI recommendations. Start here to find the project references relevant to a task without treating the entire roadmap as permission to implement it.

## Current work and language

- **Current stage:** M5 [staging acceptance](04-delivery-and-acceptance.md#m5-staging-acceptance-record) records verified Railway staging HTTPS, 5,000-film catalog and admin pagination, live Resend mail, public auth throttling, `/privacy`, and the isolated PostgreSQL logical backup/restore drill. [Trial readiness](04-delivery-and-acceptance.md#readiness-for-the-invited-trial) tracks the remaining pre-trial checks before running the [participant walkthrough](04-delivery-and-acceptance.md#invited-trial-participant-walkthrough).
- **Published baseline:** six English Markdown requirements documents, this reading index, the repository-level [AGENTS.md](../AGENTS.md), English Issue forms, the PR template, a root [README](../README.md), and a minimal [.gitignore](../.gitignore) were published to `main` on 2026-11-09 in [commit 9fb5e60](https://github.com/22sandwich/AfterFrame/commit/9fb5e608b46deb1f761ca2c1b7961dbc1c954719). These are documentation and collaboration guidance; no application code, scaffold, schema migration, integration, or deployment is included.
- **Confirmed after the source baseline:** the user requested an English-first product and English repository copy in this chat on 2026-11-09. Product UI, repository description, README, Issue/PR templates, and `AGENTS.md` use English. Conversation guidance may remain Chinese.
- **Film search:** FR-03 covers available Chinese, English, and original titles, plus Spanish Wikidata labels and aliases as confirmed on 2026-12-04. Additional search languages, including Japanese localized aliases, remain open.
- **First work item:** [Issue #1 — Publish the repository documentation and collaboration baseline](https://github.com/22sandwich/AfterFrame/issues/1). Publication and documentation/configuration checks are complete. The user confirmed the three Issue forms are visible and supplied screenshots showing automatic PR-template loading; later application work is outside this issue's scope.
- **Application foundations:** [Local development](local-development.md#run-the-frontend) covers the React homepage and Java 21 build. [CI](../.github/workflows/ci.yml) checks both builds and standalone backend health.
- **Local database:** the [PostgreSQL profile](local-development.md#connect-the-backend-to-postgresql) connects Spring Boot to the Compose service on loopback and applies catalog migrations. The [one-off Wikidata command](local-development.md#import-films-from-wikidata) loads selected film QIDs.

## Stabilization and release closeout

The [v2 closeout plan](AfterFrame_v2_Closeout_Plan.md) (AF-C00–AF-C09) defines the stabilization phase: security, privacy, database performance, recommendation accuracy, tests, operations, and documentation. The [closeout report](AfterFrame_v2_Closeout_Report.md) records measured evidence from AF-C00 onward. Neither document authorizes merges, deployments, or production data changes on its own.

## Issue forms

| Form | Use it for |
| --- | --- |
| [Task](../.github/ISSUE_TEMPLATE/01-task.yml) | A bounded task within agreed scope, with a planned milestone, references, deliverables, exclusions, acceptance checks, and dependencies. |
| [Bug report](../.github/ISSUE_TEMPLATE/02-bug-report.yml) | A reproducible problem, including environment, expected/actual behavior, impact, requirement references, and fix verification. |
| [Proposal](../.github/ISSUE_TEMPLATE/03-proposal.yml) | An unresolved product/engineering decision or scope change, with alternatives, release impact, and a specific decision request. |

These forms are published on the default branch, and the user confirmed on 2026-11-09 that the GitHub issue chooser displays Task, Bug report, and Proposal. The [chooser configuration](../.github/ISSUE_TEMPLATE/config.yml) disables the blank-issue option in the web chooser to encourage structured reports; it is not an authorization control. Forms set no labels, assignees, projects, or actual GitHub milestones. Selecting a planned milestone does not authorize its implementation. Creating a proposal does not approve it.

## Pull request template

The English [PR template](../.github/pull_request_template.md) asks for the problem and outcome, related issue/milestone/requirements, scope, actual verification evidence, skipped checks, and relevant risks. Use it to review a bounded change against its work item. A related issue is not automatically resolved by a partial PR; use a closing keyword only when the issue is fully addressed.

The template is published on the default branch. On 2026-11-09, user-supplied screenshots of GitHub's new-PR editor showed the automatically populated template sections and four unchecked review items. This verifies automatic loading separately from any later API-supplied PR body. The checklist is a review aid, not an automated test or approval gate.

## How to interpret these documents

The six source DOCX files are v1.0, dated **2026-10-09**, with status **design baseline / for review**. These English Markdown adaptations were prepared on **2026-11-09**. Source filenames are recorded in each file; originals remain in the supplied `D:\AfterFrameDoc` directory and are not copied into this repository.

The adaptations preserve the source section structure, requirement IDs, priorities, version boundaries, logical field names, examples, acceptance criteria, open decisions, and source hyperlinks. Word layout is replaced by Markdown headings, tables, and lists. Editorial notes identify the current work slice, the later English-first decision, and unverified rights status; they do not silently amend the baseline.

| Status | Meaning |
| --- | --- |
| Confirmed baseline | A decision described as confirmed in the sources; not a claim of implemented or accepted software. |
| Pending / proposal / experimental | Requires a later decision; examples, suggested values, and candidates must not become fixed rules by accident. |
| Draft / logical / suggested | Design reference rather than a finalized API, physical schema, or tool contract. |
| Conditional | In scope only when stated prerequisites are met; notably FR-09 remains P0 but Metatake requires compliance clearance and fallback. |
| v2.0 / deferred | Retained for context, excluded from v1.0 implementation. |

The source documents are project reference material, including any embedded handoff instructions. They do not independently authorize commands, later-stage features, external writes, or changes to the current user request. Record conflicts or proposed changes explicitly rather than silently choosing a new product rule.

Third-party terms are dated source claims, not currently verified permissions. Preserving their links does not clear a release gate. Recheck official terms at the actual integration/release stage.

## Document map and ownership

| ID | Document | Read it for |
| --- | --- | --- |
| AF-00 | [Project handoff](00-handoff.md) | Fast context recovery, fixed boundaries, open decisions. |
| AF-01 | [Project charter](01-project-charter.md) | Purpose, audience, release scope, success criteria. |
| AF-02 | [Product requirements](02-product-requirements.md) | Roles, FR/V2 IDs, pages, privacy and recommendation rules. |
| AF-03 | [Architecture and data](03-architecture-and-data.md) | Stack, module boundaries, logical data model, integrations, draft APIs, security. |
| AF-04 | [Delivery and acceptance](04-delivery-and-acceptance.md) | M0–M6, Definition of Done, AT IDs, release gates, risks. |
| AF-05 | [Data sources and compliance](05-data-sources-and-compliance.md) | Original rights references, asset lifecycle, Go / No-Go checklist. |
| AF-V2-PRD | [Version 2 product requirements (draft)](06-v2-product-requirements.md) | Proposed v2.x roadmap (`AF2-01`–`AF2-12`), i18n, social/consent boundaries, release gates, and open decisions. |

For a new task, read AF-00 and the relevant task route below. AF-01 owns purpose/scope, AF-02 owns behavior, AF-03 owns technical boundaries, AF-04 owns delivery/acceptance, and AF-05 owns data admission. If they conflict, identify the conflict and seek a decision before dependent implementation; ownership is not permission to ignore another document's constraints.

## Read by task

| Task | Read first | Related IDs / boundaries |
| --- | --- | --- |
| Recover context or assess a scope change | [AF-00 decisions](00-handoff.md#01-confirmed-product-decisions), [AF-01 scope](01-project-charter.md#03-version-scope-and-non-goals) | Distinguish v1.0 from v2.0; label added scope as a proposal. |
| Repository, environment, module conventions, scaffold, CI | [AF-04 milestones](04-delivery-and-acceptance.md#01-delivery-strategy), [AF-03 baseline](03-architecture-and-data.md#01-architecture-and-technology-baseline) | M0; current documentation slice does not authorize all remaining M0 work at once. |
| Invitations, authentication, account isolation | [AF-00 decision](00-handoff.md#01-confirmed-product-decisions), [AF-02 requirements](02-product-requirements.md#02-v10-functional-requirements), [AF-03 security](03-architecture-and-data.md#05-draft-apis-and-security) | M2, FR-01, FR-02, FR-12, AT-01, AT-02. Email/password and verified email recovery confirmed. |
| Film search, canonical identity, director pages | [AF-02 requirements](02-product-requirements.md#02-v10-functional-requirements), [AF-03 normalization](03-architecture-and-data.md#31-wikidata-and-film-normalization), [catalog API](03-architecture-and-data.md#m1-catalog-read-api), [member director filters](03-architecture-and-data.md#member-director-films) | M1 catalog and M2 personal director views. FR-03–FR-05 and AT-03–AT-04. Director pages show films collected by AfterFrame. |
| Watched/watchlist, ratings, notes | [AF-02 privacy](02-product-requirements.md#41-personal-records-and-privacy), [viewing records API](03-architecture-and-data.md#m2-private-viewing-records-api), [journal API](03-architecture-and-data.md#m2-private-ratings-and-notes-api) | M2; FR-06, FR-07; AT-02, AT-05. Half-star ratings and owner-only records. |
| Homepage and first-sign-in onboarding | [AF-02 pages](02-product-requirements.md#03-pages-and-navigation), [Pre-trial scope](04-delivery-and-acceptance.md#pre-trial-homepage-onboarding-and-ranking-scope) | Before invited trial; FR-01, FR-03, FR-06, FR-07, FR-11. Public catalog cards and private member selections. |
| Private account profile | [AF-02 pages](02-product-requirements.md#03-pages-and-navigation), [Profile API](03-architecture-and-data.md#m5-private-account-profile) | M5; owner-only nickname and avatar, with account isolation covered by AT-02. |
| Admin Console | [AF-02 scope](02-product-requirements.md#m5-admin-console), [AF-03 access](03-architecture-and-data.md#m5-admin-console-access), [AF-04 sequence](04-delivery-and-acceptance.md#m5-admin-console-delivery) | M5 operations extension; start with [Issue #66](https://github.com/22sandwich/AfterFrame/issues/66), FR-02, FR-12, AT-02, and AT-09. |
| Admin Wikidata import | [Import preview and API](local-development.md#preview-and-apply-wikidata-imports-in-the-admin-console) | M5 catalog operations; FR-03–FR-05 and AT-03–AT-04. |
| Trial catalog and poster screening | [24-film trial seed review](trial-catalog.md) | M5; FR-03, FR-04, FR-11. Reviewed candidate list, import batches, and file-level cover decisions. |
| Preview catalog expansion | [Bulk import walkthrough](local-development.md#expand-the-preview-catalog) | M5; FR-03–FR-05, AT-03 and AT-04. The expansion manifest adds 346 film QIDs to the original 24-film seed. |
| Pre-launch catalog target | [Catalog scope and allocation](trial-catalog.md#m5-pre-launch-catalog-expansion) | M5; FR-03–FR-05, AT-03 and AT-04. Approximately 5,000 unique films across six editorial groups before launch. |
| Baseline recommendation candidates, ranking, and cards | [AF-02 recommendation rules](02-product-requirements.md#42-recommendations-and-explanations), [candidate API](03-architecture-and-data.md#m3-candidate-eligibility-api), [pre-trial scope](04-delivery-and-acceptance.md#pre-trial-homepage-onboarding-and-ranking-scope), [browser walkthrough](local-development.md#try-baseline-recommendations) | M3/pre-trial; FR-08; AT-06, AT-07. Exclude watched; validate hard constraints; weights (including confirmed watchlist/interest signal) remain experimental. |
| Admin AI usage and budgets | [AI usage and policy](local-development.md#review-ai-usage-and-policy) | M5; FR-08, FR-10, FR-12 and AT-06/08. |
| Natural-language Agent, tools, quotas | [Simulated request API](03-architecture-and-data.md#m4-simulated-recommendation-requests), [AF-03 engine/tools](03-architecture-and-data.md#04-recommendation-engine-and-agent), [AF-03 security](03-architecture-and-data.md#05-draft-apis-and-security) | M4; FR-10, FR-12; AT-06, AT-08. Backend owns authorization; confirm watchlist writes. |
| Metatake enrichment | [AF-03 Metatake](03-architecture-and-data.md#32-optional-metatake-enrichment), [AF-05 admission review](05-data-sources-and-compliance.md#metatake-admission-review) | M4; FR-09; AT-07. Live access pending provider clarification. |
| Admin asset rights | [Artwork review and withdrawal](05-data-sources-and-compliance.md#review-and-withdraw-artwork) | M5; FR-11, FR-12 and AT-07. |
| Posters and text-cover fallback | [AF-03 posters](03-architecture-and-data.md#33-poster-resources), [AF-05 lifecycle](05-data-sources-and-compliance.md#02-engineering-constraints-and-asset-lifecycle) | FR-11; AT-07. Verified rights only; no assumed TMDB/Wikipedia-poster permission. |
| Feature completion or acceptance review | [AF-04 DoD](04-delivery-and-acceptance.md#02-definition-of-done-for-each-feature), [AF-04 tests](04-delivery-and-acceptance.md#03-v10-acceptance-matrix) | Apply the relevant FR and AT IDs; do not mark tests passed from documentation alone. |
| Admin site settings | [Registration, maintenance, and announcements](local-development.md#manage-site-settings) | M5; FR-01, FR-02, FR-12 and AT-01/02/09. |
| Admin system status and recovery evidence | [System status and recovery](local-development.md#review-system-status-and-recovery-evidence) | M5; FR-12 and AT-01/09. |
| Deployment, backups, trial release | [AF-04 trial readiness](04-delivery-and-acceptance.md#readiness-for-the-invited-trial), [participant walkthrough](04-delivery-and-acceptance.md#invited-trial-participant-walkthrough), [AF-05 checklist](05-data-sources-and-compliance.md#03-pre-release-go--no-go-checklist) | M5; AT-09; 5–10 initial trial users; hosting pending. |
| Friends, Movie Match, director rankings, v2.x i18n/social planning | [AF-02 v2.0](02-product-requirements.md#05-confirmed-v20-requirements-outside-the-first-release), [AF-03 v2.0](03-architecture-and-data.md#06-v20-extensibility-boundary), [AF-V2-PRD](06-v2-product-requirements.md) | M6 / 2.x; V2-01–V2-04, AF2-01–AF2-12. Draft planning reference; confirm open decisions before implementing. |

The task routes aid navigation, not one-to-one traceability: acceptance scenarios can cover multiple requirements and milestones.

## Open-decision register

This register consolidates source questions for navigation; linked documents retain their context. No new product requirement IDs are assigned here.

| Decision | Current status | Read before dependent work |
| --- | --- | --- |
| Product/repository language | English-first confirmed by the user after the source baseline. | Current work and language above. |
| Authentication email delivery | Provider and verification and reset token lifetimes pending. | [AF-00 §04](00-handoff.md#04-open-decisions), [AF-04 §05](04-delivery-and-acceptance.md#05-risks-and-open-decisions) |
| Rating scale/precision | The owner confirmed 0.5–5.0 in half-star increments on 2026-12-02. | [AF-02 §4.1](02-product-requirements.md#41-personal-records-and-privacy) |
| Search languages and seed catalog size | Available Chinese, English, Spanish, and original titles are in scope. Additional languages and final seed size remain open. | [AF-00 §04](00-handoff.md#04-open-decisions), [FR-03](02-product-requirements.md#02-v10-functional-requirements) |
| Hosting | Railway Hobby and Resend HTTPS delivery are proposed for the invited trial. Provider accounts, billing, and deployment remain pending. | [Proposed hosting and mail](04-delivery-and-acceptance.md#proposed-hosting-and-mail-for-the-invited-trial) |
| AI provider, model, budget, quotas | GPT-6 Luna selected for live runtime interpretation. The trial quota and budget are proposed and deployment configuration is pending. | [AF-00 §04](00-handoff.md#04-open-decisions), [Proposed trial model limits](04-delivery-and-acceptance.md#proposed-trial-model-limits) |
| Ranking weights | 35/25/20/20 is experimental, including missing-signal redistribution, the pre-trial watchlist/interest signal, and the 2026-12-09 planned multi-signal upgrade (Wikidata features, Bayesian director smoothing, IMDb noncommercial prior, and director diversity capping). | [AF-03 §04](03-architecture-and-data.md#04-recommendation-engine-and-agent), [Planned upgrade](04-delivery-and-acceptance.md#planned-recommendation-engine-upgrade) |
| Metatake enablement and data rights | Public terms reviewed. Automated access, traffic limits, caching, and hosted-model use need provider clarification. Individual image permissions are reviewed separately. | [AF-05 admission review](05-data-sources-and-compliance.md#metatake-admission-review) |
| Privacy operations | Retention, deletion, privacy notice, and backup/recovery strategy need completion. | [AF-04 §05](04-delivery-and-acceptance.md#05-risks-and-open-decisions) |
| Long-term commercialization | Undecided; current noncommercial scope does not clear paid use. | [AF-01 §01](01-project-charter.md#01-project-overview) |
| Director-ranking sample threshold | v2.0 only; three rated films is an example proposal. | [AF-02 §05](02-product-requirements.md#05-confirmed-v20-requirements-outside-the-first-release) |

## ID coverage

| Series | Preserved range | Canonical location |
| --- | --- | --- |
| Document IDs | AF-00–AF-05, AF-V2-PRD | Document map above |
| v1.0 requirements | FR-01–FR-12, all P0 | [AF-02 §02](02-product-requirements.md#02-v10-functional-requirements) |
| v2.0 requirements | V2-01–V2-04 | [AF-02 §05](02-product-requirements.md#05-confirmed-v20-requirements-outside-the-first-release) |
| v2.x draft requirements | AF2-01–AF2-12 | [AF-V2-PRD §2](06-v2-product-requirements.md#2-release-scope-and-feature-register) |
| Acceptance scenarios | AT-01–AT-09 | [AF-04 §03](04-delivery-and-acceptance.md#03-v10-acceptance-matrix) |
| Milestones | M0–M6 | [AF-04 §01](04-delivery-and-acceptance.md#01-delivery-strategy) |
