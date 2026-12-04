package dev.smartrequest.ui

import com.intellij.json.JsonFileType
import com.intellij.testFramework.EdtTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.EditorTextField
import javax.swing.JFrame

/**
 * Folding shared by the HTTP response panel and the MCP tool panel. Both use
 * [JsonEditorFolding], so these tests pin the behaviour once for both.
 *
 * The field is hosted in a real frame because the editor behind an [EditorTextField] is only
 * created when the component is shown; without it every fold operation is a no-op.
 */
class JsonEditorFoldingTest : BasePlatformTestCase() {

    private lateinit var frame: JFrame
    private lateinit var field: EditorTextField
    private lateinit var folding: JsonEditorFolding

    override fun setUp() {
        super.setUp()
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            field = EditorTextField("", project, JsonFileType.INSTANCE).apply {
                setOneLineMode(false)
                setViewer(true)
            }
            folding = JsonEditorFolding(field)
            frame = JFrame("folding").apply {
                setSize(600, 400)
                add(field)
                isVisible = true
            }
        }
        EdtTestUtil.runInEdtAndWait<RuntimeException> { frame.validate() }
    }

    override fun tearDown() {
        try {
            EdtTestUtil.runInEdtAndWait<RuntimeException> {
                frame.isVisible = false
                frame.dispose()
            }
        } finally {
            super.tearDown()
        }
    }

    /** Writes [text] and lets the editor catch up, like a real render pass does. */
    private fun setText(text: String) {
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            field.text = text
            frame.validate()
        }
    }

    fun testInstallsOneRegionPerMultilineBracePair() {
        setText(
            """
            {
              "outer": {
                "inner": [1, 2, 3]
              }
            }
            """.trimIndent()
        )
        EdtTestUtil.runInEdtAndWait<RuntimeException> { folding.install() }
        // The root and the nested object span lines; the inline array does not.
        assertEquals(2, folding.regionCount())
    }

    fun testSingleLineJsonProducesNoRegions() {
        setText("""{"a":1}""")
        EdtTestUtil.runInEdtAndWait<RuntimeException> { folding.install() }
        assertEquals(0, folding.regionCount())
    }

    fun testBracesInsideStringsDoNotOpenFolds() {
        setText(
            """
            {
              "text": "this { is not a fold",
              "other": "and neither is this }"
            }
            """.trimIndent()
        )
        EdtTestUtil.runInEdtAndWait<RuntimeException> { folding.install() }
        assertEquals("Only the root object should fold", 1, folding.regionCount())
    }

    fun testToggleCollapsesThenExpands() {
        setText(
            """
            {
              "a": {
                "b": 1
              }
            }
            """.trimIndent()
        )
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            folding.install()
            assertFalse("Regions start expanded", folding.isCollapsed())

            folding.toggle()
            assertTrue("First toggle collapses", folding.isCollapsed())

            folding.toggle()
            assertFalse("Second toggle expands everything", folding.isCollapsed())
        }
    }

    fun testClearRemovesOwnedRegions() {
        setText(
            """
            {
              "a": {
                "b": 1
              }
            }
            """.trimIndent()
        )
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            folding.install()
            assertTrue(folding.regionCount() > 0)
            folding.clear()
            assertEquals(0, folding.regionCount())
        }
    }

    fun testReinstallReplacesRegionsInsteadOfAccumulating() {
        setText(
            """
            {
              "a": {
                "b": 1
              }
            }
            """.trimIndent()
        )
        EdtTestUtil.runInEdtAndWait<RuntimeException> {
            folding.install()
            val first = folding.regionCount()
            folding.install()
            assertEquals("A second install must not duplicate regions", first, folding.regionCount())
        }
    }
}