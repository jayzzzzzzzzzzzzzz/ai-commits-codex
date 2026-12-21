package com.github.blarc.ai.commits.intellij.plugin.settings.clients.openAi

import com.github.blarc.ai.commits.intellij.plugin.AICommitsBundle.message
import com.github.blarc.ai.commits.intellij.plugin.emptyText
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmClientPanel
import com.github.blarc.ai.commits.intellij.plugin.temperatureValidNullable
import com.intellij.icons.AllIcons
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.*
import com.intellij.ui.layout.ValidationInfoBuilder
import kotlinx.coroutines.Job
import java.awt.event.HierarchyEvent
import javax.swing.DefaultComboBoxModel
import javax.swing.event.DocumentEvent
import javax.swing.text.JTextComponent

class OpenAiClientPanel(private val clientConfiguration: OpenAiClientConfiguration) : LlmClientPanel(clientConfiguration) {
    private val tokenPasswordField = JBPasswordField()
    private val organizationIdTextField = JBTextField()
    private val topPTextField = JBTextField()
    private var refreshJob: Job? = null
    private var revision = 0

    private fun hostText() = hostComboBox.editor.item?.toString().orEmpty().trim()
    private fun modelText() = modelComboBox.editor.item?.toString().orEmpty().trim()

    override fun create() = panel {
        nameRow()
        apiHostRow()
        timeoutRow(clientConfiguration::timeout)
        tokenRow()
        apiModelRow()
        organizationIdRow()
        temperatureRow(clientConfiguration::temperature.toMutableProperty(), ValidationInfoBuilder::temperatureValidNullable)
        topPDoubleRow(topPTextField, clientConfiguration::topP.toNullableProperty())
        cleanUpRegexRow()
        verifyRow()

    }.also { panel ->
        val listener = object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                cancelRefresh()
                val current = modelText()
                modelComboBox.model = DefaultComboBoxModel<String>()
                modelComboBox.item = current
                verifyLabel.text = ""
                verifyLabel.icon = null
            }
        }
        tokenPasswordField.document.addDocumentListener(listener)
        organizationIdTextField.document.addDocumentListener(listener)
        (hostComboBox.editor.editorComponent as? JTextComponent)?.document?.addDocumentListener(listener)
        panel.addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && !panel.isShowing) cancelRefresh()
        }
    }

    private fun cancelRefresh() {
        revision++
        refreshJob?.cancel()
        refreshJob = null
    }

    // Read the live editors, including unsaved changes. Never store the token in the settings object.
    private fun snapshot(): OpenAiClientConfiguration {
        val copy = clientConfiguration.clone() as OpenAiClientConfiguration
        copy.host = hostText()
        copy.timeout = socketTimeoutTextField.text.trim().toIntOrNull() ?: 0
        copy.modelId = modelText()
        copy.organizationId = organizationIdTextField.text.trim()
        copy.temperature = temperatureTextField.text
        copy.token = String(tokenPasswordField.password).trim()
        copy.topP = topPTextField.text.toDoubleOrNull()
        return copy
    }

    override fun verifyConfiguration() {
        cancelRefresh()
        OpenAiClientService.getInstance().verifyConfiguration(snapshot(), verifyLabel)
    }

    // Read editable text even when OK is clicked before the combo box commits its selection.
    private fun Panel.apiHostRow() {
        row {
            label(message("settings.llmClient.host")).widthGroup("label")
            cell(hostComboBox)
                .applyToComponent {
                    isEditable = true
                    item = clientConfiguration.host
                }
                .onReset { hostComboBox.item = clientConfiguration.host }
                .onIsModified { hostText() != clientConfiguration.host }
                .onApply {
                    clientConfiguration.host = hostText()
                    clientConfiguration.addHost(clientConfiguration.host)
                }
                .align(Align.FILL)
                .resizableColumn()
        }
    }

    private fun Panel.apiModelRow() {
        row {
            label(message("settings.llmClient.modelId")).widthGroup("label")
            cell(modelComboBox)
                .applyToComponent {
                    isEditable = true
                    item = clientConfiguration.modelId
                }
                .onReset { modelComboBox.item = clientConfiguration.modelId }
                .onIsModified { modelText() != clientConfiguration.modelId }
                .onApply { clientConfiguration.modelId = modelText() }
                .align(Align.FILL)
                .resizableColumn()
                .comment("选择支持 Chat Completions 的文本模型，也可手动填写模型 ID。", 46)
            button("获取模型") { refresh() }.widthGroup("button")
        }
    }

    private fun refresh() {
        cancelRefresh()
        val request = revision
        verifyLabel.text = "正在获取模型…"
        verifyLabel.icon = AllIcons.General.InlineRefresh
        refreshJob = OpenAiClientService.getInstance().fetchModels(snapshot()) { ids, error ->
            if (request != revision) return@fetchModels
            if (ids == null) {
                verifyLabel.icon = AllIcons.General.InspectionsError
                verifyLabel.text = error
                return@fetchModels
            }
            val previous = modelText()
            val selected = previous.takeIf { it in ids } ?: ids.singleOrNull().orEmpty()
            modelComboBox.model = DefaultComboBoxModel(ids.toTypedArray())
            modelComboBox.item = selected
            verifyLabel.icon = AllIcons.General.InspectionsOK
            verifyLabel.text = "已获取 ${ids.size} 个模型。" + if (selected.isBlank()) "请选择文本模型。" else ""
            if (selected.isBlank() && modelComboBox.isShowing) modelComboBox.showPopup()
        }
    }

    private fun Panel.tokenRow() {
        row {
            label("API Key")
                .widthGroup("label")
            cell(tokenPasswordField)
                .bindText(getter = { "" }, setter = {
                    if (it.isNotBlank()) {
                        clientConfiguration.tokenHost = hostText()
                        OpenAiClientService.getInstance().saveToken(clientConfiguration, it)
                    }
                })
                .emptyText(if (clientConfiguration.tokenIsStored) message("settings.llmClient.token.stored") else message("settings.openAI.token.example"))
                .resizableColumn()
                .align(Align.FILL)
                // maxLineLength was eye-balled, but prevents the dialog getting wider
                .comment(message("settings.openAi.token.comment"), 50)
        }
    }

    private fun Panel.organizationIdRow() {
        row {
            label(message("settings.openAi.organizationId"))
                .widthGroup("label")
            cell(organizationIdTextField)
                .bindText(clientConfiguration::organizationId.toNonNullableProperty(""))
                .align(Align.FILL)
                .resizableColumn()
        }
    }
}
