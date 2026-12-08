# AF-00 Project Handoff

Source: `00_AfterFrame_项目交接摘要_v1.0.docx` · v1.0 · 2026-10-09 · Design baseline for review.
English Markdown adaptation: 2026-11-09. See the [reading index](README.md) for source status and subsequent user decisions.

AfterFrame is an online film journal and personalized AI recommendation website where only invited friends can register. v1.0 covers film and director information, personal viewing records, reviews, and explainable recommendations. Friends, two-person Movie Match, and director film-rating rankings belong to v2.0. The stack is React + TypeScript, Spring Boot, and PostgreSQL; third-party reviews are integrated only within permitted uses.

## 01 Confirmed product decisions

| Topic | Confirmed baseline |
| --- | --- |
| Access and initial users | Publicly accessible website without public registration. Only administrators issue single-use invitation codes; initial users are invited friends. |
| Authentication and recovery | On 2026-12-02, the owner chose option A in the project chat. Invited members verify their email address and sign in with email and password. Recovery uses a time-limited, single-use reset link sent to that verified address. The owner later set the minimum password length to eight characters in the same chat. |
| Film exploration | Search films, view details, follow a director link, and browse all of that director's films collected by the platform. |
| Spanish title search | On 2026-12-04, the owner confirmed that the Wikidata importer should include available Spanish labels and aliases in search. As with Chinese, missing names remain absent. UI copy remains English-first. |
| Pre-launch catalog target | On 2026-12-05, the owner asked for approximately 5,000 distinct films before launch and suggested a six-group allocation. See the [catalog scope and verification](trial-catalog.md#m5-pre-launch-catalog-expansion). Treat the allocation as an editorial target. |
| Personal records | Watched/watchlist status, ratings, viewing dates, and reviews/notes. Data is private by default and isolated by account. |
| Rating scale | On 2026-12-02, the owner chose option A in the project chat: 0.5 to 5 stars in half-star increments. |
| Recommendations | Prioritize personal ratings, notes, and director signals. Metatake supplies available interpretations and related candidates; Spring AI provides natural-language interaction and sourced explanations. |
| M4 development model | On 2026-12-03, the owner chose to start testing with a simulated model and then selected OpenAI GPT-6 Luna for the first live runtime interpretation test. The live test budget and rollout quotas remain open. |
| Pre-trial discovery, onboarding, and ranking | On 2026-12-03, the owner confirmed homepage discovery, skippable new-member onboarding, and watchlist-based ranking before the M5 invited trial. The [delivery scope](04-delivery-and-acceptance.md#pre-trial-homepage-onboarding-and-ranking-scope) records the first-sign-in flow, proposed catalog target, and first ranking experiment. |
| Recommendation engine upgrade | On 2026-12-09, the owner confirmed a noncommercial multi-signal recommendation upgrade (not yet implemented): enrich the 5,000-film catalog from Wikidata (CC0) with genres (`P136`), countries (`P495`), original languages (`P364`), and key credits (`P58`/`P161`); import IMDb Non-Commercial Datasets (`title.ratings.tsv.gz`, matched by `P345`) strictly as an internal noncommercial quality prior while Metatake stays disabled; and upgrade server-side ranking with Bayesian-smoothed director scores, multi-feature personal preferences, missing-signal weight redistribution, and per-page director diversity capping. See the [planned upgrade](04-delivery-and-acceptance.md#planned-recommendation-engine-upgrade). |
| v1.0 exclusions | No friends, two-person recommendations, director film-rating rankings, payments, public registration, or production MovieLens integration. |
| v2.0 | Friend requests/relationships, Movie Match, and rankings by average ratings of a director's films. Navigation visibility and visibility to other users are separate controls. |

## 02 Current approach and flexibility

| Area | Technical baseline or constraint |
| --- | --- |
| Frontend and backend | React + TypeScript + Vite; Java 21 + Spring Boot modular monolith + Spring Security. |
| Database and deployment | PostgreSQL + Flyway; independently deployed frontend/backend. Neon, Railway, and Cloudflare Pages are candidates, not final selections. |
| Film facts | Primarily Wikidata structured data under CC0. Wikipedia prose requires a separate license review; do not conflate the two. |
| Images and posters | Prefer verified reusable images; otherwise use an AfterFrame text cover. Retain source, author, license, and links. |
| Metatake | Use original reviews/Kindred Films only after noncommercial use, attribution, and traffic requirements are satisfied. Provide a missing-data fallback. |
| Excluded or deferred sources | TMDB is not a current dependency because of the AI application restrictions described in the source baseline. MovieLens is deferred to offline research and authorization assessment. See [AF-05](05-data-sources-and-compliance.md) for review status. |

## 03 Precise recommendation and director semantics

- Recommendation flow: generate candidates → exclude watched films → validate explicit user constraints → rule-based ranking → traceable Agent explanation. Model training, RAG, and multiple agents are not required.
- A director is a v1.0 core entity and ranking signal. A director detail page does not imply that the user likes or endorses the director as a person.
- v2.0 director rankings use the user's average rating of that director's films and display the number of rated films. They do not rate the person.
- Hiding the ranking navigation entry does not restrict other users' access. These are separate settings; sharing defaults to off.

## 04 Open decisions

| Item | Required treatment |
| --- | --- |
| Authentication delivery | Choose an email delivery provider and finalize verification and reset token lifetimes. |
| Search coverage | Available Chinese, English, Spanish, and original titles are in scope. Additional localized labels and aliases, including Japanese, and final seed catalog size remain open. |
| Data rights | Recheck current Metatake terms, individual Wikimedia image licenses, and caching/display/AI-input permissions before release. |
| AI provider and quotas | Model, costs, free allowance, and budget limits require engineering review. |
| Ranking weights | Director signals matter, but 35/25/20/20 is an experimental hypothesis, not a fixed product commitment. |

## 05 Handoff guidance preserved from the source

Use this document to recover context, then read AF-01 (purpose/scope), AF-02 (requirements), AF-03 (technical design), AF-04 (delivery/acceptance), and AF-05 (data rights). Preserve v1/v2 boundaries, privacy, and licensing constraints. Do not invent settled authentication, weights, hosting choices, or data rights. Record new requirements as proposals until the user confirms them. Do not describe the project as coursework or a learning plan.

This section records the source's handoff guidance as project reference material. It does not independently authorize implementation or override the current user request.
