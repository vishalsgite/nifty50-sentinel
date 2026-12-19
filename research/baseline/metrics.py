"""All losses on exact paired decisions. Class order DOWN, NEUTRAL, UP."""
import numpy as np

CLASSES = ("DOWN", "NEUTRAL", "UP")
LEVELS = np.array([.05, .10, .50, .90, .95])


def valid(p, q):
    if (p.ndim != 2 or p.shape[1] != 3 or q.shape != (len(p), 5) or not np.isfinite(p).all()
            or not np.isfinite(q).all() or np.any(p < 0) or np.any(p > 1)
            or np.any(abs(p.sum(axis=1)-1) > 1e-12) or np.any(np.diff(q, axis=1) < 0)):
        raise ValueError("INVALID_PROBABILITIES_OR_CROSSING")


def skill(candidate, benchmark):
    return None if benchmark == 0 else float(1-candidate/benchmark)


def score(y, actual, price, point, p, q, expected):
    """Point errors in native price units. Quantile loss, WIS and interval widths in return fractions."""
    n = len(y)
    valid(p, q)
    if (n < 1 or n > expected or len(p) != n or any(z.shape != (n,) for z in (actual, price, point))
            or not np.isfinite([y, price, point]).all() or np.any(price <= 0)
            or not np.isin(actual, [0, 1, 2]).all()):
        raise ValueError("UNSCORABLE")
    truth = np.eye(3)[actual]
    best = (p == p.max(axis=1, keepdims=True))
    pred = np.where(best[:, 1], 1, np.where(best[:, 0] & best[:, 2], 3, p.argmax(axis=1)))
    confusion = np.zeros((3, 4), dtype=int)
    np.add.at(confusion, (actual, pred), 1)
    precision, recall, calibration = {}, {}, {}
    for j, name in enumerate(CLASSES):
        correct = int(confusion[j, j])
        support, called = int(confusion[j].sum()), int(confusion[:, j].sum())
        recall[name] = correct/support if support else None
        precision[name] = correct/called if called else None
        bucket = np.minimum(9, (10*p[:, j]).astype(int))
        bins = []
        ece = 0.
        for k in range(10):
            mask = bucket == k
            size = int(mask.sum())
            prob = float(p[mask, j].mean()) if size else None
            rate = float(truth[mask, j].mean()) if size else None
            if size:
                ece += size/n*abs(prob-rate)
            bins.append([size, prob, rate])
        calibration[name] = dict(ece=ece, bins=bins, adequate=all(b[0] >= 40 for b in bins))
    err = abs(y-point)
    brier = ((p-truth)**2).sum(axis=1)
    safe = np.maximum(1e-15, p)
    safe /= safe.sum(axis=1, keepdims=True)
    residual = y[:, None]-q
    pinball = np.maximum(LEVELS*residual, (LEVELS-1)*residual)
    wis = .5*abs(residual[:, 2])
    intervals = {}
    for j, alpha, name in ((0, .1, "90"), (1, .2, "80")):
        lo, hi = q[:, j], q[:, 4-j]
        width = hi-lo
        wis += alpha/2*width+np.maximum(lo-y, 0)+np.maximum(y-hi, 0)
        intervals[name] = dict(coverage=float(np.mean((lo <= y) & (y <= hi))), width=float(width.mean()),
                               low=int((y < lo).sum()), high=int((y > hi).sum()))
    losses = np.column_stack((brier, err*price, wis/2.5))
    out = dict(expected=expected, scored=n, coverage=n/expected, withheld=expected-n,
               abstain=int(((p.max(axis=1) < .45) | (np.sort(p, axis=1)[:, -1]-np.sort(p, axis=1)[:, -2] < .05)).sum()),
               mae=float((err*price).mean()), rmse=float(np.sqrt(np.mean((err*price)**2))),
               meanAbsoluteReturn=float(err.mean()), medianAbsoluteReturn=float(np.median(err)),
               accuracy=float(np.mean(pred == actual)),
               balanced=None if None in recall.values() else sum(recall.values())/3,
               precision=precision, recall=recall, confusion=confusion.tolist(), calibration=calibration,
               brier=float(brier.mean()), logLoss=float(-np.log(safe[np.arange(n), actual]).mean()),
               wis=float(wis.mean()/2.5), pinball=pinball.mean(axis=0).tolist(), intervals=intervals)
    return out, losses


def paired(sessions, candidate, reference, draws=10000, coverage=None):
    """Stationary bootstrap, uniform starting session and geometric contiguous circular blocks."""
    unique, ix = np.unique(sessions, return_inverse=True)
    if candidate.shape != reference.shape or len(candidate) != len(sessions) or not len(unique):
        raise ValueError("UNPAIRED")
    if coverage is None:
        coverage = np.empty((len(sessions), 0))
    totals = np.zeros((len(unique), 7+coverage.shape[1]))
    np.add.at(totals, ix, np.column_stack((candidate, reference, np.ones(len(ix)), coverage)))
    result = {}
    for block in (1, 5, 10):
        rng = np.random.default_rng(808)
        seq = rng.integers(len(unique), size=(draws, len(unique)))
        for k in range(1, len(unique)):
            repeat = rng.random(draws) > 1/block
            seq[repeat, k] = (seq[repeat, k-1]+1) % len(unique)
        sums = totals[seq].sum(axis=1)
        diff = (sums[:, 3:6]-sums[:, :3])/sums[:, 6:7]
        coverage_interval = np.quantile(sums[:, 7:]/sums[:, 6:7], [.025, .975], axis=0)
        result[str(block)] = dict(coverage80and90=coverage_interval.tolist(),
                                  brierLowerHolmFirst=float(np.quantile(diff[:, 0], .025)),
                                  interval95=np.quantile(diff, [.025, .975], axis=0).tolist(),
                                  oneSidedBrierLower=float(np.quantile(diff[:, 0], .05)),
                                  relativeMaeUpper=None if (sums[:, 4] == 0).any() else
                                  float(np.quantile(sums[:, 1]/sums[:, 4]-1, .95)))
    return dict(sessions=len(unique), draws=draws, byBlock=result)
