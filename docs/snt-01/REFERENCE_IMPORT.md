# Reference import contract v1

## Inputs and authority

The only entry point is the executable Boot jar with the `import` profile. Provide `SENTINEL_IMPORT_ROOT`, `SENTINEL_IMPORT_FILE` and `SENTINEL_IMPORT_SHA256`. The name is a bounded local `.json` basename. Files are opened without following a symbolic link. The import root comes from deployment configuration and should be a protected directory or a read-only mount. The service reads bounded bytes once, then checks their lowercase SHA-256 before parsing. Keep the independently approved exact artifact available under its applicable retention rights for deterministic replay.

An artifact uses `schemaVersion: 1`. The parser rejects duplicate/unknown properties, trailing content, numeric enum ordinals, incompatible scalar types and oversized inputs. [Wire records](../../src/main/java/com/zerored/sentinel/reference/ReferenceData.java) [Complete synthetic artifact](../../fixtures/reference/synthetic-50-v1.json).

| Object | Required content and constraints |
| --- | --- |
| `manifest` | Index, `SYNTHETIC` or `AUTHORITATIVE` scope, source ID/version, `ORIGINAL`/`UPDATE`/`CORRECTION`, predecessor if applicable, document evidence, authority label, rights revision, observed/published upper bounds and declared timestamp precision. |
| `slices[]` | Full effective timeline known in the edition. Each window has a start, optional exclusive end, calendar ID/edition/time zone/evidence, taxonomy ID/edition/evidence and sector/industry dictionary. The full accepted coverage of the previous edition must remain represented. Rebalance, listing/symbol changes, taxonomy, weights and mapping changes split the coherent timeline. |
| `slices[].members[]` | One eligible normalized slot per company, issuer and security. Separate canonical UUIDs, ISIN with check digit, sector and industry, primary cash listing, optional alternate listings, symbols/aliases and source-backed provider token mappings. Present a separately approved exception reason for a source-authorized unusual count. A primary listing with `SUSPENDED` status can remain a member while its mapping remains ineligible to serve an active subscription. |
| `slices[].weights` and `members[].position` | Basis, completeness, explicit decimal fraction, declared precision for rounded observations, observation/publication bounds, price basis, optional divisor, evidence. Position may carry fraction, issued shares, investible factor, adjusted shares and anchor price. Missing values remain null. |
| `actions[]` | Stable event UUID, action kind and status, positive revision and predecessor, issuer/security, announcement/publication upper bounds, optional effective instant/ex-date/record date, source evidence and type-specific supplied terms. Covered kinds are split, bonus, dividend, rights, buyback, merger, demerger, symbol change, security replacement, index addition/removal, adjusted-share and free-float change. |

An authorized artifact's source must match the configured authority, scope and rights version, and have the exact version-to-SHA approval. Check expiry on intake, visibility and every query. Owner or custodian establishes rights and exact receipt evidence before adding a binding. Source presence in configuration alone does not attest real financial facts. Each installation uses its own intake policy. For example, the following external YAML illustrates the shape of a real approval. Values in angle brackets are placeholders and deliberately fail validation.

```yaml
sentinel:
  reference:
    sources:
      approved-index-artifact:
        scope: AUTHORITATIVE
        authority: <owner-approved-authority>
        rights-version: <signed-rights-version>
        expires-at: <UTC-expiry>
        approved-artifacts:
          "[edition-id]": <approved-sha-256>
```

Fixture authority uses reserved synthetic identifiers and `SYNTHETIC` scope throughout. The API never falls back from authoritative to synthetic. The source config cannot relabel the bundled fixture by approving its checksum under an authoritative source.

## Outcomes and recovery

```mermaid
stateDiagram-v2
    [*] --> STAGED
    STAGED --> REJECTED
    STAGED --> VALIDATED
    VALIDATED --> REJECTED
    VALIDATED --> PENDING_VISIBILITY
    VALIDATED --> ACCEPTED: identical witnessed bytes
    PENDING_VISIBILITY --> ACCEPTED: witness after commit
    PENDING_VISIBILITY --> REJECTED: authority unavailable
```

The CLI emits a JSON result with the attempt ID, disposition, submitted/rejected counts, issue codes and, when applicable, edition ID, generation and knowledge time. A submitted record counts one persisted member row per slice or one action revision. An atomic rejection rejects the submitted population. If records cannot be enumerated, counters may remain zero and an artifact-level issue explains the rejection. Every invalid attempt leaves the last visible edition available. Reusing a version for different bytes reports `SOURCE_VERSION_CONFLICT` and flags the still-visible accepted edition as conflicting at later cuts. Corrections require new source versions and exact predecessor lineage.

Exit `0` covers `ACCEPTED`, `ALREADY_ACCEPTED` and `RECOVERED`. Exit `2` is `REJECTED`; use `--audit=<attempt-uuid>` in import mode to display the ordered stages with receipt, checksums and recorded codes. Exit `3` requests an exact replay after a database failure or uncertain persistence. A validated or pending attempt is kept for audit. Repeat the identical basename/bytes/digest after the cause is resolved. An expired, unwitnessed edition can be audited and abandoned when a separately authorized successor arrives. Its candidate identity bindings have no effect on the accepted registry. Competing edits must refer to the currently accepted predecessor. Changes to old action revisions or removal of already covered effective history are rejected.

The synthetic fixture's SHA-256 is `26f0bd0c9ddd9d6f00ae0f0c0eb9ab24133f51ae2220bb47260138963c8866cf`, with 50 member rows and one announced action revision. A correction or new artifact carries its own byte hash. SNT-03 will qualify applicable historical price adjustments by action type.
