// Copyright (C) 2026 tyron12233
// SPDX-License-Identifier: GPL-3.0-or-later WITH Classpath-exception-2.0
// See LICENSE-EXCEPTION: a plugin linking against this file may use any license.
package dev.ide.platform

/**
 * The build-tool memory caps that apply while the device is in the [MemoryTier.LOW] tier
 * (see [DeviceMemory]): the "Low memory mode" setting's Auto/On/Off choice, resolved at project open.
 *
 * Until now the tier only sized editor caches, skipped the trim-handler release and raised the reparse
 * delay — the build knobs (forked compiler/R8 heaps, worker counts, dex concurrency) never looked at it,
 * so a low-memory device still asked its forked VMs for the full default heaps and let the
 * RAM-affordability ladder step them down one failed spawn at a time. These caps are applied where the
 * host wires those knobs (the `:ide-android` providers): they only ever lower a value, never raise one,
 * and a device off the LOW tier passes every value through untouched, so a roomy device's builds are
 * byte-for-byte the same.
 *
 * The caps are deliberately modest: R8 peaks ~548MB and the forked Kotlin compiler manages under the
 * app's own ~512MB cap in-process, so 1024MB still clears both with headroom — the point is to stop
 * reserving heaps the device visibly cannot back, not to starve the tools.
 */
object LowMemoryBuildCaps {
    /** The largest heap (MB) a forked Kotlin compiler or R8 VM gets on a LOW-tier device. */
    const val MAX_TOOL_HEAP_MB = 1024

    /** The largest dex-merge batch (classes) on a LOW-tier device: smaller batches = lower peak memory. */
    const val MAX_DEX_MERGE_BATCH = 3000

    /** The "Kotlin compiler VM heap" setting, capped on a LOW-tier device; untouched otherwise. A missing
     *  value (the forked compiler's own 1536MB default) caps to [MAX_TOOL_HEAP_MB], not to the default. */
    fun kotlincHeapMb(requested: Int?): Int? =
        if (DeviceMemory.isLow) minOf(requested ?: MAX_TOOL_HEAP_MB, MAX_TOOL_HEAP_MB) else requested

    /** The "Kotlin compiler VMs" setting: one worker on a LOW-tier device — each worker is a resident
     *  multi-hundred-MB VM for the session; untouched otherwise. */
    fun kotlincWorkers(requested: Int?): Int? = if (DeviceMemory.isLow) 1 else requested

    /** The shared "R8 forked-VM heap" setting (R8 shrinker + D8 merge dexer), capped on a LOW-tier
     *  device; untouched otherwise. */
    fun r8HeapMb(requested: Int?): Int? =
        if (DeviceMemory.isLow) minOf(requested ?: MAX_TOOL_HEAP_MB, MAX_TOOL_HEAP_MB) else requested

    /** "Max concurrent dex forks": one fork at a time on a LOW-tier device (0/absent = auto, which the
     *  dexer sizes from RAM — on a LOW device that still fans out); untouched otherwise. */
    fun dexForkConcurrency(requested: Int?): Int? = if (DeviceMemory.isLow) 1 else requested

    /** "Dex merge batch size", capped on a LOW-tier device; untouched otherwise. */
    fun dexMergeBatch(requested: Int): Int =
        if (DeviceMemory.isLow) minOf(requested, MAX_DEX_MERGE_BATCH) else requested
}
