# Architecture and data flow

```mermaid
flowchart LR
    T[Isolated test harness] --> P[Explicit fixture plan]
    P --> C[Bounded HTTPS fixture client]
    C --> G[Allowed loopback GMIE fixture endpoint]
    G --> W[Wire and plan validation]
    W --> R[Immutable in-memory receipt]
    R --> S[Exact target coverage inspection]
```

A fixture process explicitly constructs the client. No Spring bean, schedule, database write, Kafka producer or startup credential is installed. Existing market functions remain in their existing entry points. Client construction requires a trusted loopback HTTPS origin, a supplied trust context, independent recipient credentials and explicit plan bindings.
