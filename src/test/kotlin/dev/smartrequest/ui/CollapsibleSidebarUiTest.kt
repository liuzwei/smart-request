package dev.smartrequest.ui

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.EdtTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.smartrequest.mcp.McpConnectionConfig
import dev.smartrequest.service.SmartRequestProjectService

/**
 * ## Rules
 *
 * - Title bar click = toggle only, never switches the right pane.
 * - Click an item inside a section = mark that section active + switch the right pane.
 * - Sections are independent.
 */
class CollapsibleSidebarUiTest : BasePlatformTestCase() {

    private fun newPanel(): SmartRequestPanel =
        EdtTestUtil.runInEdtAndGet<SmartRequestPanel, RuntimeException> { SmartRequestPanel(project) }

    // ---------------------------------------------------------------- initial state

    fun testAllThreeSectionsStartExpandedAndRequestsIsActive() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            assertTrue(panel.requestsSectionForTest().isExpanded())
            assertTrue(panel.scenariosSectionForTest().isExpanded())
            assertTrue(panel.mcpSectionForTest().isExpanded())
            assertTrue(panel.requestsSectionForTest().isActive())
            assertFalse(panel.scenariosSectionForTest().isActive())
            assertFalse(panel.mcpSectionForTest().isActive())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    // ---------------------------------------------------------------- title bar = toggle only

    fun testSectionCanBeCollapsedAndExpandedAgain() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val section = panel.requestsSectionForTest()
            section.collapse()
            assertFalse(section.isExpanded())
            section.expand()
            assertTrue(section.isExpanded())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testCollapsingRequestsDoesNotSwitchRightPane() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val service = project.service<SmartRequestProjectService>()
            service.addScenario("Flow")
            panel.scenarioListForTest().select(service.scenarios().first().id)
            assertEquals("scenario", panel.contentCardForTest())
            panel.requestsSectionForTest().collapse()
            assertEquals("scenario", panel.contentCardForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testCollapsingMcpDoesNotStealFocus() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val initial = panel.contentCardForTest()
            panel.mcpSectionForTest().collapse()
            assertEquals(initial, panel.contentCardForTest())
            panel.mcpSectionForTest().expand()
            assertEquals(initial, panel.contentCardForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    // ---------------------------------------------------------------- item click = right pane switch

    fun testClickingRequestActivatesRequests() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            assertTrue(panel.requestsSectionForTest().isActive())
            assertEquals("request", panel.contentCardForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testClickingScenarioSwitchesRightPane() {
        val service = project.service<SmartRequestProjectService>()
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val scenario = service.addScenario("Flow")
            panel.scenarioListForTest().select(scenario.id)
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            assertTrue(panel.scenariosSectionForTest().isActive())
            assertFalse(panel.requestsSectionForTest().isActive())
            assertEquals("scenario", panel.contentCardForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    // ---------------------------------------------------------------- MCP selection

    /**
     * Regression: the MCP list starts with the first server already selected, so clicking that same
     * row changes no selection and the list selection listener stays silent. The click path must
     * still switch the right pane.
     */
    fun testClickingAlreadySelectedMcpConnectionSwitchesRightPane() {
        val service = project.service<SmartRequestProjectService>()
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            service.state().mcpConnections.clear()
            service.state().mcpConnections.add(
                McpConnectionConfig(name = "digital-studio", url = "http://127.0.0.1:9410/studio/mcp")
            )
            service.notifyChanged()

            // Start from a different card so the switch is observable.
            panel.scenarioListForTest() // no-op; keeps the scenario panel reachable
            service.addScenario("Flow")
            panel.scenarioListForTest().select(service.scenarios().first().id)
            assertEquals("scenario", panel.contentCardForTest())

            val listPanel = panel.mcpServerListPanelForTest()
            listPanel.rebuild()
            // Row 0 is already selected by rebuild(); a click on it is the reported failing case.
            listPanel.leftClicked(0)
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            assertEquals(
                "A click on the already selected server must still switch the right pane",
                "mcp", panel.contentCardForTest()
            )
            assertTrue(panel.mcpSectionForTest().isActive())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    /** Rebuilding the list (a rename, a delete) must not steal the right pane. */
    fun testRebuildingMcpListDoesNotSwitchRightPane() {
        val service = project.service<SmartRequestProjectService>()
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            service.state().mcpConnections.clear()
            service.state().mcpConnections.add(
                McpConnectionConfig(name = "srv", url = "http://localhost:8080/mcp")
            )
            service.notifyChanged()

            service.addScenario("Flow")
            panel.scenarioListForTest().select(service.scenarios().first().id)
            val before = panel.contentCardForTest()

            panel.mcpServerListPanelForTest().rebuild()
            assertEquals(before, panel.contentCardForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }
}