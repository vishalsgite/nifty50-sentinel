# Input and eligibility contract

Use the historically effective canonical listing and security together with a known and valid reference edition. Each bar carries its source, price basis, source revision, reference edition, calendar identity, interval and market and availability boundaries. Require the source bar end at or before market cut and durable availability strictly before knowledge cut. A later outage, source revision, closure or different source basis cannot backfill an earlier cut.

The default-disabled fixture HTTP path has a bounded SNT-03 history projection and a separate durable SNT-02 observation read. A retrospectively loaded bar is labelled as retrospective fixture data. Snapshot-only fields have no historical OHLCV fallback. Missing latest expected bars withhold the cut. corporate-action dates in the chosen synthetic edition break the relevant calculation prefix. Unknown genuine actions and live provenance remain rollout gates.
