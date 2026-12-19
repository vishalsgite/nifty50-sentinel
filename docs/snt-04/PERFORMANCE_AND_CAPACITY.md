# Performance and capacity

The all-50 fixture admits 20 complete prior synthetic sessions and one target session of 375 one-minute bars. It times 375 synchronized all-50 in-memory state-and-calculation cuts and tracks output dispositions. The daily and intraday mathematics have separate test populations. The [machine record](evidence/capacity.json) reports actual CPU, heap, GC and elapsed work. The timings exclude SQL load, work scheduling, durability and independent availability.

The recovery run exercised all four supported intervals independently with the same 50 synthetic listings. The daily workload contains 260 daily sessions, including the target session, and the intraday workloads each contain 21 sessions.

| Interval | Bars admitted | Synchronized all-50 target cuts | In-memory update and calculation p99 |
| --- | ---: | ---: | ---: |
| [1 minute](evidence/resume-capacity-minute.json) | 393,750 | 375 | 5.21 ms |
| [5 minutes](evidence/resume-capacity-five-minute.json) | 78,750 | 75 | 2.27 ms |
| [15 minutes](evidence/resume-capacity-fifteen-minute.json) | 26,250 | 25 | 1.61 ms |
| [Daily](evidence/resume-capacity-daily.json) | 13,000 | 1 | 4.42 ms for the single cut |

Matched 50/100/250/500/burst acquisition comparisons with technical processing enabled, coupled history/acquisition/technical workloads including persistence, and a complete live analytical timing distribution remain qualification gaps. SNT-03's 260-session corpus still has one intraday session, whereas this phase's synthetic mathematical workload has 21. The earlier 250 ms combined p99 gate stays open.
