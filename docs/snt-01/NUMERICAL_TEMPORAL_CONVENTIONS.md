# Numerical and temporal conventions

## Time

An edition records what Sentinel could know at one conservative durable boundary. `observedThrough` and `publishedThrough` come from the source. `receivedAt` is the upper microsecond boundary of the local read/receipt. `knownAt` is recorded after the immutable edition data transaction has committed and rights can be rechecked. The live API requires that the witness transaction has committed as well. A downstream receiver records its own receipt and availability when that separate contract is activated.

Select the latest witnessed edition whose `knownAt < knownBefore` for the requested index and scope. Then select the slice with `effectiveFrom <= effectiveAt < effectiveTo`. A null end is open. At exact witness equality the previous edition remains the candidate. Effective-time queries can ask for an announced future membership while holding knowledge fixed. A later import of older-source history cannot qualify an earlier knowledge cut. A current rights revocation or expiry withholds data even for an earlier historical cut.

Source timestamps are conservatively bounded through the end of their declared precision bucket. A second ends at `.999999`, a millisecond at its final microsecond, and a microsecond at its exact value. The validator checks ordering against the receipt, source publication, weight observation, and action publication. I/O accepts explicit offsets and canonicalizes UTC. Local business dates such as ex-date and record date remain dates associated with the calendar evidence. Date-only source publications need an authorized bounding convention before import. One normal session and auction calendar requires separately qualified date-specific evidence. The fixture's calendar is an identity and lineage reference.

PostgreSQL `timestamptz(6)`, Java `Instant` and the wire support a microsecond grid for this contract. Input instants on a finer grid are rejected. Cut defaults use the current clock floored to a microsecond, and local receipt/witness values are ceiled conservatively. Bounds are 1900–2199 UTC. Visibility is strictly monotonic within a source scope when the clock has a tied microsecond. Clock synchronization and process evidence remain an operational requirement for real use. [PostgreSQL 16 date and time precision](https://www.postgresql.org/docs/16/datatype-datetime.html).

## Decimal weights

External percentages require a documented conversion to fractional weights before import. `0.015` represents 1.5%. Shares and adjusted shares are share counts in exact decimal units, `investibleWeightFactor` is a fraction, and `anchorPrice` uses the source price basis and units. Keep currency and other basis evidence in the source document. An index divisor is a positive supplied conversion factor, preserved with the basis and evidence while unavailable values remain null. SNT-01 performs no index reconstruction or price adjustment.

The service validates `BigDecimal` values before persistence. JSON decimals must fit `numeric(38,18)` without rounding, at most 20 digits before and 18 places after the decimal. Numerical equality ignores trailing zeros. The API preserves values and clients should parse decimals with an exact decimal type.

| Basis | Calculation and policy |
| --- | --- |
| `EXACT_FREE_FLOAT` | Verify every supplied adjusted-share count equals `sharesOutstanding × investibleWeightFactor` exactly. Let `C(i) = adjustedShares(i) × anchorPrice(i)`. The complete cohort must satisfy `abs(w(i) × sum(C) − C(i)) <= exactTolerance × sum(C)` with a positive sum. Divisor is separately retained if supplied. |
| `ROUNDED_PUBLISHED` | Treat values as published. With declared fraction precision `p` and `n` reported weights, half-unit uncertainty is `u = n × 0.5 × 10^(-p)`. It applies to conventional nearest rounding. A source using truncation or a different policy needs its own qualification. |
| `UNAVAILABLE` | No weights or invented divisor. Separately supplied share components may remain available as evidence. |

Let `S` be the raw sum and `r = 1 − S`. Complete closure requires `abs(r) <= max(configuredTolerance,u)`. Partial coverage rejects an over-sum beyond the same tolerance. Report counts, `S`, and signed `r` exactly as supplied. If all weights are present, uncovered index weight is zero even when rounding leaves a nonzero residual. For a partial rounded cohort, exact uncovered weight is null and its bound is `[max(0,r−u), min(1,max(0,r+u))]`. With no reported weights, legacy zero-fill is avoided by carrying null financial totals and explicit missing status.

Independent fixture arithmetic gives `25 × 0.01 + 25 × 0.03 = 1.00`. At an anchor of 100 the two free-float cap tiers are 50,000 and 150,000. The numerical tests include an admitted 49/50 rounded snapshot with `S=0.99` and uncovered interval `[0.00755,0.01245]`, as well as under/over-closure and invalid precision. [Test evidence](TEST_EVIDENCE.md).
