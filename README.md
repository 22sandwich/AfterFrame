<div align="center">

# AfterFrame

**An invite-only film & series journal with explainable, personalized AI recommendations.**

**English** · [简体中文](README.zh-CN.md) · [Español](README.es.md) · [日本語](README.ja.md)

Live: [afterframefilm.com](https://afterframefilm.com)

</div>

---

## Overview

AfterFrame is a private, invite-only space for a small circle of friends to log what they watch, organize shared collections, explore directors, and receive explainable AI recommendations — without public feeds, noisy algorithms, or unwanted social pressure.

Personal viewing records, half-star ratings (0.5–5.0), and notes are **private by default**. Social features such as two-person Movie Match and Film Compatibility are strictly opt-in and respect bilateral consent.

## Highlights

- **~100,000-title catalog across 4 categories** — ~50,000 films, 28,000 TV series, 14,000 anime, and 8,000 documentaries with multilingual titles, director aliases, IMDb ratings, TMDB posters & director portraits, and season/episode tracking.
- **Global search & responsive poster wall** — Search across all 100,000 titles at once with category filtering, minimal browse sorting (Newest, Bayesian IMDb Highest Rated, Most Popular), and a 6-column desktop / 2-column mobile poster grid.
- **Personal library & series tracking** — Track `Watched`, `Watchlist`, `Watching`, and `Dropped` states, log per-season/episode progress, rate in half-star steps (0.5–5.0), write private notes, and switch between poster Grid and List views.
- **Explainable AI recommendations** — Hybrid deterministic retrieval + category-isolated taste profiles + OpenAI intent parsing, reranking, and multilingual explanations, backed by per-channel caching, daily budget/quota controls, and deterministic fallback when AI is unavailable.
- **Private social features**
  - **Shared Collections** — Collaborative watchlists with 4-category tabs, pagination, Grid/List toggle, and drag-and-drop reordering.
  - **Two-person Movie Match** — Bilateral-consent joint recommendations across all 4 categories with instant balanced picks and optional free-text mood prompts.
  - **Film Compatibility** — Per-category taste overlap breakdown (shared ratings, genres/features, directors, decades) without exposing private notes.
  - **Cinematic DNA & Taste Grid** — AI-synthesized film-only taste profile and a 3×3 Movie Taste Grid with client-side PNG export.
- **Invite-only governance & trilingual UI** — Single-use hashed invitation codes with delegatable/revocable member invite permissions, admin console with audit logs, and full **English / 简体中文 / Español (MX)** UI localization.

## Tech Stack

| Layer | Technology |
| --- | --- |
| Frontend | React, TypeScript, Vite |
| Backend | Java 21, Spring Boot, Spring Security (modular monolith) |
| Database | PostgreSQL, Flyway (36 migrations), Spring `JdbcClient` |
| AI | OpenAI API (intent parsing, reranking, grounded explanations, Cinematic DNA) |
| Deployment | Railway (`web`, `api`, PostgreSQL) + GitHub Actions CI |

## Local Development

See [docs/local-development.md](docs/local-development.md) for full setup and environment variable details.

```bash
# 1. Start local PostgreSQL
docker compose up -d --wait postgres

# 2. Build & run backend (from backend/)
./mvnw -B -ntp clean verify        # Windows: .\mvnw.cmd -B -ntp clean verify

# 3. Install & run frontend (from frontend/)
npm ci
npm run dev
```

## Documentation

- [Requirements Index](docs/README.md) — Document ownership, requirement IDs, and decision register
- [Project Charter](docs/01-project-charter.md) — Vision, scope, and release boundaries
- [Product Requirements](docs/02-product-requirements.md) — Functional requirements and privacy rules
- [Architecture & Data](docs/03-architecture-and-data.md) — System boundaries and data model
- [Delivery & Acceptance](docs/04-delivery-and-acceptance.md) — Milestones and acceptance records
- [Data Sources & Compliance](docs/05-data-sources-and-compliance.md) — Attribution and source governance

## Attribution

Rating data from [IMDb](https://www.imdb.com/). This product uses the [TMDB](https://www.themoviedb.org/) API but is not endorsed or certified by TMDB. Structured metadata references [Wikidata](https://www.wikidata.org/).
