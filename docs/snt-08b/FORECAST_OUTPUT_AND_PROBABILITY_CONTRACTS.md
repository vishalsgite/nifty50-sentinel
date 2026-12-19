# Blind outputs

Each sealed forecast has registration, source and final dataset hashes, a decision vector, schema, profile and model binding. Nested listing and horizon maps retain all registered variants. Status covers every decision. The ids vector indexes eligible rows into the decision vector. NO_ANCHOR and INSUFFICIENT_HISTORY have no numeric output. FREQUENCY_FALLBACK identifies insufficient bucket support. ELIGIBLE includes training-imputed optional predictors.

Point return r, movement P times r and point price P times (1+r) use the exact decision anchor. The mean-model forecast exposes expected return and expected level. Median point references carry their own estimator semantics. Probabilities are DOWN, NEUTRAL, UP and must be finite and normalized within 1e-12. Return quantiles use 5%, 10%, 50%, 90%, 95% in order. Apply the same monotone price transformation to each. Price widths equal upper less lower. Crossing or a nonpositive implied price fails the contract.

Distribution coverage and recommendation abstention differ. At maximum probability below 0.45 or top-two margin below 0.05 the directional signal abstains. Scoring still includes the valid distribution. Argmax ties involving neutral prefer neutral. A two-sided tie otherwise enters a fourth unclassified confusion column. No recommendation is delivered to a broker or downstream service.
