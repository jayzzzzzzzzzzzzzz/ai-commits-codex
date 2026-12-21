package com.github.blarc.ai.commits.intellij.plugin

import com.github.blarc.ai.commits.intellij.plugin.settings.clients.codexCli.CodexRunner
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.openAi.OpenAiApi
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Locale
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Offline regression tests. No CLI process, external credentials, or paid requests are needed. */
class CodexAndOpenAiTest {
    @Test fun recognizesVersionedWindowsPathsOnly() {
        val desktop = """C:\Program Files\WindowsApps\OpenAI.Codex_1.2.3.4_x64__2p2nqsd0c76g0\app\resources\codex.exe"""
        assertTrue(CodexRunner.isDesktopPath(desktop))
        assertTrue(CodexRunner.isDesktopPath("\"$desktop\""))
        assertFalse(CodexRunner.isDesktopPath("""D:\tools\codex.exe"""))
    }

    @Test fun filtersCatalogAndNormalizesEffort() {
        val models = CodexRunner.parseCatalog(
            """{"models":[
                {"slug":"example","visibility":"list","supported_reasoning_levels":[{"effort":"low"},{"effort":"xhigh"}]},
                {"slug":"internal","visibility":"hide"},{"slug":"example"},{"slug":"--invalid"},null
            ]}"""
        )
        assertEquals(listOf("example"), models.map { it.id })
        assertEquals(listOf("Low", "Extra High"), models.single().efforts)
        assertTrue(CodexRunner.parseCatalog("invalid").isEmpty())
    }

    @Test fun followsDefaultOrUsesTypedModelWithStdin() {
        val default = CodexRunner.arguments("", "Low", "answer.txt")
        assertFalse("--model" in default)
        assertEquals("-", default.last())
        assertTrue("read-only" in default && "--ephemeral" in default)
        val args = CodexRunner.arguments("typed-model", "Extra High", "answer.txt")
        assertEquals("typed-model", args[args.indexOf("--model") + 1])
        assertTrue("model_reasoning_effort=\"xhigh\"" in args)
        assertThrows(CodexRunner.Problem::class.java) {
            CodexRunner.arguments("--bad", "Low", "answer.txt")
        }
    }

    @Test fun surfacesModelErrorInsteadOfApprovalWarning() {
        val error = CodexRunner.failure(
            1, """{"type":"turn.failed","error":{"message":"The 'test' model is not supported."}}""",
            "WARNING: approval request. test-sensitive-text", "test"
        )
        assertTrue("不支持" in error)
        assertFalse("test-sensitive-text" in error)
    }

    @Test fun chinesePromptPreservesPlaceholders() {
        val template = "Write in {locale}.\n{diff}"
        val zh = AICommitsUtils.localizePrompt(template, Locale.SIMPLIFIED_CHINESE)
        assertTrue("简体中文" in zh && "{diff}" in zh && "{locale}" !in zh)
        assertEquals("Write in English.\n{diff}", AICommitsUtils.localizePrompt(template, Locale.ENGLISH))
    }

    @Test fun listsModelsWithScopedAuthAndSeparatesQuotaErrors() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/custom/v1/models") { exchange ->
            val valid = exchange.requestMethod == "GET" &&
                exchange.requestHeaders.getFirst("Authorization") == "Bearer test-only" &&
                exchange.requestHeaders.getFirst("OpenAI-Organization") == "org-example"
            val body = """{"data":[{"id":"z"},{"id":"a"},{"id":"a"},null]}""".toByteArray()
            exchange.sendResponseHeaders(if (valid) 200 else 401, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/quota/models") { exchange ->
            val body = """{"error":{"code":"credit_balance_exhausted","message":"test-sensitive-text"}}""".toByteArray()
            exchange.sendResponseHeaders(429, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals(listOf("a", "z"), OpenAiApi.models("$base/custom/v1/", "test-only", "org-example", 5))
            val quota = assertThrows(OpenAiApi.Problem::class.java) {
                OpenAiApi.models("$base/quota", "test-only", null, 5)
            }
            assertTrue("余额" in quota.message.orEmpty())
            assertFalse("test-sensitive-text" in quota.message.orEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test fun rejectsUnsafeBaseUrls() {
        listOf("http://example.org", "https://example.org/?token=sample", "https://u:p@example.org")
            .forEach { url -> assertThrows(OpenAiApi.Problem::class.java) { OpenAiApi.baseUrl(url) } }
    }
}
