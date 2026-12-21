package com.github.blarc.ai.commits.intellij.plugin.settings.clients.openAi

import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmClientSharedState
import com.intellij.openapi.components.*
import com.intellij.util.xmlb.annotations.XCollection

@Service(Service.Level.APP)
@State(name = "OpenAiClientSharedState", storages = [Storage("AICommitsOpenAi.xml")])
class OpenAiClientSharedState : PersistentStateComponent<OpenAiClientSharedState>, LlmClientSharedState {

    companion object {
        @JvmStatic
        fun getInstance(): OpenAiClientSharedState = service()
    }

    @XCollection(style = XCollection.Style.v2)
    override val hosts = mutableSetOf("https://api.openai.com/v1")

    // Model visibility depends on the host, organization and API key.
    @get:com.intellij.util.xmlb.annotations.Transient
    override val modelIds = mutableSetOf<String>()

    override fun getState(): OpenAiClientSharedState = this

    override fun loadState(state: OpenAiClientSharedState) {
        hosts += state.hosts
    }
}
