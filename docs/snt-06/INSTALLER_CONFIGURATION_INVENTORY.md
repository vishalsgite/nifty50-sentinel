# Installer configuration inventory

| Setting | Isolated candidate | Later activation dependency |
| --- | --- | --- |
| Origin, trust and audience | Explicit HTTPS loopback origin and port, fixture trust context, constituent audience | Administratively provisioned trust, approved GMIE origin and separate role grants |
| Credentials and authority | Caller-supplied scoped token, plan UUID and scope, recipient, policy, expiry, horizons, target types or quote cells, numeric permission | Secret reference, edition and grant lifecycle, source rights and dated Sentinel reference mappings |
| Bounds | 1–4 concurrent requests, 50 ms–30 s request deadline, 1,024-character query, 256 KiB, 256 rows, 32 targets/cells | Configured refresh cadence, retries, age policy, CPU/DB limits and overload thresholds |
| Deployment and state | Explicit fixture construction, Sentinel startup is independent | Separate activation, durable retention and migration ownership, bounded workers and startup order independent of GMIE availability |

This candidate adds no installer service, environment variables, persistent schedule or database migration. The loopback test uses an ephemeral certificate trusted only by its own TLS client.
