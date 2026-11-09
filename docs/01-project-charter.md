# AF-01 Project Charter

Source: `01_AfterFrame_项目企划书_v1.0.docx` · v1.0 · 2026-10-09 · Design baseline for review.
English Markdown adaptation: 2026-11-09. See the [reading index](README.md) for subsequent user decisions.

This charter defines why AfterFrame exists, its audience, release scope, success criteria, and decision boundaries.

## 01 Project overview

| Item | Definition |
| --- | --- |
| Name | AfterFrame |
| Positioning | An invite-only personal film journal and explainable AI film recommendation community. |
| Release form | Publicly accessible website with invitation-gated registration, initially serving a small circle of friends. |
| Version strategy | v1.0 is an independently usable film recording/recommendation product; v2.0 adds social features, shared viewing recommendations, and director film-rating rankings. |
| System | One product, a modular monolithic backend, relational database, and independent web frontend. |
| Business model | Initially noncommercial with no payments. Long-term commercialization is undecided; noncommercial licenses must not be assumed to permit a paid version. |

## 02 Value and audience

The audience is film enthusiasts who care about direction, cinematography, composition, narrative style, and viewing experience. AfterFrame connects recording what someone watched with understanding why they liked it and what to watch next. Recommendations are constrained by traceable film facts and personal data.

v1.0 goals:

- Let invited users search, rate, review, manage a watchlist, and retain their viewing history with little friction.
- Connect film → director → collected films as a natural exploration path.
- Explain recommendations using personal ratings, aesthetic notes, directors, and available licensed review signals.
- Provide access control, user isolation, failure fallbacks, and AI cost limits sufficient for real invited users.

## 03 Version scope and non-goals

| Version | Included | Excluded or not assumed |
| --- | --- | --- |
| v1.0 | Invitation-based registration/login; film/director catalog; watched/watchlist, ratings, notes; baseline recommendations and AI Agent; administrator invitation issuance; launch operations. | Friend relationships, two-person recommendations, director film-rating rankings, payments, public social feeds, multiple agents, RAG. |
| v2.0 | Friends; Movie Match with shared preferences; director film-rating rankings with averages, sample counts, navigation hiding, and sharing controls. | Large-scale commercialization and MovieLens integration are not assumed. |

Product principles:

- Prefer trustworthy facts; label missing information rather than filling gaps from unverified sources.
- Distinguish film taste from attitudes toward a director as a person.
- Keep reviews and notes private by default; showing them to others requires separate authorization.
- Prioritize deployability, maintainability, and explainability over feature count.
- Manage metadata, reviews, and images as separate rights categories. Technical accessibility is not permission to use them.

## 04 Success criteria and delivery boundaries

| Dimension | v1.0 success condition |
| --- | --- |
| User flow | An invited user can register → search → save a viewing record → receive recommendations, then return through login. |
| Film exploration | Film details link to director details, which list the platform's collected films without promising a complete filmography. |
| Recommendation quality | Exclude watched films, satisfy verifiable hard constraints, explain personalization and external sources, and degrade when evidence is insufficient. |
| Trust and safety | Cross-user access tests pass; invitation codes cannot be reused; logs do not expose secrets or private notes. |
| Trial | An initial 5–10 friends complete real use, provide feedback, and receive prioritized fixes. |

## 05 Decisions and major risks

| Category | Baseline or control |
| --- | --- |
| Data | Wikidata is the primary metadata source. Chinese-title enrichment and film matching must not force merges without evidence. |
| External reviews | Metatake is optional candidate enrichment with rights review, attribution/backlinks, controlled traffic, independent timeouts, and fallback. |
| Images | Review Wikimedia Commons images individually. Use self-owned text covers when unavailable. OMDb, TMDB, and search-engine images are not automatically reusable. |
| AI | One Agent with backend tools. Backend services enforce read/write permissions; external text is untrusted; calls have budget caps. |
| Dependencies | No current TMDB integration; no MovieLens in the v1.0 online production data flow. |
| Open questions | Login method, supported languages, deployment provider, AI vendor, recommendation weights, and operational quotas require later review. English UI priority has since been confirmed; see the index. |

Document governance: AF-01 owns purpose and scope; [AF-02](02-product-requirements.md) owns detailed functionality; [AF-03](03-architecture-and-data.md) owns system boundaries; [AF-04](04-delivery-and-acceptance.md) owns delivery and acceptance; [AF-05](05-data-sources-and-compliance.md) owns source admission. Record unapproved scope changes before changing v1.0 scope.
