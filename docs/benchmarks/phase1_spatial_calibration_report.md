# Phase 1 空间概率模型标定与 Held-out 验证报告

- **标定集（70% Calibration，仅在此集搜索参数）**：`6128` 次按键触点（`S1_CLEAN_XIAOHE` + `S2_SPATIAL_SUB`）
- **留出集（30% Held-out Test，冻结后单次评估）**：`1606` 次按键触点
- **冻结配置 `SpatialModelConfig.CALIBRATED_V1`**：`topK=5`, `rowSigmaScaleX=[0.46, 0.46, 0.46]`, `rowSigmaScaleY=[0.5, 0.48, 0.5]`, `rowCenterBiasY=[0.0, 0.0, 0.04]`

| 切分 | 模型版本 | Key Top-1 | Key Top-3 | Clean Key Top-1 | Mean Intended NLL |
| --- | --- | ---: | ---: | ---: | ---: |
| Calibration (70%) | Uncalibrated V0 | 93.05% | 100.00% | 100.00% | 0.5597 |
| Calibration (70%) | **Calibrated V1** | **93.06%** | **100.00%** | **100.00%** | **0.2782** |
| Held-out (30%) | Uncalibrated V0 | 88.79% | 100.00% | 100.00% | 0.5979 |
| Held-out (30%) | **Calibrated V1** | **88.85%** | **100.00%** | **100.00%** | **0.3449** |
