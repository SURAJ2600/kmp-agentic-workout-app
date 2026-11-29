// Live half of the eval set (plan M10 §3d): the same cases against a REAL model, run by hand with
// ./scripts/companion-evals.sh (Gradle task `liveEvals`, tag "live"; the normal `test` task never runs it and CI has
// no key). Model: OLLAMA_BASE_URL set -> the local Ollama (EVAL_MODEL, default ollama/qwen3:4b); else OpenRouter with
// OPENROUTER_API_KEY (EVAL_MODEL, default google/gemini-3-flash). Graded with the model-agnostic rules only. The
// report (case ids, rule results, no prompts) goes to ~/Desktop/QA-findings/M10/evals-<date>.md (EVAL_REPORT_DIR).
package app.yeahbuddy.server.companion.evals

import app.yeahbuddy.server.ai.AiProvider
import app.yeahbuddy.server.ai.OpenAiCompatibleProvider
import app.yeahbuddy.server.ai.OpenRouterProvider
import app.yeahbuddy.server.companion.CompanionDb
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.testcontainers.junit.jupiter.Testcontainers
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue

@Tag("live")
@Testcontainers(disabledWithoutDocker = true)
class LiveEvals {

    @Test
    fun liveModel_meetsTheRules() {
        val ollama = env("OLLAMA_BASE_URL")
        val key = env("OPENROUTER_API_KEY")
        assumeTrue(ollama != null || key != null, "skipped: no OPENROUTER_API_KEY or OLLAMA_BASE_URL")
        val model = env("EVAL_MODEL") ?: if (ollama != null) "ollama/qwen3:4b" else "google/gemini-3-flash"
        routeTo(model)
        HttpClient(CIO) { install(HttpTimeout) { requestTimeoutMillis = REQUEST_TIMEOUT_MS } }.use { client ->
            val provider: AiProvider = if (ollama != null) {
                OpenAiCompatibleProvider(client, ollama)
            } else {
                OpenRouterProvider(client, key!!, OPENROUTER_URL, "YeahBuddy evals", "https://yeahbuddy.invalid")
            }
            val results = EvalRunner(provider).use { runner ->
                EvalCases.load().map { case -> case to EvalGrader.grade(case, runner.run(case), scripted = false) }
            }
            val report = writeReport(model, results)
            val failed = results.count { it.second.isNotEmpty() }
            println("live evals: ${results.size - failed}/${results.size} passed with $model -> $report")
            assertTrue(failed == 0, "$failed case(s) failed; see $report")
        }
    }

    private fun routeTo(model: String) = CompanionDb.owner(
        """
        INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source)
        VALUES ('$model', 0, 0, 'manual') ON CONFLICT (model) DO NOTHING;
        UPDATE ai.model_routes SET primary_model = '$model', fallback_model = NULL, max_cost_micros = 50000
        WHERE task IN ('chat', 'memory_upkeep');
        """,
    )

    private fun writeReport(model: String, results: List<Pair<EvalCase, List<String>>>): File {
        val dir = File(env("EVAL_REPORT_DIR") ?: "${System.getProperty("user.home")}/Desktop/QA-findings/M10")
        dir.mkdirs()
        val file = File(dir, "evals-${LocalDate.now()}.md")
        val passed = results.count { it.second.isEmpty() }
        file.writeText(
            buildString {
                appendLine("# M10 live evals — $model — ${LocalDate.now()}")
                appendLine()
                appendLine("$passed / ${results.size} cases passed. Rules only; no prompt or reply text here.")
                appendLine()
                appendLine("| Case | Result |")
                appendLine("|---|---|")
                results.forEach { (case, failures) ->
                    val result = if (failures.isEmpty()) "pass" else "FAIL: " + failures.joinToString("; ")
                    appendLine("| ${case.category}/${case.id} | ${result.replace("|", "/")} |")
                }
            },
        )
        return file
    }

    private fun env(name: String): String? = System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }

    private companion object {
        const val OPENROUTER_URL = "https://openrouter.ai/api/v1"
        const val REQUEST_TIMEOUT_MS = 120_000L
    }
}
