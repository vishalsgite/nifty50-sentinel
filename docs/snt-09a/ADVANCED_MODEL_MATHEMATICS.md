# Location and scale

The response is raw cash simple return. Each target is fitted separately. The transparent per-company location references are zero, historical median, persistence of the last one-minute return, five-observation EW, AR with intercept fitted to the latest lag, and ridge on the eight A inputs plus RSI and index lag. The zero and median locations become equivalent after empirical residual translation. They are controls for the same unconditional law. The point evaluated for MAE is always its final median.

For the linear and interaction fits, divide targets by the company's training RMS return floored at 0.0001. Estimate the ridge solution to mean squared error plus 0.35 times squared non-intercept coefficients. The training design drops entirely missing columns, clips to training 1st and 99th percentiles, centers and scales, uses unit scale for constants, and adds a missing flag beside mean imputation.

Advanced fits add products of standardized values for lag1 with realized variance, peer lag and elapsed minutes, index lag with peer return, momentum with range position, and imbalance with spread. Fit a second ridge on log(0.05 + absolute normalized in-sample location residual) with penalty 1.0. Exponentiate and multiply by training RMS for positive conditional scale. A reserved empirical residual library corrects scale and location jointly. This is a scale proxy. It retains a common standardized shape within each fitted group and can miss asymmetric conditional tails.

Only [NumPy](../../research/baseline/requirements.txt) is needed. All fitted coefficients, training limits, scales, mask positions and residuals are numeric JSON. No candidate search beyond the frozen variants. [Implementation](../../constituent/models.py).
