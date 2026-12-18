# Calculation architecture

Technical inputs are read from local Sentinel SQL and decoded once per bounded listing cut. The pure state uses a 513-point tail, seeded smoothing state and bounded volume profiles. An increment updates recursive states in O(1) for fixed configuration and performs no SQL. A full emitted price-statistics result visits the bounded selected windows in O(n). Same-slot medians sort a bounded comparable-session sample. Ranking uses O(n log n), aligned two-variable fit uses O(n), and book work is constant in the ten displayed levels.

HTTP fixture calculation runs have a two-operation bound. SQL source assembly, mathematical evaluation and batched immutable result persistence occur independently from acquisition. There is no new topic or separate runtime service. A correction rebuilds from a bounded source prefix. Long-horizon checkpoint compaction and a continuous batch scheduler remain engineering work.
