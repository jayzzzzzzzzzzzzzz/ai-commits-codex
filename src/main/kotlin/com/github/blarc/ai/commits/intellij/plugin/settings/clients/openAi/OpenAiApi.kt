package com.github.blarc.ai.commits.intellij.plugin.settings.clients.openAi

import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.concurrent.TimeoutException

/** All user-facing errors are local strings. Never echo response bodies or credentials. */
object OpenAiApi {
    class Problem(message: String) : IllegalArgumentException(message)

    fun baseUrl(input: String): String {
        val url = input.trim().trimEnd('/')
        val uri = runCatching { URI(url) }.getOrNull()
        if (uri?.host == null || uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
            throw Problem("请填写 API 基础地址，例如 https://api.openai.com/v1")
        }
        val local = uri.host.lowercase() in setOf("localhost", "127.0.0.1", "[::1]")
        if (!uri.scheme.equals("https", true) && !(local && uri.scheme.equals("http", true))) {
            throw Problem("为保护 API Key，请使用 HTTPS。本机调试可使用 HTTP。")
        }
        if (uri.path.endsWith("/models") || uri.path.endsWith("/chat/completions")) {
            throw Problem("请填写 API 基础地址，去掉 /models 或 /chat/completions。")
        }
        return if (uri.host.equals("api.openai.com", true) && uri.path.isEmpty()) "$url/v1" else url
    }

    fun models(host: String, key: String, organization: String?, timeoutSeconds: Int): List<String> {
        if (key.isBlank()) throw Problem("请先填写 API Key。")
        if (timeoutSeconds <= 0) throw Problem("超时时间必须大于 0 秒。")
        val timeout = Duration.ofSeconds(timeoutSeconds.toLong())
        val request = HttpRequest.newBuilder(URI.create(baseUrl(host) + "/models"))
            .timeout(timeout)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer " + key.trim())
            .GET()
        organization?.trim()?.takeIf { it.isNotBlank() }?.let { request.header("OpenAI-Organization", it) }
        val response = HttpClient.newBuilder().connectTimeout(timeout)
            .followRedirects(HttpClient.Redirect.NEVER).build().use { client ->
                client.send(request.build(), HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
            }
        val status = response.statusCode()
        if (status !in 200..299) throw Problem(describe(response.body(), status))
        val data = runCatching { JsonParser.parseString(response.body()).asJsonObject.getAsJsonArray("data") }
            .getOrNull() ?: throw Problem("未收到模型列表，请检查基础地址是否需要 /v1。")
        val ids = data.mapNotNull { entry ->
            val id = entry.takeIf { it.isJsonObject }?.asJsonObject?.get("id")
            id?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()
                ?.takeIf { it.isNotBlank() && it.length <= 512 && !it.startsWith('<') && it.none(Char::isISOControl) }
        }.distinct().sorted()
        if (ids.isEmpty()) throw Problem("该 Key 未返回可用模型，请检查权限或手动填写模型 ID。")
        return ids
    }

    fun errorMessage(error: Throwable): String {
        val causes = generateSequence(error) { it.cause }.take(8).toList()
        causes.filterIsInstance<Problem>().firstOrNull()?.let { return it.message!! }
        if (causes.any { it is HttpTimeoutException || it is TimeoutException || it is java.net.SocketTimeoutException }) {
            return "请求超时，请检查网络或增大超时时间。"
        }
        if (causes.any { it is java.net.ConnectException || it is java.net.UnknownHostException }) {
            return "无法连接 API，请检查基础地址和网络。"
        }
        return describe(causes.joinToString(" ") { it.message.orEmpty() + " " + it.javaClass.simpleName })
    }

    private fun describe(body: String, status: Int? = null): String = when {
        "credit_balance_exhausted" in body -> "API 余额已用完，请为对应组织充值或换用有额度的 API Key。"
        "insufficient_quota" in body || "spend_limit_exceeded" in body -> "API 额度不足，请检查账户余额或用量上限。"
        status == 401 || "invalid_api_key" in body || "AuthenticationException" in body -> "API Key 无效或已过期，请重新填写。"
        status == 403 || "PermissionDenied" in body -> "没有访问权限，请检查 API Key 与组织设置。"
        status == 404 -> "未找到 /models 接口，请检查基础地址或手动填写模型 ID。"
        status == 429 || "RateLimit" in body || "rate_limit" in body -> "请求过于频繁，请稍后再试。"
        "model_not_found" in body || "chat/completions" in body -> "模型不可用，请选择支持 Chat Completions 的文本模型。"
        "temperature" in body || "top_p" in body -> "模型不支持当前采样参数，请清空 Temperature 和 Top P。"
        status != null -> "获取模型失败（HTTP $status），请检查基础地址与访问权限。"
        else -> "API 请求失败，请检查网络、API Key 和模型是否支持 Chat Completions。"
    }
}
