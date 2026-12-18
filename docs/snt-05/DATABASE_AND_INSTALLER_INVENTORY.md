# Database and Installer inventory

Additive migration [V7](../../src/main/resources/db/migration/V7__financial_facts.sql) belongs to Sentinel’s existing PostgreSQL schema. V1–V5 are preserved, and the engine uses V6 for calculation outputs. Flyway role requires schema DDL, including indexes, foreign keys and the audit identity sequence. A split service role needs schema usage, sequence rights for audit and SELECT, INSERT and UPDATE on its financial and calculation relations. Grant read access to the owned reference and market journals needed by assembly. The new phase has no Kafka topic and no storage service dependency.

- `financial_filing` holds the context, filing digest, source clocks, receipt, witness, source expiry and predecessor. A unique series/version pair and unique predecessor guard the chain. Issuer/cut, witness and expiry indexes bound common workflows.
- `financial_fact` holds normalized decimal and original JSON with unique filing/key, predecessor and foreign keys. `financial_import_audit` keeps admitted, replayed and rejected evidence. The generic `calculation_revision` table holds cut revisions and a source impact index.
- The existing DB volume remains the durable backing store. Back up and restore PostgreSQL and Flyway history under source rights. Normal admission is restartable by exact replay. The store has explicit bounded purge and read-time expiry guards. Retention jobs, restoration qualification and a production source rights policy are open.

Defaults, secret references and derivative operational requirements appear in [installer.json](installer.json). Routes require validated typed configuration, a synthetic reference edition and database readiness. The phase introduces no installer script.
