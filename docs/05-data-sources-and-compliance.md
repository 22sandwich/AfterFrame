# AF-05 Data Sources and Compliance Register

Source: `05_AfterFrame_数据来源与授权合规清单_v1.0.docx` · v1.0 · 2026-10-09 · Design baseline for review.
English Markdown adaptation: 2026-11-09. Original hyperlink targets are preserved below.

This is a technical source-admission checklist, not legal advice. License descriptions below are statements in the dated source document, not newly verified grants of rights. Markdown conversion did not recheck these sites or approve any integration. Reassess affected sources whenever terms change and before release.

## 01 External-source admission matrix

| Source and original reference | Intended scope | Baseline release decision |
| --- | --- | --- |
| [Wikidata](https://www.wikidata.org/wiki/Wikidata:Licensing) | Film/director QIDs, names, years, P57 directors, P345 IMDb IDs, other structured fields. | Primary source candidate; data under CC0 while interface policies still apply. |
| [Wikipedia](https://en.wikipedia.org/wiki/Wikipedia:Reusing_Wikipedia_content) | Optional film synopses/background when Wikidata facts are insufficient. | Prose and structured data have different licenses; meet attribution and sharing requirements per use. |
| [Wikimedia Commons](https://commons.wikimedia.org/wiki/Commons:Reusing_content_outside_Wikimedia) | Individually reviewed film-related images permitted for off-site display. | Only `VERIFIED` images; author, license, and source-page links complete. |
| [Metatake](https://metatake.net/terms) | Kindred Films, original interpretations, TakeScore; recommendation enrichment and source explanation only. | Source states CC BY-NC 4.0 for original reviews; noncommercial use, attribution/backlinks, traffic limits, no bulk mirroring. Recheck applicable scope before enabling. |
| [TMDB](https://www.themoviedb.org/api-terms-of-use) | Not a current dependency for base data, posters, or reviews. | Source describes AI/ML-use restrictions; disabled before applicable written permission. |
| [MovieLens 25M](https://files.grouplens.org/datasets/movielens/ml-25m-README.html) | Candidate for later offline algorithm experiments only. | Recheck research, redistribution, and commercial-use terms; excluded from v1.0 online use. |

API reference retained from the source: [Metatake API](https://metatake.net/api).

## 02 Engineering constraints and asset lifecycle

1. **Register:** on ingestion record `source`, `canonical_url`, `rights_holder`, `license`, `license_url`, `retrieved_at`, and `review_state`.
2. **Review:** only `VERIFIED` posters and comments cleared for the intended display/use may enter the UI/Agent. Block unclear rights and use fallback.
3. **Display:** show image author attribution and license access. Metatake explanations link to the source and disclose that its content may be AI-generated and automatically checked.
4. **Access:** REST/SPARQL clients use a stable User-Agent, caching, rate limits, timeouts, and exponential backoff; respect robots and platform policies.
5. **Revoke:** if rights change or a source requests removal, disable assets by `source_id`, clear caches, and revert to default covers/recommendations.

### Wikidata catalog import

The official [Wikidata licensing policy](https://www.wikidata.org/wiki/Wikidata:Licensing) identifies the structured entity data used by the importer as CC0. The [Wikimedia API access policy](https://www.mediawiki.org/wiki/Wikimedia_APIs/Access_policy) and [Action API maxlag guidance](https://www.mediawiki.org/wiki/Manual:Maxlag_parameter) inform request identification, pacing, and retry behavior. The development importer reads explicitly selected entity statements, labels, and aliases only. IMDb IDs are stored as references to external records. No article prose, posters, or IMDb-side data are retrieved.

## 03 Pre-release Go / No-Go checklist

- [ ] Confirm current Metatake website/API use meets applicable noncommercial terms; do not treat TMDB-derived images/metadata as independently authorized.
- [ ] Sample old/new film posters for source and attribution completeness; use text covers when licensed posters are unavailable.
- [ ] Call external services on demand; provide no unauthorized full cache, mirror, or public data-download endpoint.
- [ ] Explain in the privacy policy how personal ratings/notes participate in Agent recommendations; user authorization is required for visibility to others.
- [ ] Keep personal film recording available when third parties fail; provide disable switches and rollback for rights/service interruptions.

Checklist boxes are intentionally unchecked: this adaptation records release requirements, not completed verification.
