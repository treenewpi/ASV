package com.icode.asmviewer.decompiler

import com.icode.asmviewer.data.FunctionItem
import com.icode.asmviewer.data.IdaNames

/** Rewrites engine/decompiler auto names onto the shared IDA name set without moving span targets. */
fun alignDecompiledNames(mapped: MappedCode, functions: List<FunctionItem>): MappedCode {
    val rewritten = IdaNames.rewriteTracked(mapped.code, functions)
    if (rewritten.text == mapped.code) return mapped
    val spans = mapped.spans.map { span ->
        val start = rewritten.mapStart(span.start).coerceIn(0, rewritten.text.length)
        val end = rewritten.mapEnd(span.end).coerceIn(start, rewritten.text.length)
        span.copy(start = start, end = end)
    }
    return MappedCode(rewritten.text, spans)
}
