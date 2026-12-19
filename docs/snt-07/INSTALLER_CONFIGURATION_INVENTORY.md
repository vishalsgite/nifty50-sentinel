# Installation inventory

| Setting | Default or requirement |
| --- | --- |
| sentinel.basket.enabled | False by absence. Requires the synthetic technical configuration. Enable sentinel.company-state.enabled for authenticated HTTP. Live provider and authoritative reads are refused. |
| sentinel.basket.short-seconds / long-seconds | 5 and 15. Positive values may tighten but cannot exceed the original policies. Short includes optional 3m. |
| sentinel.basket.top-k / flat | 5 and 0. Top count from one to the effective population. Flat band in decimal simple-return units, nonnegative and below one. |
| sentinel.basket.window / minimum | 20 and 20. Between two and 60 synchronized minute samples, minimum at most window. Two in the packaged control exercises arithmetic only. |
| sentinel.technical | Enabled, approved calendar file and hash, fixture expiry, synthetic benchmark-source and benchmark-authority UUID, separately provisioned operator and read credentials. |
| sentinel.company-state.operator-bearer / sentinel.access.read-bearer | External independent secret references. The two operator slots are shared with company assembly. Never commit values. |
| reference and GMIE | Existing Sentinel authority and retention, exact 50-member edition, fixture synthetic cash basis. GMIE optional and loopback-only with installed synthetic grants. See [preceding inventory](../snt-06r/INSTALLER_CONFIGURATION_INVENTORY.md). |

Provision PostgreSQL with Flyway V22 and V23 after V1 through V21, then fixture reference, calendar, technical and optional enrichment sources. Use existing independent Kafka and execution workers. Basket persistence has a 45 s transaction timeout and a 2 MiB payload limit. The enabled retention task checks up to 64 expired rows every 30 seconds. Provision neither broker nor external credentials for this profile. No installer or downstream writes are included.
