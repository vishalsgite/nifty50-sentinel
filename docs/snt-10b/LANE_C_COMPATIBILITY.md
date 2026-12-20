# Lane C and the Feature Engineering boundary

Feature Engineering was inspected read-only at 9a1c90cee241f92a82e0e03fce9583ee37050ecd. Its source registry names market-data, market-analytics, historical-api and fixture. The pinned decoder and topic allowlist reject the Sentinel topic until its owner adds an adapter and recipient grant.

| Sentinel contract | Existing Feature Engineering seam | Future Feature Engineering-owned change |
| --- | --- | --- |
| Authorized envelope and exact schema | app/config/settings.py and app/ingestion/contracts.py decode_source_record | Add scoped Lane C authentication, read-committed consumption and a Sentinel decoder |
| Issuer, security, listing and exact horizon | app/domain/models.py InstrumentIdentity, SourceService and CanonicalEvent | Map effective issuer and listing editions with forecast identities. Keep derivative token and master checks intact |
| Stable identity, receipt time and immutable revision | app/kafka/consumer.py KafkaIngestionConsumer durable handler and manual offset commit | Witness knowledge after committing to Feature Engineering-owned storage, deduplicate event IDs and protect predecessors |
| Issue, withholding, expiry, correction and invalidation | Lane-specific payload decoding and durable error handling | Implement typed lifecycle and authorized readback. Apply expiry even with delayed invalidation |
| Selected forecast, diagnostics and explicit missingness | Versioned feature catalogue | Register each eligible selected feature separately and preserve nullable omissions |
| Decision, source, publication, receipt and target clocks | app/datasets/builder.py FeatureLabelDatasetBuilder and app/datasets/splitting.py | Join exact cohorts without future knowledge, preserving purge, embargo and common outcome populations |
| Training manifest, shared source revisions and evaluation | Existing lineage and dataset configuration | Establish eligible out-of-fold or prospective predictions before fitting or empirical uplift comparisons |

Sentinel provides a separate qualification consumer and reference database. Feature Engineering owns its runtime consumer, effective mapping and custody.
