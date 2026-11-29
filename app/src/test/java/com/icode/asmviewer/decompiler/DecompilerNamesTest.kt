package com.icode.asmviewer.decompiler

import com.icode.asmviewer.data.FunctionItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DecompilerNamesTest {
    @Test
    fun calleeNamesFollowTheFunctionListWithoutMovingLaterSpans() {
        val code = "void func_00000d2c(void)\n{\n  func_000016c8();\n  return a;\n}\n"
        val marker = code.indexOf("return a")
        val callee = code.indexOf("func_000016c8")
        val mapped = MappedCode(
            code,
            listOf(
                CodeAddressSpan(callee, callee + "func_000016c8".length, 0x16C8, 1),
                CodeAddressSpan(marker + "return ".length, marker + "return a".length, 0xD30, 2),
            ),
        )
        val out = alignDecompiledNames(
            mapped,
            listOf(
                FunctionItem("sub_3372", 0xD2C, 16, "unwind", fromSymbol = false, fromUnwind = true, fromEntry = false),
                FunctionItem("JNI_OnLoad", 0x16C8, 0x1C0, "symbol", fromSymbol = true, fromUnwind = false, fromEntry = false),
            ),
        )
        assertTrue(out.code.startsWith("void sub_D2C(void)"))
        assertTrue(out.code.contains("JNI_OnLoad();"))
        assertEquals("JNI_OnLoad", out.code.substring(out.spans[0].start, out.spans[0].end))
        assertEquals("a", out.code.substring(out.spans[1].start, out.spans[1].end))
        assertEquals(0xD30, out.spans[1].address)
    }
}
