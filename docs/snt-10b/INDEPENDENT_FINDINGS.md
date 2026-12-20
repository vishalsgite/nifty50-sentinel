# SNT-10A result validation findings

The published Java validator at b8ee07a accepted the three independently reported mutations. The reproduction used the actual Jackson and Spring project dependencies and a response from the registered Python worker. The local response remains under the ignored var directory.

| Finding | Mutation accepted by SNT-10A |
| --- | --- |
| F-01 | One listing, security and issuer replaced with foreign identities |
| F-02 | Each of instrument, source cut, grant and source schema replaced independently |
| F-03 | Two company contributions in the same sector changed by +100 and -100 points |

The three focused tests passed in reproduction mode. The normal regression uses the same mutations and requires rejection.

The corrected Java loader verifies a separate proof bundled in the pinned input cut. The exporter constructs that proof before a runtime response exists. It binds original roster identities, issuer and listing relationships, source clocks, evidence revisions, admitted input coverage, share exposure and divisor. Java recomputes individual points and effective weights, checks sector totals, and verifies the registered tracking and hybrid bridge. The weight calculation preserves incomplete baskets.

The packaged test injected each malformed response between the Python child and the Java runtime. All three requests failed with INFERENCE_CONTRACT and left zero result bodies and zero visibility witnesses. An unmodified control from the same installation issued 50 company forecasts and one index forecast. Existing persisted forecasts remain readable according to their existing grants. New work requires an input installation with the pinned validation proof.
