package com.github.blarc.ai.commits.intellij.plugin.settings.clients.codexCli

import com.google.gson.JsonParser
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Local Codex process adapter. No credentials, prompt or user-controlled command text in a shell. */
object CodexRunner {
    class Problem(message: String) : IllegalStateException(message)
    data class Model(val id: String, val efforts: List<String>)
    data class Catalog(val executable: File, val models: List<Model>, val cached: Boolean)
    private data class Output(val exit: Int, val stdout: String, val stderr: String)

    private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
    private val appPath = Regex(
        """(?i)^[a-z]:/Program Files/WindowsApps/OpenAI\.Codex_[0-9.]+_(?:x64|arm64|x86|neutral)__2p2nqsd0c76g0/app/resources/codex\.exe$"""
    )
    private val modelId = Regex("""[A-Za-z0-9][A-Za-z0-9._:/+-]{0,159}""")
    private val userHome get() = File(System.getProperty("user.home"))
    private val codexHome get() = System.getenv("CODEX_HOME")?.takeIf { it.isNotBlank() }?.let(::File) ?: File(userHome, ".codex")

    fun isDesktopPath(path: String): Boolean = appPath.matches(path.trim().removeSurrounding("\"").replace('\\','/'))

    private fun executable(file: File): Boolean =
        file.isAbsolute && file.isFile && (if (windows) file.extension.equals("exe", true) else file.canExecute())

    // MSIX directories include the version. Resolve the registered package again on every use.
    private suspend fun desktopCli(): File? {
        if (!windows) return null
        val systemRoot = System.getenv("SystemRoot") ?: return null
        val ps = File(systemRoot, "System32/WindowsPowerShell/v1.0/powershell.exe")
        if (!ps.isFile) return null
        val query = "[Console]::OutputEncoding=[Text.UTF8Encoding]::new(\$false); " +
            "Get-AppxPackage -Name OpenAI.Codex | Where-Object PackageFamilyName -eq OpenAI.Codex_2p2nqsd0c76g0 | " +
            "Select-Object -First 1 -ExpandProperty InstallLocation"
        val result = try {
            run(ps, listOf("-NoProfile", "-NoLogo", "-NonInteractive", "-Command", query), 7)
        } catch (_: Problem) {
            return null
        }
        val path = result.stdout.trim().removePrefix("\uFEFF")
        if (result.exit != 0 || path.isBlank() || !File(path).isAbsolute) return null
        return File(path, "app/resources/codex.exe").takeIf(::executable)
    }

    suspend fun resolve(path: String): File = withContext(Dispatchers.IO) {
        val specified = path.trim().removeSurrounding("\"")
        if (specified.isNotBlank() && !isDesktopPath(specified)) {
            return@withContext File(specified).takeIf(::executable)
                ?: throw Problem("手动指定的 CLI 路径无效。请留空自动检测，或选择 Codex 可执行文件。")
        }
        desktopCli()?.let { return@withContext it }
        val name = if (windows) "codex.exe" else "codex"
        val directories = listOf(File(userHome, ".local/bin"), File(codexHome, "bin")) +
            System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
                .map { File(it.trim().removeSurrounding("\"")) }.filter { it.isAbsolute }
        directories.map { File(it, name) }.firstOrNull(::executable)
            ?: specified.takeIf { it.isNotBlank() }?.let(::File)?.takeIf(::executable)
            ?: throw Problem("未找到 Codex CLI。请检查 Codex 是否已安装，或手动选择可执行文件。")
    }

    fun parseCatalog(json: String): List<Model> = try {
        val root = JsonParser.parseString(json)
        val entries = if (root.isJsonArray) root.asJsonArray else root.asJsonObject.getAsJsonArray("models")
        entries.mapNotNull { entry ->
            val item = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            fun field(name: String) = item.get(name)?.takeIf { it.isJsonPrimitive }?.asString
            if (field("visibility")?.let { it != "list" } == true || field("hidden") == "true") return@mapNotNull null
            val id = (field("slug") ?: field("id"))?.trim()?.takeIf(modelId::matches) ?: return@mapNotNull null
            val levels = item.get("supported_reasoning_levels")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { level ->
                    val value = if (level.isJsonObject) level.asJsonObject.get("effort") else level
                    value?.takeIf { it.isJsonPrimitive }?.asString?.let(::effortLabel)
                }.orEmpty().distinct()
            Model(id, levels)
        }.distinctBy { it.id }
    } catch (_: RuntimeException) {
        emptyList()
    }

    private fun effortLabel(effort: String) = when (effort.lowercase()) {
        "minimal" -> "Minimal"
        "low" -> "Low"
        "medium" -> "Medium"
        "high" -> "High"
        "xhigh", "extra high", "extra_high" -> "Extra High"
        "max" -> "Max"
        "ultra" -> "Ultra"
        else -> null
    }

    suspend fun catalog(path: String): Catalog = withContext(Dispatchers.IO) {
        val cli = resolve(path)
        val output = try {
            run(cli, listOf("debug", "models"), 15)
        } catch (_: Problem) {
            null
        }
        if (output != null && output.exit == 0) {
            val models = parseCatalog(output.stdout)
            if (models.isNotEmpty()) return@withContext Catalog(cli, models, false)
        }
        // Older CLI builds may not support "debug models". Use only the local catalog, never auth.json.
        val cached = File(codexHome, "models_cache.json")
        if (cached.isFile && cached.length() in 1..8_388_608L) {
            val models = try { parseCatalog(cached.readText()) } catch (_: IOException) { emptyList() }
            if (models.isNotEmpty()) return@withContext Catalog(cli, models, true)
        }
        throw Problem("无法读取模型列表。可留空使用 Codex 默认模型，或手动填写模型 ID。")
    }

    fun arguments(model: String, effort: String, output: String): List<String> = buildList {
        addAll(listOf("exec", "--ephemeral", "--sandbox", "read-only", "--skip-git-repo-check",
            "--json", "--output-last-message", output))
        if (model.isNotBlank()) {
            if (!modelId.matches(model.trim())) throw Problem("模型 ID 格式不正确，请从列表选择。")
            addAll(listOf("--model", model.trim()))
        }
        val level = effortLabel(effort.trim())?.lowercase()?.replace("extra high","xhigh")
        if (level != null) addAll(listOf("--config", "model_reasoning_effort=\"$level\""))
        add("-") // UTF-8 stdin, including multiline diffs beyond Windows' command-line limit.
    }

    suspend fun generate(client: CodexCliClientConfiguration, prompt: String): String = withContext(Dispatchers.IO) {
        if (client.timeout <= 0) throw Problem("超时时间必须大于 0 秒。")
        val cli = resolve(client.cliPath)
        val folder = Files.createTempDirectory("ai-commits-codex-").toFile()
        val answer = File(folder, "answer.txt")
        try {
            val args = arguments(client.modelId, client.reasoningLevel, answer.absolutePath)
            val instruction = "只处理下方提供的文本。不要调用工具，不读取或修改任何文件。只返回请求的最终文本。\n"
            val result = run(cli, args, client.timeout, instruction + prompt, folder)
            if (result.exit != 0) throw Problem(failure(result.exit, result.stdout, result.stderr, client.modelId))
            val text = if (answer.isFile) answer.readText(Charsets.UTF_8).trim() else ""
            if (text.isEmpty()) throw Problem("Codex 未返回提交信息，请检查所选模型和登录状态。")
            text
        } finally {
            answer.delete()
            folder.delete()
        }
    }

    // Never echo process logs. They can contain prompts, user paths, identifiers or API credentials.
    fun failure(exit: Int, stdout: String, stderr: String, id: String): String {
        val text = (stdout + "\n" + stderr).lowercase()
        val model = id.trim().takeIf(modelId::matches)?.let { "模型 $it" } ?: "默认模型"
        return when {
            "model_not_found" in text || "model is not supported" in text ||
                "unsupported model" in text || "model does not exist" in text ->
                "当前账号不支持$model。请点“获取模型”重新选择，或清空模型使用 Codex 默认值。"
            "credit_balance_exhausted" in text || "insufficient_quota" in text ->
                "当前 API 额度不足。要使用订阅，请确认 Codex CLI 已通过 ChatGPT 登录。"
            "usage_limit" in text || "usage limit" in text || "rate_limit" in text ->
                "Codex 用量已达上限或请求过快，请查看 Codex 中的额度和重置时间。"
            "not logged in" in text || "login required" in text || "unauthorized" in text ||
                "authentication" in text || "refresh_token" in text || "401 unauthorized" in text ->
                "Codex 登录失效，请用 ChatGPT 账号重新登录 Codex 后重试。"
            "reasoning_effort" in text && ("invalid" in text || "not supported" in text) ->
                "当前模型不支持所选推理级别，请选择其他级别。"
            "unexpected argument" in text || "unrecognized option" in text ->
                "Codex CLI 版本不兼容，请更新 CLI 或选择 Codex 桌面应用自带的版本。"
            "network" in text || "connection" in text || "timed out" in text || "stream disconnected" in text ->
                "Codex 网络连接失败，请检查网络或代理后再试。"
            else -> "Codex 执行失败（退出码 $exit）。请检查登录状态和模型后重试。"
        }
    }

    private fun InputStream.capture(limit: Int): String = use { input ->
        val bytes = input.readNBytes(limit)
        // Drain excess output even when a verbose CLI exceeds the diagnostic buffer.
        if (bytes.size == limit) input.transferTo(java.io.OutputStream.nullOutputStream())
        String(bytes, Charsets.UTF_8)
    }

    private suspend fun run(
        file: File, args: List<String>, timeout: Int, prompt: String? = null,
        directory: File = File(System.getProperty("java.io.tmpdir"))
    ): Output = coroutineScope {
        val process = try {
            ProcessBuilder(listOf(file.absolutePath) + args).directory(directory).start()
        } catch (_: IOException) {
            throw Problem("无法启动 Codex CLI，请检查路径和可执行权限。")
        }
        try {
            val stdout = async(Dispatchers.IO) { process.inputStream.capture(8_388_608) }
            val stderr = async(Dispatchers.IO) { process.errorStream.capture(262_144) }
            val input = async(Dispatchers.IO) {
                try {
                    process.outputStream.use { if (prompt != null) it.write(prompt.toByteArray(Charsets.UTF_8)) }
                    true
                } catch (_: IOException) { false }
            }
            val finished = runInterruptible(Dispatchers.IO) { process.waitFor(timeout.toLong(), TimeUnit.SECONDS) }
            if (!finished) throw Problem("Codex CLI 执行超时，请检查网络或增大超时时间。")
            if (!input.await() && process.exitValue() == 0) throw Problem("无法将完整改动发送给 Codex CLI。")
            Output(process.exitValue(), stdout.await(), stderr.await())
        } finally {
            if (process.isAlive) {
                runCatching { process.descendants().use { handles -> handles.forEach { it.destroyForcibly() } } }
                process.destroyForcibly()
            }
        }
    }
}
