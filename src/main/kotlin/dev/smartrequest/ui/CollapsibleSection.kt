package dev.smartrequest.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * A section of the left sidebar that can be collapsed to its title bar, like the Explorer sections
 * of VS Code: a chevron, a bold title, optional header buttons and a body that is hidden while the
 * section is collapsed.
 *
 * Clicking the title bar only toggles the body open or closed — it never switches the panel on the
 * right. The right pane switches when the user clicks an item *inside* the section (a request, a
 * scenario, or an MCP server), and the caller is responsible for calling [setActive] to highlight
 * the owning section at that moment.
 *
 * Sections are independent: expanding one never collapses another.
 */
class CollapsibleSection(
    private val title: String,
    /** Buttons shown on the title row, on the right of the title. */
    private val headerButtons: List<JComponent> = emptyList(),
    private val initiallyExpanded: Boolean = true,
    /** Preferred height of the body area, 0 means "whatever fits". */
    private val preferredBodyHeight: Int = 0
) : JBPanel<CollapsibleSection>(BorderLayout()) {

    private val chevron = JBLabel(if (initiallyExpanded) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight)
    private val titleLabel = JBLabel(title).apply {
        font = font.deriveFont(Font.BOLD)
    }
    private val bodyHost = JBPanel<JBPanel<*>>(BorderLayout())
    private val titleBar: JPanel

    private var body: JComponent? = null
    private var expandedState = initiallyExpanded
    private var activeState = false

    init {
        isOpaque = false
        border = JBUI.Borders.empty(2, 2)
        titleBar = buildTitleBar()
        add(titleBar, BorderLayout.NORTH)
        add(bodyHost, BorderLayout.CENTER)
        applyExpanded()
    }

    private fun buildTitleBar(): JPanel = JPanel(BorderLayout()).apply {
        isOpaque = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        border = JBUI.Borders.empty(1, 0)
        val left = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            isOpaque = false
            add(chevron)
            add(titleLabel)
        }
        val right = JPanel(FlowLayout(FlowLayout.RIGHT, 2, 0)).apply {
            isOpaque = false
            headerButtons.forEach { add(it) }
        }
        add(left, BorderLayout.WEST)
        add(right, BorderLayout.EAST)
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                // Header buttons live inside the bar; let them handle their own clicks.
                if (event.source !== this@apply) return
                toggle()
            }
        })
    }

    /** Sets the component shown when the section is expanded. */
    fun setBody(component: JComponent) {
        body?.let(bodyHost::remove)
        body = component
        bodyHost.add(component, BorderLayout.CENTER)
        bodyHost.revalidate()
        bodyHost.repaint()
        applyExpanded()
    }

    fun isExpanded(): Boolean = expandedState

    fun expand() {
        if (!expandedState) {
            expandedState = true
            applyExpanded()
        }
    }

    fun collapse() {
        if (expandedState) {
            expandedState = false
            applyExpanded()
        }
    }

    fun toggle() {
        if (expandedState) collapse() else expand()
    }

    /** Marks this section as the one whose content the right pane shows. */
    fun setActive(active: Boolean) {
        if (activeState == active) return
        activeState = active
        titleLabel.font = titleLabel.font.deriveFont(if (active) Font.BOLD else Font.PLAIN)
        titleLabel.foreground = if (active) JBUI.CurrentTheme.Link.linkColor() else null
        repaint()
    }

    fun isActive(): Boolean = activeState

    /**
     * An expanded section may grow to use any height its collapsed siblings leave behind, so a
     * single expanded section fills the sidebar. A collapsed section stays at its title-bar height.
     */
    override fun getMaximumSize(): Dimension {
        val width = super.getMaximumSize().width
        return if (expandedState) {
            Dimension(width, Int.MAX_VALUE)
        } else {
            Dimension(width, preferredSize.height)
        }
    }

    private fun applyExpanded() {
        chevron.icon = if (expandedState) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight
        bodyHost.isVisible = expandedState
        body?.isVisible = expandedState
        bodyHost.preferredSize = if (expandedState) {
            Dimension(0, preferredBodyHeight.coerceAtLeast(0))
        } else {
            Dimension(0, 0)
        }
        bodyHost.minimumSize = if (expandedState) {
            Dimension(0, JBUI.scale(MIN_BODY_HEIGHT))
        } else {
            Dimension(0, 0)
        }
        revalidate()
        repaint()
    }

    companion object {
        const val MIN_BODY_HEIGHT = 60
    }
}
