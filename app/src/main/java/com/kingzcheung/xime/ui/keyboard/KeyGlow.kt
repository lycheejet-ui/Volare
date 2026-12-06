package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.Modifier

/** Volare 3.0 平面按键容器：直接应用键帽修饰器，不再挂载炫光粒子/液态玻璃/键缝动效/composed 状态。 */
internal fun Modifier.keyGlow(
    cap: Modifier,
    animateCap: Boolean = true,
    materialLevel: com.kingzcheung.xime.ui.theme.MaterialLevel = com.kingzcheung.xime.ui.theme.MaterialLevel.BASE,
    particleSize: androidx.compose.ui.unit.DpSize? = null,
    particleOffset: androidx.compose.ui.unit.DpOffset = androidx.compose.ui.unit.DpOffset.Zero,
    applyMaterial: Boolean = true,
    glowVisibility: Float = 1f,
): Modifier = this.then(cap)
