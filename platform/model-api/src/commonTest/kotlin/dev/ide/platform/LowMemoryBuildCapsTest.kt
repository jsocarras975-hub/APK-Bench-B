package dev.ide.platform

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The build-tool caps [LowMemoryBuildCaps] applies while the device is in the LOW tier. */
class LowMemoryBuildCapsTest {

    @AfterTest
    fun reset() {
        DeviceMemory.detected = MemoryTier.NORMAL
        DeviceMemory.applyMode(null)
    }

    private fun lowTier() {
        DeviceMemory.detected = MemoryTier.LOW
        DeviceMemory.applyMode(DeviceMemory.MODE_AUTO)
    }

    @Test
    fun normalTierPassesEveryValueThrough() {
        assertNull(LowMemoryBuildCaps.kotlincHeapMb(null))
        assertEquals(2048, LowMemoryBuildCaps.kotlincHeapMb(2048))
        assertNull(LowMemoryBuildCaps.kotlincWorkers(null))
        assertEquals(3, LowMemoryBuildCaps.kotlincWorkers(3))
        assertNull(LowMemoryBuildCaps.r8HeapMb(null))
        assertNull(LowMemoryBuildCaps.dexForkConcurrency(null))
        assertEquals(6000, LowMemoryBuildCaps.dexMergeBatch(6000))
    }

    @Test
    fun lowTierCapsTheForkedToolHeaps() {
        lowTier()
        assertEquals(1024, LowMemoryBuildCaps.kotlincHeapMb(null))
        assertEquals(1024, LowMemoryBuildCaps.kotlincHeapMb(2048))
        assertEquals(768, LowMemoryBuildCaps.kotlincHeapMb(768))
        assertEquals(1024, LowMemoryBuildCaps.r8HeapMb(null))
        assertEquals(1024, LowMemoryBuildCaps.r8HeapMb(4096))
    }

    @Test
    fun lowTierSerialisesTheParallelKnobs() {
        lowTier()
        assertEquals(1, LowMemoryBuildCaps.kotlincWorkers(null))
        assertEquals(1, LowMemoryBuildCaps.kotlincWorkers(3))
        assertEquals(1, LowMemoryBuildCaps.dexForkConcurrency(null))
        assertEquals(1, LowMemoryBuildCaps.dexForkConcurrency(4))
        assertEquals(3000, LowMemoryBuildCaps.dexMergeBatch(6000))
        assertEquals(2000, LowMemoryBuildCaps.dexMergeBatch(2000))
    }

    @Test
    fun forcingLowMemoryOffLiftsTheCaps() {
        DeviceMemory.detected = MemoryTier.LOW
        DeviceMemory.applyMode(DeviceMemory.MODE_OFF)
        assertNull(LowMemoryBuildCaps.kotlincHeapMb(null))
        assertEquals(2048, LowMemoryBuildCaps.r8HeapMb(2048))
        assertEquals(3, LowMemoryBuildCaps.kotlincWorkers(3))
    }
}
