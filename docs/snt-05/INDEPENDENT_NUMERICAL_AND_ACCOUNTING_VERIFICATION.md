# Independent numerical and accounting verification

The frozen policy compares exact decimal normalization, individual source-rounding half units in the three-term balance identity, and a 1e-12 absolute error bound for synthetic ratios including near zero. `FinancialContractTest` checks cumulative quarter flows, missing TTM data, scope isolation, lakh/crore conversion, loss multiples, selected sector applicability, split/bonus, unresolved buyback and the expectation timing boundary. The Python Decimal reference uses 60 significant digits and independent deterministic input equations.

The oracle compared 892 numeric outputs across 50 issuers and verified 458 withholdings for 27 definitions. Maximum absolute error was 4.750e-33 and maximum relative error outside near zero 1.112e-31, rounded up in this summary. [Exact output](evidence/oracle.json)

`FinancialPostgresIT` also verified four concurrent fixture workers, 50 admitted original filings, a successful replay, rollback and audit of an invalid filing, post-commit witness, before/equal/after disclosure cuts, restart, linked partial restatement and exact database identity counts. The original cut excludes a post-cut newly introduced fact. Revisions to facts already available at that market cutoff are confined to the retrospective view. `TechnicalLedgerIT` separately passes replay, correction and durable witness tests. [Database evidence](evidence/postgres.json)

The recovery oracle expanded the independent expected results to capital efficiency, cash conversion, leverage, working capital, dividend coverage and additional bank and period diagnostics. It compared 1,914 numeric outputs and 936 withholdings across 57 definitions with the same tolerance. Maximum absolute error was below 8.017e-33 and maximum relative error outside near zero was below 1.112e-31. The prior oracle report remains available. [Recovery oracle](evidence/resume-oracle.json)

## Reproduction

- Run `mvn -B -ntp -o clean verify` with the repository’s Java 21 toolchain. Run `python scripts/snt05_oracle.py` in the same checkout.
- With a dedicated loopback PostgreSQL/TimescaleDB database named `sentinel_intelligence`, set `SENTINEL_INTELLIGENCE_IT_URL`, `SENTINEL_INTELLIGENCE_IT_USER`, and `SENTINEL_INTELLIGENCE_IT_PASSWORD` via local secret handling. Run `mvn -B -ntp -o -Ppostgres-it '-Dtest=TechnicalLedgerIT,FinancialPostgresIT' test`. The tests use unique schemas in that owned fixture and restart Spring against them.
- Compare the [machine summaries and hashes](evidence/SHA256SUMS). Footprint and timing depend on the host; deterministic identity counts and the numerical tolerance do not.

The final packaged verify passed 97 unit tests, including seven financial tests and 90 retained tests. The initial clean package passed 96 before adding and verifying the final dividend-basis and prepared valuation equivalence case. The targeted PostgreSQL run passed both tests. Exhaustive source/sector, definition-level coverage and injected SQL failure/impaired dependency verification remain open.
