"""Independent, offline check of worked examples from the owner quantitative reference."""
import json
import math
from pathlib import Path

STRIKE = 26_000
RATE = 0.065
SPOT = 26_000


def gaussian_cdf(x):
    return math.erfc(-x / math.sqrt(2)) / 2


def terms(spot, days, volatility):
    years = days / 365
    width = volatility * math.sqrt(years)
    discount = math.exp(-RATE * years)
    d1 = (math.log(spot / STRIKE) + (RATE + volatility ** 2 / 2) * years) / width
    return years, discount, d1, d1 - width


def call(spot, days, volatility):
    _, discount, d1, d2 = terms(spot, days, volatility)
    return spot * gaussian_cdf(d1) - STRIKE * discount * gaussian_cdf(d2)


def greeks(spot, days, volatility):
    years, discount, d1, d2 = terms(spot, days, volatility)
    density = math.exp(-d1 ** 2 / 2) / math.sqrt(2 * math.pi)
    vega = spot * math.sqrt(years) * density
    return {
        "delta": gaussian_cdf(d1),
        "gamma": density / (spot * volatility * math.sqrt(years)),
        "theta_per_calendar_day": (
            -spot * density * volatility / (2 * math.sqrt(years))
            - RATE * STRIKE * discount * gaussian_cdf(d2)
        ) / 365,
        "vega_per_percentage_point": vega / 100,
        "rho_per_percentage_point": STRIKE * years * discount * gaussian_cdf(d2) / 100,
        "vanna_per_percentage_point": -density * d2 / (100 * volatility),
        "volga_per_percentage_point_squared": vega * d1 * d2 / (10_000 * volatility),
        "charm_per_calendar_day": (
            -density * (2 * RATE * years - d2 * volatility * math.sqrt(years))
            / (2 * years * volatility * math.sqrt(years) * 365)
        ),
    }


def bracketed_root(fn, target, lower, upper):
    if not fn(lower) < target < fn(upper):
        raise ValueError("Example root is outside the nominated bracket")
    for _ in range(70):
        mid = (lower + upper) / 2
        if fn(mid) < target:
            lower = mid
        else:
            upper = mid
    return (lower + upper) / 2


def main():
    theoretical = call(SPOT, 7, 0.15)
    fitted = bracketed_root(lambda sigma: call(SPOT, 7, sigma), 150, 0.001, 1)
    effective_spot = bracketed_root(lambda price: call(price, 7, 0.15), 150, 25_000, 27_000)
    quotes = [(26050, 7, .15), (25950, 7, .15), (26000, 7, .17), (26000, 7, .13),
              (26000, 6, .15), (26050, 7, .13), (25950, 7, .17)]
    shocked_iv = bracketed_root(lambda sigma: call(26040, 6.75, sigma), 186.90, 0.001, 1)
    example = {
        "baseline_theoretical_INR": theoretical,
        "baseline_IV_fraction": fitted,
        "baseline_IV_residual_INR": call(SPOT, 7, fitted) - 150,
        "p9_repriced_nominal_iterations_INR": [call(SPOT, 7, sigma) for sigma in (.10442, .09364, .093536)],
        "effective_spot_INR": effective_spot,
        "effective_forward_INR": effective_spot * math.exp(RATE * 7 / 365),
        "theoretical_surface_greeks": greeks(SPOT, 7, .15),
        "market_fitted_greeks": greeks(SPOT, 7, fitted),
        "p10_11_exact_changes_INR": [call(*state) - theoretical for state in quotes],
        "p24_exact_after_INR": [call(26040, 6.75, .162), call(26040, 6.75, fitted + .012)],
        "p25_fitted_IV_fraction": shocked_iv,
        "p25_fitted_greeks": greeks(26040, 6.75, shocked_iv),
        "p25_IV_residual_INR": call(26040, 6.75, shocked_iv) - 186.90,
        "p25_midpoint_INR": (186.60 + 187.20) / 2,
        "p25_unverifiable_microprice": "missing bid and ask quantities",
    }
    assert abs(example["baseline_IV_residual_INR"]) < 1e-9
    assert abs(example["p25_IV_residual_INR"]) < 1e-9
    out = Path("target/quant-reference-examples.json")
    out.parent.mkdir(exist_ok=True)
    out.write_text(json.dumps(example, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
