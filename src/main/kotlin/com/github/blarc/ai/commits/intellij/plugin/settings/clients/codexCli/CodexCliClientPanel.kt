package com.github.blarc.ai.commits.intellij.plugin.settings.clients.codexCli

import com.github.blarc.ai.commits.intellij.plugin.AICommitsBundle.message
import com.github.blarc.ai.commits.intellij.plugin.settings.clients.LlmClientPanel
import com.intellij.icons.AllIcons
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.*
import kotlinx.coroutines.Job
import java.awt.event.HierarchyEvent
import javax.swing.DefaultComboBoxModel
import javax.swing.event.DocumentEvent
import javax.swing.text.JTextComponent

class CodexCliClientPanel private constructor(
    private val clientConfiguration: CodexCliClientConfiguration,
    val service: CodexCliClientService
) : LlmClientPanel(clientConfiguration) {

    private val cliPathTextField = TextFieldWithBrowseButton()
    private val timeoutTextField = JBTextField()
    private val reasoningLevelComboBox = ComboBox(CodexCliClientConfiguration.REASONING_LEVELS.toTypedArray())
    private val defaultChoice = "跟随 Codex 默认模型"
    private var available = emptyList<CodexRunner.Model>()
    private var task: Job? = null
    private var revision = 0
    private var firstShow = true

    constructor(configuration: CodexCliClientConfiguration) : this(configuration, CodexCliClientService.getInstance())

    override fun create() = panel {
        nameRow()
        cliPathRow()
        timeoutRow()
        modelRow()
        reasoningLevelRow()
        cleanUpRegexRow()
        verifyRow()
    }.also { ui ->
        cliPathTextField.textField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                cancelPending()
                showModels(emptyList())
                cliPathTextField.toolTipText = null
                verifyLabel.text = ""
                verifyLabel.icon = null
            }
        })
        (modelComboBox.editor.editorComponent as? JTextComponent)?.document?.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                updateReasoningLevelsForModel(modelText())
            }
        })
        ui.addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (!ui.isShowing) {
                    cancelPending()
                } else if (firstShow && pathText().isEmpty()) {
                    firstShow = false
                    refresh()
                }
            }
        }
    }

    private fun cancelPending() {
        revision++
        task?.cancel()
        task = null
    }

    private fun pathText(): String = cliPathTextField.text.trim().removeSurrounding("\"")
    private fun modelText(): String = modelComboBox.editor.item?.toString().orEmpty().trim()
        .takeUnless { it == defaultChoice }.orEmpty()

    private fun showModels(models: List<CodexRunner.Model>) {
        val previous = modelText()
        val effort = reasoningLevelComboBox.item
        available = models
        modelComboBox.model = DefaultComboBoxModel((listOf(defaultChoice) + models.map { it.id }).toTypedArray())
        modelComboBox.item = previous.ifBlank { defaultChoice }
        updateReasoningLevelsForModel(previous, effort)
    }

    private fun refresh() {
        cancelPending()
        val current = revision
        verifyLabel.icon = AllIcons.General.InlineRefresh
        verifyLabel.text = "正在查找 Codex 并获取模型…"
        task = service.fetchModels(pathText()) { result ->
            if (current != revision) return@fetchModels
            result.fold(onSuccess = { catalog ->
                showModels(catalog.models)
                cliPathTextField.toolTipText = catalog.executable.absolutePath
                verifyLabel.icon = AllIcons.General.InspectionsOK
                val source = if (catalog.cached) "本地缓存" else "Codex CLI"
                verifyLabel.text = "$source · ${catalog.models.size} 个模型"
                if (modelText().isNotBlank() && available.none { it.id == modelText() }) {
                    verifyLabel.text += "。当前模型不在列表中，建议重新选择。"
                }
            }, onFailure = {
                verifyLabel.icon = AllIcons.General.InspectionsError
                verifyLabel.text = it.message
            })
        }
    }

    private fun Panel.cliPathRow() {
        row {
            label(message("settings.codexCli.cliPath")).widthGroup("label")
            cell(cliPathTextField)
                .bindText({ clientConfiguration.cliPath }, { clientConfiguration.cliPath = it.trim().removeSurrounding("\"") })
                .align(Align.FILL)
                .resizableColumn()
                .comment("留空自动检测，Codex 桌面应用更新后会重新定位。也可手动指定程序。", 48)
                .applyToComponent {
                    (textField as? JBTextField)?.emptyText?.text = "自动检测 Codex CLI"
                    addBrowseFolderListener(
                        message("settings.codexCli.cliPath"), null, null,
                        FileChooserDescriptorFactory.createSingleFileDescriptor()
                    )
                }
        }
    }

    private fun Panel.timeoutRow() {
        row {
            label(message("settings.llmClient.timeout")).widthGroup("label")
            cell(timeoutTextField)
                .bindIntText(clientConfiguration::timeout)
                .resizableColumn()
                .align(Align.FILL)
                .comment(message("settings.codexCli.timeout.comment"))
        }
    }

    private fun Panel.modelRow() {
        row {
            label(message("settings.codexCli.model")).widthGroup("label")
            cell(modelComboBox)
                .applyToComponent {
                    isEditable = true
                    model = DefaultComboBoxModel(arrayOf(defaultChoice))
                    item = clientConfiguration.modelId.ifBlank { defaultChoice }
                }
                .onReset { modelComboBox.item = clientConfiguration.modelId.ifBlank { defaultChoice } }
                .onIsModified { modelText() != clientConfiguration.modelId }
                .onApply { clientConfiguration.modelId = modelText() }
                .align(Align.FILL)
                .resizableColumn()
                .comment("使用本机 Codex 登录。可选模型或手填 ID，留空跟随 CLI。", 45)
            button("获取模型") { refresh() }.widthGroup("button")
        }
    }

    private fun Panel.reasoningLevelRow() {
        row {
            label(message("settings.codexCli.reasoningLevel")).widthGroup("label")
            cell(reasoningLevelComboBox)
                .bindItem({ clientConfiguration.reasoningLevel }, {
                    if (it != null) clientConfiguration.reasoningLevel = it
                })
                .align(Align.FILL)
                .resizableColumn()
                .comment("验证会发送一条简短的测试请求，使用少量 Codex 额度。", 46)
        }
    }

    private fun updateReasoningLevelsForModel(model: String, preferred: String? = reasoningLevelComboBox.item) {
        val levels = available.firstOrNull { it.id == model }?.efforts.orEmpty()
            .ifEmpty { CodexCliClientConfiguration.REASONING_LEVELS }
        if (levels != (0 until reasoningLevelComboBox.itemCount).map { reasoningLevelComboBox.getItemAt(it) }) {
            reasoningLevelComboBox.model = DefaultComboBoxModel(levels.toTypedArray())
        }
        reasoningLevelComboBox.item = preferred?.takeIf { it in levels }
            ?: CodexCliClientConfiguration.DEFAULT_REASONING_LEVEL.takeIf { it in levels } ?: levels.first()
    }

    override fun verifyConfiguration() {
        cancelPending()
        val snapshot = clientConfiguration.clone() as CodexCliClientConfiguration
        snapshot.cliPath = pathText()
        snapshot.timeout = timeoutTextField.text.trim().toIntOrNull() ?: 0
        snapshot.modelId = modelText()
        snapshot.reasoningLevel = reasoningLevelComboBox.item ?: CodexCliClientConfiguration.DEFAULT_REASONING_LEVEL
        task = service.verify(snapshot, verifyLabel)
    }
}
