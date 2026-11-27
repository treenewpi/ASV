package com.icode.asmviewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CfgCanonicalizeTest {
    private fun insn(address: Long, size: Int = 4) = InstructionSnap(
        address = address,
        size = size,
        bytes = "00000000",
        mnemonic = "INSN",
        operands = "",
        category = "arithmetic",
        branchTarget = null,
    )

    private fun block(
        id: Int,
        start: Long,
        end: Long,
        vararg addresses: Long,
        successors: List<CfgEdgeSnap> = emptyList(),
        unknown: Boolean = false,
    ) = CfgBlockSnap(
        id = id,
        start = start,
        end = end,
        type = if (id == 1) "entry" else "normal",
        unknownTarget = unknown,
        inFunctionBounds = !unknown,
        instructions = addresses.map { insn(it) },
        successors = successors,
    )

    private fun snap(vararg blocks: CfgBlockSnap) = CfgSnapshot(
        functionName = "fn",
        functionStart = blocks.first().start,
        functionSize = 0x200,
        source = "symbol",
        entry = blocks.first().start,
        truncated = false,
        truncationReason = null,
        blockCount = blocks.size,
        instructionCount = blocks.sumOf { it.instructions.size },
        sectionName = ".text",
        functionEnd = blocks.first().start + 0x200,
        blocks = blocks.toList(),
    )

    @Test
    fun splitsOverlappingLoopHeaderAndKeepsBackEdge() {
        // Entry accidentally contains the loop header, as AES_encrypt does today.
        val raw = snap(
            block(
                1, 0x1000, 0x10b0,
                0x1000, 0x103c, 0x1040, 0x10ac,
                successors = listOf(
                    CfgEdgeSnap(2, 0x10c0, "true", "true", false),
                    CfgEdgeSnap(3, 0x10b0, "false", "false", false),
                ),
            ),
            block(2, 0x10c0, 0x10d0, 0x10c0),
            block(
                3, 0x10b0, 0x10c0, 0x10b0,
                successors = listOf(CfgEdgeSnap(4, 0x1040, "fallthrough", "fallthrough", false)),
            ),
            block(
                4, 0x1040, 0x10b0, 0x1040, 0x10ac,
                successors = listOf(
                    CfgEdgeSnap(2, 0x10c0, "true", "true", false),
                    CfgEdgeSnap(3, 0x10b0, "false", "false", false),
                ),
            ),
        )
        val out = canonicalizeViewerCfg(raw)
        val entry = out.blocks.first { it.id == 1 }
        assertEquals(0x1040, entry.end)
        assertEquals(listOf(0x1000L, 0x103cL), entry.instructions.map { it.address })
        assertEquals(listOf(4), entry.successors.map { it.targetId })
        assertEquals("fallthrough", entry.successors.single().type)
        val loop = out.blocks.first { it.id == 4 }
        assertEquals(listOf(0x1040L, 0x10acL), loop.instructions.map { it.address })
        assertEquals(listOf(2, 3), loop.successors.map { it.targetId })
        val tail = out.blocks.first { it.id == 3 }
        assertEquals(listOf(4), tail.successors.map { it.targetId })
        val ranges = out.blocks.filter { !it.unknownTarget }.map { b ->
            val last = b.instructions.last()
            b.start until (last.address + last.size)
        }
        for (i in ranges.indices) {
            for (j in i + 1 until ranges.size) {
                assertTrue(ranges[i].intersect(ranges[j]).isEmpty())
            }
        }
        assertEquals(out, canonicalizeViewerCfg(out))
    }

    @Test
    fun leavesStraightLineAndAlreadySplitGraphsAlone() {
        val straight = snap(block(1, 0x1808, 0x1834, 0x1808, 0x180c, 0x1830))
        assertEquals(straight, canonicalizeViewerCfg(straight))
        val split = snap(
            block(
                1, 0x1834, 0x1850, 0x1834, 0x184c,
                successors = listOf(
                    CfgEdgeSnap(2, 0x1868, "true", "true", false),
                    CfgEdgeSnap(3, 0x1850, "false", "false", false),
                ),
            ),
            block(2, 0x1868, 0x187c, 0x1868),
            block(3, 0x1850, 0x1854, 0x1850),
        )
        assertEquals(split, canonicalizeViewerCfg(split))
    }
}
