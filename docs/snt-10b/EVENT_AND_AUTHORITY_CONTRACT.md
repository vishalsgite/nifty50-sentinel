# Forecast event and authority contract

The synthetic topic is explicitly installed under the Sentinel fixture namespace. The broker value is a recipient-scoped AES-GCM envelope carrying the authenticated [Lane C v1 contract](../../src/main/resources/contracts/lane-c-v1.schema.json). The event ID is stable by recipient, logical forecast UUID and revision kind. The Kafka key is the logical forecast UUID. The envelope authenticates the topic, recipient, key ID, schema and event ID. The qualified plaintext listener is local to the test. Production requires separate transport identity, broker ACLs, key management and recipient approval.

| Kind | Meaning |
| --- | --- |
| FORECAST | One decision-horizon result carrying 50 company dispositions, the index disposition and qualified sector and diagnostic forecasts |
| INVALIDATION | Source revoked, model revoked, grant expired or superseded. Carries identity and original digest without the forecast body |
| OUTCOME | Independent subject, immutable evidence revision and predecessor, simulated as-of time and disposition. Carries no numeric observation or forecast body |

Each initial event includes the source decision and target in microseconds, separately witnessed wall publication, expiration, instrument identities, the digest of the original stored JSON, and training, calibration, model, grant, reference, feature and source revision digests. A selected forecast requires its own available result. SYNTHETIC_FIXTURE and HISTORICAL_REPLAY both set trainingEligible and outOfFold false. The prospective class has no activation path in this release.

A forecast's publication and an outcome belong to independent histories. Eligibility uses committed consumer knowledge, source classification, expiration, revision and invalidation. A delayed lower revision cannot restore a closed forecast. Reused GMIE, source or model inputs require explicit upstream revision provenance in any later qualified dataset.
