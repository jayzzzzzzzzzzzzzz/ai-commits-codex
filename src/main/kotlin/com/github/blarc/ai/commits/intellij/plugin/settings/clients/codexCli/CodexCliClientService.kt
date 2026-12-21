package com.github.blarc.ai.commits.intellij.plugin.settings.clients.codexCli

import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmCliClientService
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.ui.components.JBLabel
import kotlinx.coroutines.*

@Service(Service.Level.APP)
class CodexCliClientService(private val cs: CoroutineScope) : LlmCliClientService<CodexCliClientConfiguration>(cs) {

    companion object {
        @JvmStatic
        fun getInstance(): CodexCliClientService = service()
    }

    private suspend fun <T> checked(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: CodexRunner.Problem) {
        Result.failure(e)
    } catch (_: Exception) {
        Result.failure(CodexRunner.Problem("Codex CLI 调用失败，请检查执行权限和临时目录。"))
    }

    override suspend fun executeCli(client: CodexCliClientConfiguration, prompt: String): Result<String> =
        checked { CodexRunner.generate(client, prompt) }

    fun fetchModels(path: String, done: (Result<CodexRunner.Catalog>) -> Unit): Job =
        cs.launch(ModalityState.current().asContextElement()) {
            val result = checked { CodexRunner.catalog(path) }
            withContext(Dispatchers.EDT) { done(result) }
        }

    fun verify(client: CodexCliClientConfiguration, label: JBLabel): Job {
        label.text = "正在验证 Codex CLI…"
        label.icon = AllIcons.General.InlineRefresh
        return cs.launch(ModalityState.current().asContextElement()) {
            val result = executeCli(client, "只回复 OK。")
            withContext(Dispatchers.EDT) {
                if (result.isSuccess) {
                    label.text = "Codex 验证通过。"
                    label.icon = AllIcons.General.InspectionsOK
                } else {
                    label.text = result.exceptionOrNull()?.message
                    label.icon = AllIcons.General.InspectionsError
                }
            }
        }
    }

    override fun verifyConfiguration(client: CodexCliClientConfiguration, label: JBLabel) {
        verify(client, label)
    }
}
