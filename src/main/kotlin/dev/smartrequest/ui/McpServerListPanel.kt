package dev.smartrequest.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.smartrequest.mcp.McpConnectionConfig
import dev.smartrequest.mcp.McpTransport
import dev.smartrequest.service.SmartRequestProjectService
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities

/**
 * The MCP section of the sidebar: the project's MCP servers and the actions that manage them.
 *
 * Selecting a server only reports it ([onSelect]); the right pane decides what to show for it. The
 * server's tools stay in [McpPanel], which is where a tool is actually called.
 */
class McpServerListPanel(
    private val project: Project,
    private val onSelect: (McpConnectionConfig) -> Unit,
    private val onEdit: () -> Unit
) : JBPanel<McpServerListPanel>(BorderLayout()), Disposable {

    private val service = project.service<SmartRequestProjectService>()
    private val model = DefaultListModel<McpConnectionConfig>()
    private val list = JBList(model).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = ServerRenderer()
        border = JBUI.Borders.empty(2)
        visibleRowCount = 6
        addListSelectionListener {
            if (rebuilding || it.valueIsAdjusting) return@addListSelectionListener
            selectedValue?.let(onSelect)
        }
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) {
                val row = locationToIndex(event.point)
                if (row < 0 || row >= model.size) return
                when {
                    SwingUtilities.isRightMouseButton(event) -> {
                        selectedIndex = row
                        showContextMenu(this@apply, event.x, event.y)
                    }

                    SwingUtilities.isLeftMouseButton(event) -> leftClicked(row)
                }
            }
        })
    }
    private val emptyLabel = JBLabel("No MCP server yet").apply {
        foreground = UIUtil.getContextHelpForeground()
        horizontalAlignment = JBLabel.CENTER
        border = JBUI.Borders.empty(4)
    }
    private val addButton = smallButton("+", "Add an MCP server") {
        onEdit()
    }
    private val moreButton = smallButton("⋯", "Manage MCP servers") { onEdit() }

    private var rebuilding = false
    private val stateListener: () -> Unit = { rebuild() }

    init {
        isOpaque = false
        border = JBUI.Borders.empty(2, 4)
        val row = JPanel(FlowLayout(FlowLayout.LEFT, 2, 0)).apply {
            isOpaque = false
            add(addButton)
            add(moreButton)
        }
        add(row, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { border = JBUI.Borders.emptyTop(2) }, BorderLayout.CENTER)
        add(emptyLabel, BorderLayout.SOUTH)
        service.addChangeListener(stateListener)
        rebuild()
    }

    private fun smallButton(text: String, tooltip: String, action: () -> Unit): JButton =
        JButton(text).apply {
            toolTipText = tooltip
            isFocusPainted = false
            margin = JBUI.insets(1, 4)
            font = font.deriveFont(Font.BOLD, font.size2D - 1f)
            preferredSize = java.awt.Dimension(JBUI.scale(26), JBUI.scale(22))
            addActionListener { action() }
        }

    fun rebuild() {
        val selectedId = list.selectedValue?.id
        rebuilding = true
        try {
            model.clear()
            val connections = service.mcpConnections()
            connections.forEach { model.addElement(it) }
            emptyLabel.isVisible = connections.isEmpty()
            val target = connections.firstOrNull { it.id == selectedId }
                ?: connections.firstOrNull()
            if (target != null) {
                list.setSelectedValue(target, true)
            } else {
                list.clearSelection()
            }
        } finally {
            rebuilding = false
        }
        // The right pane is intentionally NOT touched here: rebuilding the list follows project
        // state changes (a rename, a delete) and must not steal the right pane away from whatever
        // the user is looking at. Switching happens on an explicit click, see the mouse listener.
    }

    /** Selects [connection] without treating it as a user click. */
    fun select(connection: McpConnectionConfig?) {
        rebuilding = true
        try {
            if (connection == null) list.clearSelection() else list.setSelectedValue(connection, true)
        } finally {
            rebuilding = false
        }
    }

    fun selectedConnection(): McpConnectionConfig? = list.selectedValue

    /**
     * The left-click path, factored out of the mouse listener so tests can drive it.
     *
     * It reports the row even when it is already the selected one: the list selection listener stays
     * silent when the index does not change, and a single click must always bring the matching right
     * pane back — exactly what [ScenarioListPanel] does for scenarios.
     */
    internal fun leftClicked(row: Int) {
        if (row < 0 || row >= model.size) return
        onSelect(model.getElementAt(row))
    }

    private fun showContextMenu(anchor: JComponent, x: Int, y: Int) {
        val menu = JPopupMenu()
        menu.add(JMenuItem("Refresh").apply {
            addActionListener {
                rebuild()
            }
        })
        menu.add(JMenuItem("Edit…").apply {
            addActionListener { onEdit() }
        })
        menu.show(anchor, x, y)
    }

    /** Selects the connection with the given [id] and fires [onSelect] as a real click would. */
    internal fun selectForTest(id: String): Boolean {
        val index = (0 until model.size()).firstOrNull { model.getElementAt(it).id == id } ?: return false
        list.selectedIndex = index
        return true
    }

    override fun dispose() {
        service.removeChangeListener(stateListener)
    }

    private class ServerRenderer : javax.swing.DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
            if (value is McpConnectionConfig) {
                icon = AllIcons.Nodes.Plugin
                text = value.name
                toolTipText = when (value.transport) {
                    McpTransport.STDIO -> "STDIO: ${value.command}"
                    else -> value.url
                }
                border = JBUI.Borders.empty(2, 2)
            }
            return this
        }
    }
}