# Independent checks

[Traps](../../research/test_research.py) numbers tests 01 through 27 in the original requirement order. The additional seven cover the rational return oracle, linear basket withdrawal, filing price and surprise proof, freshness and former membership, calculation editions, immutable outcome revision storage and variance units.

| Cases | Expected boundary |
| --- | --- |
| 01 to 06 | Exact cutoff quote unavailable, late basket unavailable, late calculation rejected, unknown volume window rejected, wrong GMIE horizon absent, target or external columns rejected |
| 07 to 12 | Original filing until a witnessed successor, incompatible membership missing, unannounced split withheld, late receipt absent, identical market-only values under enrichment changes, microsecond strictness |
| 13 to 18 | Missing heavyweight blocks full projection, independent benchmark withdrawal or substitution removes index label, crossing and expiry gates, stale or future endpoints absent, exact remaining endpoint and halt rejection |
| 19 to 24 | Inclusive overlap purge, strict maturity, grouped sessions, training-only normalization, holdout-label invariance, duplicate rejection or idempotence and linked corrections |
| 25 to 27 | Content identity replay, rollback before publication and new connection recovery, explicit revocation denial and scoped purge |

[Independent replay](../../research/verify.py) derives the Cartesian keys directly from the synthetic reference file, uses a separate UTC calendar and rational arithmetic, and checks all 6,426 outcomes in each profile. Return error must be below 1e-25 and percentage error below 1e-23. Each profile has 38,556 row assignments across six folds. The reader compares all common market keys across profiles. [Counts and hashes](evidence/populations.json) include each populated field.

The initial benchmark adversarial test indexed a later quote by the cash tape offset. The index has no book or candle rows. Clock validation correctly rejected that fixture. Correcting the test to the index M5 quote exercises the intended withdrawal. The PostgreSQL failure and both package runs are kept in [execution evidence](evidence/execution.json).
