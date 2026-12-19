"""Independent expected outputs for the deterministic SNT-05 workload."""
import json
from decimal import Decimal as D, localcontext
from pathlib import Path


def oracle(i, price, sector):
    dec = lambda v: D(v)
    net = lambda q: dec(-4 * (i + q + 1) if i % 5 == 0 else (i + q + 12) * 18)
    sales = lambda q: dec(2100 + i * 40 + q * 18)
    earnings = sum(net(q) for q in range(8, 12))
    old_earnings = sum(net(q) for q in range(4, 8))
    operating_cf = dec(600 + i * 8) * 4
    capex = dec(180 + i * 23) * 4
    cash_free = operating_cf - capex
    cap = dec(price) * (100 + i * 5)
    equity = dec(-600 if i % 11 == 0 else 4000 + i * 110 + 11 * 22)
    assets_begin = dec(8000 + i * 300 + 7 * 50)
    assets_end = dec(8000 + i * 300 + 11 * 50)
    past_equity = dec(-600 if i % 11 == 0 else 4000 + i * 110 + 7 * 22)
    ttm_sales = sum(sales(q) for q in range(8, 12))
    industrial = sector not in ('BANK', 'LENDER', 'ASSET_MANAGER', 'INSURANCE')
    debt = dec(1765 + i * 156)
    cash = dec(200 + i)
    net_debt = debt - cash - 20
    ev = cap + net_debt + 45 + i
    inventory, receivable, payable = map(dec, (200 + i * 7, 200 + i * 8, 140 + i * 4))
    current_assets, current_liabilities = map(dec, (1900 + i * 30, 650 + i * 2))
    ttm_cost = dec(1300 + i * 10) * 4
    inventory_days = 366 * inventory / ttm_cost
    receivable_days = 366 * receivable / ttm_sales
    payable_days = 366 * payable / (4 * (1500 + i * 10))
    quarterly_cash = dec(600 + i * 8)
    quarterly_fcf = quarterly_cash - (180 + i * 23)
    credit = sector in ('BANK', 'LENDER')
    results = {
        'market_cap': cap,
        'free_float_market_cap': cap * dec(40 + i % 25) / 100,
        'basic_eps': net(11) / (80 + i * 5),
        'pe': cap / earnings if earnings > 0 else None,
        'pb': cap / equity if equity > 0 else None,
        'ps': cap / ttm_sales,
        'earnings_yield': earnings / cap,
        'dividend_yield': D(8) / price,
        'enterprise_value': ev if industrial and i % 7 else None,
        'ev_sales': ev / ttm_sales if industrial and i % 7 else None,
        'ev_ebit': ev / (4 * (630 + i * 11)) if industrial and i % 7 else None,
        'ev_ebitda': ev / (4 * (750 + i * 15)) if industrial and i % 7 else None,
        'price_cfo': cap / operating_cf if i % 9 else None,
        'price_fcf': cap / cash_free if i % 9 and cash_free > 0 else None,
        'free_cash_flow_yield': cash_free / cap if i % 9 else None,
        'roa': 2 * earnings / (assets_begin + assets_end),
        'roe': 2 * earnings / (equity + past_equity) if equity > 0 else None,
        'net_profit_ttm_yoy': earnings / old_earnings - 1 if old_earnings > 0 else None,
        'operating_cash_flow_yield': operating_cf / cap if i % 9 else None,
        'peg_ttm_yoy': (cap / earnings) / (100 * (earnings / old_earnings - 1)) if earnings > old_earnings > 0 else None,
        'operating_revenue_qoq': sales(11) / sales(10) - 1,
        'operating_revenue_yoy': sales(11) / sales(7) - 1,
        'gross_margin': (sales(11) - (1300 + i * 10)) / sales(11) if industrial else None,
        'reported_gross_profit': None,
        'dividend_payout': dec(30) / net(11) if net(11) > 0 else None,
        'dividend_coverage': net(11) / dec(30) if net(11) > 0 else None,
        'book_value_per_share': equity / (100 + i * 5),
        'interest_bearing_debt': debt if industrial else None,
        'net_debt': net_debt if industrial else None,
        'working_capital': current_assets - current_liabilities if industrial else None,
        'operating_working_capital': inventory + receivable - payable if industrial else None,
        'current_ratio': current_assets / current_liabilities if industrial else None,
        'quick_ratio': (cash + 20 + receivable) / current_liabilities if industrial else None,
        'asset_turnover': 2 * ttm_sales / (assets_begin + assets_end) if industrial else None,
        'debt_assets': debt / assets_end if industrial else None,
        'debt_equity': debt / equity if industrial and equity > 0 else None,
        'net_debt_ebitda': net_debt / (4 * (750 + i * 15)) if industrial else None,
        'interest_cover': dec(630 + i * 11) / (150 + i * 2) if industrial else None,
        'inventory_turnover': ttm_cost / inventory if industrial else None,
        'inventory_days': inventory_days if industrial else None,
        'receivable_days': receivable_days if industrial else None,
        'payable_days': payable_days if industrial else None,
        'cash_conversion_cycle': inventory_days + receivable_days - payable_days if industrial else None,
        'free_cash_flow': quarterly_fcf if industrial else None,
        'cfo_margin': quarterly_cash / sales(11) if industrial else None,
        'fcf_margin': quarterly_fcf / sales(11) if industrial else None,
        'cash_conversion': operating_cf / earnings if industrial and i % 9 and earnings > 0 else None,
        'accrual_proxy': 2 * (earnings - operating_cf) / (assets_begin + assets_end) if industrial and i % 9 else None,
        'gnpa_ratio': dec(35) / (2900 + i * 40) if credit else None,
        'credit_deposit_ratio': dec(2900 + i * 40) / 100 if sector == 'BANK' else None,
        'seconds_since_qualified_disclosure': dec(7200),
        'selected_revised_fact_count': dec(0),
        'casa_ratio': D('0.3') if sector == 'BANK' else None,
        'net_interest_income': dec(250 + i * 6) if sector in ('BANK', 'LENDER') else None,
        'new_business_margin': dec(45 + i) / (200 + i) if sector == 'INSURANCE' else None,
        'book_to_bill': dec(550 + i) / 370 if sector == 'INFRASTRUCTURE' else None,
        'rd_intensity': dec(300 + i) / sales(11) if sector == 'PHARMA' else None,
    }
    return results


def main():
    target = Path('target')
    actual = json.loads((target / 'snt05-vectors.json').read_text(encoding='utf-8'), parse_float=D)
    tol = D('1e-12')
    hits = withheld = 0
    largest_absolute = largest_relative = D(0)
    checked = set()
    with localcontext() as ctx:
        ctx.prec = 60
        for row in actual:
            for key, expected in oracle(row['issuer'], row['price'], row['sector']).items():
                checked.add(key)
                got = row['values'].get(key)
                if expected is None:
                    assert got is None, (row['issuer'], key, got)
                    withheld += 1
                    continue
                assert got is not None, (row['issuer'], key, expected)
                delta = abs(D(got) - expected)
                assert delta <= tol, (row['issuer'], key, got, expected, delta)
                largest_absolute = max(largest_absolute, delta)
                if abs(expected) >= tol:
                    largest_relative = max(largest_relative, delta / abs(expected))
                hits += 1
    report = {'decimalPrecision': 60, 'absoluteTolerance': str(tol), 'nearZeroUsesAbsoluteTolerance': True,
              'numericComparisons': hits, 'withholdingComparisons': withheld, 'metricNames': sorted(checked),
              'maximumAbsoluteError': str(largest_absolute), 'maximumRelativeErrorOutsideNearZero': str(largest_relative)}
    (target / 'snt05-oracle.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8', newline='\n')
    print(json.dumps(report))


if __name__ == '__main__':
    main()
