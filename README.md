# AfterFrame

An invite-only film journal with explainable, personalized AI recommendations.

AfterFrame is intended for a small circle of invited friends who want to record what they watch, explore films through directors, and understand why a film is recommended to them. Personal ratings, reviews, and notes are private by default.

## Project status

AfterFrame is in **M0: engineering foundation**. The repository includes a [React frontend](docs/local-development.md#run-the-frontend), a [Java 21 backend foundation](docs/local-development.md#run-the-backend), and a [local PostgreSQL profile](docs/local-development.md#connect-the-backend-to-postgresql). [CI](.github/workflows/ci.yml) checks both builds and the packaged backend's health. Schema migrations remain upcoming work.

The documentation and collaboration baseline was published to `main` on 2026-11-09 in [commit 9fb5e60](https://github.com/22sandwich/AfterFrame/commit/9fb5e608b46deb1f761ca2c1b7961dbc1c954719). [Issue #1](https://github.com/22sandwich/AfterFrame/issues/1) records verification: the user confirmed the three Issue forms are visible and supplied screenshots showing the PR template automatically loaded in GitHub's new-PR editor. This does not complete M0; reproducible builds, configuration/secrets separation, health checks, and CI remain future foundation work.

## Start here

- [Requirements reading index](docs/README.md): task-based routes, document ownership, requirement IDs, source provenance, and open decisions.
- [Project handoff](docs/00-handoff.md): product definition and release boundaries.
- [Repository instructions for Codex](AGENTS.md): reading order, task boundaries, language, and verification expectations.
- [Delivery and acceptance plan](docs/04-delivery-and-acceptance.md): M0–M6, Definition of Done, and acceptance scenarios.
- [Local development](docs/local-development.md): frontend and backend commands, plus PostgreSQL setup and connection settings.

## Release boundaries

**Planned v1.0:** invitation-based registration/login, film and director exploration, personal watched/watchlist records, ratings and notes, baseline recommendations, and a single AI Agent with sourced explanations. External enrichment is conditional on rights clearance and must have fallbacks.

**Deferred to v2.0:** friend relationships, two-person Movie Match, and director film-rating rankings with separate navigation and sharing controls. Public registration, payments, RAG, and multiple product agents are outside the v1.0 scope.

These are planned capabilities, not implemented features. See the [PRD](docs/02-product-requirements.md) for FR-01–FR-12 and V2-01–V2-04.

## Technical baseline and decisions

The design baseline uses React + TypeScript + Vite, Java 21 + Spring Boot + Spring Security as a modular monolith, PostgreSQL + Flyway, and Spring AI for the recommendation Agent. See [architecture and data design](docs/03-architecture-and-data.md). Dependencies and versions beyond this baseline have not been provisioned here; hosting candidates are not final selections.

The product and repository content are English-first. Film-search language coverage is a separate open decision. Authentication, rating precision, AI provider/budget, recommendation weights, and other unresolved choices remain in the [open-decision register](docs/README.md#open-decision-register).

Third-party data and image rights must be reviewed for the intended use. The [compliance register](docs/05-data-sources-and-compliance.md) preserves dated source statements and links; it is not a record of completed authorization checks.

## Working on a change

Use the [Task form](.github/ISSUE_TEMPLATE/01-task.yml) for a bounded work item, [Bug report](.github/ISSUE_TEMPLATE/02-bug-report.yml) for a reproducible defect, and [Proposal](.github/ISSUE_TEMPLATE/03-proposal.yml) for an unresolved decision or added scope. Creating a proposal does not approve it.

Use the [PR template](.github/pull_request_template.md) to explain the outcome, references, scope, checks actually performed, and remaining limitations. Issue forms and the PR template are published on the default branch. The Issue chooser and automatic PR-template loading have been user-verified, with evidence recorded in Issue #1.

The [.gitignore](.gitignore) excludes local IDE state and environment files while allowing `.env.example` and `.env.*.example` files for sanitized examples. Never put real secrets in examples or other tracked files; ignore rules do not detect secrets or remove files already tracked by Git.
