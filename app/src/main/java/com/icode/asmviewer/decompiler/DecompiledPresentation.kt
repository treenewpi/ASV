package com.icode.asmviewer.decompiler

/**
 * Turns raw Ghidra C-like output into something a code page can show:
 * WARNING comments are removed from the body, and a few recovery issues
 * are folded into compact badges instead of inline lectures.
 */
enum class DecompileIssue {
    JUMP_TABLE,
    INDIRECT_JUMP,
}

data class PresentedDecompile(
    val code: String,
    val issues: List<DecompileIssue>,
    val sourceOffsets: List<Int> = emptyList(),
)

fun presentDecompiledCode(raw: String): PresentedDecompile {
    val issues = linkedSetOf<DecompileIssue>()
    val out = StringBuilder()
    val offsets = mutableListOf<Int>()
    fun appendRange(start: Int, end: Int) {
        out.append(raw, start, end)
        offsets.addAll(start until end)
    }
    var i = 0
    while (i < raw.length) {
        val start = i
        if (raw[i] == '\"' || raw[i] == '\'') {
            val quote = raw[i++]
            while (i < raw.length) {
                val c = raw[i++]
                if (c == '\\' && i < raw.length) i++
                else if (c == quote) break
            }
            appendRange(start, i)
        } else if (raw.startsWith("/*", i) || raw.startsWith("//", i)) {
            val block = raw.startsWith("/*", i)
            val end = if (block) raw.indexOf("*/", i + 2).let {
                if (it < 0) raw.length else it + 2
            } else raw.indexOf('\n', i + 2).let { if (it < 0) raw.length else it }
            val token = raw.substring(start, end)
            if (token.drop(2).trimStart().startsWith("WARNING:", ignoreCase = true)) {
                classifyWarning(token, issues)
                out.append(' '); offsets.add(-1) // No invented address for folded comments.
            } else appendRange(start, end)
            i = end
        } else { out.append(raw[i]); offsets.add(i); i++ }
    }
    val text = out.toString()
    val start = text.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) text.length else it }
    val end = text.indexOfLast { !it.isWhitespace() } + 1
    if (end <= start) return PresentedDecompile("", issues.toList())
    return PresentedDecompile(text.substring(start, end), issues.toList(), offsets.subList(start, end).toList())
}

private fun classifyWarning(text: String, issues: MutableSet<DecompileIssue>) {
    val lower = text.lowercase()
    when {
        "jumptable" in lower || "jump table" in lower -> issues.add(DecompileIssue.JUMP_TABLE)
        "indirect jump" in lower || "indirect call" in lower -> issues.add(DecompileIssue.INDIRECT_JUMP)
        // Other Ghidra WARNING comments are stripped silently.
    }
}
