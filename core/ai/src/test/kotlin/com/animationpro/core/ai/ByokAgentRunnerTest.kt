package com.animationpro.core.ai

import com.animationpro.core.model.McpContentBlock
import com.animationpro.core.model.McpToolCallResult
import com.animationpro.core.model.McpToolDefinition
import com.animationpro.core.model.McpToolTransport
import com.animationpro.core.model.ProviderId
import com.animationpro.core.model.PythonExecMode
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Test

class ByokAgentRunnerTest {

    private class FakeTransport : McpToolTransport {
        var undoMarkerPushed = false
        val executedTools = mutableListOf<Pair<String, JsonObject>>()

        override suspend fun listTools(
            cursor: String?,
            query: String?,
            category: String?,
            includeAllBpy: Boolean,
            limit: Int,
        ): List<McpToolDefinition> = listOf(
            McpToolDefinition("scene_create_primitive", "Add mesh"),
            McpToolDefinition("python_exec", "Run Python"),
        )

        override suspend fun callTool(name: String, arguments: JsonObject): McpToolCallResult {
            executedTools += name to arguments
            return McpToolCallResult(
                content = listOf(McpContentBlock.Text("ok:$name")),
                isError = false,
            )
        }

        override suspend fun pushUndoMarker(label: String): Boolean {
            undoMarkerPushed = true
            return true
        }
    }

    private class ScriptedAdapter(
        private val turns: List<suspend (List<AgentMessage>) -> LlmTurnResult>,
    ) : LlmProviderAdapter {
        override val providerId: ProviderId = ProviderId.OPENAI
        private var index = 0

        override suspend fun streamTurn(
            config: LlmProviderConfig,
            messages: List<AgentMessage>,
            tools: List<McpToolDefinition>,
            onTextDelta: suspend (String) -> Unit,
        ): LlmTurnResult {
            val result = turns[index.coerceAtMost(turns.lastIndex)](messages)
            index += 1
            if (result.text.isNotEmpty()) onTextDelta(result.text)
            return result
        }

        override suspend fun verifyKey(config: LlmProviderConfig): Result<String> = Result.success("ok")
    }

    @Test
    fun runsMultiTurnToolLoopAndPushesUndoMarker() = runTest {
        val transport = FakeTransport()
        val adapter = ScriptedAdapter(
            listOf(
                { msgs ->
                    assertThat(msgs.first().text).contains("BLENDER_EEVEE")
                    LlmTurnResult(
                        text = "Adding cube...",
                        toolCalls = listOf(AgentToolCall("c1", "scene_create_primitive", """{"type":"cube"}""")),
                    )
                },
                { msgs ->
                    assertThat(msgs.any { it.role == AgentRole.TOOL && it.text.contains("ok:scene_create_primitive") }).isTrue()
                    LlmTurnResult(text = "Done creating cube!")
                },
            ),
        )

        val runner = ByokAgentRunner(adapter, transport)
        val events = runner.runTurn(
            config = LlmProviderConfig(ProviderId.OPENAI, apiKey = "sk-test-1234567890"),
            history = emptyList(),
            userPrompt = "Make a cube",
        ).toList()

        assertThat(transport.undoMarkerPushed).isTrue()
        assertThat(transport.executedTools).hasSize(1)
        assertThat(events.filterIsInstance<AgentStreamEvent.ToolCallStart>()).hasSize(1)
        assertThat(events.filterIsInstance<AgentStreamEvent.ToolCallResult>()).hasSize(1)
        val done = events.filterIsInstance<AgentStreamEvent.Done>().single()
        assertThat(done.stepsUsed).isEqualTo(2)
        assertThat(done.finalText).isEqualTo("Done creating cube!")
        assertThat(done.cancelled).isFalse()
    }

    @Test
    fun enforcesMaxStepsGuard() = runTest {
        val transport = FakeTransport()
        val infiniteToolAdapter = ScriptedAdapter(
            listOf {
                LlmTurnResult(
                    text = "",
                    toolCalls = listOf(AgentToolCall("c", "scene_create_primitive", "{}")),
                )
            },
        )
        val runner = ByokAgentRunner(infiniteToolAdapter, transport)
        val events = runner.runTurn(
            config = LlmProviderConfig(ProviderId.OPENAI),
            history = emptyList(),
            userPrompt = "loop forever",
            maxSteps = 3,
        ).toList()

        assertThat(transport.executedTools).hasSize(3)
        assertThat(events.filterIsInstance<AgentStreamEvent.Error>().single().message)
            .contains("maxSteps limit (3)")
        assertThat(events.filterIsInstance<AgentStreamEvent.Done>().single().stepsUsed).isEqualTo(3)
    }

    @Test
    fun gatesPythonExecBehindApprovalCallback() = runTest {
        val transport = FakeTransport()
        val adapter = ScriptedAdapter(
            listOf(
                {
                    LlmTurnResult(
                        text = "",
                        toolCalls = listOf(AgentToolCall("p1", "python_exec", """{"code":"print(1)"}""")),
                    )
                },
                { LlmTurnResult(text = "Understood.") },
            ),
        )
        val runner = ByokAgentRunner(adapter, transport)
        val events = runner.runTurn(
            config = LlmProviderConfig(ProviderId.OPENAI),
            history = emptyList(),
            userPrompt = "Run python",
            pythonExecMode = PythonExecMode.CONFIRM,
            onApprovalRequired = { ApprovalDecision.Deny("Blocked by test") },
        ).toList()

        assertThat(events.filterIsInstance<AgentStreamEvent.ApprovalRequired>()).hasSize(1)
        assertThat(transport.executedTools).isEmpty()
        val toolResult = events.filterIsInstance<AgentStreamEvent.ToolCallResult>().single()
        assertThat(toolResult.result.isError).isTrue()
        assertThat(toolResult.result.toSummaryText()).contains("Blocked by test")
    }

    @Test
    fun handlesCancellationCleanlyAndExposesSixPremadeWorkflows() = runTest {
        val transport = FakeTransport()
        val cancellingAdapter = ScriptedAdapter(
            listOf { throw CancellationException("User tapped cancel") },
        )
        val runner = ByokAgentRunner(cancellingAdapter, transport)
        val events = runner.runTurn(
            config = LlmProviderConfig(ProviderId.OPENAI),
            history = emptyList(),
            userPrompt = "Cancel me",
        ).toList()

        val done = events.filterIsInstance<AgentStreamEvent.Done>().single()
        assertThat(done.cancelled).isTrue()

        assertThat(PremadeWorkflows.all.map { it.title }).containsExactly(
            "Turntable Showcase",
            "Bouncing Ball",
            "3D Logo Reveal",
            "Neon Corridor Flythrough",
            "Product Hero Lighting",
            "Orbiting Solar System",
        ).inOrder()
    }
}
