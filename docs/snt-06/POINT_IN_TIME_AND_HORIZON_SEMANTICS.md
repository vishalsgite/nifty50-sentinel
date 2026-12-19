# Point-in-time and horizon semantics

The request binds an exact `Instant` decision and one approved upstream horizon selected from 1, 3, 5, 10, 15 and 25 minutes. Instants retain nanoseconds. Evidence committed at the decision is excluded, as are findings whose latest availability equals or follows that cut. Value-bearing v2 quotes carry independent source, generation, receipt, commit and visibility clocks. Local receipt uses Sentinel's supplied clock after consuming the full response bytes.

A receipt is visible only when its own time strictly precedes the proposed knowledge cut and both local plan and wire deadlines strictly follow that cut. GMIE frame generation is at or after its requested decision. A receipt of that response consequently cannot qualify at the original request cut. An isolated later inspection of the same assessment keeps the original evaluation decision. Carrying information into a fresh decision requires separate policy, temporal and authority integration.
