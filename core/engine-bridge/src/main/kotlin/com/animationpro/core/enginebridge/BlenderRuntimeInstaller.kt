package com.animationpro.core.enginebridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * JSON config schema consumed by `blender_addon/animation_pro_mcp/config.py`.
 * Field names match Python `McpConfig` verbatim.
 */
@Serializable
data class McpLaunchConfig(
    val host: String = "127.0.0.1",
    val port: Int = 9876,
    @SerialName("bearer_token")
    val bearerToken: String,
    @SerialName("lan_enabled")
    val lanEnabled: Boolean = false,
    @SerialName("trust_loopback")
    val trustLoopback: Boolean = false,
    @SerialName("python_exec_mode")
    val pythonExecMode: String = "enabled_with_audit",
    @SerialName("ui_bridge_port")
    val uiBridgePort: Int = 0,
    @SerialName("ui_bridge_token")
    val uiBridgeToken: String = "",
    @SerialName("output_dir")
    val outputDir: String = "",
)

/**
 * Prepares the Android app's `<filesDir>` before `libblender.so` initializes:
 * - atomically writes `animation_pro_mcp_config.json`
 * - ensures a clean `blender_args.txt`
 * - ensures the render output directory exists
 */
object BlenderRuntimeInstaller {
    const val MCP_CONFIG_FILENAME = "animation_pro_mcp_config.json"
    const val BLENDER_ARGS_FILENAME = "blender_args.txt"
    const val OUTPUT_DIR_NAME = "animation_pro_output"

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    /**
     * Atomically write `<filesDir>/animation_pro_mcp_config.json` (temp file + fsync + atomic move).
     */
    fun writeMcpConfigAtomic(filesDir: File, config: McpLaunchConfig): File {
        require(config.port == 0 || config.port in 1024..65535) {
            "MCP port must be 0 or in 1024..65535, got ${config.port}"
        }
        if (!filesDir.exists()) {
            filesDir.mkdirs()
        }
        val effectiveConfig = if (config.outputDir.isBlank()) {
            config.copy(outputDir = ensureOutputDir(filesDir).absolutePath)
        } else {
            File(config.outputDir).mkdirs()
            config
        }
        val target = File(filesDir, MCP_CONFIG_FILENAME)
        val payload = json.encodeToString(effectiveConfig) + "\n"
        writeAtomic(target, payload.toByteArray(Charsets.UTF_8))
        return target
    }

    /**
     * Ensure `<filesDir>/blender_args.txt` is clean and free of stale arguments.
     * Blank/whitespace-only entries are discarded.
     */
    fun ensureCleanBlenderArgs(
        filesDir: File,
        extraArgs: List<String> = emptyList(),
    ): File {
        if (!filesDir.exists()) {
            filesDir.mkdirs()
        }
        val target = File(filesDir, BLENDER_ARGS_FILENAME)
        val cleaned = extraArgs.map { it.trim() }.filter { it.isNotEmpty() }
        val content = if (cleaned.isEmpty()) "" else cleaned.joinToString("\n") + "\n"
        writeAtomic(target, content.toByteArray(Charsets.UTF_8))
        return target
    }

    /** Ensure `<filesDir>/animation_pro_output` exists and return it. */
    fun ensureOutputDir(filesDir: File): File {
        val outputDir = File(filesDir, OUTPUT_DIR_NAME)
        if (!outputDir.exists()) {
            outputDir.mkdirs()
        }
        return outputDir
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: error("Target file has no parent directory: $target")
        val tmp = File.createTempFile(".${target.name}.", ".tmp", parent)
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }
}
