# Historical controls and repairs

All ten SNT-08B evidence payload hashes matched both working bytes and reviewed Git blobs. The previous manifest SHA-256 is 445994c15b82ca0cb4d0c3b9f43a0e9f20c262b5e99c447ed4e5dd516464c456. Historical Java, research Python and records are unchanged. The new code lives under constituent so the previous environment fingerprint remains valid.

[Regression](../../constituent/test_law.py) exercises the old raw heads with lag and EW of minus and plus 1%. AR with unit slope, EW and persistence all leave DOWN, NEUTRAL and UP at 0.3, 0.3 and 0.4. The translated law with residuals -0.001, 0, 0.001 assigns all mass first to DOWN then UP. The original validator also admits 0.05, 0.05, 0.90 with quantiles -0.03, -0.02, -0.01, -0.006, -0.005. The new law fails an independent field substitution against its atoms. Both reproduction tests remain executable.

Checkpoint 9910e23ee7ca34f34639ad6e4f3fad3dfe03fd9b adds coherent primitives and freezes the new seeds. 67ad3deceee2b2fc907836257fc10c20819d4276 separates the duplicated calibration count and method key discovered before fitting. The count remains eight. [Implementation](../../constituent/models.py) at bb8f81d60fbec334c58018946c3d6923d33a5bc6 uses those primitives on each registered reference and candidate.

References compete independently on probability Brier, median-price MAE and WIS. Minimum development Brier selects one distribution across all nine variants, with registration order breaking ties. The corresponding magnitude and interval scores are compared to their own strongest references. No claim is inferred across metrics.
