# MARKET_ONLY inputs

[Executable allowlist](../../constituent/panel.py) with 26 values and training-derived masks. Counts are admitted observations per 4,797 final company decisions per path. All three support patterns matched. [Support audit](evidence/verification.json).

| Group | Inputs and units | Available |
|---|---|---|
| A | lag1 through lag5 are newest-first adjacent simple one-minute returns from six qualified snapshots. ew uses oldest initialization and alpha 0.4. elapsed and remaining are segment minutes. | 4,797 |
| B | Java Wilder RSI14 in 0 to 100, SMA20 distance and 20-minute momentum fractions | 4,392 |
| C | Java 20-minute sum of squared log returns and session range position | 4,392 |
| D | Synthetic last completed minute volume in shares, best spread INR/share and displayed top-size imbalance fraction through the existing book join | 4,392 volume and 4,547 books |
| E | Independent price-index lag1 and EW using the A convention | 4,650 |
| F | Other complete sector members only, equal mean of trailing five-minute simple returns, net sign fraction and sample SD | 4,304 |
| G | Own five-minute return less F mean, and equal mean latest one-minute return of all other sector members | 4,298 and 4,368 |
| H | Tier B drifted full-vector weight at window start, observed contribution in index points, and own return less independent same-window index return | 4,398 weights and 4,392 other |
| I and J | Financial and GMIE features withheld across all paths. No synchronized revision, permission, event or filing population for these prices. | 0 |

Quotes are sampled two seconds before each minute boundary. The five-minute calculation ends one minute before decision. B, C and volume use that closing bar. The sector statistics are research transformations of Java constituent returns, distinct from inclusive operational sector summaries. Missing peers suppress comparisons. A late calculation suppresses its entire group of derived context including peerLag. The book and current lags qualify independently. The volume proxy is generated as 1,000 plus 100 times the absolute paise change, solely a synthetic completed bar field. No inferred hidden flow or investor identity.

The path name, seed, regime, day number, listing position, UUIDs, outcome fields, future revisions and availability of future labels cannot be predictor columns. Company and sector identities route fits. Coverage and source keys remain audit data. The model uses reported missingness masks after training-only imputation.
