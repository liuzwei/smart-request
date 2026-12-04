package dev.smartrequest.ui

import com.intellij.icons.AllIcons
import com.intellij.json.JsonFileType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.ui.EditorTextField
import com.intellij.ui.JBColor
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.smartrequest.http.VariableResolver
import dev.smartrequest.mcp.McpClient
import dev.smartrequest.mcp.McpConnectionConfig
import dev.smartrequest.mcp.McpToolDef
import dev.smartrequest.service.SmartRequestProjectService
import dev.smartrequest.ui.dialogs.McpConnectionDialog
import dev.smartrequest.util.JsonPrettyPrinter
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.MouseAdapter
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseEvent
import java.util.concurrent.CancellationException
import javax.swing.DefaultComboBoxModel
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.JSplitPane
import javax.swing.ListCellRenderer
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities

/**
 * MCP tool testing panel: pick a connection, browse tools, call them and inspect the result.
 *
 * Layout (top to bottom):
 * - Toolbar: connection selector, refresh tools button, edit connections button
 * - Split pane: tools list (left) | call area + response (right)
 *   - Left: filterable list of tools
 *   - Right: tool name label, arguments editor, Call button, response viewer
 */
class McpPanel(
    private val project: Project
) : JBPanel<McpPanel>(BorderLayout()), com.intellij.openapi.Disposable {

    private val service = project.service<SmartRequestProjectService>()

    /**
     * Clients created for in-flight operations. A client captures the environment variables at the
     * moment it is built, so a long-lived one would keep resolving templates against a stale
     * environment: a token extracted by an HTTP request afterwards would not resolve. Building one
     * per operation is cheap (an executor and a transport), and [dispose] cancels whatever is left.
     */
    private val activeClients = java.util.concurrent.CopyOnWriteArrayList<McpClient>()

    private fun newClient(): McpClient {
        val client = McpClient(
            variables = VariableResolver.environmentVariables(service.activeEnvironment()),
            functions = service.functionRegistry()
        )
        activeClients.add(client)
        return client
    }

    private fun releaseClient(client: McpClient) {
        activeClients.remove(client)
    }

    // --- toolbar ---
    private val activeConnectionLabel = JBLabel("").apply {
        font = font.deriveFont(Font.BOLD)
    }
    private val refreshToolsButton = JButton("Refresh", AllIcons.Actions.Refresh)
    private val progressBar = JProgressBar().apply {
        isIndeterminate = true
        isVisible = false
        preferredSize = Dimension(JBUI.scale(72), JBUI.scale(18))
    }

    // --- tools list ---
    private val toolsModel = DefaultListModel<McpToolDef>()
    private val toolsList = JBList(toolsModel).apply {
        cellRenderer = ToolCellRenderer()
        // Rows are two lines tall, so let every cell report its own height.
        fixedCellHeight = -1
    }
    private val toolsFilter = JBTextField().apply {
        emptyText.text = "Filter tools"
    }

    // --- call area ---
    /** Header above the arguments editor; replaces the old tool name/description block. */
    private val paramsLabel = JBLabel("Request Parameters").apply {
        font = font.deriveFont(Font.BOLD)
    }
    private val argumentsEditor = JBTextArea(6, 50).apply {
        text = "{}"
        lineWrap = true
        wrapStyleWord = true
    }
    private val callButton = JButton("Call Tool", AllIcons.Actions.Execute).apply {
        isEnabled = false
    }
    private val cancelButton = JButton("Cancel").apply {
        isVisible = false
    }
    /** Pretty-prints the arguments editor, the same way the HTTP body editor formats JSON. */
    private val formatParamsButton = JButton("Format").apply {
        toolTipText = "Reformat the JSON arguments"
        addActionListener { formatArguments() }
    }
    private val statusLabel = JBLabel("").apply {
        foreground = UIUtil.getContextHelpForeground()
    }

    // --- response ---
    private val prettyCheck = JCheckBox("Pretty JSON", true).apply {
        isOpaque = false
        addActionListener { renderResponse() }
    }
    private val wrapCheck = JCheckBox("Wrap lines", false).apply {
        isOpaque = false
        addActionListener { applyWrap() }
    }
    private val foldButton = JButton("Fold").apply {
        toolTipText = "Fold / unfold JSON structures"
        isEnabled = false
        addActionListener { toggleFolding() }
    }
    private val copyResponseButton = JButton("Copy").apply {
        toolTipText = "Copy the response to the clipboard"
        isEnabled = false
        addActionListener { copyResponse() }
    }
    private val responseEditor = EditorTextField("", project, JsonFileType.INSTANCE).apply {
        setOneLineMode(false)
        setViewer(true)
        border = JBUI.Borders.customLine(JBColor.border())
        addSettingsProvider { editor ->
            editor.setVerticalScrollbarVisible(true)
            responseEditorScrollPane(editor)?.let { scrollPane ->
                scrollPane.verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
                scrollPane.horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED
            }
        }
    }

    /**
     * The response exactly as the server sent it (the compacted `content` array). Kept so the
     * `Pretty JSON` toggle can switch between the formatted view and the original text without
     * another call.
     */
    private var rawResponse: String = ""

    /** Same fold behaviour as the HTTP response body, shared through [JsonEditorFolding]. */
    private val folding = JsonEditorFolding(responseEditor)

    private var selectedTool: McpToolDef? = null
    private var loadingTools = false
    private var calling = false
    /** The client of the tool call that is running right now, so Cancel can abort it. */
    private var currentClient: McpClient? = null

    init {
        border = JBUI.Borders.empty(4)
        add(buildToolbar(), BorderLayout.NORTH)
        add(buildSplitter(), BorderLayout.CENTER)

        toolsList.addListSelectionListener {
            if (it.valueIsAdjusting) return@addListSelectionListener
            selectTool(toolsList.selectedValue)
        }
        toolsList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount == 2 && SwingUtilities.isLeftMouseButton(event)) {
                    toolsList.selectedValue?.let { callCurrentTool() }
                }
            }
        })
        toolsFilter.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = filterTools()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = filterTools()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = filterTools()
        })
        callButton.addActionListener { callCurrentTool() }
        cancelButton.addActionListener { cancelCall() }
    }

    private fun buildToolbar(): JPanel {
        val toolbar = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(0, 4, 4, 4)
            isOpaque = false
        }

        refreshToolsButton.addActionListener { refreshTools() }

        val left = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            isOpaque = false
            add(activeConnectionLabel)
            add(refreshToolsButton)
            add(progressBar)
        }
        toolbar.add(left, BorderLayout.WEST)
        return toolbar
    }

    /** Called by the parent when the user picks a connection in the sidebar. */
    fun setActiveConnection(connection: McpConnectionConfig?) {
        val sameConnection = currentConnection?.id == connection?.id
        currentConnection = connection
        activeConnectionLabel.text = connection?.name ?: "No connection"
        when {
            connection == null -> {
                toolsModel.clear()
                allToolsCache = emptyList()
                statusLabel.text = ""
            }
            // A click on the already loaded server must not trigger a second network round trip:
            // the click handler and the list selection listener both report the same selection.
            !sameConnection || allToolsCache.isEmpty() -> refreshTools()
        }
    }

    private var currentConnection: McpConnectionConfig? = null

    private fun buildSplitter(): JComponent {
        // Left: tools list. The section title and the filter share the NORTH area, so they are
        // stacked in one panel — adding both to NORTH would let the second replace the first.
        val toolsHeader = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
            isOpaque = false
            add(JBLabel("Tools").apply { font = font.deriveFont(Font.BOLD) }, BorderLayout.NORTH)
            add(toolsFilter, BorderLayout.CENTER)
        }
        val toolsPanel = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
            border = JBUI.Borders.empty(0, 4, 0, 4)
            add(toolsHeader, BorderLayout.NORTH)
            add(JBScrollPane(toolsList).apply { border = JBUI.Borders.emptyTop(4) }, BorderLayout.CENTER)
            minimumSize = Dimension(JBUI.scale(180), JBUI.scale(100))
        }

        // Right: call area + response
        val callPanel = buildCallPanel()
        val responsePanel = buildResponsePanel()

        val rightSplit = OnePixelSplitter(true, 0.45f).apply {
            firstComponent = callPanel
            secondComponent = responsePanel
            dividerWidth = 1
        }

        return OnePixelSplitter(false, 0.33f).apply {
            firstComponent = toolsPanel
            secondComponent = rightSplit
            dividerWidth = 1
        }
    }

    private fun buildCallPanel(): JPanel {
        val panel = JBPanel<JBPanel<*>>(BorderLayout(0, 6)).apply {
            border = JBUI.Borders.empty(0, 6, 6, 6)
        }

        val buttonRow = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            isOpaque = false
            add(callButton)
            add(cancelButton)
            add(formatParamsButton)
            add(statusLabel)
        }

        // The selected tool is named in the left list, so the call area only labels the editor.
        panel.add(paramsLabel, BorderLayout.NORTH)
        panel.add(JBScrollPane(argumentsEditor).apply {
            border = JBUI.Borders.customLine(JBColor.border())
            preferredSize = Dimension(JBUI.scale(300), JBUI.scale(120))
        }, BorderLayout.CENTER)
        panel.add(buttonRow, BorderLayout.SOUTH)
        return panel
    }

    private fun buildResponsePanel(): JPanel {
        val panel = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
            border = JBUI.Borders.empty(0, 4, 4, 6)
        }
        val header = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(JBLabel("Response").apply { font = font.deriveFont(Font.BOLD) }, BorderLayout.WEST)
            add(
                JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
                    isOpaque = false
                    add(foldButton)
                    add(prettyCheck)
                    add(wrapCheck)
                    add(copyResponseButton)
                },
                BorderLayout.EAST
            )
        }
        panel.add(header, BorderLayout.NORTH)
        panel.add(responseEditor, BorderLayout.CENTER)
        return panel
    }

    // ---------------------------------------------------------------- formatting

    /**
     * Re-indents the arguments editor. Invalid JSON leaves the text untouched and explains why, so a
     * half-typed object is never destroyed by pressing Format.
     */
    private fun formatArguments() {
        val text = argumentsEditor.text
        if (text.isBlank()) {
            setStatusWarning(null)
            return
        }
        val formatted = JsonPrettyPrinter.prettyPrintOrNull(text)
        if (formatted == null) {
            setStatusWarning("Arguments are not valid JSON.")
        } else {
            argumentsEditor.text = formatted
            setStatusWarning(null)
        }
    }

    /** Shows [rawResponse] formatted or as-is, following the Pretty JSON checkbox. */
    private fun renderResponse() {
        val raw = rawResponse
        // A document swap invalidates the old fold regions, so drop them before writing the text.
        folding.clear()
        responseEditor.text = if (prettyCheck.isSelected) formatResponse(raw) else raw
        responseEditor.setCaretPosition(0)
        copyResponseButton.isEnabled = raw.isNotBlank()
        val foldable = raw.isNotBlank() && looksLikeJsonArray(raw)
        foldButton.isEnabled = foldable
        if (!foldable) {
            foldButton.text = "Fold"
            return
        }
        // The editor is created lazily; folds can only be added once it exists.
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater
            folding.install()
            applyWrap()
            updateFoldButton()
        }
    }

    private fun toggleFolding() {
        folding.toggle()
        updateFoldButton()
    }

    private fun updateFoldButton() {
        foldButton.text = if (folding.isCollapsed()) "Unfold" else "Fold"
    }

    private fun applyWrap() {
        responseEditor.getEditor(true)?.settings?.isUseSoftWraps = wrapCheck.isSelected
    }

    /** Cheap shape check: only JSON objects and arrays are worth folding. */
    private fun looksLikeJsonArray(raw: String): Boolean {
        val trimmed = raw.trimStart()
        return trimmed.startsWith("{") || trimmed.startsWith("[")
    }

    private fun copyResponse() {
        val text = responseEditor.text
        if (text.isBlank()) return
        CopyPasteManager.getInstance().setContents(StringSelection(text))
        statusLabel.text = "Response copied to clipboard"
        statusLabel.foreground = UIUtil.getContextHelpForeground()
    }

    // ---------------------------------------------------------------- actions

    private fun refreshTools() {
        val connection = currentConnection ?: return
        if (loadingTools) return
        loadingTools = true
        setBusy(true)
        toolsModel.clear()
        statusLabel.text = ""

        val client = newClient()
        client.listTools(connection)
            .whenComplete { tools, error ->
                ApplicationManager.getApplication().invokeLater {
                    releaseClient(client)
                    loadingTools = false
                    setBusy(false)
                    if (error != null) {
                        val cause = McpClient.describeError(error)
                        if (cause != "Cancelled") {
                            setStatusWarning("Could not list tools: $cause")
                        }
                        return@invokeLater
                    }
                    val tools = tools ?: emptyList()
                    allToolsCache = tools
                    toolsModel.clear()
                    tools.forEach { toolsModel.addElement(it) }
                    statusLabel.text = "${toolsModel.size()} tool(s) loaded"
                    statusLabel.foreground = UIUtil.getContextHelpForeground()
                }
            }
    }

    private fun selectTool(tool: McpToolDef?) {
        selectedTool = tool
        if (tool == null) {
            paramsLabel.text = "Request Parameters"
            argumentsEditor.text = "{}"
            callButton.isEnabled = false
            return
        }
        paramsLabel.text = "Request Parameters · ${tool.name}"

        // Generate a template from the inputSchema if available.
        argumentsEditor.text = generateArgsTemplate(tool)
        callButton.isEnabled = true
    }

    private fun generateArgsTemplate(tool: McpToolDef): String {
        val schema = tool.inputSchema
        if (schema.isEmpty()) return "{}"
        val properties = schema["properties"] as? Map<*, *> ?: return "{}"
        if (properties.isEmpty()) return "{}"

        val entries = LinkedHashMap<String, Any?>()
        properties.forEach { (key, value) ->
            val prop = value as? Map<*, *> ?: return@forEach
            val default = when (prop["type"]) {
                "string" -> "\"\""
                "number", "integer" -> "0"
                "boolean" -> "false"
                "array" -> "[]"
                "object" -> "{}"
                else -> "\"\""
            }
            entries[key.toString()] = default
        }
        return JsonPrettyPrinter.prettyPrintOrNull(entriesToJson(entries)) ?: entriesToJson(entries)
    }

    private fun entriesToJson(entries: LinkedHashMap<String, Any?>): String {
        val sb = StringBuilder("{\n")
        entries.entries.forEachIndexed { index, (key, value) ->
            sb.append("  \"$key\": $value")
            if (index < entries.size - 1) sb.append(",")
            sb.append("\n")
        }
        sb.append("}")
        return sb.toString()
    }

    private fun callCurrentTool() {
        val tool = selectedTool ?: return
        val connection = currentConnection ?: return
        if (calling) return
        calling = true
        setCalling(true)
        setStatusWarning(null)
        rawResponse = ""
        renderResponse()

        val client = newClient()
        currentClient = client
        client.callTool(connection, tool.name, argumentsEditor.text)
            .whenComplete { result, error ->
                ApplicationManager.getApplication().invokeLater {
                    releaseClient(client)
                    if (currentClient === client) currentClient = null
                    calling = false
                    setCalling(false)
                    if (error != null) {
                        val cause = McpClient.describeError(error)
                        if (cause == "Cancelled") return@invokeLater
                        setStatusWarning(cause)
                        rawResponse = "Error: $cause"
                        // The error text is not JSON: show it verbatim and drop any fold state.
                        folding.clear()
                        responseEditor.text = rawResponse
                        copyResponseButton.isEnabled = true
                        foldButton.isEnabled = false
                        foldButton.text = "Fold"
                        return@invokeLater
                    }
                    if (result == null) return@invokeLater
                    rawResponse = result.contentJson
                    renderResponse()
                    val durationText = "${result.durationMs}ms"
                    statusLabel.text = if (result.successful) {
                        "OK - $durationText"
                    } else {
                        "Failed - $durationText"
                    }
                    statusLabel.foreground = if (result.successful) {
                        UIUtil.getContextHelpForeground()
                    } else {
                        JBColor.RED
                    }
                }
            }
    }

    private fun formatResponse(json: String): String {
        if (json.isBlank()) return json
        return try {
            JsonPrettyPrinter.prettyPrintOrNull(json) ?: json
        } catch (_: Exception) {
            json
        }
    }

    private fun cancelCall() {
        currentClient?.let { client ->
            client.cancelAll()
            releaseClient(client)
        }
        currentClient = null
        calling = false
        setCalling(false)
        setStatusWarning("Cancelled")
    }

    private var allToolsCache: List<McpToolDef> = emptyList()

    private fun filterTools() {
        val query = toolsFilter.text.trim().lowercase()
        val filtered = if (query.isEmpty()) {
            allToolsCache
        } else {
            allToolsCache.filter { tool ->
                tool.name.lowercase().contains(query) ||
                    tool.description.lowercase().contains(query)
            }
        }
        toolsModel.clear()
        filtered.forEach { toolsModel.addElement(it) }
    }

    // ---------------------------------------------------------------- UI helpers

    private fun setBusy(busy: Boolean) {
        progressBar.isVisible = busy
        refreshToolsButton.isEnabled = !busy
    }

    private fun setCalling(active: Boolean) {
        callButton.isVisible = !active
        cancelButton.isVisible = active
        argumentsEditor.isEnabled = !active
        toolsList.isEnabled = !active
        refreshToolsButton.isEnabled = !active
    }

    private fun setStatusWarning(message: String?) {
        if (message == null) {
            statusLabel.text = ""
            return
        }
        statusLabel.text = message
        statusLabel.foreground = JBColor.RED
    }

    private fun responseEditorScrollPane(editor: com.intellij.openapi.editor.Editor): javax.swing.JScrollPane? {
        var parent: java.awt.Container? = editor.component.parent
        while (parent != null) {
            if (parent is javax.swing.JScrollPane) return parent
            parent = parent.parent
        }
        return null
    }

    // Test hooks.

    /** @deprecated The connection combo was removed; the sidebar now selects the connection. */
    internal fun connectionComboForTest(): JComboBox<*> = JComboBox<String>()
    internal fun toolsListForTest(): JList<McpToolDef> = toolsList
    internal fun responseTextForTest(): String = responseEditor.text
    internal fun paramsLabelForTest(): String = paramsLabel.text
    internal fun argumentsTextForTest(): String = argumentsEditor.text
    internal fun setArgumentsTextForTest(text: String) {
        argumentsEditor.text = text
    }

    internal fun formatArgumentsForTest() = formatArguments()

    /** Feeds a response through the same rendering path a real call uses, without a network round. */
    internal fun showRawResponseForTest(raw: String) {
        rawResponse = raw
        renderResponse()
    }

    internal fun setPrettyForTest(enabled: Boolean) {
        prettyCheck.isSelected = enabled
        renderResponse()
    }

    internal fun copyResponseForTest() = copyResponse()
    internal fun copyEnabledForTest(): Boolean = copyResponseButton.isEnabled
    internal fun foldEnabledForTest(): Boolean = foldButton.isEnabled
    internal fun foldTextForTest(): String = foldButton.text

    /**
     * Renders one tool row and returns the two visible lines plus whether the name is bold.
     * Used by [dev.smartrequest.ui.McpToolListUiTest] to pin the two-line layout.
     */
    internal fun renderToolRowForTest(tool: McpToolDef): RenderedToolRow {
        val cell = toolsList.cellRenderer.getListCellRendererComponent(toolsList, tool, 0, false, false)
        val labels = ArrayList<JLabel>()
        fun collect(container: java.awt.Container) {
            container.components.forEach { child ->
                if (child is JLabel && child.isVisible) labels += child
                if (child is java.awt.Container) collect(child)
            }
        }
        if (cell is java.awt.Container) collect(cell)
        val texts = labels.map { it.text }.filter { it.isNotEmpty() }
        return RenderedToolRow(
            name = texts.getOrNull(0).orEmpty(),
            description = texts.getOrNull(1).orEmpty(),
            nameIsBold = labels.firstOrNull()?.font?.isBold == true
        )
    }

    internal data class RenderedToolRow(
        val name: String,
        val description: String,
        val nameIsBold: Boolean
    )

    override fun dispose() {
        currentClient = null
        activeClients.forEach { it.cancelAll() }
        activeClients.clear()
    }

    /**
     * Two-line cell for the tools list: the tool name in bold on the first line, a single-line
     * excerpt of its description below. The full description stays available as a tooltip, so long
     * MCP descriptions no longer stretch the row or hide the name.
     */
    private class ToolCellRenderer : JPanel(BorderLayout()), ListCellRenderer<McpToolDef> {

        private val nameLabel = JBLabel().apply {
            font = font.deriveFont(Font.BOLD)
        }
        private val descLabel = JBLabel().apply {
            foreground = UIUtil.getContextHelpForeground()
            font = font.deriveFont(font.size2D - 1f)
        }

        init {
            isOpaque = true
            border = JBUI.Borders.empty(3, 4)
            val text = JPanel(BorderLayout(0, 1)).apply {
                isOpaque = false
                add(nameLabel, BorderLayout.NORTH)
                add(descLabel, BorderLayout.CENTER)
            }
            add(text, BorderLayout.CENTER)
        }

        override fun getListCellRendererComponent(
            list: JList<out McpToolDef>?,
            value: McpToolDef?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            // Follow the list's own colours: they already account for the active theme.
            background = if (isSelected) {
                list?.selectionBackground ?: UIUtil.getListSelectionBackground(true)
            } else {
                list?.background ?: UIUtil.getListBackground()
            }
            val foreground = if (isSelected) {
                list?.selectionForeground ?: UIUtil.getListSelectionForeground(true)
            } else {
                UIUtil.getLabelForeground()
            }

            if (value == null) {
                nameLabel.text = ""
                descLabel.text = ""
                descLabel.isVisible = false
                toolTipText = null
            } else {
                nameLabel.text = value.name
                nameLabel.foreground = foreground
                val description = oneLine(value.description)
                descLabel.text = description
                descLabel.foreground = if (isSelected) foreground else UIUtil.getContextHelpForeground()
                descLabel.isVisible = description.isNotEmpty()
                toolTipText = value.description.ifBlank { value.name }
            }
            return this
        }

        /** Collapses newlines and runs of spaces so the excerpt always fits one line. */
        private fun oneLine(text: String): String =
            text.replace(Regex("\\s+"), " ").trim()
    }
}