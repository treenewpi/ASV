package com.icode.asmviewer.data

/**
 * Viewer-only basic-block canonicalization.
 *
 * The native explorer may leave overlapping sub-blocks (a later loop header or
 * join starts inside an already-built block). The displayed CFG must use
 * conventional non-overlapping blocks and the existing successor at that
 * start; this does not invent blocks, edges, or instruction bytes.
 */
fun canonicalizeViewerCfg(snapshot: CfgSnapshot): CfgSnapshot {
    val cutStarts = snapshot.blocks
        .filter { !it.unknownTarget }
        .map { it.start }
        .distinct()
        .sorted()
    val idByStart = snapshot.blocks
        .filter { !it.unknownTarget }
        .associateBy { it.start }
    val blocks = snapshot.blocks.map { block ->
        if (block.unknownTarget || block.instructions.isEmpty()) {
            return@map block
        }
        val cut = cutStarts.firstOrNull { it > block.start && it < block.end } ?: return@map block
        val target = idByStart[cut] ?: return@map block
        val instructions = block.instructions.filter { it.address < cut }
        val end = if (instructions.isEmpty()) {
            block.start
        } else {
            val last = instructions.last()
            last.address + last.size
        }
        block.copy(
            end = end,
            instructions = instructions,
            successors = listOf(
                CfgEdgeSnap(
                    targetId = target.id,
                    targetStart = target.start,
                    type = "fallthrough",
                    label = "fallthrough",
                    unknownTarget = target.unknownTarget,
                ),
            ),
        )
    }
    return snapshot.copy(
        blocks = blocks,
        blockCount = blocks.size,
        instructionCount = blocks.sumOf { it.instructions.size },
    )
}
