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
    ev = cap + dec(1500 + i * 150 + 250 + i * 6 + 15 + 45 + i - 200 - i - 20)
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
        'operating_revenue_qoq': sales(11) / sales(10) - 1,
        'operating_revenue_yoy': sales(11) / sales(7) - 1,
        'gross_margin': (sales(11) - (1300 + i * 10)) / sales(11) if industrial else None,
        'reported_gross_profit': None,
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
