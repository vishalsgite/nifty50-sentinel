"""SNAPSHOT_08A_1 cash only. The sole predictive primitive is an empirical law."""
import numpy as np
from research.labels import Protocol
from research.baseline.metrics import valid

LOSS = ("brier", "mae", "wis")


def winners(losses, references, candidates):
    """Ordering breaks ties in favor of simpler references. All rows must be paired."""
    if set(losses) != set(references + candidates) or len({v.shape for v in losses.values()}) != 1:
        raise ValueError("UNPAIRED")
    for a in losses.values():
        if not len(a) or a.shape != (len(a), 3) or not np.isfinite(a).all() or (a < 0).any():
            raise ValueError("INVALID_LOSS")
    def best(pool, i):
        return min(pool, key=lambda k: losses[k][:, i].mean())
    return dict(reference={k: best(references, i) for i, k in enumerate(LOSS)},
                selected=best(references+candidates, 0))


def residuals(y, location, scale):
    if y.shape != location.shape or y.shape != scale.shape or (scale <= 0).any() or len(y) < 12:
        raise ValueError("UNSUPPORTED_CALIBRATION")
    z = (y-location)/scale
    if z.ndim != 1 or not np.isfinite(z).all():
        raise ValueError("BAD_RESIDUAL")
    return np.sort(z).tolist()


def forecast(location, scale, atoms, price, tick):
    """Generalized inverse CDF. Compare the transformed atoms themselves at both inclusive edges."""
    x, s, a, p, d = (np.asarray(v, dtype=float) for v in (location, scale, atoms, price, tick))
    if (x.ndim != 1 or not len(x) or a.ndim != 1 or not len(a) or (np.diff(a) < 0).any()
            or any(v.shape != x.shape for v in (s, p, d)) or not np.isfinite(a).all()
            or not np.isfinite([x, s, p, d]).all() or np.any(np.minimum.reduce([s, p, d]) <= 0)):
        raise ValueError("INVALID_LAW")
    n = len(a)
    band = np.maximum(d/p, float(Protocol().floor))
    q = x[:, None]+s[:, None]*a[(np.array([5, 10, 50, 90, 95])*n-1)//100]
    if (x+s*a[0] <= -1).any() or not np.isfinite(p*(1+(x+s*a[-1]))).all():
        raise ValueError("IMPOSSIBLE_SUPPORT")
    # Chunk by predictions to bound temporary memory even for pooled calibration.
    chunks = []
    for i in range(0, len(x), 128):
        b = band[i:i+128, None]
        r = x[i:i+128, None]+s[i:i+128, None]*a
        down, up = (r < -b).sum(axis=1), (r > b).sum(axis=1)
        chunks.append(np.column_stack((down/n, (n-down-up)/n, up/n, r.mean(1), abs(r).mean(1))))
    z = np.vstack(chunks)
    probs = z[:, :3]
    valid(probs, q)
    if not np.isfinite(z).all() or not np.isfinite(p*z[:, 4]).all():
        raise ValueError("INVALID_EXPECTATION")
    top = np.sort(probs, axis=1)
    return dict(probabilities=probs, quantiles=q, mean=z[:, 3], median=q[:, 2],
                meanPrice=p*(1+z[:, 3]), medianPrice=p*(1+q[:, 2]), expectedChange=p*z[:, 3],
                expectedAbsoluteMove=p*z[:, 4], priceQuantiles=p[:, None]*(1+q),
                width80=p*(q[:, 3]-q[:, 1]), width90=p*(q[:, 4]-q[:, 0]), band=band,
                abstain=(top[:, 2] < .45) | (top[:, 2]-top[:, 1] < .05))


def verify(output, *primitive):
    expected = forecast(*primitive)
    if set(output) != set(expected) or any(not np.array_equal(expected[k], output[k]) for k in expected):
        raise ValueError("INCONSISTENT_FORECAST")
