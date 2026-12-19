# Independent findings and reproduction

Reviewed and locally clean baseline 405c8623f18ff6f6af00c4d94abe4a08ea1fbc25. GitHub main was checked before implementation and again before publication. Original 29-page source SHA-256 matches prior evidence and the file stays local. Flyway V1 through V8 are immutable. The previous sealed fixture JAR SHA-256 is a785a081544758e9c7a8792c129ba7d6304d9aae820269bac13b9797be748a7f. Docker server 29.9.3 is available. Previous isolated containers remain preserved and stopped. Verified 26 retained evidence files against the SNT-02L, SNT-03, SNT-04, SNT-05 and combined SNT-04R/05R Git blob manifests. The SNT-00 archive and migration byte comparisons against the reviewed baseline were unchanged.

Observed source paths for reproduction

- Technical scans stop at 1,501 distinct results and explicitly throw above 1,500.
- Financial scans select 256 rows for the issuer, then filter accounting context and period in Java.
- The work row fence guards acknowledgement. The ledger's operational append has no claim parameter.
- V8 source dispatch requires an active grant during the source transaction. Grant registration alone has no backlog discovery.
- Legacy technical reads fall back if a current revision is unavailable. The historical variant identity is not explicit in the request.
- Live input IDs use interval, timestamp and revision. The source key includes security and scope in SQL, but the serialized ID omits both.

## Baseline and fixture reproduction

The corrected baseline probe was compiled from the independently reviewed commit in a separate checkout. With 2,305 technical heads, the selection returned 1,501, which meets the controller's throw condition. With 2,401 financial heads, the issuer selector returned 256 before any context or period filter. The stale-claim regression failed on the reviewed baseline because the append returned without throwing. The first two local reproduction attempts had fixture setup errors (future-dated seeded rows, then shared test series keys). Both were fixed in the probe. They supplied no repair-boundary evidence.

The first post-change packaged run accepted 50 initial observations and marked 150 LIVE work items `UNQUALIFIED_SOURCE`. The new complete candle identifiers exceeded the old input label length limit. Adjustment was scoped to dependency revision IDs up to the ledger's existing 200-character evidence bound. With the extended identifier, the next sealed run completed all 150 cuts.

The previously retained V1–V8 migrations, prior phase evidence, tested baseline source and broker-free traces remain intact. The PDF stayed local.


## Batched-trigger qualification feedback

The first V10 integration attempt isolated three additional issues while the technical and financial large-repair checks and compound pause already passed.

- The history scanner excluded an authorized synthetic reference edition with a null approval-expiry value, even though the existing reference policy allows such an edition under the fixture grant. V11 aligns both enqueue paths with that policy. The final test witnesses history with no active grant, restores the grant, and verifies the recovered result and successor.
- Connection termination surfaced through a Spring transaction exception that retained the original application exception. The probe now extracts SQLSTATE from that preserved exception and the causal chain. The final calculation transaction drill verified actual deadlock and disconnect recovery.
- A sealed valuation attempt accepted the full second batch and produced 49 of 50 expected issuer valuation outcomes, with one PRICE work item terminally unqualified. That run did not retain the underlying specific argument error. The reviewed PRICE path used a database timestamp even though reference eligibility also checks the host clock. It now uses the earlier bound and retries a not-yet-visible cadence boundary. A repair with a frozen database cut waits for the host reference clock to reach that cut. The final run produced all 50 valuations.
