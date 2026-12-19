# Point-in-time and authority verification

| Clock or authority | Rule |
| --- | --- |
| Market anchor | Effective reference and listing, exact price basis, source freshness, and only already admissible market observations. |
| Request horizon | Version `SNT06R-1` recognizes 1, 3, 5, 10, 15 and 25 minutes and preserves 30 minutes, 60 minutes and remaining session. Unsupported GMIE horizons receive explicit unavailable coverage. There is no horizon substitution. |
| Upstream decision and generation | Exact authorized wire coordinates. Source, generated, received, committed and upstream visible quote evidence follow nondecreasing clocks and strict knowledge eligibility. |
| Local HTTP receipt and durable knowledge | A receipt only becomes eligible after an independent PostgreSQL witness, strictly before the actual company knowledge cut. Historical queries do not backdate it to the upstream request. |
| Reference and source rights | Reference query preserves effective and known intervals and current retention. Target bindings require the exact issuer, company, security, ISIN, listing, plan edition and sector taxonomy. Current revoked rights deny earlier content where continued retention is unauthorized. |
| Independent quote freshness after capture | Numeric v2 values are tied to their matched market anchor. Later anchors cannot infer a current upstream session from an opaque calendar label. |
| Retraction or correction | Exact predecessor evidence is required for linked economic revisions. Source disappearance, missing coverage and expired rights do not synthesize a withdrawal. |

Forecast construction, the definition of equity and index outcome anchors, and predictive evaluation retain their original roadmap ownership.
