# Baseline observations

The original code at b40e4b5d357f5bf7e86fef57ad86f371554562c0 remains unchanged. [Historical checks](../../indexrepair/historical.py) verified all 30 payloads against their specific published Git revisions and restored nine scenario registrations. The earlier holds are spent. Their scores retain historical status only.

| Finding | Independent diagnostic on original code | Corrected behavior |
|---|---|---|
| F-01 | At 04:17 UTC on 1 January 2028 the legacy helper admitted a 04:16:58 book under its May 2027 clock. Its June 2027 expiry triggered SOURCE_EXPIRED at the SNT-09B replay clock. | Phase-qualified generation, admission and readback. Invalid old books remain invalid. |
| F-02 | Removed minute 31. With an unchanged 25,000 anchor and no qualified direct lag, changing the hidden packet to 27,500 changed vsIndex from 0 to -0.10. | Both dated index endpoints must qualify. Hidden-value mutation leaves earlier and later qualified feature exports unchanged. |
| F-03 | Removing company history left a mature label. The finite-value selector still included a row marked INSUFFICIENT_HISTORY. | Training and normalization intersect explicit eligibility, authority, role, identity and maturity. |
| F-04 | One absent minute-33 cash endpoint raised UNEXPECTED_ENDPOINT_FAULT for the entire population. | Local typed dispositions preserve independent outcomes and immutable forecast rows. |

[Diagnostic script](../../indexrepair/reproduce.py) and [retained observations](evidence/reproduction.json). The first pre-edit probe used a stale endpoint. The retained repeat used a missing one. Both triggered the same original guard. See [run notes](evidence/run.json) for initial test and command failures.
