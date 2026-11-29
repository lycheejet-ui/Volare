package com.kingzcheung.xime.model

import com.kingzcheung.xime.runtime.adaptation.DeviceCapabilities
import com.kingzcheung.xime.runtime.adaptation.PerformanceTier

enum class DeviceModelTier { LIGHT, STANDARD, ENHANCED }

/** A model recommendation only. It says nothing about GPU, animations or storage speed. */
data class DeviceModelProfile(val tier: DeviceModelTier)

object DeviceModelProfiles {
    const val GIB = 1024L * 1024 * 1024
    const val STANDARD_CPU_KHZ = 1_800_000L
    const val ENHANCED_CPU_KHZ = 2_200_000L

    fun choose(device: DeviceCapabilities, @Suppress("UNUSED_PARAMETER") bundled: Set<String> = emptySet(),
               thresholds: com.kingzcheung.xime.runtime.adaptation.PerformanceTiers.CpuThresholds? =
                   com.kingzcheung.xime.runtime.adaptation.PerformanceTiers.cpuThresholds): DeviceModelProfile {
        val memory = device.totalMemoryBytes?.takeIf { it > 0 }
        val cores = device.processors?.takeIf { it > 0 }
        val frequency = device.maxCpuKHz?.takeIf { it > 0 }
        val cpu = com.kingzcheung.xime.runtime.adaptation.PerformanceTiers.cpuTier(device.cpu, thresholds)
        val slow = if (cpu != null) cpu == PerformanceTier.LOW else frequency != null && frequency < STANDARD_CPU_KHZ
        val fast = if (cpu != null && thresholds?.highSingleNs != null) cpu == PerformanceTier.HIGH
            else frequency == null || frequency >= ENHANCED_CPU_KHZ
        val tier = when {
            device.lowRam != false || memory == null || cores == null -> DeviceModelTier.LIGHT
            memory < 4 * GIB || cores < 4 || slow -> DeviceModelTier.LIGHT
            memory >= 6 * GIB && fast -> DeviceModelTier.ENHANCED
            else -> DeviceModelTier.STANDARD
        }
        return DeviceModelProfile(tier)
    }
}
