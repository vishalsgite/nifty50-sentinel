"""Release-pinned schemas. No column discovery from evaluation rows."""
from .basket import GRIDS, DIST, NAME
from .clock import PROFILES, D

# Predeclare a compact candidate set. Keep the remaining definitions searchable.
TECH = ("price_change simple_return percent_change log_return opening_gap previous_high previous_low "
        "previous_close prior_close_return open_return range normalized_range range_position "
        "sma_distance/20 ema_distance/20 momentum/5 rsi/14 macd_normalized/26 macd_histogram_normalized/9 "
        "adx/14 atr_normalized/14 price_z_score/20 realized_variance/20 realized_volatility/20 "
        "session_realized_variance interval_volume interval_rvol/20 rvol/20 "
        "session_variance_ratio_1m_5m session_variance_ratio_1m_15m session_variance_ratio_5m_15m").split()
FIN = "basic_eps net_margin current_ratio earnings_yield earnings_surprise".split()


def catalogue(template, definitions):
    data = {}

    def add(key, scope, formula, unit, window, family="MARKET_ONLY", role="input", version="SNT07-1.1"):
        data[key] = dict(scope=scope, definition=formula, unit=unit, window=window,
                         family=family, role=role, sourceVersion=version)

    tech = {d["key"]: d for d in template["definitions"]}
    for frame in GRIDS.values():
        for name in TECH:
            if name.startswith("session_variance_ratio") and frame != "1m":
                continue  # one synchronized comparison, never three copies
            k, _, n = name.partition("/")
            d = tech[k]
            add(frame+"."+name, "company", d["formula"], d["unit"], frame+"/"+(n or "source"),
                version=d["version"])
    for k, d in tech.items():
        if k not in {x.split("/")[0] for x in TECH}:
            add("technical."+k, "company", d["formula"], d["unit"], "Java configured",
                role="registry", version=d["version"])
    for k, d in definitions.items():
        add("financial."+k, "company", d["formula"], d["unit"], "as filed / Java period",
            "FINANCIAL", "input" if k in FIN else "registry", d["version"])
    for prefix, metrics in (("name", NAME), ("sector", DIST), ("basket", DIST)):
        for k, unit in metrics.items():
            add(prefix+"."+k, prefix, "BasketMath."+prefix+"."+k, unit, "1m")
    for k, unit, formula in [
        ("basket.index", "points", "observedEnd"), ("basket.residual", "points", "intervalResidual"),
        ("basket.levelError", "points", "levelErrorEnd"), ("basket.skew", "ms", "endSkewMillis"),
        ("basket.age", "s", "decision minus market"), ("basket.closingMinuteVolume", "shares", "basket.volume"),
        ("name.loo", "fraction", "simple less equal mean of other sector members"),
        ("name.originalWeight", "fraction", "input.weight")]:
        add(k, k.split(".")[0], formula, unit, "1m")
    for k in ("basketVariance", "meanCorrelation", "indexCovariance", "indexCorrelation"):
        add("panel."+k, "company" if k.startswith("index") else "basket", "Dependence.Matrix."+k,
            "fraction" if k.endswith("Correlation") else "points^2" if k == "basketVariance" else "fraction^2",
            "common panel per policy")
    for k, desc, unit in [("anchor", "decision price", "INR/share or points"), ("age", "trade age", "us"),
                          ("spread", "best ask less bid", "INR/share"),
                          ("imbalance", "(bid size - ask size)/(bid size + ask size)", "fraction")]:
        add("quote."+k, "listing or independent index", desc, unit, "snapshot", version="SNAPSHOT_08A_1")
    for k in ("open", "high", "low", "close"):
        add("bar."+k, "company", "complete candle "+k, "INR/share", "1m", version="CASH_RAW_1")
    for k in ("company", "sector"):
        add("gmie."+k, "company", "distinct qualified event roots, direct precedence", "count",
            "exact horizon", "GMIE_SYNTHETIC", version="synthetic roots v1")
    for k in ("sentiment", "global", "domestic", "monitoring", "surprise"):
        add("gmie."+k, "context", "requires independently qualified wire semantics", "source",
            "exact horizon", "GMIE_SYNTHETIC", "withheld", "upstream gated")
    for key, spec in data.items():
        group = spec["family"]
        spec.update(schema="SNT08A-1", basis="independent price index or raw cash",
                    lookback=spec["window"], missing="absent + audit mask and family disposition",
                    proof={"MARKET_ONLY": "anchor or witnessed basket/technical chain and same effective segment",
                           "FINANCIAL": "consolidated INR release with original expectation and price evidence as applicable",
                           "GMIE_SYNTHETIC": "exact target, decision, horizon and witnessed root"}[group],
                    cutoff="source and usable publication strictly before decision")
    return data


def allow(schema, profile):
    if profile not in PROFILES:
        raise ValueError("UNKNOWN_PROFILE")
    return sorted(k for k, v in schema.items() if v["family"] in ("MARKET_ONLY", profile) and v["role"] == "input")


def export(values, columns):
    if values.keys()-set(columns):
        raise ValueError("COLUMN_OUTSIDE_PROFILE")
    if any(type(v) not in (D, int) or not D(v).is_finite() for v in values.values()):
        raise ValueError("NON_NUMERIC")
    return {k: values[k] for k in columns if k in values}
