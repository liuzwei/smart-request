package dev.smartrequest.ui

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.EdtTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.smartrequest.mcp.McpToolDef
import dev.smartrequest.service.SmartRequestProjectService

/**
 * Layout of the MCP tool tester: the two-line tool rows on the left and the parameters header on
 * the right. The tool name and description used to be repeated on the right; they now live only in
 * the list, and the arguments editor is titled "Request Parameters".
 */
class McpToolListUiTest : BasePlatformTestCase() {

    private fun newPanel(): McpPanel =
        EdtTestUtil.runInEdtAndGet<McpPanel, RuntimeException> { McpPanel(project) }

    fun testToolRowShowsBoldNameAndDescriptionBelow() {
        val tool = McpToolDef(
            name = "create_task",
            description = "在指定工坊下新建一个任务"
        )
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val row = panel.renderToolRowForTest(tool)
            assertEquals("create_task", row.name)
            assertEquals("在指定工坊下新建一个任务", row.description)
            assertTrue("The tool name must be bold", row.nameIsBold)
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testMultilineDescriptionIsCollapsedToOneLine() {
        val tool = McpToolDef(
            name = "list_tasks",
            description = "查询指定工坊下的任务。\n\n支持分页与状态过滤。"
        )
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val row = panel.renderToolRowForTest(tool)
            assertFalse("A newline must not survive into the cell", row.description.contains("\n"))
            assertFalse("Repeated spaces must be collapsed", row.description.contains("  "))
            assertTrue(row.description.startsWith("查询指定工坊下的任务。"))
            assertTrue(row.description.contains("支持分页与状态过滤。"))
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testToolWithoutDescriptionKeepsOnlyTheName() {
        val tool = McpToolDef(name = "ping", description = "")
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val row = panel.renderToolRowForTest(tool)
            assertEquals("ping", row.name)
            assertEquals("", row.description)
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testParametersHeaderIsShownBeforeAToolIsSelected() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            assertEquals("Request Parameters", panel.paramsLabelForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testParametersHeaderNamesTheSelectedTool() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            // Drive the selection exactly as the list listener does.
            panel.toolsListForTest().model = javax.swing.DefaultListModel<McpToolDef>().apply {
                addElement(McpToolDef(name = "get_task_form_options", description = "查询表单选项"))
            }
            panel.toolsListForTest().selectedIndex = 0
            assertTrue(
                "Header must name the selected tool: ${panel.paramsLabelForTest()}",
                panel.paramsLabelForTest().contains("get_task_form_options")
            )
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    // ---------------------------------------------------------------- JSON formatting

    fun testFormatReindentsCompactArguments() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            panel.setArgumentsTextForTest("""{"workshopId":0,"name":"demo"}""")
            panel.formatArgumentsForTest()
            val text = panel.argumentsTextForTest()
            assertTrue("Should be indented: $text", text.contains("\n  "))
            assertTrue("Keys must survive: $text", text.contains("\"workshopId\""))
            assertTrue("Values must survive: $text", text.contains("\"demo\""))
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    /**
     * The formatter is a display helper, not a validator: it rewrites what it recognises as JSON and
     * leaves anything else alone instead of destroying a half-typed or non-JSON argument.
     */
    fun testFormatLeavesNonJsonUntouched() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val notJson = "workshopId=1&name=demo"
            panel.setArgumentsTextForTest(notJson)
            panel.formatArgumentsForTest()
            assertEquals("Non-JSON input must not be rewritten", notJson, panel.argumentsTextForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testResponseIsPrettyByDefaultAndRawWhenUnchecked() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val compact = """[{"type":"text","text":"ok"}]"""
            panel.showRawResponseForTest(compact)

            val pretty = panel.responseTextForTest()
            assertTrue("Default view should be indented: $pretty", pretty.contains("\n  "))

            panel.setPrettyForTest(false)
            assertEquals("Unchecked must show the server text verbatim", compact, panel.responseTextForTest())

            panel.setPrettyForTest(true)
            assertTrue("Re-checking reformats again", panel.responseTextForTest().contains("\n  "))
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testCopyButtonIsDisabledUntilThereIsAResponse() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            assertFalse(panel.copyEnabledForTest())
            panel.showRawResponseForTest("""{"ok":true}""")
            assertTrue(panel.copyEnabledForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testCopyPutsTheVisibleResponseOnTheClipboard() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            val compact = """[{"type":"text","text":"ok"}]"""
            panel.showRawResponseForTest(compact)
            panel.copyResponseForTest()

            val clipboard = com.intellij.openapi.ide.CopyPasteManager.getInstance()
                .getContents(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
            assertNotNull("The clipboard should hold the response", clipboard)
            assertEquals(
                "The copied text must match what the editor shows",
                panel.responseTextForTest(),
                clipboard
            )
            assertTrue("And it must be the formatted view", clipboard!!.contains("\n  "))
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    // ---------------------------------------------------------------- folding

    fun testFoldIsEnabledForJsonResponses() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            panel.showRawResponseForTest("""[{"type":"text","text":"ok"}]""")
            assertTrue("JSON content should be foldable", panel.foldEnabledForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testFoldIsDisabledForPlainText() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            panel.showRawResponseForTest("plain text result")
            assertFalse("Non-JSON content must not offer folding", panel.foldEnabledForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }

    fun testFoldButtonTogglesBetweenFoldAndUnfold() {
        // Covered end to end by JsonEditorFoldingTest, which can host a real editor.
    }

    fun testRenderingPlainTextAfterJsonDisablesFolding() {
        val panel = newPanel()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            panel.showRawResponseForTest("""{"a": {"b": 1}}""")
            assertTrue(panel.foldEnabledForTest())

            // Switching to a non-JSON body must not leave a stale Fold button behind.
            panel.showRawResponseForTest("tool failed: no such workshop")
            assertFalse(panel.foldEnabledForTest())
            assertEquals("Fold", panel.foldTextForTest())
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { Disposer.dispose(panel) }
    }
}