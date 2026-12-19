# Intelligence parameter catalogue

| Channel | Wire representation at the pinned revision | Consumer disposition |
| --- | --- | --- |
| Direct company and sector association | `COMPANY` and `SECTOR` rows, authority version, both membership states, coverage sufficiency, sector taxonomy and version where disclosed | Preserved and matched to explicit fixture target types. |
| Monitoring | `COMPANY_COVERAGE` and `SECTOR_COVERAGE`, geography, category, interval, check and latest eligible publication when disclosed | Original states preserved, including `NO_QUALIFYING_NEWS` separately from missing or failed coverage. |
| Events and corrections | `*_NEWS`, opaque economic identity, target, revision and predecessor, novelty, optional sentiment and explicit denial | Original categories and states preserved. |
| Findings and context | `*_FINDING` ordinal assertion, sentiment, component, materiality, severity, urgency, certainty, relevance, timing, optional relationship and transmission channel | Remain discrete upstream values. Findings require exclusive availability before the request cut. |
| External v1 context | `EXTERNAL_REFERENCE` pointing to authorized company, relationship, sector, macro, global market, surprise or session assessment | Preserves opaque references and states, including explicit unavailable rows. |
| v2 global quotes | `GLOBAL_CONTEXT` with current market role, calendar, definition, clocks, optional permitted number, unit and basis | Numeric disclosure needs explicit local permission and qualified or corrected evidence. Stale, closed-session and unauthorized numeric rows are rejected. |

Detailed business event categories are supported only when the upstream wire exposes them through qualified findings. The candidate derives no headlines, links, sentiment scores, accounting facts, causal impacts, or unsupported categories. Original SNT-00 requirements retain their separate release gates. [Quantitative traceability](../snt-04r-05r/ORIGINAL_QUANTITATIVE_SPECIFICATION_TRACEABILITY.md)
