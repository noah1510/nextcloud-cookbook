package de.lukasneugebauer.nextcloudcookbook.recipescan.data.jni

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaMtmdBridgeUnitTest {
    @Test
    fun `parses cpu backend with available gpu devices`() {
        val backend =
            LlamaMtmdBridge.parseExecutionBackend(
                "CPU\nGPU\tVulkan0\tAdreno (TM) 730\nGPU\tVulkan1\tAdreno (TM) 730",
            )
        assertEquals("CPU", backend.activeBackend)
        assertEquals(listOf("Vulkan0 Adreno (TM) 730", "Vulkan1 Adreno (TM) 730"), backend.gpuDevices)
    }

    @Test
    fun `parses gpu active backend and ignores unknown lines`() {
        val backend =
            LlamaMtmdBridge.parseExecutionBackend(
                "GPU\nGPU\tVulkan0\tDevice\nOTHER\tignored",
            )
        assertEquals("GPU", backend.activeBackend)
        assertEquals(listOf("Vulkan0 Device"), backend.gpuDevices)
    }

    @Test
    fun `parses vulkan active backend with mobile igpu`() {
        val backend =
            LlamaMtmdBridge.parseExecutionBackend(
                "Vulkan\nGPU\tVulkan0\tAdreno (TM) 740",
            )
        assertEquals("Vulkan", backend.activeBackend)
        assertEquals(listOf("Vulkan0 Adreno (TM) 740"), backend.gpuDevices)
    }

    @Test
    fun `parses hybrid vulkan llm and cpu vision backend`() {
        val backend =
            LlamaMtmdBridge.parseExecutionBackend(
                "Vulkan (CPU vision)\nGPU\tVulkan0\tMali-G715",
            )
        assertEquals("Vulkan (CPU vision)", backend.activeBackend)
        assertEquals(listOf("Vulkan0 Mali-G715"), backend.gpuDevices)
    }

    @Test
    fun `defaults to cpu for blank backend info`() {
        val backend = LlamaMtmdBridge.parseExecutionBackend("")
        assertEquals("CPU", backend.activeBackend)
        assertTrue(backend.gpuDevices.isEmpty())
    }
}
