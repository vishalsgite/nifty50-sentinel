# Feature Engineering owner-scoped integration

The read-only reference stayed at 9a1c90cee241f92a82e0e03fce9583ee37050ecd. app/ingestion/contracts.py decodes S1/S2 topics and its current SourceService lacks the Sentinel class. app/config/settings.py has an independent topic allowlist. app/kafka/consumer.py already commits offsets after its durable handler, but the current pinned consumer does not qualify Sentinel's recipient, read-committed gateway or lifecycle. app/datasets/builder.py computes availability from selected feature evidence and does not establish forecast eligibility for Lane C.

1. Obtain an owner-approved Sentinel recipient and authorized terminal custody. Add the explicit topic, schema and source enum in Feature Engineering, plus broker read-committed isolation. Keep archived synthetic and historical replay distinct from prospective decisions.
2. Validate the receipt and payload against the exact schema, recipient, cut, model, issuer/security/listing and source namespace. Store immutable event, forecast and revision identities under the Feature Engineering-owned role. Commit durable receipt before offset acknowledgement.
3. Keep the selected forecast separate from diagnostic alternatives and outcome revisions. Apply authority expiration locally and preserve tombstones through duplicates, out-of-order events and supersession. For an outcome, require a locally observed initial forecast and a valid predecessor chain.
4. Join independent A, B and C by actual usable knowledge before the decision and the original target and effective identity. Suppress reused shared upstream evidence. Preserve coverage and incomplete weights, and verify exact horizon and revision routing under interruption.
5. Compare predeclared A+B and A+B+C on the same independently eligible real populations with separate forecasting, outcome and model-training clocks. Require the original predictive promotion, holdout and capacity requirements before broader release.

The packaged reference consumer and its evidence are scoped to Sentinel's test ownership. They do not authorize changing Feature Engineering or its databases.
