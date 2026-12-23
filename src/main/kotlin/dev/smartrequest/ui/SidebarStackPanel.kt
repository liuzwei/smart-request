package dev.smartrequest.ui

import java.awt.Dimension
import java.awt.Rectangle
import javax.swing.JPanel
import javax.swing.JViewport
import javax.swing.Scrollable
import javax.swing.SwingConstants

/**
 * Vertical stack of the sidebar sections and the scroll pane's view.
 *
 * When the viewport is taller than the sections need, the stack is stretched to the viewport height
 * so the extra room goes to the expanded sections (see [CollapsibleSection.getMaximumSize]).
 * When the sections need more room than the viewport has, the stack keeps its preferred height and
 * the scroll pane scrolls instead of squashing them.
 */
internal class SidebarStackPanel : JPanel(), Scrollable {

    init {
        isOpaque = false
    }

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    override fun getScrollableUnitIncrement(
        visibleRect: Rectangle,
        orientation: Int,
        direction: Int
    ): Int = 16

    override fun getScrollableBlockIncrement(
        visibleRect: Rectangle,
        orientation: Int,
        direction: Int
    ): Int = if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width

    override fun getScrollableTracksViewportWidth(): Boolean = true

    override fun getScrollableTracksViewportHeight(): Boolean {
        val viewport = parent as? JViewport ?: return false
        return viewport.height >= preferredSize.height
    }
}
