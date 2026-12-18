# Observation reconciliation

Sentinel acquisition duration was **0 seconds**. There were zero Sentinel WebSocket connections, subscription requests, FULL-mode requests, heartbeats, or acquired broker observations. Instrument delivery and FULL field coverage are **NOT TESTED**. There is no denominator for an observed coverage rate.

| Reconciliation item | Result |
| --- | --- |
| Planned instruments | 50 distinct NSE cash equities. |
| Qualified, imported and dispatched instruments | No qualified import and zero dispatches. The actual membership-to-token match is blocked. |
| Provider acknowledgement and delivery | Unobserved. No acquired snapshots or qualified source clocks. |
| Accepted, duplicates, rejected by reason | Unmeasured because there were no admitted inputs. |
| Committed SQL and Kafka identities | Unmeasured. No Sentinel run, durable batch or independent topic sample. |
| Physical replays, pending obligations, missing and unexpected identities | Unmeasured. An empty test cannot reconcile a publication obligation. |
| Cohort/generation mismatches and timestamp anomalies | Unmeasured. No live packets entered the acceptance boundary. |
| Complete candles and exact volume | Unmeasured. No eligible pilot buckets, source population or cumulative-volume basis. |

For the authorized run, tie each accepted input to the fenced provider generation and receipt disposition. Independently compare SQL observations/outbox with transaction-visible Kafka IDs, physical redeliveries and acknowledgement coordinates by cluster, topic, partition and offset. Record both set differences and classify pending, withheld and quarantined obligations explicitly. Require zero unexplained missing or unexpected completed logical IDs. Audit cash FULL token, price, average, quantities, cumulative volume, OHLC, exchange/last-trade timestamps and the depth fields against the applicable 184-byte protocol. Use source session and freshness clocks in addition to ingress. For candles, reconcile only eligible complete intervals and retain null exact volume when the verified basis is absent. [Broker protocol](https://www.kite.trade/docs/connect/v3/websocket/) · [Existing candle and reconciliation contracts](../snt-02r/VERIFICATION.md#durability-and-reconciliation)
