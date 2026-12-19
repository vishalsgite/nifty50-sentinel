# Output and explainability

The original SNT05-1 formula definition IDs use the shared calculation envelope. The SNT05-2 persisted variant distinguishes the revised causal selection and valuation policy. A result contains its stable definition key, version, formula, unit, classification, value or precise disposition. Definitions are available as the [machine catalogue](evidence/definitions.json). The calculation carries issuer and reporting context, period start/end, market and knowledge cut, market price and source revision when applicable, evidence IDs, normalized and original fact values and retention. Successor payloads link to the predecessor. Input proof is supplied at the whole-cut granularity. Metric-specific proof pruning remains open.

| Fixture operation | Contract |
| --- | --- |
| `POST /api/v1/financial/filings` | Operator submits versioned synthetic filing bytes. Status returns admitted or replayed identity. |
| `POST /api/v1/financial/facts` | Read credential submits a bounded context/cut/period query. Returns selected facts and segment records for the chosen close date. |
| `POST /api/v1/financial/cuts` | Operator submits a query and optional required predecessor. Response includes calculation revision and variant. |
| `GET /api/v1/financial/cuts` | Read credential requests issuer, variant, market cutoff and knownBefore. Optional metric limits result definitions to one. Calculation must be witnessed before requested cutoff. |
| `POST /api/v1/financial/corrections` | Operator requests a bounded successor rebuild for a superseded evidence ID and later knowledge cut. |

Reads and writes use distinct fixture bearer credentials, cutoff expiry and cache-control `no-store`. Market prices are resolved from the local synthetic journal. There is no broker-facing or public downstream contract.
