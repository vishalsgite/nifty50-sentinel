# Performance and capacity

The all-50 fixture admits 20 complete prior synthetic sessions and one target session of 375 one-minute bars. It times 375 synchronized all-50 in-memory state-and-calculation cuts and tracks output dispositions. The daily and intraday mathematics have separate test populations. The [machine record](evidence/capacity.json) reports actual CPU, heap, GC and elapsed work. The timings exclude SQL load, work scheduling, durability and independent availability.

Matched 50/100/250/500/burst acquisition comparisons with technical processing enabled, coupled history/acquisition/technical workloads including persistence, and a complete live analytical timing distribution remain qualification gaps. SNT-03's 260-session corpus still has one intraday session, whereas this phase's synthetic mathematical workload has 21. The earlier 250 ms combined p99 gate stays open.
