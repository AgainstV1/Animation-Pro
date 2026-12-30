package com.animationpro.core.protocol

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

class ProtocolPurityTest {
    @Test
    fun mainSourcesHaveZeroAndroidOrAndroidxImports() {
        val mainDir = File("src/main/kotlin")
        assertWithMessage("Expected src/main/kotlin directory to exist at ${mainDir.absolutePath}")
            .that(mainDir.isDirectory)
            .isTrue()

        val ktFiles = mainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertWithMessage("Expected Kotlin source files in :core:scene-protocol")
            .that(ktFiles)
            .isNotEmpty()

        val forbidden = listOf("import android.", "import androidx.")
        val violations = mutableListOf<String>()
        for (file in ktFiles) {
            file.readLines().forEachIndexed { idx, line ->
                val trimmed = line.trimStart()
                if (forbidden.any { trimmed.startsWith(it) }) {
                    violations += "${file.path}:${idx + 1}: $trimmed"
                }
            }
        }
        assertWithMessage(":core:scene-protocol must remain pure JVM with zero android/androidx imports:\n${violations.joinToString("\n")}")
            .that(violations)
            .isEmpty()
    }
}
