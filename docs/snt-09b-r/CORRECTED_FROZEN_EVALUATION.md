# Fresh synthetic evaluation

[Registration](../../indexrepair/protocol.json) preceded all fitting. [Selection](evidence/selection.json) and [blind issuance](evidence/blind.json) preceded label materialization. Validation selected 19 direct references and eight hybrid distributions. No bottom-up-only candidate won. Retain all candidates and negative results.

| Path | Horizon | Pairs | Bottom-up skill | Hybrid skill | Frozen choice | Selected lower gain |
|---|---|---:|---:|---:|---|---:|
| Exact | M5 | 145 | -1.433% | +0.560% | conditional | 0 |
| Exact | M15 | 150 | -2.131% | -0.060% | AR | 0 |
| Tracking | M5 | 145 | +0.844% | +1.740% | hybrid | -0.00962 |
| Tracking | M15 | 150 | +1.743% | +0.884% | conditional | 0 |
| Null | M5 | 145 | -3.994% | -0.132% | zero location | 0 |
| Null | M15 | 150 | -4.146% | -0.656% | hybrid | -0.00971 |

Skill is relative Brier improvement versus the validation-selected direct probability reference. A selected direct comparator has zero relative gain against itself. The last column is the first Holm one-sided 2.5% lower bound in absolute loss units with 10,000 stationary session bootstrap draws and mean block length five. Sensitivities one and ten remain in the path reports. Each path has only 24 final session groups.

Tracking M5 improved median-price MAE by 0.01177 points but worsened WIS by 3.15e-7 versus the respective frozen references. Its maximum class ECE was 0.129. No selected primary comparison satisfies the 2% relative floor or a positive lower bound. The prior exact-control M5 gain remains historical. This new evaluation is spent. [270 comparison rows](evidence/comparison.csv) and [gate diagnostics](evidence/gates.json).
