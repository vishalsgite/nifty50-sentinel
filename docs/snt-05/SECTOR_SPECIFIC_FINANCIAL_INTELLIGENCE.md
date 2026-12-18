# Sector-specific financial intelligence

`SectorMath.applicable` conditions facts and `derive` conditions ratios on the versioned sector profile. Configuration resolves sectors from the effective synthetic SNT-01 taxonomy edition. Asset manager, insurer, lender and bank classifications remain distinct.

| Profiles | Supported fixture outputs and limits |
| --- | --- |
| Banks, lenders | Reported credit and regulatory metrics, NII, selected NIM, GNPA, NNPA, provision coverage, annual credit cost, CET1, capital adequacy, HQLA ratio, cost/income, loan growth, reported spread and matched ALM gap. CASA and loan/deposit denote banks only. Independent mapping of funding liability definitions and disclosure scope remains open. |
| Insurance, asset management | Premium measures, APE, VNB, embedded value, persistency, solvency, claims and combined ratios, AUM, cash flows and applicable fee growth. Genuine product-specific denominators, matching definition versions and rights are external gates. |
| Technology, services | Qualified reported constant-currency growth, bookings, offshore mix, geographic sales and staff/operating measures. Foreign currency sales mix is an exposure proxy. |
| Energy, materials, manufacturing, automotive, consumer | Reported units, realization and applicable production/processing metrics. Matched utilization, load and unit-growth formulas. Product-mix reconciliation and additional derived net realization are open. |
| Industrial and infrastructure | Order book, order inflow, execution revenue and book-to-bill. `CONTRACTED_BOOKINGS` and `COLLECTED_CASH` retain their own source units and never become recognized revenue by inference. |
| Pharma and telecom | Research spend and intensity, matched bed occupancy, disclosed churn and compatible ARPU approximation using covered months. |

Section C requirements with only reported or partial support appear in [financial catalogue](FINANCIAL_PARAMETER_CATALOGUE.md). Real mappings for each issuer and sector require qualified source samples.
