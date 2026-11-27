package com.icode.asmviewer.decompiler
import org.junit.Assert.*
import org.junit.Test

class CodeAddressSpanTest {
    @Test fun projectionThroughWarningsAndWhitespace() {
        val raw = "\n/* WARNING: Could not recover jumptable */\nint f()\n{\n  return a + b;\n}\n"
        val a = raw.indexOf("a +")
        val b = raw.indexOf("b;")
        val mapped = mappedCode(raw, listOf(CodeAddressSpan(a, a + 1, 0x100, 2), CodeAddressSpan(b, b + 1, 0x104, 3)))
        assertEquals("a", mapped.code.substring(mapped.spans[0].start, mapped.spans[0].end))
        assertEquals(setOf(0x100L, 0x104L), mapped.atLine(mapped.spans[0].start).map { it.address }.toSet())
        assertTrue(mapped.atLine(mapped.code.indexOf('{')).isEmpty())
        assertTrue(mapped.atLine(mapped.code.indexOf("int f")).isEmpty())
        assertTrue(presentDecompiledCode(raw).issues.contains(DecompileIssue.JUMP_TABLE))
    }
    @Test fun utf16AndNativeWrappedLinesRetainEvidence() {
        val raw = "/* retained 😀 */\nint *v1;\nv1 = a +\n  b;\n"
        val a = raw.indexOf("a +")
        val b = raw.indexOf("b;")
        val mapped = mappedCode(raw, listOf(CodeAddressSpan(a, a + 1, 0x100, 1), CodeAddressSpan(b, b + 1, 0x100, 2)))
        assertEquals(2, mapped.spans.size)
        assertEquals(setOf(0x100L), mapped.atLine(b).map { it.address }.toSet())
        assertTrue(mapped.atLine(raw.indexOf("int *")).isEmpty())
        assertEquals(a, mapped.firstOffset(setOf(0x100)))
    }
}
