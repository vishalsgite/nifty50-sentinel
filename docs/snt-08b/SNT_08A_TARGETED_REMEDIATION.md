# Targeted input qualification

The reviewed addb3c5029f8afdc0ba854c587c890a4563378fe tree was clean and matched the authorized primary repository. The three SHA-256 entries under [SNT-08A](../snt-08a/evidence/SHA256SUMS) matched both working and committed bytes.

## Book eligibility

The original fixture returned spread zero and imbalance 0.05263157894736842105263157895 on equal INR 110 prices with displayed quantities 50 and 45. Java Microstructure.side and the locked/crossed tests reject such levels. The [Python join](../../research/features.py) now requires positive, finite, paise-representable ordered prices and positive integer quantities. Unsupported books withhold both fields. The reduced fixture cannot independently establish five-level ordering or order counts. It assumes an authorized top-level observation with conservative source time. [Boundary tests](../../research/test_boundary.py) retain the independent price and bar features and check the five-second and publication limits.

## Original arithmetic fixture

The old constituent anchor minus 110 equals the session and listing offsets summed together. The independent index anchor minus 3150 gives the same sum including index position. Adding the horizon offset and taking the remainder modulo three recovers all 714 directions at each horizon. The fixture stays available only for arithmetic and contract regressions. [Statistical panels](SYNTHETIC_STATISTICAL_POPULATION.md) are generated independently.

## End-to-end fixture

BasketPackage sends two witnessed synthetic revisions before the benchmark correction. The original enriched cut remains a zero-anchor control. The [positive path](../../research/bridge.py) uses an independently published market-only predecessor and verifies that the original market cut cannot see it. The next UTC minute includes invented cash and index quotes observed two seconds before that decision. An independent packet one second before M1 supplies the endpoint. Python checks PENDING at u plus 120 seconds, then settles one microsecond later. A temporary SQLite transaction seals inference, evaluation and audit and verifies all three on readback. These later packet clocks are simulated. Java publication and its original cutoff are unchanged.

The first attempt correctly refused an enriched basket with insufficient retention through settlement. A second attempt reached market-only numeric export and rejected a null aggregate volume. The index adapter now omits unavailable numeric cells just like the company adapter. No grant, threshold or retention extension was made. Only sanitized counts and hashes are retained.
