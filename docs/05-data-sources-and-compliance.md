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
| [TMDB](https://www.themoviedb.org/api-terms-of-use) | Poster path references (`poster_path` matched by IMDb ID via `/3/find/{imdb_id}`) for UI film cover display only; never used in AI/ML prompts or training. | Owner confirmed TMDB poster authorization on 2026-12-09. Store only `tmdb_id` and `poster_path` (no mirrored image bytes), load via `image.tmdb.org`, display required TMDB attribution in the footer, and keep API credentials server-side only. |
| [MovieLens 25M](https://files.grouplens.org/datasets/movielens/ml-25m-README.html) | Candidate for later offline algorithm experiments only. | Recheck research, redistribution, and commercial-use terms; excluded from v1.0 online use. |
| [IMDb Non-Commercial Datasets](https://developer.imdb.com/non-commercial-datasets/) | `title.ratings.tsv.gz` (`averageRating`, `numVotes`) matched by `P345` IMDb ID for the recommendation quality prior and noncommercial film rating display. | Owner confirmed noncommercial invite-only use (including displaying IMDb ratings alongside films with site-wide attribution) on 2026-12-09. No commercial use, no public dataset redistribution or bulk download endpoint; keep replaceable if commercialization is ever considered. |

API reference retained from the source: [Metatake API](https://metatake.net/api).

### Metatake admission review

Reviewed 2026-12-03 for M4, FR-09, and AT-07. The [API documentation](https://metatake.net/api) describes unauthenticated, read-only search and film-detail endpoints. The detail endpoint includes Kindred Films, readings, and TakeScore. The [terms effective 2026-08-09](https://metatake.net/terms) identify Metatake's original criticism as CC BY-NC 4.0, and the API documentation calls for credit to Metatake and a backlink. Preserve any applicable AI authorship disclosure when displaying excerpts.

**Live integration stays disabled pending clarification.** The terms instruct automated clients to follow [robots.txt](https://metatake.net/robots.txt), which currently disallows `/api/` for the generic user-agent. The API documentation invites programmatic use, so the applicable access rule for AfterFrame's server-side client remains unclear. The [publisher's policy update](https://metatake.net/updates) also describes limits based on how much of the catalog is collected. This review leaves the client's traffic limits, permitted cache duration, and live endpoint behavior unverified.

Before enabling FR-09, confirm with Metatake which access path and user-agent to use for on-demand lookups, the traffic and caching rules, and whether short attributed excerpts may be displayed or sent to AfterFrame's hosted model for an individual recommendation. [Metatake's licensing contact](https://metatake.net/partners) is the published route for data-use questions. Confirm scope by field because the publisher identifies TMDB as a source for film metadata and images. AfterFrame's catalog and poster permissions remain governed by their own source records. [Metatake's source disclosure](https://metatake.net/about)

The [local recommendation acceptance record](04-delivery-and-acceptance.md#m3-local-acceptance-record) covers the independent AT-07 path with catalog-based recommendations and text covers. Verify no-match and provider-error recovery against an approved integration when it is available.

### IMDb Non-Commercial Datasets review

Reviewed 2026-12-09 for the noncommercial invite-only recommendation upgrade ([PR #93](https://github.com/22sandwich/AfterFrame/pull/93)). The [IMDb Non-Commercial Datasets](https://developer.imdb.com/non-commercial-datasets/) terms permit downloading and holding official bulk dataset files (specifically `title.ratings.tsv.gz`: `tconst`, `averageRating`, `numVotes`) strictly for **personal and non-commercial use**.

- **Permitted boundary in AfterFrame:** Offline, one-off import of `title.ratings.tsv.gz` matched against existing `movie_external_ids(provider='imdb')` for the recommendation quality prior and displaying IMDb ratings alongside films in the noncommercial invite-only UI.
- **Prohibited actions:** No commercial use, no public dataset redistribution or bulk download endpoint, and no web scraping of IMDb pages.
- **Attribution and replaceability:** Acknowledge IMDb (`Information courtesy of IMDb (https://www.imdb.com)`) whenever IMDb-derived rating information is referenced. Because IMDb may modify or withdraw noncommercial dataset permissions at any time—and commercial use requires a separate license—keep `movie_imdb_ratings` strictly isolated so the prior can be disabled or replaced without affecting core catalog or journal records.

## 02 Engineering constraints and asset lifecycle

1. **Register:** on ingestion record `source`, `canonical_url`, `rights_holder`, `license`, `license_url`, `retrieved_at`, and `review_state`.
2. **Review:** only `VERIFIED` posters and comments cleared for the intended display/use may enter the UI/Agent. Block unclear rights and use fallback.
3. **Display:** show image author attribution and license access. Metatake explanations link to the source and disclose that its content may be AI-generated and automatically checked.
4. **Access:** REST/SPARQL clients use a stable User-Agent, caching, rate limits, timeouts, and exponential backoff; respect robots and platform policies.
5. **Revoke:** if rights change or a source requests removal, disable assets by `source_id`, clear caches, and revert to default covers/recommendations.

### Wikidata catalog import

The official [Wikidata licensing policy](https://www.wikidata.org/wiki/Wikidata:Licensing) identifies the structured entity data used by the importer as CC0. The [Wikimedia API access policy](https://www.mediawiki.org/wiki/Wikimedia_APIs/Access_policy) and [Action API maxlag guidance](https://www.mediawiki.org/wiki/Manual:Maxlag_parameter) inform request identification, pacing, and retry behavior. The development importer reads explicitly selected entity statements, labels, and aliases only. IMDb IDs are stored as references to external records. No article prose, posters, or IMDb-side data are retrieved.

### First reviewed catalog artwork

Reviewed on 2026-12-04 for FR-11 and AT-07. This register preserves the file-specific rights evidence. The displayed director portraits use Commons-generated 640-pixel thumbnails keyed by Wikidata QID and link to the source and license.

| Subject | Verified file and rights evidence | Credit and license |
| --- | --- | --- |
| Big Buck Bunny (`Q282456`) | [Peach Bunny Poster](https://commons.wikimedia.org/wiki/File:Peach_Bunny_Poster.jpg). The [publisher's poster](https://download.blender.org/ED/poster.pdf) also prints its Creative Commons license. | © Blender Foundation / bigbuckbunny.org · [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/) |
| Christopher Nolan (`Q25191`) | [ChristopherNolan-byPhilipRomano (cropped)](https://commons.wikimedia.org/wiki/File:ChristopherNolan-byPhilipRomano_(cropped).jpg). The file page credits the photographer, records the crop, and identifies the author's release. | PhilipRomano · [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |
| Bong Joon-ho (`Q495980`) | [Bong Joon-ho 2017](https://commons.wikimedia.org/wiki/File:Bong_Joon-ho_2017.jpg). The file page identifies the photographer and records a license review for the Flickr source. | Dick Thomas Johnson · [CC BY 2.0](https://creativecommons.org/licenses/by/2.0/) |

The owner paused film poster display pending TMDB permission. The Big Buck Bunny poster remains in the rights register, and films use text covers. The file pages above were rechecked for the initial Admin Console register on 2026-12-08.

### Review and withdraw artwork

Open **Admin Console → Assets** to see how many catalog records have approved display rights and how many currently display artwork. Counts are per film or director. A source can be approved for display before a local image is packaged. Reference-only rights do not count toward display coverage.

Record a candidate using a Commons file URL, QID, author credit, license, intended use, and any modifications. The register saves evidence only. Administrators open the source and verify the rights for the intended use before approval. Approving or withdrawing a record requires confirmation and produces an audit event. Withdrawn records stay in the register for review history.

The public director image and attribution endpoints both check the current rights state and send `Cache-Control: no-store`. After withdrawal they return HTTP 404. Director pages show initials when a portrait is unavailable. Purge previously published static copies from any release cache, and remove packaged bytes in a follow-up release if required by the withdrawal.

The admin-only API is rooted at `/api/admin/assets`. `GET /coverage` returns counts. `GET /` accepts an optional `state` and `beforeId`, and `GET /{id}` returns the source and rights record. `POST /` records a candidate in `PENDING` and returns HTTP 201. `POST /{id}/approve` and `POST /{id}/withdraw` require CSRF and a `token` from `/api/admin/confirmations` for `APPROVE_CATALOG_ASSET` or `WITHDRAW_CATALOG_ASSET`. Invalid input returns 400, a missing detail returns 404, and a duplicate, invalid confirmation or invalid transition returns 409.

## 03 Pre-release Go / No-Go checklist

- [ ] Confirm current Metatake website/API use meets applicable noncommercial terms; do not treat TMDB-derived images/metadata as independently authorized.
- [ ] Sample old/new film posters for source and attribution completeness; use text covers when licensed posters are unavailable.
- [ ] Call external services on demand; provide no unauthorized full cache, mirror, or public data-download endpoint.
- [ ] Explain in the privacy policy how personal ratings/notes participate in Agent recommendations; user authorization is required for visibility to others.
- [ ] Keep personal film recording available when third parties fail; provide disable switches and rollback for rights/service interruptions.

Checklist boxes are intentionally unchecked: this adaptation records release requirements, not completed verification.
