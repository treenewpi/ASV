package com.icode.asmviewer.decompiler

data class CodeAddressSpan(val start: Int, val end: Int, val address: Long, val op: Long)

data class MappedCode(val code: String, val spans: List<CodeAddressSpan>) {
    fun atLine(offset: Int): List<CodeAddressSpan> {
        if (offset !in 0..code.length) return emptyList()
        val start = code.lastIndexOf('\n', (offset - 1).coerceAtLeast(-1)) + 1
        val end = code.indexOf('\n', offset).let { if (it < 0) code.length else it }
        return spans.filter { it.start < end && it.end > start }
    }
    fun firstOffset(addresses: Set<Long>): Int? = spans.firstOrNull { it.address in addresses }?.start
}

/** Project native UTF16 offsets through lexical warning folding; never match text heuristically. */
fun mappedCode(raw: String, spans: List<CodeAddressSpan>): MappedCode {
    val presented = presentDecompiledCode(raw)
    val indices = presented.sourceOffsets
    val reverse = IntArray(raw.length) { -1 }
    indices.forEachIndexed { display, native -> if (native in reverse.indices) reverse[native] = display }
    val projected = spans.mapNotNull { span ->
        val positions = (span.start.coerceAtLeast(0) until span.end.coerceAtMost(raw.length)).map { reverse[it] }.filter { it >= 0 }
        if (positions.isEmpty()) null else span.copy(start = positions.first(), end = positions.last() + 1)
    }
    return MappedCode(presented.code, projected)
}
