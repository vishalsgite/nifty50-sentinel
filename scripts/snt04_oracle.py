"""Independent Decimal reference for SNT-04. No market or network input."""
from decimal import Decimal as D, localcontext
from pathlib import Path
import json


def series(case, n):
    if case == 'flat':
        c = D(100)
    elif case == 'up':
        c = D(17) + D(n) / 11
    elif case == 'down':
        c = D(600) - D(n) / 13
    elif case.startswith('zig'):
        c = D(99) + D(n % 2) / 3 + D(n % 23) / 173
    else:
        c = D(180) + D((n * n * 37 + n * 11) % 1999) / 137
    o = c - D(n % 4) / 103
    h = max(o, c) + D(n % 7) / 53
    l = min(o, c) - D(n % 6) / 59
    if case == 'flat':
        return c, c, c, c
    return o, h, l, c


def mean(v):
    return sum(v, D(0)) / len(v)


def moment(v, sample):
    center = mean(v)
    return sum((x - center) ** 2 for x in v) / (len(v) - sample)


def smooth(xs, span, alpha):
    # Expand the exact recursive weights to obtain an independent Decimal dot product.
    seed = mean(xs[:span])
    tail = xs[span:]
    if not tail:
        return seed
    weights = 1 - alpha
    return seed * weights ** len(tail) + sum(x * alpha * weights ** i for i, x in enumerate(reversed(tail)))


def ohlc(case, length):
    bars = [series(case, i) for i in range(length)]
    opens, highs, lows, closes = map(list, zip(*bars))
    returns = [(a / b).ln() for a, b in zip(closes[1:], closes)]
    change = [a - b for a, b in zip(closes[1:], closes)]
    overnight = [(o / p).ln() for o, p in zip(opens[1:], closes)]
    intra = [(c / o).ln() for c, o in zip(closes, opens)]
    gain = [max(0, x) for x in change]
    lost = [-min(0, x) for x in change]
    w_gain, w_loss = smooth(gain,14,D(1)/14), smooth(lost,14,D(1)/14)
    plus, minus, tr = [], [], []
    pk, gk, rs = [], [], []
    for i, (o, h, l, c) in enumerate(bars):
        hl, hc, lc = (h / l).ln(), (h / c).ln(), (l / c).ln()
        pk.append(hl ** 2 / (4 * D(2).ln()))
        gk.append(hl ** 2 / 2 - (2 * D(2).ln() - 1) * intra[i] ** 2)
        rs.append((h / o).ln() * hc + (l / o).ln() * lc)
        if i:
            tr.append(max(h - l, abs(h - closes[i-1]), abs(l - closes[i-1])))
            u, d = h - highs[i-1], lows[i-1] - l
            plus.append(u if u > d and u > 0 else D(0))
            minus.append(d if d > u and d > 0 else D(0))
    def direction(i):
        t = smooth(tr[:i],14,D(1)/14)
        if not t:
            return D(0), D(0), D(0)
        p, m = (100*smooth(values[:i],14,D(1)/14)/t for values in (plus,minus))
        return p,m, 100*abs(p-m)/(p+m) if p+m else D(0)
    dirs = [direction(i) for i in range(14,len(tr)+1)]
    p,m,dx = dirs[-1]
    macds = [smooth(closes[:i],12,D(2)/13)-smooth(closes[:i],26,D(2)/27) for i in range(26,length+1)]
    signal = smooth(macds,9,D(1)/5)
    sd = moment(closes[-20:],0).sqrt()
    avg = mean(closes[-20:])
    k = D('.34')/(D('1.34')+D(21)/19)
    yz = moment(overnight[-20:],1)+k*moment(intra[-20:],1)+(1-k)*mean(rs[-20:])
    last = closes[-1]
    result = {
        'simple_return/':last/closes[-2]-1,'log_return/':returns[-1],'price_change/':change[-1],
        'percent_change/':100*(last/closes[-2]-1),'rsi/14':100*w_gain/(w_gain+w_loss) if w_gain+w_loss else 50,
        'true_range/':tr[-1],'atr/14':smooth(tr,14,D(1)/14),'atr_normalized/14':smooth(tr,14,D(1)/14)/last,
        'plus_dm/':plus[-1],'minus_dm/':minus[-1],'plus_di/14':p,'minus_di/14':m,'dx/14':dx,
        'adx/14':smooth([row[2] for row in dirs],14,D(1)/14),
        'macd/26':macds[-1],'macd_signal/9':signal,'macd_histogram/9':macds[-1]-signal,
        'macd_normalized/26':macds[-1]/last,'macd_histogram_normalized/9':(macds[-1]-signal)/last,
        'rolling_mean/20':avg,'price_pop_variance/20':moment(closes[-20:],0),
        'price_sample_variance/20':moment(closes[-20:],1),'price_sd/20':sd,
        'bollinger_upper/20':avg+2*sd,'bollinger_lower/20':avg-2*sd,'bollinger_width/20':4*sd/avg,
        'sample_return_volatility/20':moment(returns[-20:],1).sqrt(),
        'prior_low/20':min(lows[-21:-1]),'prior_high/20':max(highs[-21:-1]),
        'distance_prior_low/20':last/min(lows[-21:-1])-1,'distance_prior_high/20':last/max(highs[-21:-1])-1,
        'previous_high/':highs[-2],'previous_low/':lows[-2],'previous_close/':closes[-2],
        'opening_gap/':opens[-1]/closes[-2]-1,'open_return/':last/opens[-1]-1,
        'prior_close_return/':last/closes[-2]-1,'range/':highs[-1]-lows[-1],
        'normalized_range/':(highs[-1]-lows[-1])/last,
        'price_z_score/20':(last-avg)/sd if sd else None,
        'range_position/':(last-lows[-1])/(highs[-1]-lows[-1]) if highs[-1]>lows[-1] else None,
        'yang_zhang_variance/20':yz,'yang_zhang_volatility/20':yz.sqrt(),
    }
    for n in (5,10,20,30,60):
        sample = moment(returns[-n:],1)
        result[f'sample_return_variance/{n}'] = sample
        result[f'population_return_variance/{n}'] = moment(returns[-n:],0)
        result[f'sample_return_volatility/{n}'] = sample.sqrt()
        over = moment(overnight[-n:],1)
        day = moment(intra[-n:],1)
        weight = D('.34')/(D('1.34')+D(n+1)/D(n-1))
        combined = over + weight*day + (1-weight)*mean(rs[-n:])
        result[f'overnight_return_variance/{n}'] = over
        result[f'open_close_return_variance/{n}'] = day
        result[f'yang_zhang_variance/{n}'] = combined
        result[f'yang_zhang_volatility/{n}'] = combined.sqrt()
        for label, terms in [('parkinson',pk),('garman_klass',gk),('rogers_satchell',rs)]:
            variance = mean(terms[-n:])
            result[f'{label}_variance/{n}'] = variance
            result[f'{label}_volatility/{n}'] = variance.sqrt()
    for n in (5,10,20,30,60):
        daily_keys = {'close': 'sample_return_variance', 'parkinson': 'parkinson_variance',
                      'garman_klass': 'garman_klass_variance', 'rogers_satchell': 'rogers_satchell_variance',
                      'yang_zhang': 'yang_zhang_variance'}
        for label, key in daily_keys.items():
            var = result[f'{key}/{n}'] * D(249)
            result[f'annual_{label}_variance/{n}'] = var
            result[f'annual_{label}_volatility/{n}'] = var.sqrt()
    for n in (5,20,60):
        s=mean(closes[-n:]); e=smooth(closes,n,D(2)/(n+1))
        comp=last/closes[-1-n]-1
        result.update({f'sma/{n}':s,f'sma_distance/{n}':last/s-1,f'ema/{n}':e,f'ema_distance/{n}':last/e-1,
                       f'momentum/{n}':comp,f'cumulative_return/{n}':comp})
    return {'case':case,'length':length,'bars':[[str(x) for x in row] for row in bars],
            'expected':{key: str(value) if value is not None else None for key,value in result.items()}}


with localcontext() as ctx:
    ctx.prec = 48
    fixtures = [ohlc(['flat','up','down','zig','varied'][i%5],75+i%31) for i in range(105)]
def intraday(case, minutes):
    # Each fixture is a regular 375-minute session and uses completed, non-overlapping cuts.
    bars = [series(case, i) for i in range(375 // minutes)]
    opening = bars[:15 // minutes]
    opens, highs, lows, closes = map(list, zip(*bars))
    volumes = [D(100 + i % 13) for i in range(len(bars))]
    changes = [(right / left).ln() for left, right in zip(closes, closes[1:])]
    period = changes[-20:]
    rv = sum(x*x for x in period)
    first_return = (closes[0]/opens[0]).ln()
    session_rv = sum(x*x for x in [first_return,*changes])
    high, low, close = max(highs), min(lows), closes[-1]
    median_price_proxy = sum((h+l+c)*v for (_,h,l,c),v in zip(bars,volumes))/(3*sum(volumes))
    opening_high = max(bar[1] for bar in opening)
    opening_low = min(bar[2] for bar in opening)
    metrics = {
        'opening_high/15': opening_high, 'opening_low/15': opening_low,
        'opening_break_up/15': close/opening_high-1, 'opening_break_down/15': close/opening_low-1,
        'open_return/': close/opens[0]-1, 'range/': high-low,
        'normalized_range/': (high-low)/close, 'range_position/': (close-low)/(high-low) if high!=low else None,
        'realized_variance/20': rv, 'realized_volatility/20': rv.sqrt(),
        'session_realized_variance/': session_rv, 'session_realized_volatility/': session_rv.sqrt(),
        'annual_session_realized_variance/': session_rv*D(249),
        'annual_session_realized_volatility/': (session_rv*D(249)).sqrt(),
        'sample_return_variance/20': moment(period,1), 'population_return_variance/20': moment(period,0),
        'sample_return_volatility/20': moment(period,1).sqrt(),
        'price_pop_variance/20': moment(closes[-20:],0), 'price_sample_variance/20': moment(closes[-20:],1),
        'sma/20': mean(closes[-20:]), 'ema/20': smooth(closes,20,D(2)/21),
        'candle_average_proxy/': median_price_proxy, 'candle_average_distance/': close/median_price_proxy-1,
        'interval_volume/': volumes[-1], 'session_volume/': sum(volumes),
        'turnover_proxy/': close*volumes[-1], 'float_participation/': volumes[-1]/D('1000000'),
    }
    return {'case':case,'minutes':minutes,'bars':[[str(x) for x in row] for row in bars],
            'expected':{key: str(value) if value is not None else None for key,value in metrics.items()}}


with localcontext() as ctx:
    ctx.prec = 48
    intraday_fixtures = [intraday(case,minutes) for minutes in (1,5,15) for case in ('flat','up','zig','varied')]
Path('target').mkdir(exist_ok=True)
Path('target/snt04-decimal.json').write_text(json.dumps(fixtures,separators=(',',':')),encoding='utf-8')
Path('target/snt04-intraday-decimal.json').write_text(json.dumps(intraday_fixtures,separators=(',',':')),encoding='utf-8')


with localcontext() as ctx:
    ctx.prec = 48
    closes = [D(100 + (3*i) % 11 + i) for i in range(1,31)]
    variances = {}
    for grid in (1,5,15):
        anchors = [D(100)] + closes[grid-1::grid]
        variances[grid] = sum((right/left).ln()**2 for left,right in zip(anchors,anchors[1:]))
    expected = {f'{a}m_{b}m': str(variances[a]/variances[b]) for a,b in ((1,5),(1,15),(5,15))}
    Path('target/snt04-ratio-decimal.json').write_text(json.dumps(expected),encoding='utf-8')
