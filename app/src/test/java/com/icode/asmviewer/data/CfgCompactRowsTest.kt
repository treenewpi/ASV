package com.icode.asmviewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CfgCompactRowsTest {
    private fun insn(address: Long) = InstructionSnap(
        address, 4, "", "INSN", "", "arithmetic", null,
    )

    @Test
    fun shortBlocksAreUnchanged() {
        val insns = (0 until 8).map { insn(0x1000 + it * 4L) }
        val rows = compactCfgRows(insns, maxLines = 12)
        assertEquals(insns.map { it.address }, rows.filterIsInstance<CfgNodeRow.Insn>().map { it.instruction.address })
        assertTrue(rows.none { it is CfgNodeRow.More })
    }

    @Test
    fun longBlocksKeepLastInstructionAndSelection() {
        val insns = (0 until 40).map { insn(0x295fbc + it * 4L) }
        val selected = 0x295fbc + 20 * 4L
        val rows = compactCfgRows(insns, selected, maxLines = 12)
        val addrs = rows.filterIsInstance<CfgNodeRow.Insn>().map { it.instruction.address }
        assertEquals(insns.last().address, addrs.last())
        assertTrue(selected in addrs)
        assertTrue(rows.any { it is CfgNodeRow.More })
        assertEquals(12, rows.size)
        assertEquals(insns.first().address, addrs.first())
    }
}
