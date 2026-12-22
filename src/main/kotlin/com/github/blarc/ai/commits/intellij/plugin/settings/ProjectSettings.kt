package com.github.blarc.ai.commits.intellij.plugin.settings

import com.github.blarc.ai.commits.intellij.plugin.AICommitsUtils
import com.github.blarc.ai.commits.intellij.plugin.settings.AppSettings2.LocaleConverter
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmClientConfiguration
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.codexCli.CodexCliClientConfiguration
import com.github.blarc.ai.commits.intellij.plugin.settings.prompts.DefaultPrompts
import com.github.blarc.ai.commits.intellij.plugin.settings.prompts.Prompt
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil
import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.util.xmlb.annotations.OptionTag
import com.intellij.util.xmlb.annotations.Property
import java.util.*

@State(
        name = ProjectSettings.SERVICE_NAME,
        storages = [Storage("AICommit.xml")]
)
@Service(Service.Level.PROJECT)
class ProjectSettings : PersistentStateComponent<ProjectSettings?> {

    companion object {
        const val SERVICE_NAME = "com.github.blarc.ai.commits.intellij.plugin.settings.ProjectSettings"
    }

    var projectExclusions: Set<String> = setOf()

    @Attribute
    var activeLlmClientId: String? = null
    @Attribute
    var isProjectSpecificLLMClient: Boolean = false

    @Transient
    @get:com.intellij.util.xmlb.annotations.Transient
    var splitButtonActionSelectedLLMClientId: String? = null

    @Property
    var activePrompt = DefaultPrompts.BASIC.prompt
        get() = getActivePrompt(field)

    @OptionTag(converter = LocaleConverter::class)
    var locale: Locale = Locale.SIMPLIFIED_CHINESE
        get() = getActiveLocale(field)
    @Attribute
    var isProjectSpecificPrompt: Boolean = false

    override fun getState() = this

    override fun loadState(state: ProjectSettings) {
        XmlSerializerUtil.copyBean(state, this)
    }

    fun isPathExcluded(path: String): Boolean {
        return AICommitsUtils.matchesGlobs(path, projectExclusions)
    }

    fun getActiveLLMClientConfiguration(): LlmClientConfiguration? {
        return if (isProjectSpecificLLMClient) {
            AppSettings2.instance.getActiveLLMClientConfiguration(activeLlmClientId)
        } else {
            AppSettings2.instance.getActiveLLMClientConfiguration()
        }
    }

    fun getSplitButtonActionSelectedOrActiveLLMClient(): LlmClientConfiguration? {
        if (splitButtonActionSelectedLLMClientId == CodexCliClientConfiguration.AUTOMATIC_ID) {
            val settings = AppSettings2.instance
            return settings.getActiveLLMClientConfiguration() as? CodexCliClientConfiguration
                ?: settings.llmClientConfigurations.filterIsInstance<CodexCliClientConfiguration>().firstOrNull()
                ?: CodexCliClientConfiguration.automatic
        }
        // The split-button selection is kept in project state, while client entries
        // can be deleted or recreated in application state. Do not let a stale ID
        // silently resolve to the first client, because that can run a removed
        // OpenAI action when the user selected Codex.
        val selected = splitButtonActionSelectedLLMClientId?.let { selectedId ->
            AppSettings2.instance.llmClientConfigurations.find { it.id == selectedId }
        }
        return selected ?: getActiveLLMClientConfiguration()
    }

    private fun getActivePrompt(activePrompt: Prompt): Prompt {
        return if (isProjectSpecificPrompt) {
            activePrompt
        } else {
            AppSettings2.instance.activePrompt
        }
    }

    private fun getActiveLocale(locale: Locale): Locale {
        return if (isProjectSpecificPrompt) {
            locale
        } else {
            AppSettings2.instance.locale
        }
    }
}
