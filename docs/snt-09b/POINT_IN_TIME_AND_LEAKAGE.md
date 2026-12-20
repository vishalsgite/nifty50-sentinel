# Chronological contract

The [preregistration](../../indexlab/protocol.json) fixes three new seeds and an 87-day synthetic calendar beginning 2028-01-01. It includes weekends. Every session spans 160 minutes with decisions at minutes 32, 40, 48, 56, 64, 72, 80 and 88. The SNT-09A holdout supplied no fitting or selection data.

| Session index | Data use |
|---|---|
| 0 through 31 | Training only, 12,635 eligible company rows and 249 index rows per path-horizon |
| 33 through 48 | Forward calibration, 124 index observations and 117 complete residual vectors |
| 50 through 61 | Selection on 90 complete decisions |
| 63 through 86 | Final evaluation on 24 session groups, 192 cuts |
| 32, 49, 62 | Full session embargo |

Group all names and horizons by decision and session. Admission requires the actual target endpoint plus 120 seconds strictly before the next freeze. Rows share listings, reference digest, horizon and decision. Every forecast input is from an earlier source instant with a strict pre-decision witness. Quote events normally occur two seconds before the boundary. A late index packet is published exactly at the cutoff. Stale cash packets are 22 seconds old. No fallback behind a withdrawn or unavailable packet. The Java context ends one minute earlier and has its own publication gate. The inherited A through H features keep closing-minute volume distinct from five-minute contribution windows.

Raw synthetic paths necessarily contain later observations. Fitting only opens the pre-final partitions. The blind stage loads final predictors and registered parameters without final labels. [Training receipt](evidence/selection.json) precedes [blind receipt](evidence/blind.json). Only a witnessed final bundle can enter evaluation, where raw source hashes are checked before settlement. Model and forecast identities are replayed during verification. This trusted-host separation does not enforce external custody against a host administrator.

The Java generator reruns after an intervention at minute 33. The complete decision-32 export remains byte-identical on each path and later features change. [Tests](../../indexlab/test_index.py) exercise wrong horizon and edition, stale authority, expired rights, maturity at freeze, late publication and corporate-action boundaries. No historical member is inferred outside the synthetic roster. No final fit updates were made.
