# Valuation mathematics

`ValuationMath.capital` accepts a positive, fresh, raw price for the matching qualified listing and issuer with durable market evidence. `ValuationMath.shares` uses the latest known effective ordinary count. A confirmed and effective pure split or reverse split applies new shares divided by old shares. A bonus issue applies (old plus bonus) divided by old. Revised terms must be known before the applicable cutoff. Complex or otherwise unqualified actions invalidate use of the earlier count. A qualifying later count can provide a new anchor. The one-class fixture policy needs explicit source proof before use on multishare-class issuers.

| Family | Definition |
| --- | --- |
| Market cap | Own price × effective ordinary shares. Free-float cap multiplies by the supplied qualified factor in [0,1]. These values carry no official index-weight authority. |
| Equity multiples | Positive cap divided by compatible positive consolidated TTM earnings, sales, CFO or FCF or effective common book equity as appropriate. |
| Enterprise value | Cap plus short debt, long debt, leases, preferred claims and NCI less unrestricted cash and eligible liquid nonoperating investments. Each required component must be present, including explicit reported zeros. Positive EV and denominator required for EV ratios. |
| Yields | Signed qualifying earnings, cash flow or free cash flow over positive cap. Ordinary TTM cash DPS over matched price uses a distinct share and action check. |
| PEG | Positive trailing P/E divided by positive comparable TTM earnings growth in percentage units. |
| Historical and relative | Historical valuation percentile requires an entitled comparable as-of series. Sector-relative valuation requires qualified matched peers. Current dispositions are UNSUPPORTED and NO_PEERS. |

Price/period basis, ticker or security succession and alternate listing evidence are not interchangeable. Analytical outputs are structured context for later research. [Implementation](../../src/main/java/com/zerored/sentinel/financial/ValuationMath.java)
