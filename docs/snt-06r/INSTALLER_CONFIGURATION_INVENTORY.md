# Installer configuration inventory

| Configuration | Purpose |
| --- | --- |
| `sentinel.gmie.enabled` | Default false. Enable only in the separately authorized synthetic installation with nonlive market settings and authenticated reads. |
| `sentinel.gmie.origin` and `sentinel.gmie.ssl-bundle` | Explicit HTTPS loopback origin and preinstalled Spring SSL trust bundle. Host trust is unchanged. |
| `sentinel.gmie.plans-file` | Bounded external JSON containing exact plan UUIDs, versioned scope, horizon, recipient, policy, date and reference mappings, synthetic rights, credential property references, and cell-level quote authority where used. |
| `SENTINEL_GMIE_TOKEN_*` | Secret reference with a scoped bearer. Credentials remain outside Git, payloads and logs. |
| `sentinel.gmie.refresh`, `deadline`, `freshness` | Explicit bounded cadence, deadline and request lifetime. The fixture transport makes at most one concurrent request and three fenced attempts per work identity. |
| `sentinel.company-state.enabled`, `sentinel.company-state.operator-bearer`, `sentinel.access.read-bearer` | Default-disabled synthetic state interface. Separate reader and operator credentials gate inspection, creation and revocation. |
| PostgreSQL V20 and V21 | Sentinel Flyway owns additive migration and retention tables. A plan binding change requires prior database revocation or a separately authorized new plan UUID. |

No production endpoint, actual news source, certificate import, or additional deployment infrastructure is installed by the phase.
