package dev.smartrequest.ui

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.impl.IdeGlassPaneImpl
import com.intellij.testFramework.EdtTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import javax.swing.JFrame
import javax.swing.JViewport

/**
 * The sidebar sections share the whole height of the panel:
 * - collapsing Scenarios and MCP gives their room to Requests, which fills the sidebar;
 * - the single remaining expanded section fills it too, whichever one it is;
 * - with all three expanded they share the leftover, and a short window still scrolls.
 */
class SidebarFillHeightUiTest : BasePlatformTestCase() {

    private lateinit var frame: JFrame
    private lateinit var panel: SmartRequestPanel

    override fun setUp() {
        super.setUp()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            panel = SmartRequestPanel(project)
            frame = JFrame("sidebar-fill").apply {
                isUndecorated = true
                // The panel's OnePixelSplitter expects the IDE's glass pane once the frame is realized.
                glassPane = IdeGlassPaneImpl(rootPane, false)
                contentPane.add(panel)
                setSize(1000, 800)
                isVisible = true
            }
            frame.validate()
        }
    }

    override fun tearDown() {
        try {
            EdtTestUtil.runInEdtAndWait<RuntimeException> {
                Disposer.dispose(panel)
                frame.dispose()
            }
        } finally {
            super.tearDown()
        }
    }

    private fun layoutAt(height: Int) {
        frame.setSize(1000, height)
        frame.validate()
    }

    private fun stack(): SidebarStackPanel {
        val stack = panel.requestsSectionForTest().parent
        assertTrue("Requests should be in the sidebar stack", stack is SidebarStackPanel)
        return stack as SidebarStackPanel
    }

    fun testRequestsFillsSidebarWhenScenariosAndMcpAreCollapsed() {
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val requests = panel.requestsSectionForTest()
            layoutAt(800)
            val before = requests.height

            panel.scenariosSectionForTest().collapse()
            panel.mcpSectionForTest().collapse()
            layoutAt(800)

            val stack = stack()
            val viewport = stack.parent as JViewport
            val scenarios = panel.scenariosSectionForTest()
            val mcp = panel.mcpSectionForTest()
            assertEquals("The stack should fill the viewport", viewport.height, stack.height)
            assertEquals(0, requests.y)
            assertEquals(
                "Requests should fill the space the collapsed sections leave",
                stack.height - scenarios.height - mcp.height,
                requests.height
            )
            assertEquals(requests.height, scenarios.y)
            assertEquals(scenarios.y + scenarios.height, mcp.y)
            assertEquals(stack.height, mcp.y + mcp.height)
            assertTrue("Requests should have grown", requests.height > before)
        }
    }

    fun testScenariosFillsSidebarWhenItIsTheOnlyExpandedSection() {
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val scenarios = panel.scenariosSectionForTest()
            panel.requestsSectionForTest().collapse()
            panel.mcpSectionForTest().collapse()
            layoutAt(800)

            val stack = stack()
            val requests = panel.requestsSectionForTest()
            val mcp = panel.mcpSectionForTest()
            assertEquals(0, requests.y)
            assertEquals(requests.height, scenarios.y)
            assertEquals(scenarios.y + scenarios.height, mcp.y)
            assertEquals(stack.height, mcp.y + mcp.height)
        }
    }

    fun testMcpFillsSidebarWhenItIsTheOnlyExpandedSection() {
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val mcp = panel.mcpSectionForTest()
            panel.requestsSectionForTest().collapse()
            panel.scenariosSectionForTest().collapse()
            layoutAt(800)

            val stack = stack()
            val requests = panel.requestsSectionForTest()
            val scenarios = panel.scenariosSectionForTest()
            assertEquals(0, requests.y)
            assertEquals(requests.height, scenarios.y)
            assertEquals(scenarios.y + scenarios.height, mcp.y)
            assertEquals(stack.height, mcp.y + mcp.height)
        }
    }

    fun testAllExpandedSectionsShareTheExtraHeight() {
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            layoutAt(1300)
            val stack = stack()
            val viewport = stack.parent as JViewport
            val requests = panel.requestsSectionForTest()
            val scenarios = panel.scenariosSectionForTest()
            val mcp = panel.mcpSectionForTest()

            assertEquals("The stack should fill the viewport", viewport.height, stack.height)
            // Expanded sections all grew beyond their preferred height, with no gap left below.
            assertTrue("Requests should grow past its preferred height", requests.height > requests.preferredSize.height)
            assertTrue("Scenarios should grow past its preferred height", scenarios.height > scenarios.preferredSize.height)
            assertTrue("MCP should grow past its preferred height", mcp.height > mcp.preferredSize.height)
            assertEquals(requests.height, scenarios.y)
            assertEquals(scenarios.y + scenarios.height, mcp.y)
            // BoxLayout can leave a pixel or two of rounding slack at the bottom.
            assertTrue(stack.height - (mcp.y + mcp.height) in 0..2)
            assertEquals(requests.height, requests.y + requests.height)
        }
    }

    fun testShortWindowScrollsInsteadOfSquashingSections() {
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            layoutAt(420)
            val stack = stack()
            val viewport = stack.parent as JViewport
            assertTrue("The stack should keep its preferred height", stack.height >= stack.preferredSize.height)
            assertTrue("The viewport should be shorter than the stack", viewport.height < stack.height)
            val requests = panel.requestsSectionForTest()
            val scenarios = panel.scenariosSectionForTest()
            val mcp = panel.mcpSectionForTest()
            assertEquals(0, requests.y)
            assertEquals(requests.height, requests.y + requests.height)
            assertEquals(requests.height, scenarios.y)
            assertEquals(scenarios.y + scenarios.height, mcp.y)
            assertEquals(stack.height, mcp.y + mcp.height)
        }
    }

}
