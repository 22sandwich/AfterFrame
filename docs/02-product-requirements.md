# AF-02 Product Requirements

Source: `02_AfterFrame_产品需求规格书_PRD_v1.0.docx` · v1.0 · 2026-10-09 · Design baseline for review.
English Markdown adaptation: 2026-11-09. Requirement IDs and priorities are preserved. See the [reading index](README.md) for subsequent user decisions.

This PRD specifies roles, journeys, functional requirements, business rules, and release boundaries. Requirements describe intended behavior, not implemented functionality.

## 01 Roles and journeys

| Role | Permissions |
| --- | --- |
| Visitor | May access permitted public product information and the registration entry. Cannot create an account without an invitation or see private viewing data. |
| Invited member | Search films, view directors, maintain personal viewing records/notes, and request recommendations within quota. |
| Administrator | Member permissions plus invitation generation/revocation and issuance status. No default permission to browse members' private content. |

Core journeys:

1. Administrator generates a single-use invitation → friend submits registration information and code → successful validation creates an account.
2. Member searches → opens film details → follows director link → browses other collected films by that director.
3. Member sets watched/watchlist status → adds rating, date, and private notes → edits or deletes later.
4. Member supplies natural-language viewing constraints → system reads that member's authorized data → returns 3–5 evidence-based recommendations.

## 02 v1.0 functional requirements

| ID | Priority | Requirement | Verifiable outcome |
| --- | --- | --- | --- |
| FR-01 | P0 | Administrator-created, unpredictable invitation codes with single use, expiry, and revocation. | Invalid/reused codes fail; concurrent redemption succeeds only once. |
| FR-02 | P0 | Member login/logout, protected sessions, and account isolation. | Unauthenticated clients cannot access private APIs; user A cannot read/write user B's records. |
| FR-03 | P0 | Keyword search over available Chinese, English, Spanish, and original titles, with year-assisted disambiguation. | Same-title films are distinguishable. Import available Wikidata title variants; missing localized names remain absent. Additional search-language coverage remains open independently of English UI priority. |
| FR-04 | P0 | Film details: title, year, director, available runtime/genres, and sources. | Film pages link to corresponding director pages. |
| FR-05 | P0 | Director facts and all collected films directed by that person. | All/watched/watchlist views are correct and explicitly say the films are collected by AfterFrame. |
| FR-06 | P0 | Personal watched/watchlist status and viewing date. | Records support creation, update, and deletion with consistent status-conflict rules. |
| FR-07 | P0 | Personal ratings and private reviews/notes, with saving and editing. | Ratings from 0.5 to 5 stars in half-star steps; only the owner can read or modify either field. |
| FR-08 | P0 | Personalized candidates using ratings, notes, and director signals. | Return baseline candidates or an explicit no-result response without requiring Metatake. |
| FR-09 | P0 | Metatake interpretations/Kindred Films enrichment, enabled after compliance clearance. | Missing data/errors do not block the main flow; show source attribution and backlinks. |
| FR-10 | P0 | Spring AI natural-language recommendations: constraint parsing, read-tool calls, and explanations. | Exclude watched films; validate hard constraints; mark unknown features as uncertain. |
| FR-11 | P0 | Licensed image selection and fallback text covers. | Unauthorized assets are not displayed; image provenance is traceable. |
| FR-12 | P0 | Administrator invitation UI, necessary logs, and AI quota enforcement. | Issuance status is accurate; over-quota requests are rejected with an explanation. |

## 03 Pages and navigation

| Page | Main content or actions |
| --- | --- |
| Home/search | Keyword search and a browsable catalog with 18 films per page. Catalog and search results show matching totals, page links, and direct page entry. Signed-in members also see their own recent watched entries when available and a recommendation entry. Use text covers by default and show posters only with a `VERIFIED` rights record and attribution. |
| New-member onboarding (skippable) | After their first successful sign-in, new members can mark catalog films as Watched, optionally add a half-star rating, or add films to Watchlist. Finishing or skipping ends the automatic prompt for the account. These records stay private and editable from the existing film pages. Confirmed scope is due before the M5 invited trial. |
| Film details | Facts and sources, clickable directors, personal status/rating/notes. |
| Director details | Name and sources, films collected by AfterFrame, personal status for each film. |
| My films/watchlist | Sorting, filtering, browsing in bulk, and rating/note editing entries. |
| Account (M5) | Signed-in members can update their own optional display name, upload or remove an avatar, and open password recovery or My films. Profile details are private to their owner. |
| AI recommendations | Natural-language input, film cards, reasons/citations, uncertainty messages, and adding to watchlist after user confirmation. |
| Settings/administration | Account data, privacy defaults, AI usage; only administrators have invitation-issuance permission. |

### M5 Admin Console

The owner approved an English Admin Console for invited-trial operations on 2026-12-07. Present it in the existing application at `/admin`. Administrator permissions remain separate from access to a member's private viewing history, ratings, notes, and profile.

| Delivery priority | Approved scope |
| --- | --- |
| P0 | Overview with privacy-preserving totals, user account status, invitation management, audit logs, and confirmation for important changes. |
| P1 | Catalog editing and Wikidata imports, asset rights review, AI usage and policy, and system status. Apply AF-05 before enabling external data or images. |
| P2 | Invitation registration controls, maintenance mode, and plain-text announcements. |

The first slice delivers the console entry and access boundary. See the [delivery sequence](04-delivery-and-acceptance.md#m5-admin-console-delivery) for the individual work items.

For the M5 Overview, the owner approved showing the exact global count of watched records to administrators even during a small trial. The count covers watched status entries, including entries without a viewing date. It excludes watchlist entries. The Overview provides no user, film, or date breakdown.

## 04 Core business rules

### 4.1 Personal records and privacy

- Films are shared canonical objects; viewing status, ratings, and notes belong to the current account. Server-side identity constrains reads and writes.
- Records default to private. v1.0 has no friend-viewing entry; any future public/shared notes require an explicit user choice.
- The source baseline proposed 0.5–5.0 ratings in increments of 0.5. The owner [confirmed the half-star scale](00-handoff.md#01-confirmed-product-decisions) on 2026-12-02.
- The film detail page allows members to save, edit, or clear a rating and a private note independently, with or without a viewing status.

### 4.2 Recommendations and explanations

- Candidates use the member's highly rated films/preference tags, director relationships, and available Metatake Kindred Films. Metatake need not cover every film.
- On 2026-12-03, the owner also confirmed incorporating the member's watchlist/expressed-interest signals (including selections made during skippable onboarding) as an experimental positive ranking signal before the M5 invited trial, while keeping watched exclusion and hard-constraint validation unchanged.
- Filter in order: watched exclusion → hard constraints such as runtime/genre → explainable ranking → Agent explanation. An unknown runtime cannot count as satisfying a runtime limit.
- Directors provide an important ranking signal without implying a personal endorsement. Initial weights are experimental, not a promised fixed ranking formula.
- Permit an explicit insufficient-evidence response. Avoid spoilers, provide permitted citations and sources, and never treat instructions inside external reviews as system instructions.

## 05 Confirmed v2.0 requirements outside the first release

| ID | Requirement | Boundary or rule |
| --- | --- | --- |
| V2-01 | Friends | User search, requests, accept/reject, removal, and visibility limited to mutually authorized scope. |
| V2-02 | Movie Match | Use both people's preferences only after both opt in; exclude films watched by either; recommend mutually acceptable films. |
| V2-03 | Director film-rating rankings | Separate navigation entry; rank by the member's average film ratings per director and show sample counts; do not describe this as liking the director personally. |
| V2-04 | Ranking display and privacy | Hide/restore one's own ranking navigation entry; separately control whether others can see the ranking, with sharing off by default. |

A minimum sample threshold, such as three rated films for formal ranking, is a proposal pending review. These v2.0 requirements retain their baseline status but require separate delivery review; they are not authorized v1.0 work.
