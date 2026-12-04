package dev.smartrequest.ui.dialogs

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.smartrequest.mcp.McpConnectionConfig
import dev.smartrequest.mcp.McpClient
import dev.smartrequest.mcp.McpTransport
import dev.smartrequest.service.SmartRequestProjectService
import dev.smartrequest.http.HttpHeaderNames
import dev.smartrequest.http.VariableResolver
import dev.smartrequest.ui.KeyValueTablePanel
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.util.UUID
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Dialog for managing MCP server connections: add, remove, rename, and test connectivity.
 * Follows the same pattern as [EnvironmentDialog] but is simpler because MCP connections
 * have fewer fields.
 */
class McpConnectionDialog(
    private val project: Project,
    private val service: SmartRequestProjectService
) : DialogWrapper(project, true) {

    private val connections = service.mcpConnections().map { it.deepCopy() }.toMutableList()
    private val listModel = DefaultListModel<McpConnectionConfig>()
    private val list = JBList(listModel)
    private val nameField = JBTextField()
    private val urlField = JBTextField()
    private val commandField = JBTextField()
    private val argsField = JBTextField("")
    private val transportCombo = JComboBox(McpTransport.entries.toTypedArray())
    private val timeoutField = JBTextField("30000")
    private val testButton = JButton("Test Connection", AllIcons.Actions.Execute)
    private val testLabel = JBLabel("").apply {
        foreground = UIUtil.getContextHelpForeground()
        font = font.deriveFont(Font.ITALIC, font.size2D - 1f)
    }
    private val headersPanel = KeyValueTablePanel(
        showLegend = false,
        keySuggestions = HttpHeaderNames.COMMON
    )
    private val removeButton = JButton("Remove")
    private var selected: McpConnectionConfig? = null
    private var loading = true

    private var testing = false

    init {
        title = "MCP Connections"
        setOKButtonText("OK")
        connections.forEach { listModel.addElement(it) }
        init()
        if (listModel.size() > 0) list.selectedIndex = 0
        // Placeholder text for command examples.
        commandField.emptyText.text = "npx"
        argsField.emptyText.text = "-y @modelcontextprotocol/server-filesystem /path/to/dir"
    }

    override fun createCenterPanel(): JComponent {
        list.cellRenderer = ConnectionRenderer()
        list.preferredSize = Dimension(JBUI.scale(220), JBUI.scale(360))
        list.addListSelectionListener {
            if (it.valueIsAdjusting) return@addListSelectionListener
            loadSelected()
        }

        val addButton = JButton("Add")
        addButton.addActionListener { addConnection() }
        removeButton.addActionListener { removeConnection() }

        val left = JBPanel<JBPanel<*>>(BorderLayout(0, 6)).apply {
            border = JBUI.Borders.emptyRight(12)
            add(JBScrollPane(list), BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
                isOpaque = false
                add(addButton)
                add(removeButton)
            }, BorderLayout.NORTH)
        }

        nameField.document.addDocumentListener(documentListener {
            if (loading) return@documentListener
            selected?.name = nameField.text
            list.repaint()
        })
        urlField.document.addDocumentListener(documentListener {
            if (loading) return@documentListener
            selected?.url = urlField.text
        })
        commandField.document.addDocumentListener(documentListener {
            if (loading) return@documentListener
            selected?.command = commandField.text
        })
        argsField.document.addDocumentListener(documentListener {
            if (loading) return@documentListener
            selected?.args = argsField.text.split(" ").filter { it.isNotBlank() }
        })
        timeoutField.document.addDocumentListener(documentListener {
            if (loading) return@documentListener
            selected?.timeoutMs = timeoutField.text.toIntOrNull() ?: McpConnectionConfig.DEFAULT_TIMEOUT_MS
        })
        transportCombo.addActionListener {
            if (loading) return@addActionListener
            selected?.transport = transportCombo.selectedItem as? McpTransport
                ?: McpTransport.STREAMABLE_HTTP
            updateTransportFields()
        }
        testButton.addActionListener { testCurrentConnection() }

        val testRow = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            isOpaque = false
            add(testButton)
            add(testLabel)
        }

        val headersHint = JBLabel("Extra headers sent on every request (e.g. Authorization: Bearer …)").apply {
            foreground = UIUtil.getContextHelpForeground()
        }

        val form = FormBuilder.createFormBuilder()
            .addLabeledComponent(JBLabel("Name").apply { font = font.deriveFont(Font.BOLD) }, nameField)
            .addLabeledComponent(JBLabel("Transport").apply { font = font.deriveFont(Font.BOLD) }, transportCombo)
            .addLabeledComponent(JBLabel("URL").apply { font = font.deriveFont(Font.BOLD) }, urlField)
            .addLabeledComponent(JBLabel("Command").apply { font = font.deriveFont(Font.BOLD) }, commandField)
            .addLabeledComponent(JBLabel("Args").apply { font = font.deriveFont(Font.BOLD) }, argsField)
            .addLabeledComponent(JBLabel("Timeout ms").apply { font = font.deriveFont(Font.BOLD) }, timeoutField)
            .addVerticalGap(4)
            .addComponent(headersHint)
            .addComponentFillVertically(headersPanel, 4)
            .addVerticalGap(8)
            .addComponent(testRow)
            .panel
        form.border = JBUI.Borders.emptyLeft(4)

        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(10)
            preferredSize = Dimension(JBUI.scale(780), JBUI.scale(580))
            add(left, BorderLayout.WEST)
            add(form, BorderLayout.CENTER)
        }
    }

    private fun updateTransportFields() {
        val isStdio = (transportCombo.selectedItem as? McpTransport) == McpTransport.STDIO
        urlField.isEnabled = !isStdio
        commandField.isEnabled = isStdio
        argsField.isEnabled = isStdio
    }

    private fun loadSelected() {
        val connection = list.selectedValue
        selected = connection
        loading = true
        try {
            if (connection == null) {
                nameField.text = ""
                urlField.text = ""
                commandField.text = ""
                argsField.text = ""
                timeoutField.text = ""
                nameField.isEnabled = false
                urlField.isEnabled = false
                commandField.isEnabled = false
                argsField.isEnabled = false
                timeoutField.isEnabled = false
                transportCombo.isEnabled = false
                headersPanel.bind(mutableListOf())
            } else {
                nameField.isEnabled = true
                urlField.isEnabled = true
                commandField.isEnabled = true
                argsField.isEnabled = true
                timeoutField.isEnabled = true
                transportCombo.isEnabled = true
                nameField.text = connection.name
                urlField.text = connection.url
                commandField.text = connection.command
                argsField.text = connection.args.joinToString(" ")
                timeoutField.text = connection.timeoutMs.toString()
                transportCombo.selectedItem = connection.transport
                headersPanel.bind(connection.headers)
                updateTransportFields()
            }
        } finally {
            loading = false
        }
        updateButtons()
    }

    private fun addConnection() {
        val connection = McpConnectionConfig(
            id = UUID.randomUUID().toString(),
            name = uniqueName("MCP Server"),
            url = "http://localhost:8080/mcp"
        )
        connections.add(connection)
        listModel.addElement(connection)
        list.selectedIndex = listModel.size() - 1
        nameField.requestFocusInWindow()
        nameField.selectAll()
        updateButtons()
    }

    private fun removeConnection() {
        val connection = selected ?: return
        val index = connections.indexOf(connection)
        if (index < 0) return
        connections.removeAt(index)
        listModel.remove(index)
        if (listModel.size() > 0) list.selectedIndex = minOf(index, listModel.size() - 1)
        updateButtons()
    }

    private fun updateButtons() {
        removeButton.isEnabled = selected != null
    }

    private fun testCurrentConnection() {
        val connection = selected ?: return
        if (testing) return
        testing = true
        testButton.isEnabled = false
        testLabel.text = "Testing ${connection.name}…"
        testLabel.foreground = UIUtil.getContextHelpForeground()

        val client = McpClient(
            variables = VariableResolver.environmentVariables(service.activeEnvironment()),
            functions = service.functionRegistry()
        )
        client.discoverAndInitialize(connection)
            .thenAccept { endpoint ->
                if (!isVisible || !testing) return@thenAccept
                val target = if (connection.transport == McpTransport.STREAMABLE_HTTP) {
                    connection.url.take(40)
                } else {
                    endpoint.take(40)
                }
                testLabel.text = "${connection.name} initialized ($target…)"
                testLabel.foreground = JBUI.CurrentTheme.Link.linkColor()
                testing = false
                testButton.isEnabled = true
            }
            .exceptionally { error ->
                if (!isVisible || !testing) return@exceptionally null
                val message = McpClient.describeError(error ?: Exception("Unknown error"))
                testLabel.text = "Failed: $message"
                testLabel.foreground = com.intellij.ui.JBColor.RED
                testing = false
                testButton.isEnabled = true
                null
            }
    }

    private fun uniqueName(base: String): String {
        if (connections.none { it.name == base }) return base
        var index = 2
        while (connections.any { it.name == "$base $index" }) index++
        return "$base $index"
    }

    override fun doValidate(): ValidationInfo? {
        headersPanel.commitPendingEdit()
        val blank = connections.firstOrNull { it.name.isBlank() }
        if (blank != null) {
            return ValidationInfo("Connection name must not be empty", nameField)
        }
        val duplicate = connections.groupBy { it.name.trim().lowercase() }
            .entries.firstOrNull { it.value.size > 1 }
        if (duplicate != null) {
            return ValidationInfo(
                "Connection name '${duplicate.value.first().name}' is duplicated",
                nameField
            )
        }
        connections.forEach { connection ->
            if (connection.transport != McpTransport.STDIO && connection.url.isBlank()) {
                return ValidationInfo(
                    "URL must not be empty for HTTP connections (${connection.name})",
                    urlField
                )
            }
        }
        return null
    }

    override fun doOKAction() {
        headersPanel.commitPendingEdit()
        if (connections.isEmpty()) return
        connections.forEach { it.normalize() }
        service.state().mcpConnections.clear()
        service.state().mcpConnections.addAll(connections)
        service.notifyChanged()
        super.doOKAction()
    }

    override fun dispose() {
        testing = false
        super.dispose()
    }

    private fun documentListener(action: () -> Unit): DocumentListener = object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent) = action()
        override fun removeUpdate(e: DocumentEvent) = action()
        override fun changedUpdate(e: DocumentEvent) = action()
    }

    private class ConnectionRenderer : ColoredListCellRenderer<McpConnectionConfig>() {
        override fun customizeCellRenderer(
            list: JList<out McpConnectionConfig>,
            value: McpConnectionConfig?,
            index: Int,
            selected: Boolean,
            hasFocus: Boolean
        ) {
            if (value == null) return
            icon = AllIcons.Nodes.Plugin
            append(value.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
            val detail = when (value.transport) {
                McpTransport.STREAMABLE_HTTP, McpTransport.LEGACY_SSE -> value.url.take(50)
                McpTransport.STDIO -> value.command.ifBlank { "stdio" }
            }
            append("  $detail", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
            border = JBUI.Borders.empty(4, 2)
        }
    }
}