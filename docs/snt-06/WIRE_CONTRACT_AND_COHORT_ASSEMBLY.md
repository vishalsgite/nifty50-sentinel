# Wire contract and cohort assembly

The client sends GET `/v1/operational/constituents/intelligence` with exactly `schema`, `plan`, `decision`, `horizon` and `attempt`. There is no body or redirect. Request coordinates bind the recipient, policy, installed scope, audience, decision and horizon to the validated response. Payloads are capped at 256 KiB and 256 rows. At most four client calls and 32 targets or quote cells per plan are allowed.

The fixture partitions company targets into two disjoint groups of 25 and assigns a separate invented sector scope to each group. Exact opaque keys map to the declared company or sector type. The collector reports expected, requested, returned and qualified company counts, sector coverage and per-target dispositions. Overlapping targets are conflicting and unrelated replies are rejected. Each result retains its upstream generated time and independent local receipt. Compatible plan policies, schema, decision and horizon allow a coverage comparison. The returned coverage always reports an unproven cross-plan snapshot.

Live issuer, security, listing, effective membership and taxonomy mappings, weighted coverage and policy across independently revisioned data families remain gated. The fixture uses invented exact keys for its accounting oracle.
