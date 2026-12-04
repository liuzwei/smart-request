package dev.smartrequest.ui

import com.intellij.openapi.editor.FoldRegion
import com.intellij.ui.EditorTextField

/**
 * Collapsible JSON structures for a viewer [EditorTextField].
 *
 * An [EditorTextField] does not fold on its own: the JSON folding builder expects a real file, and a
 * plain viewer document has no folding model data to build from. So the brace ranges are computed
 * here and added as manual fold regions, which is enough to give the gutter arrows and a working
 * Fold / Unfold button.
 *
 * Both the HTTP response panel and the MCP tool panel use this class, so a JSON body folds the same
 * way in the two places instead of drifting apart.
 *
 * All methods must be called on the EDT; the editor itself decides when it exists.
 */
internal class JsonEditorFolding(private val editorField: EditorTextField) {

    private val regions = ArrayList<FoldRegion>()

    /** Number of fold regions this object currently owns; used by tests. */
    fun regionCount(): Int = regions.size

    /** True when at least one owned region is collapsed. */
    fun isCollapsed(): Boolean = regions.any { it.isValid && !it.isExpanded }

    /**
     * Turns on the gutter and registers one region per multi-line brace pair. Safe to call
     * repeatedly: existing regions are cleared first and nothing is added when the document already
     * has folding regions or holds no foldable structure.
     */
    fun install() {
        val editor = editorField.getEditor(true) ?: return
        editor.settings.isLineNumbersShown = true
        editor.settings.isFoldingOutlineShown = true
        clear()
        if (editor.foldingModel.allFoldRegions.isNotEmpty()) return
        val ranges = foldRanges(editorField.document.text)
        if (ranges.isEmpty()) return
        editor.foldingModel.runBatchFoldingOperation {
            ranges.forEach { range ->
                val region = runCatching {
                    editor.foldingModel.addFoldRegion(range.start, range.end, range.placeholder)
                }.getOrNull()
                if (region != null) {
                    region.isExpanded = true
                    regions += region
                }
            }
        }
    }

    /**
     * Collapses everything except the outermost object, as a "Fold" button should: the first press
     * leaves one `{…}` line visible, the next press expands everything again.
     */
    fun toggle() {
        val editor = editorField.getEditor(true) ?: return
        if (regions.isEmpty()) install()
        val all = editor.foldingModel.allFoldRegions
        if (all.isEmpty()) return
        if (all.none { !it.isExpanded }) {
            val rootStart = all.minOfOrNull { it.startOffset } ?: return
            editor.foldingModel.runBatchFoldingOperation {
                all.forEach { it.isExpanded = it.startOffset == rootStart }
            }
        } else {
            editor.foldingModel.runBatchFoldingOperation {
                all.forEach { it.isExpanded = true }
            }
        }
    }

    /** Removes the owned regions. Regions are validated first: a document swap can kill them. */
    fun clear() {
        val editor = editorField.getEditor(true) ?: return
        val owned = regions.toList()
        regions.clear()
        if (owned.isEmpty()) return
        editor.foldingModel.runBatchFoldingOperation {
            owned.forEach { region ->
                if (region.isValid) {
                    runCatching { editor.foldingModel.removeFoldRegion(region) }
                }
            }
        }
    }

    private data class JsonFold(val start: Int, val end: Int, val placeholder: String)

    /**
     * Finds every `{...}` / `[...]` pair that spans more than one line. Strings and escapes are
     * tracked so braces inside a value never open a fold, and a mismatched close is ignored.
     */
    private fun foldRanges(text: String): List<JsonFold> {
        val result = ArrayList<JsonFold>()
        val stack = ArrayDeque<Pair<Int, Char>>()
        var inString = false
        var escaped = false
        text.forEachIndexed { index, character ->
            if (inString) {
                when {
                    escaped -> escaped = false
                    character == '\\' -> escaped = true
                    character == '"' -> inString = false
                }
                return@forEachIndexed
            }
            when (character) {
                '"' -> inString = true
                '{', '[' -> stack.addLast(index to character)
                '}', ']' -> {
                    val expected = if (character == '}') '{' else '['
                    if (stack.isNotEmpty() && stack.last().second == expected) {
                        val (start, opening) = stack.removeLast()
                        val span = text.substring(start, index)
                        if (index - start >= MIN_FOLD_LENGTH && span.contains('\n')) {
                            result += JsonFold(
                                start,
                                index + 1,
                                if (opening == '{') "{…}" else "[…]"
                            )
                        }
                    }
                }
            }
        }
        return result.sortedBy { it.start }
    }

    companion object {
        /** Shortest brace pair worth folding; below this a fold hides more than it saves. */
        const val MIN_FOLD_LENGTH = 8
    }
}