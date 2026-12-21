package com.github.blarc.ai.commits.intellij.plugin.settings.clients.openAi

import com.github.blarc.ai.commits.intellij.plugin.AICommitsUtils.getCredentialAttributes
import com.github.blarc.ai.commits.intellij.plugin.AICommitsUtils.retrieveToken
import com.github.blarc.ai.commits.intellij.plugin.notifications.Notification
import com.github.blarc.ai.commits.intellij.plugin.notifications.sendNotification
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmClientService
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.openai.OpenAiChatModel
import dev.langchain4j.model.openai.OpenAiStreamingChatModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.time.Duration

@Service(Service.Level.APP)
class OpenAiClientService(private val cs: CoroutineScope) : LlmClientService<OpenAiClientConfiguration>(cs) {

    companion object {
        @JvmStatic
        fun getInstance(): OpenAiClientService = service()
    }

    private suspend fun apiKey(client: OpenAiClientConfiguration): String {
        client.token?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        val savedHost = client.tokenHost
        if (savedHost != null && savedHost.trim().trimEnd('/') != client.host.trim().trimEnd('/')) {
            throw OpenAiApi.Problem("API 地址已改变，请重新输入对应的 API Key。")
        }
        val token = retrieveToken(client.id)?.toString(true)?.trim()
        return token?.takeIf { it.isNotBlank() } ?: throw OpenAiApi.Problem("请先填写 API Key。")
    }

    override suspend fun getAvailableModels(client: OpenAiClientConfiguration): List<String> {
        val token = apiKey(client)
        return runInterruptible(Dispatchers.IO) {
            OpenAiApi.models(client.host, token, client.organizationId, client.timeout)
        }
    }

    fun fetchModels(client: OpenAiClientConfiguration, done: (List<String>?, String?) -> Unit): Job =
        cs.launch(ModalityState.current().asContextElement()) {
            val models = try {
                getAvailableModels(client)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.EDT) { done(null, OpenAiApi.errorMessage(e)) }
                return@launch
            }
            withContext(Dispatchers.EDT) { done(models, null) }
        }

    private fun validate(client: OpenAiClientConfiguration) {
        if (client.modelId.isBlank()) throw OpenAiApi.Problem("请在 AI Commits 设置中获取并选择模型，或手动填写模型 ID。")
        if (client.timeout <= 0) throw OpenAiApi.Problem("超时时间必须大于 0 秒。")
    }

    override suspend fun buildChatModel(client: OpenAiClientConfiguration): ChatModel {
        validate(client)
        val builder = OpenAiChatModel.builder()
            .apiKey(apiKey(client))
            .modelName(client.modelId.trim())
            .maxRetries(0)
            .timeout(Duration.ofSeconds(client.timeout.toLong()))
            .topP(client.topP)
            .baseUrl(OpenAiApi.baseUrl(client.host))

        client.temperature.takeIf { it.isNotBlank() }?.let {
            builder.temperature(it.toDouble())
        }

        client.organizationId?.takeIf { it.isNotBlank() }?.let {
            builder.organizationId(it.trim())
        }

        return builder.build()
    }

    override suspend fun buildStreamingChatModel(client: OpenAiClientConfiguration): StreamingChatModel {
        validate(client)
        val builder = OpenAiStreamingChatModel.builder()
            .apiKey(apiKey(client))
            .modelName(client.modelId.trim())
            .timeout(Duration.ofSeconds(client.timeout.toLong()))
            .topP(client.topP)
            .baseUrl(OpenAiApi.baseUrl(client.host))

        client.temperature.takeIf { it.isNotBlank() }?.let {
            builder.temperature(it.toDouble())
        }

        client.organizationId?.takeIf { it.isNotBlank() }?.let {
            builder.organizationId(it.trim())
        }

        return builder.build()
    }

    fun saveToken(client: OpenAiClientConfiguration, token: String) {
        if (token.isBlank()) return
        cs.launch(Dispatchers.IO) {
            try {
                PasswordSafe.instance.setPassword(getCredentialAttributes(client.id), token.trim())
                client.tokenIsStored = true
            } catch (e: Exception) {
                sendNotification(Notification.unableToSaveToken(e.message))
            }
        }
    }

}
