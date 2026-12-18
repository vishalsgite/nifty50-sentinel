# Corporate-action policy SNT03-PIT-1

Source OHLCV values remain immutable until retention expiry. Separate projection and return values carry source revision, action edition, individual action ID/revision and effective instant, evidence reference and policy version. Take the latest visible revision of each action, require publication/announcement strictly before the cutoff, and apply effects through an explicit anchor at or before that cut. Withdrawn revisions do not apply. A consequential action with unresolved timing or effectiveness withholds its projection.

| Case | Calculation and qualification |
| --- | --- |
| Split and reverse split | Let `q = post / pre` for the same share holding. For a candle before the effective boundary, multiply each price by `1/q` and volume by `q`. A reverse split has `q < 1`. |
| Bonus | For `b` additional shares per `s` old shares, `q = (s+b)/s`. Apply the same reciprocal price and direct volume factor. Multiply ratios across applicable actions. Divide once at DECIMAL128 precision on the reported projection. Fractional adjusted volume is a basis-normalized quantity. |
| Cash dividend | Source and split-adjusted prices stay on their respective bases. For an adjacent daily pair sharing a verified share basis and INR cash terms, the gross cash-inclusive holding-period return is `(P_next + D) / P_previous - 1`. Split-only returns compare prices expressed on the end basis. Dividend timing is the evidenced ex/effective boundary. Taxes, fees and multi-period reinvestment are outside this calculation. Joint cash and capital events with unqualified ordering/basis are withheld. |
| Rights, merger, demerger, buyback, security replacement and restructuring | Preserve facts and exact revision and withhold affected adjusted output by action kind. Consideration, subscription terms, eligibility, price bases, successor links and official allocation economics are needed before extension. |
| Symbol and membership or weights | Explicit symbol/index/float-only revisions do not change share price basis. Canonical identity and weights stay independently evidenced. |
| Already adjusted or unknown source basis | Return source-only scope and withhold local adjustment. Avoid double application and assigning retrospectively adjusted values to a causal feature series. |
| Boundary inside candle | An action strictly inside the aggregate's covered period withholds that adjusted aggregate. A candle beginning on the effective boundary may already be expressed on the new share basis. |

Independent fixture examples cover 4-for-1 split, 1-for-2 bonus, and 1-for-3 reverse split together. The resulting two post shares per old share map price 120 to 60 and volume 70 to 140. A separate 100 to 98 close relationship with an INR 5 dividend yields 3% without changing either close. [NSE corporate-action examples](https://nsearchives.nseindia.com/web/sites/default/files/inline-files/Corporate_Action_Dividends_Bonus_splits_etc.pdf)
