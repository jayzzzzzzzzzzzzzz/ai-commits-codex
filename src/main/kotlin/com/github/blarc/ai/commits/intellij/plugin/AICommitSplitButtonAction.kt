package com.github.blarc.ai.commits.intellij.plugin

import com.github.blarc.ai.commits.intellij.plugin.settings.AppSettings2
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmClientConfiguration
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.codexCli.CodexCliClientConfiguration
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.DumbAware

class AICommitSplitButtonAction : SplitButtonAction(object : ActionGroup() {

    override fun getChildren(e: AnActionEvent?): Array<AnAction> {
        val configurations = AppSettings2.instance.llmClientConfigurations.sortedWith(
            compareBy<LlmClientConfiguration> {
                it.id != AppSettings2.instance.activeLlmClientId
            }.thenBy {
                it.name
            }
        )

        val choices = if (configurations.isNotEmpty() && configurations.none { it is CodexCliClientConfiguration }) {
            configurations + CodexCliClientConfiguration.automatic
        } else {
            configurations
        }
        val actions = mutableListOf<AnAction>()
        if (choices.isNotEmpty()) {
            actions.add(choices.first())

            if (choices.size > 1) {
                actions.add(Separator.getInstance())
            }

            actions.addAll(choices.drop(1))
        }

        return actions.toTypedArray()
    }
}), DumbAware {

    override fun getActionUpdateThread(): ActionUpdateThread {
        return ActionUpdateThread.EDT
    }
}
