# SNT-02L known limitations

- The current activation guard requires a qualified, continuous in-session window. Closed-market connectivity is deferred. Reference, generation, rights and transport expiry remain enforced.
- The retained localhost BSS deployment has a valid status path at the preflight cut, but its certificate and generation expire before the proposed pilot. Its current allocation policy has no Sentinel socket. A positive slot and sufficient shared budget require BSS operator approval.
- The available retained Kafka broker is a plaintext, single-broker deployment. The signed pilot still needs approved TLS, RF/ISR, topic, ACL, durability and retention evidence. A health check on the existing BSS database establishes no Sentinel SQL ownership or backup/purge compliance.
- The official public market timetable and holiday circular support scheduling. The pilot still needs the site-approved calendar edition, current effective membership and instrument joins, source entitlement, and verified synchronization.
- A successful send does not prove per-instrument receipt. Kite's snapshots cannot establish exchange-wide tick completeness. The qualified broker data population is empty for this phase.
- The existing runtime can lose precommit frames on process failure. SNT-02R's storage-fault boundaries, exact-volume and scheduled candle limitations, combined 250/s visibility miss and the upstream RPO and latency issues remain open. [SNT-02R evidence](../snt-02r/VERIFICATION.md) · [Project gates](../project/KNOWN_LIMITATIONS.md)
