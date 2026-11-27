package com.icode.asmviewer.decompiler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecompiledPresentationTest {
    @Test
    fun stripsWarningCommentsAndFoldsJumpIssues() {
        val raw = """
            /* WARNING: Could not recover jumptable at 0x002165f4. Too many branches */
            /* WARNING: Treating indirect jump as call */
            /* WARNING: Restarted to delay deadcode elimination for space: ram */

            void JNI_OnLoad(void)

            {
              func_0x0023d284();
              (*(code *)(iVar2 + 0x34))();
              return;
            }
        """.trimIndent()
        val presented = presentDecompiledCode(raw)
        assertFalse(presented.code.contains("WARNING"))
        assertFalse(presented.code.contains("Too many branches"))
        assertFalse(presented.code.contains("indirect jump"))
        assertTrue(presented.code.startsWith("void JNI_OnLoad(void)"))
        assertTrue(presented.code.contains("func_0x0023d284();"))
        assertEquals(
            listOf(DecompileIssue.JUMP_TABLE, DecompileIssue.INDIRECT_JUMP),
            presented.issues,
        )
    }

    @Test
    fun leavesCleanCodeAlone() {
        val raw = "void AES_encrypt(uint4 *param_1)\n{\n  return;\n}\n"
        val presented = presentDecompiledCode(raw)
        assertEquals(raw.trim(), presented.code)
        assertTrue(presented.issues.isEmpty())
    }

    @Test
    fun preservesLiteralsAndNonWarningComments() {
        val raw = "char *real_uint4 = \"/* WARNING: jumptable */ param_1 int4\"; /* int8 */"
        val actual = presentDecompiledCode(raw)
        assertEquals(raw, actual.code)
        assertTrue(actual.issues.isEmpty())
        val escaped = "\"escaped \\\" // WARNING: indirect jump\";"
        assertEquals(escaped, presentDecompiledCode(escaped).code)
    }
}
