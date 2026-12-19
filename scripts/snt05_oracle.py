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
    weighted = 80 + 5*i
    q_ebit = dec(630 + i*11)
    q_ebitda = dec(750 + i*15)
    q_operating = dec(800 + i*11)
    old_ttm_sales = sum(sales(q) for q in range(4,8))
    profit_before_tax = net(11)+70
    profit_growing = net(10)>0 and net(9)>0
    results.update({
        'gross_profit_qualified': sales(11)-(1300+10*i) if industrial else None,
        'ebitda_qualified': q_ebitda if industrial else None,
        'operating_margin': q_operating/sales(11) if industrial else None,
        'ebit_margin': q_ebit/sales(11) if industrial else None,
        'ebitda_margin': q_ebitda/sales(11) if industrial else None,
        'net_margin': net(11)/sales(11) if industrial else None,
        'effective_tax_rate': 70/profit_before_tax if profit_before_tax>0 else None,
        'capital_employed': assets_end-current_liabilities if industrial else None,
        'roce': 8*q_ebit/(assets_begin+assets_end-2*current_liabilities) if industrial else None,
        'working_capital_efficiency': ttm_sales/(inventory+receivable-payable) if industrial else None,
        'capex_intensity': dec(180+23*i)/sales(11) if industrial else None,
        'revenue_per_share': sales(11)/weighted if industrial else None,
        'cfo_per_share': quarterly_cash/weighted if industrial else None,
        'fcf_per_share': quarterly_fcf/weighted if industrial else None,
        'operating_profit_margin_change_pp': 100*q_operating*(1/sales(11)-1/sales(7)) if industrial else None,
        'net_profit_margin_change_pp': 100*(net(11)/sales(11)-net(7)/sales(7)) if industrial else None,
        'operating_revenue_qoq_amount': sales(11)-sales(10),
        'operating_revenue_acceleration': sales(11)/sales(10)-sales(10)/sales(9),
        'operating_revenue_ttm_yoy': ttm_sales/old_ttm_sales-1,
        'net_profit_qoq': net(11)/net(10)-1 if net(10)>0 else None,
        'net_profit_yoy': net(11)/net(7)-1 if net(7)>0 else None,
        'net_profit_qoq_amount': net(11)-net(10),
        'net_profit_acceleration': net(11)/net(10)-net(10)/net(9) if profit_growing else None,
        'operating_profit_qoq': D(0), 'operating_profit_yoy': D(0),
        'operating_profit_qoq_amount': D(0), 'operating_profit_acceleration': D(0),
        'ebitda_qoq': D(0) if industrial else None, 'ebitda_yoy': D(0) if industrial else None,
        'ebitda_qoq_amount': D(0) if industrial else None, 'ebitda_acceleration': D(0) if industrial else None,
        'cfo_qoq': D(0) if i%9 else None, 'cfo_yoy': D(0),
        'cfo_qoq_amount': D(0) if i%9 else None, 'cfo_acceleration': D(0) if i%9 else None,
        'advances_yoy': D(0) if credit else None,
        'deposit_yoy': D(0) if sector=='BANK' else None,
        'fee_income_yoy': D(0) if sector=='ASSET_MANAGER' else None,
        'reported_sales_volume_yoy': D(12)/(121+4*i) if sector in SALES_SECTORS else None,
    })
    # Current discrete quarter, with separate reported and derived definitions.
    reported = {
        'operating_revenue': sales(11), 'net_profit': net(11), 'ordinary_parent_earnings': net(11),
        'operating_profit': 800+11*i, 'ebit': 630+11*i, 'ebitda': 750+15*i, 'cost_of_sales': 1300+10*i,
        'tax_expense': 70, 'profit_before_tax': net(11)+70, 'assets': assets_end, 'equity': equity,
        'parent_common_equity': equity, 'liabilities': assets_end-equity, 'current_assets': current_assets,
        'current_liabilities': current_liabilities, 'inventory': inventory, 'receivables': receivable,
        'payables': payable, 'purchases': 1500+10*i, 'interest_expense': 150+2*i, 'cfo': quarterly_cash,
        'gross_capex': 180+23*i, 'basic_weighted_shares': 80+5*i, 'outstanding_shares': 100+5*i,
        'long_debt': 1500+150*i, 'short_debt': 250+6*i, 'lease_debt': 15, 'preferred_claims': 0,
        'noncontrolling_equity': None if i%7==0 else 45+i, 'liquid_nonoperating_investments': 20,
        'unrestricted_cash': cash, 'free_float': D(40+i%25)/100,
        'ordinary_dividend_per_share': 2, 'common_dividends': 30,
        'interest_income': 350+10*i if credit else None, 'bank_interest_expense': 100+4*i if credit else None,
        'gross_npa': 35 if credit else None, 'gross_advances': 2900+40*i if credit else None,
        'casa_deposits': 30 if sector=='BANK' else None, 'total_deposits': 100 if sector=='BANK' else None,
        'ape': 200+i if sector=='INSURANCE' else None, 'vnb': 45+i if sector=='INSURANCE' else None,
        'solvency': D('1.85') if sector=='INSURANCE' else None, 'aum': 10000+200*i if sector=='ASSET_MANAGER' else None,
        'fee_income': 100+4*i if sector=='ASSET_MANAGER' else None,
        'constant_currency_revenue_growth': D(10+i%20)/100 if sector=='TECHNOLOGY' else None,
        'attrition': D('0.09') if sector=='TECHNOLOGY' else None,
        'sales_units': 133+4*i if sector in SALES_SECTORS else None,
        'order_inflow': 550+i if sector=='INFRASTRUCTURE' else None,
        'execution_revenue': 370 if sector=='INFRASTRUCTURE' else None,
        'rd_expenditure': 300+i if sector=='PHARMA' else None,
        'service_revenue': 340+6*i if sector=='TELECOM' else None,
        'average_subscribers': 120+6*i if sector=='TELECOM' else None,
    }
    if not industrial:
        for key in INDUSTRIAL_REPORTED:
            reported[key] = None
    results.update({f'reported_{key}':value for key,value in reported.items()})
    return results


SALES_SECTORS = {'ENERGY', 'MATERIALS', 'AUTOMOTIVE', 'CONSUMER'}
INDUSTRIAL_REPORTED = {'ebit', 'ebitda', 'cost_of_sales', 'inventory', 'purchases', 'lease_debt'}
REPORTED_BY_SECTOR = {
    **dict.fromkeys(('interest_income', 'bank_interest_expense', 'gross_npa', 'gross_advances'), {'BANK','LENDER'}),
    **dict.fromkeys(('casa_deposits', 'total_deposits'), {'BANK'}),
    **dict.fromkeys(('ape', 'vnb', 'solvency'), {'INSURANCE'}),
    **dict.fromkeys(('aum', 'fee_income'), {'ASSET_MANAGER'}),
    **dict.fromkeys(('constant_currency_revenue_growth', 'attrition'), {'TECHNOLOGY'}),
    'sales_units': SALES_SECTORS,
    **dict.fromkeys(('order_inflow', 'execution_revenue'), {'INFRASTRUCTURE'}),
    'rd_expenditure': {'PHARMA'},
    **dict.fromkeys(('service_revenue', 'average_subscribers'), {'TELECOM'}),
}

MONETARY = {
    'market_cap', 'free_float_market_cap', 'enterprise_value', 'interest_bearing_debt', 'net_debt',
    'working_capital', 'operating_working_capital', 'free_cash_flow', 'net_interest_income', 'reported_gross_profit',
    'gross_profit_qualified', 'ebitda_qualified', 'capital_employed',
    'operating_revenue_qoq_amount', 'net_profit_qoq_amount', 'operating_profit_qoq_amount', 'ebitda_qoq_amount', 'cfo_qoq_amount',

}
FRACTIONS = {
    'earnings_yield', 'dividend_yield', 'operating_cash_flow_yield', 'free_cash_flow_yield',
    'operating_revenue_yoy', 'operating_revenue_qoq', 'net_profit_ttm_yoy',
    'operating_revenue_acceleration', 'operating_revenue_ttm_yoy', 'net_profit_qoq', 'net_profit_yoy',
    'net_profit_acceleration', 'operating_profit_qoq', 'operating_profit_yoy', 'operating_profit_acceleration',
    'ebitda_qoq', 'ebitda_yoy', 'ebitda_acceleration', 'cfo_qoq', 'cfo_yoy', 'cfo_acceleration',
    'advances_yoy', 'deposit_yoy', 'fee_income_yoy', 'reported_sales_volume_yoy',

}
INDUSTRIAL = {
    'enterprise_value', 'ev_sales', 'ev_ebit', 'ev_ebitda', 'gross_margin', 'reported_gross_profit',
    'interest_bearing_debt', 'net_debt', 'working_capital', 'operating_working_capital',
    'current_ratio', 'quick_ratio', 'asset_turnover', 'debt_assets', 'debt_equity', 'net_debt_ebitda',
    'interest_cover', 'inventory_turnover', 'inventory_days', 'receivable_days', 'payable_days',
    'cash_conversion_cycle', 'free_cash_flow', 'cfo_margin', 'fcf_margin', 'cash_conversion', 'accrual_proxy',
    'gross_profit_qualified', 'ebitda_qualified', 'operating_margin', 'ebit_margin', 'ebitda_margin', 'net_margin',
    'capital_employed', 'roce', 'working_capital_efficiency', 'capex_intensity', 'revenue_per_share',
    'cfo_per_share', 'fcf_per_share', 'operating_profit_margin_change_pp', 'net_profit_margin_change_pp',
    'ebitda_qoq', 'ebitda_yoy', 'ebitda_qoq_amount', 'ebitda_acceleration',

}
SECTOR = {
    'casa_ratio': {'BANK'}, 'credit_deposit_ratio': {'BANK'}, 'gnpa_ratio': {'BANK', 'LENDER'},
    'net_interest_income': {'BANK', 'LENDER'}, 'new_business_margin': {'INSURANCE'},
    'book_to_bill': {'INFRASTRUCTURE'}, 'rd_intensity': {'PHARMA'},
    'advances_yoy': {'BANK','LENDER'}, 'deposit_yoy': {'BANK'}, 'fee_income_yoy': {'ASSET_MANAGER'},
    'reported_sales_volume_yoy': SALES_SECTORS,

}


def unit(key):
    if key.startswith('reported_') and key!='reported_sales_volume_yoy':
        code=key.removeprefix('reported_')
        if code in {'free_float','solvency','constant_currency_revenue_growth','attrition'}:
            return 'fraction'
        if code in {'basic_weighted_shares','outstanding_shares'}:
            return 'shares'
        if code in {'sales_units','average_subscribers'}:
            return 'declared-unit'
        if code=='ordinary_dividend_per_share':
            return 'INR/share'
        return 'INR'
    if key in MONETARY:
        return 'INR'
    if key in FRACTIONS:
        return 'fraction'
    if key in {'basic_eps', 'book_value_per_share','revenue_per_share','cfo_per_share','fcf_per_share'}:
        return 'INR/share'
    if key in {'inventory_days', 'receivable_days', 'payable_days', 'cash_conversion_cycle'}:
        return 'days'
    if key in {'operating_profit_margin_change_pp','net_profit_margin_change_pp'}:
        return 'percentage-points'
    if key == 'seconds_since_qualified_disclosure':
        return 'seconds'
    if key == 'selected_revised_fact_count':
        return 'facts'
    return 'ratio'


def withholding(key, i, sector):
    code=key.removeprefix('reported_')
    if (key in INDUSTRIAL or code in INDUSTRIAL_REPORTED) and sector in {'BANK', 'LENDER', 'ASSET_MANAGER', 'INSURANCE'}:
        return 'NOT_APPLICABLE'
    if (key in SECTOR and sector not in SECTOR[key]) or (key.startswith('reported_')
            and code in REPORTED_BY_SECTOR and sector not in REPORTED_BY_SECTOR[code]):
        return 'NOT_APPLICABLE'
    if key=='cfo_qoq' and i%9==0:
        return 'INCOMPATIBLE_BASIS'
    if key=='effective_tax_rate' and i%5==0:
        return 'INVALID_DENOMINATOR'
    if key in {'pe', 'net_profit_ttm_yoy', 'dividend_payout', 'peg_ttm_yoy', 'net_profit_qoq', 'net_profit_yoy'} and i % 5 == 0:
        if key == 'peg_ttm_yoy':
            return 'MISSING_INPUT'
        return 'INVALID_DENOMINATOR'
    if key in {'pb', 'debt_equity'} and i % 11 == 0:
        return 'INVALID_DENOMINATOR'
    if key == 'price_fcf' and i % 9 and 420 - i * 15 <= 0:
        return 'INVALID_DENOMINATOR'
    if key == 'cash_conversion' and i % 5 == 0:
        return 'INVALID_DENOMINATOR'
    return 'MISSING_INPUT'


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
            assert row['factIds'] and len(set(row['factIds'])) == len(row['factIds']), row['issuer']
            assert row['priceRevision'] == 'synthetic-observation', row['issuer']
            for key, expected in oracle(row['issuer'], row['price'], row['sector']).items():
                checked.add(key)
                got = row['values'].get(key)
                contract = row['contracts'].get(key)
                assert contract is not None, (row['issuer'], key, 'missing definition')
                assert contract['key'] == key and contract['version'] == 'SNT05-1', (row['issuer'], key, contract)
                assert contract['unit'] == unit(key), (row['issuer'], key, contract, unit(key))
                if expected is None:
                    assert got is None, (row['issuer'], key, got)
                    want = withholding(key, row['issuer'], row['sector'])
                    assert contract['reason'] == want, (row['issuer'], key, contract['reason'], want)
                    withheld += 1
                    continue
                assert got is not None and contract['reason'] == 'NUMERIC', (row['issuer'], key, expected, contract)
                delta = abs(D(got) - expected)
                assert delta <= tol, (row['issuer'], key, got, expected, delta)
                largest_absolute = max(largest_absolute, delta)
                if abs(expected) >= tol:
                    largest_relative = max(largest_relative, delta / abs(expected))
                hits += 1
    report = {'decimalPrecision': 60, 'absoluteTolerance': str(tol), 'nearZeroUsesAbsoluteTolerance': True,
              'numericComparisons': hits, 'withholdingComparisons': withheld, 'metricNames': sorted(checked), 'metadataComparisons': hits + withheld,
              'maximumAbsoluteError': str(largest_absolute), 'maximumRelativeErrorOutsideNearZero': str(largest_relative)}
    (target / 'snt05-oracle.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8', newline='\n')
    print(json.dumps(report))


if __name__ == '__main__':
    main()
