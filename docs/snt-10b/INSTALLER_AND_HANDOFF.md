# Installer inventory and SNT-11A handoff

| Setting | Isolated contract |
| --- | --- |
| SENTINEL_FORECAST_OUTBOUND_ENABLED | Defaults to false. Requires the private forecast fixture and disabled provider, BSS, acquisition, general messaging and GMIE |
| SENTINEL_FORECAST_OUTBOUND_BOOTSTRAP | Explicit loopback port. Provision the broker and exact topic separately |
| SENTINEL_FORECAST_OUTBOUND_TOPIC | sentinel.fixture.lane-c followed by a unique installation suffix |
| SENTINEL_FORECAST_OUTBOUND_RECIPIENT | One explicit fixture recipient |
| SENTINEL_FORECAST_OUTBOUND_RECIPIENT_KEY_FILE | Owner-local file containing 32 random bytes |
| SENTINEL_FORECAST_OUTBOUND_RECIPIENT_EXPIRES_AT | ISO 8601 wall expiration |
| SENTINEL_FORECAST_OUTBOUND_SECURITY | Defaults to SSL |
| SENTINEL_FORECAST_OUTBOUND_TLS_PROPERTIES | Protected file with allowlisted truststore and keystore properties for SSL |
| SENTINEL_FORECAST_OUTBOUND_ALLOW_PLAINTEXT | Explicit loopback fixture override. The payload remains encrypted for the recipient |
| SENTINEL_FORECAST_OUTBOUND_BACKLOG | Default 64, allowed 2?256 outstanding records |
| SENTINEL_FORECAST_OUTBOUND_ATTEMPTS | Default 8, allowed 1?32 |
| SENTINEL_FORECAST_OUTBOUND_DEADLINE_MS | Default 3000, allowed 1000?10000. The lease exceeds bounded Kafka calls |
| SENTINEL_FORECAST_OUTBOUND_POLL_MS | Default 100, allowed 25?2000 |
| Forecast worker, private API and database | SNT-10A settings, proof-bearing artifacts and additive V25. Use independent roles for migration and operation |
| Metrics | Backlog, delivery, storage and transport failures. Reference journal deduplication, rejections and knowledge time |
| Rollback | Disable outbound and preserve the database, artifact pins, topic retention and consumer receipts |

SNT-11A entry requires a separate decision. It covers entitled prospective source and outcome authority, actual Feature Engineering integration, production transport and recipient approval, matched empirical A+B against A+B+C evaluation, predictive promotion, analytical freshness and full-session capacity. The 2% Brier promotion threshold and existing latency requirements remain in force. Financial and GMIE profiles require compatible training and calibration.
