# Sentinel capabilities and parameter inventory

The [machine-readable inventory](evidence/inventory.json) lists 3,570 entries from calculation registries, SQL and API contracts, wire schemas, model input schemas, research outputs, and the declared quantitative catalogue. Entries include identity, purpose, inputs and dependencies, instruments, algorithms, units and windows, clocks, authority and retention, implementation and verification references, operating profiles, missingness, output and recipient, limitations, and separate synthetic, live and production verification status.

| Family | Entries |
| --- | ---: |
| Identity, reference and constituent authority | 235 |
| Market data and microstructure | 355 |
| History and corporate actions | 154 |
| Technical and comparative calculations | 377 |
| Financial statements, ratios and valuation | 584 |
| GMIE intelligence, events and sentiment | 270 |
| Sector, basket contributions and dependence | 165 |
| Research features and model artifacts | 510 |
| Forecasts, explanations and durable lifecycle | 635 |
| Declared product and quantitative parameters | 285 |

A field can appear at multiple boundaries with a distinct stable identifier. The row count includes publication and persistence fields and is not a count of independently verified mathematical outputs. A declared row links traceability without asserting implementation. A family-level evidence link identifies the relevant verification scope and does not assert field-by-field oracle coverage. Independent evidence for specific definitions is identified where available. Per-feature coordinates and schemas distinguish actual model predictors from explanatory context and historical research data.

The [generator](../../serving/audit_inventory.py) reads pinned source and documentation directly, records their normalized-content SHA-256 digests, and can verify the artifact byte for byte. The field inventory uses the actual synthetic contract and preserves unqualified or undocumented items explicitly. Independent requirements discovery and any changes to downstream contracts belong to the next separately authorized audit.
