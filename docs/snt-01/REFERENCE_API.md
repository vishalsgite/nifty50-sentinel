# Reference read API v1

The reference contract uses JSON and `GET` on `/api/v1/reference`. It is available to approved internal consumers using `Authorization: Bearer <read-token>`. Bind to loopback for local use or expose behind appropriately authenticated TLS on a private ingress. Reference and metrics responses are non-cacheable. Admission and audit inspection are operator CLI functions.

Every request may supply `scope`, `effectiveAt` and `knownBefore`. Defaults are `AUTHORITATIVE` and the service's current timestamp for both cuts. Use `scope=SYNTHETIC` intentionally for fixture work. Encode offsets in URLs. To reproduce a query, retain the returned resolved cut, edition ID, artifact digest, taxonomy and calendar editions, and enforce current rights. Join multiple queries only after comparing their cut and edition.

| Route | Parameters and data |
| --- | --- |
| `/universe` | Effective members, deterministically ordered by canonical company UUID. |
| `/companies/{id}`, `/issuers/{id}`, `/securities/{id}` | The effective member by corresponding canonical UUID. |
| `/securities` | `isin`. Effective member for the specified security identifier. |
| `/listings/{id}` | Matched listing UUID and member. |
| `/symbols` | `exchange`, `segment`, `series`, `symbol`. Resolve a current symbol or admitted alias for the effective cut. |
| `/mappings` | `provider`, `token`. Resolve the effective listing/token relationship. Missing, suspended and unsupported results remain explicit. |
| `/sectors/{sectorId}` | Taxonomy sector with industry definitions and ordered membership. |
| `/weights` | Snapshot basis and coverage with ordered company/security/listing/sector IDs and supplied numeric positions. |
| `/actions` | Optional `securityId` UUID. Returns all matching action revisions known in the edition. Consumers can select the latest revision per ID and account for withdrawals. `effectiveAt` does not hide eligible announcements of future events or old actions. |
| `/lineage` | `limit` between 1 and 100 (default 20). Returns visible, entitled editions newest first at the knowledge cut. |

The common response has `schemaVersion` (1), `indexId`, `cut`, `status`, `reason`, `qualification`, `provenance`, `membership` and endpoint-specific `data`. `provenance` includes edition/generation, predecessor IDs and versions, source/authority, document, SHA, rights version and expiry, and publication, observation, receipt and knowledge clocks. When a slice is available, `membership` includes interval, expected/observed counts, exception evidence, calendar, taxonomy and a separate weight-quality summary. `data` can be a list, object or null. An empty list is an observed absence of matching rows in the selected result set. Null carries absence or withholding under the status. There is no synthetic fallback. [Response record contract](../../src/main/java/com/zerored/sentinel/reference/ReferenceQuery.java).

| Status | Interpretation |
| --- | --- |
| `AVAILABLE` | Eligible data at the requested cuts and requested scope. Check `qualification` and embedded weight status explicitly. |
| `PARTIAL` | Incomplete weight coverage with reported values and coverage bounds. |
| `MISSING` | No eligible edition, slice, matching identity, or usable active weight inputs. |
| `STALE` | Selected reference edition or weight observation exceeded its configured age. Data and provenance are retained for diagnostics under the applicable rights. |
| `CONFLICTING` | A documented digest collision against the selected source version. The response may still carry the last accepted edition for diagnostics. |
| `UNSUPPORTED` | The requested provider has no supported mapping basis in this effective scope. |
| `UNQUALIFIED` | Authoritative reads disabled, entitlement withheld, approved membership exception or suspended listing. Reasons distinguish these cases. |

The qualification axis has `QUALIFIED_AUTHORITATIVE`, `SYNTHETIC_FIXTURE` and `UNQUALIFIED`. Qualification records lineage class, while `status` records suitability at the selected cut. Treat an authoritative result with a non-available status as ineligible for normal use. HTTP 200 can carry any domain status. HTTP 400 uses `INVALID_REFERENCE_QUERY` for invalid cut/key/limit binding, 401 is absent or wrong bearer, and an unsupported write method yields 405 for an authenticated caller. `/actuator/health/readiness` reports application and database readiness. `/actuator/health/liveness` expresses process health. `/actuator/metrics` uses the reference read bearer.

A safe example with a new synthetic installation and no imported edition is

```json
{
  "schemaVersion": 1,
  "indexId": "NIFTY_50",
  "cut": {
    "scope": "SYNTHETIC",
    "effectiveAt": "2026-12-14T03:45:00Z",
    "knownBefore": "2026-12-14T04:00:00Z"
  },
  "status": "MISSING",
  "reason": "NO_KNOWN_EDITION",
  "qualification": "UNQUALIFIED",
  "provenance": null,
  "membership": null,
  "data": null
}
```

The fixture's effective date alone is insufficient for historical availability. If you import it after the example cutoff, use a later exact `knownBefore` or omit it to read at the current time. Company/issuer/security and taxonomy IDs can be joined to future allowed financials and GMIE evidence. Future index contributions require the corresponding score, price anchor, weight basis and formula lineage. Uncertainty and actual forecast outcomes will have independent downstream contracts. [Zerored V2 frontend requirements](../product/FRONTEND_EXPLAINABILITY.md).
