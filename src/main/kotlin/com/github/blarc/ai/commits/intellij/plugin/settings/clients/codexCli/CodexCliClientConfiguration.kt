package com.github.blarc.ai.commits.intellij.plugin.settings.clients.codexCli

import com.github.blarc.ai.commits.intellij.plugin.Icons
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmClientConfiguration
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmClientSharedState
import com.intellij.openapi.project.Project
import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.vcs.commit.AbstractCommitWorkflowHandler
import kotlinx.coroutines.Job
import javax.swing.Icon

class CodexCliClientConfiguration : LlmClientConfiguration(
    "Codex CLI",
    DEFAULT_MODEL
) {

    @Attribute
    var cliPath: String = ""

    @Attribute
    var timeout: Int = 120 // Longer default for CLI execution.

    @Attribute
    var reasoningLevel: String = DEFAULT_REASONING_LEVEL

    companion object {
        const val CLIENT_NAME = "Codex CLI"
        // An omitted model lets the signed-in CLI use its own current default.
        const val DEFAULT_MODEL = ""
        const val DEFAULT_REASONING_LEVEL = "Low"
        const val AUTOMATIC_ID = "ai-commits-codex-cli-automatic"
        // A session action, never inserted into the user's persisted client list.
        val automatic: CodexCliClientConfiguration by lazy {
            CodexCliClientConfiguration().apply {
                id = AUTOMATIC_ID
                name = "Codex CLI（自动）"
            }
        }
        val REASONING_LEVELS = listOf(
            "Low",
            "Medium",
            "High",
            "Extra High"
        )
    }

    override fun getClientName(): String {
        return CLIENT_NAME
    }

    override fun getClientIcon(): Icon {
        return Icons.CODEX.getThemeBasedIcon()
    }

    override fun getSharedState(): LlmClientSharedState {
        return CodexCliClientSharedState.getInstance()
    }

    override fun generateCommitMessage(commitWorkflowHandler: AbstractCommitWorkflowHandler<*, *>, project: Project) {
        return CodexCliClientService.getInstance().generateCommitMessage(this, commitWorkflowHandler, project)
    }

    override fun getGenerateCommitMessageJob(): Job? {
        return CodexCliClientService.getInstance().generateCommitMessageJob
    }

    override fun clone(): LlmClientConfiguration {
        val copy = CodexCliClientConfiguration()
        copy.id = id
        copy.name = name
        copy.cleanupRegex = cleanupRegex
        copy.cleanupRegexIgnoreCase = cleanupRegexIgnoreCase
        copy.cliPath = cliPath
        copy.timeout = timeout
        copy.modelId = modelId
        copy.reasoningLevel = reasoningLevel
        return copy
    }

    override fun panel() = CodexCliClientPanel(this)

    override fun afterSerialization() {
        if (modelId.isBlank() || modelId == "gpt-5.2-codex") {
            modelId = DEFAULT_MODEL
        }
        if (CodexRunner.isDesktopPath(cliPath)) cliPath = ""
        if (reasoningLevel.isBlank()) {
            reasoningLevel = DEFAULT_REASONING_LEVEL
        }
    }
}
