# Information boundaries

The three [seeds](../../constituent/protocol.json) generate daily invented 160-minute segments from 2027-03-01 at 03:45 UTC. Synthetic calendar days include weekends. These are independent fixtures, with static listing and sector mappings and heterogeneous reference weights. No real calendar or continuous price path across session resets is implied.

Each path has market and sector shocks, stock-specific noise, a separate index innovation, changing intraday amplitude and a volatility recursion. Null has no conditional return drift but conditional variance varies. Momentum and reversion use signed AR coefficients of 0.72 magnitude, multiplied by 0.85 in the second six days of each twelve-day regime cycle. A ring neighbor transmits its preceding standardized shock scaled by 0.42 times the signed coefficient. The index uses a separately shocked series with a common driver. No constituent estimate or latent process enters the index as a predictor of itself. The current task does not fit index models.

| Zero-based session range | Role |
|---|---|
| 0 to 21 | Training, with sessions 18 to 21 reserved for provisional residuals during comparison |
| 23 to 29 | Validation for strategy and three reference identities |
| 31 to 38 | Separate calibration for refitted training models |
| 40 to 51 | Final blind forecasts, followed by one evaluation |
| 22, 30, 39 | One complete embargo session at each transition |

Minutes 32 through 88 in steps of eight support all nine horizons. Group by session and purge any endpoint or maturity at or beyond the next freeze. Even remaining-session targets use the actual segment end. The prior minute calculation appears 5, 60 or 62 seconds after that window closes. Equality at decision is too late. The quote source is two seconds before the boundary and its normal witness one second before. Delayed anchors appear one second after. Endpoints use the original 120-second settlement. Original feature evidence and simulated authority clocks are sealed independently of the actual offline publication clock.

The final block contains underlying invented prices. Training reads only the development section. Blind issuance reads final feature rows without labels. Only the score stage constructs evaluation labels from source-hash-checked paths after the blind witness. This is reproducible software separation on a trusted host. The owner of the fixture files could inspect the raw paths. There is no claim of independent custody.

[Adversarial tests](../../constituent/test_panel.py) mutate future prices, holdout values and classes, inject future columns, change membership, price basis, publication, reference and horizon, withdraw or stale an anchor, and alter own inputs under peer exclusion. Late changes preserve earlier decisions. The old SNT-08A action and correction tests also ran. There is no real constituent succession, action or historical former-member population in this fitted panel.
