package com.animationpro.core.enginebridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BlenderRuntimeInstallerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writesAtomicMcpConfigMatchingPythonSchemaAndCleanBlenderArgs() {
        val filesDir = tempFolder.newFolder("files")
        val cfgFile = BlenderRuntimeInstaller.writeMcpConfigAtomic(
            filesDir = filesDir,
            config = McpLaunchConfig(
                host = "127.0.0.1",
                port = 9876,
                bearerToken = "tok-abc",
                lanEnabled = false,
                pythonExecMode = "enabled_with_audit",
                uiBridgePort = 43210,
                uiBridgeToken = "ui-tok-xyz",
            ),
        )

        assertEquals("animation_pro_mcp_config.json", cfgFile.name)
        assertTrue(cfgFile.exists())

        val parsed = Json.parseToJsonElement(cfgFile.readText()).jsonObject
        assertEquals("127.0.0.1", parsed["host"]!!.jsonPrimitive.content)
        assertEquals(9876, parsed["port"]!!.jsonPrimitive.int)
        assertEquals("tok-abc", parsed["bearer_token"]!!.jsonPrimitive.content)
        assertEquals(43210, parsed["ui_bridge_port"]!!.jsonPrimitive.int)
        assertEquals("ui-tok-xyz", parsed["ui_bridge_token"]!!.jsonPrimitive.content)
        assertTrue(parsed["output_dir"]!!.jsonPrimitive.content.endsWith("animation_pro_output"))

        val argsFile = BlenderRuntimeInstaller.ensureCleanBlenderArgs(filesDir, listOf("  ", "--factory-startup  "))
        assertEquals("--factory-startup\n", argsFile.readText())
    }
}
