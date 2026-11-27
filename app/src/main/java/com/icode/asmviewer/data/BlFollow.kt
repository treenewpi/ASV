package com.icode.asmviewer.data

/**
 * ARM64 BL (imm26) decode and listing double-tap follow policy.
 *
 * Target is PC + sign_extend(imm26) * 4, using the instruction VA already shown
 * in the listing. This does not parse operands or snap to a nearby function name.
 */
object Arm64Bl {
    /** Bits 31–26 of a BL instruction. B is 0x05; BLR is a different encoding. */
    const val BL_OPCODE = 0x25

    /** Platform default from [android.view.ViewConfiguration.getDoubleTapTimeout]. */
    const val DOUBLE_TAP_TIMEOUT_DEFAULT_MS = 300L

    fun instructionWord(bytesHex: String): Int? {
        val hex = bytesHex.replace(" ", "").replace("_", "")
        if (hex.length < 8) return null
        val slice = hex.substring(0, 8)
        if (!slice.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        val b0 = slice.substring(0, 2).toInt(16)
        val b1 = slice.substring(2, 4).toInt(16)
        val b2 = slice.substring(4, 6).toInt(16)
        val b3 = slice.substring(6, 8).toInt(16)
        return (b0) or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    fun isBl(bytesHex: String): Boolean {
        val word = instructionWord(bytesHex) ?: return false
        return ((word ushr 26) and 0x3F) == BL_OPCODE
    }

    fun decodeTarget(pc: Long, bytesHex: String): Long? {
        val word = instructionWord(bytesHex) ?: return null
        if (((word ushr 26) and 0x3F) != BL_OPCODE) return null
        val imm26 = word and 0x03FFFFFF
        val offset = (imm26 shl 6) shr 4 // sign-extend 26 bits, then * 4
        return pc + offset.toLong()
    }
}

data class PendingRowTap(val address: Long, val atMs: Long)

sealed class RowClickAction {
    data class Select(val address: Long) : RowClickAction()
    data class Follow(val from: Long, val target: Long) : RowClickAction()
}

data class RowClickOutcome(
    val action: RowClickAction,
    val pending: PendingRowTap?,
)

object BlRowClicks {
    fun onClick(
        address: Long,
        bytesHex: String,
        pending: PendingRowTap?,
        nowMs: Long,
        timeoutMs: Long = Arm64Bl.DOUBLE_TAP_TIMEOUT_DEFAULT_MS,
    ): RowClickOutcome {
        val isSecond = pending != null &&
            pending.address == address &&
            nowMs >= pending.atMs &&
            nowMs - pending.atMs <= timeoutMs
        if (isSecond) {
            val target = Arm64Bl.decodeTarget(address, bytesHex)
            return if (target != null && target != address) {
                RowClickOutcome(RowClickAction.Follow(from = address, target = target), pending = null)
            } else {
                RowClickOutcome(RowClickAction.Select(address), pending = null)
            }
        }
        return RowClickOutcome(
            RowClickAction.Select(address),
            PendingRowTap(address, nowMs),
        )
    }

    fun onLongPress(): PendingRowTap? = null
}

data class JumpFrame(val address: Long, val viewMode: ViewMode, val listingAnchor: Long? = null, val listingOffset: Int = 0)

class JumpStack(private val maxSize: Int = 64) {
    private val frames = ArrayDeque<JumpFrame>()

    val isNotEmpty: Boolean get() = frames.isNotEmpty()
    val size: Int get() = frames.size

    fun push(from: Long, fromMode: ViewMode, to: Long, listingAnchor: Long? = null, listingOffset: Int = 0) {
        if (from == to) return
        frames.addLast(JumpFrame(from, fromMode, listingAnchor, listingOffset))
        while (frames.size > maxSize) frames.removeFirst()
    }

    fun pop(): JumpFrame? = if (frames.isEmpty()) null else frames.removeLast()

    fun clear() { frames.clear() }

    fun addresses(): List<Long> = frames.map { it.address }
}

sealed class BlFollowPlan {
    data class Go(val targetVa: Long) : BlFollowPlan()
    data class Reject(val reason: AddressError) : BlFollowPlan()
    object NotBl : BlFollowPlan()
}

fun planBlFollow(pc: Long, bytesHex: String, map: AddressMap?): BlFollowPlan {
    val target = Arm64Bl.decodeTarget(pc, bytesHex) ?: return BlFollowPlan.NotBl
    if (map == null) return BlFollowPlan.Reject(AddressError.UnmappedVa)
    return when (val resolved = map.resolve(AddressKind.Va, target, requireCode = true, requireAligned = true)) {
        is AddressResolve.Ok -> BlFollowPlan.Go(resolved.va)
        is AddressResolve.Err -> BlFollowPlan.Reject(resolved.reason)
    }
}
