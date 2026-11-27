package com.icode.asmviewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlFollowTest {
    private fun wordLe(word: Int): String {
        val b = byteArrayOf(
            (word and 0xFF).toByte(),
            ((word shr 8) and 0xFF).toByte(),
            ((word shr 16) and 0xFF).toByte(),
            ((word shr 24) and 0xFF).toByte(),
        )
        return b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun blBytes(imm26: Int): String = wordLe((Arm64Bl.BL_OPCODE shl 26) or (imm26 and 0x03FFFFFF))

    private fun mapWith(
        exec: LongRange,
        data: LongRange? = null,
        imageBase: Long = 0L,
    ): AddressMap {
        val segs = buildList {
            add(
                LoadSegment(
                    vaddr = exec.first,
                    memSize = exec.last - exec.first + 1,
                    fileOffset = 0,
                    fileSize = exec.last - exec.first + 1,
                    executable = true,
                    readable = true,
                    writable = false,
                ),
            )
            if (data != null) {
                add(
                    LoadSegment(
                        vaddr = data.first,
                        memSize = data.last - data.first + 1,
                        fileOffset = 0x10000,
                        fileSize = data.last - data.first + 1,
                        executable = false,
                        readable = true,
                        writable = true,
                    ),
                )
            }
        }
        return AddressMap(imageBase, 0x20000, "DYN", segs, arm64 = true)
    }

    @Test
    fun forwardImm26MatchesKnownMetasecBl() {
        // libmetasec_ml.so (Douyin 41.1.0): 0x2165d4 BL #0x23d284, bytes 2c9b0094
        assertEquals(0x0023d284L, Arm64Bl.decodeTarget(0x002165d4L, "2c9b0094"))
        assertTrue(Arm64Bl.isBl("2c9b0094"))
    }

    @Test
    fun forwardImm26AcceptsSpacedHex() {
        assertEquals(0x0023d284L, Arm64Bl.decodeTarget(0x002165d4L, "2c 9b 00 94"))
    }

    @Test
    fun backwardImm26IsSignExtended() {
        val bytes = blBytes(0x03FFFFFF) // imm26 = -1, offset = -4
        assertEquals(0x0FFCL, Arm64Bl.decodeTarget(0x1000L, bytes))
        val far = blBytes(0x02000000) // min, offset = -0x8000000
        assertEquals(0x1000L - 0x8000000L, Arm64Bl.decodeTarget(0x1000L, far))
    }

    @Test
    fun imm26Bounds() {
        val max = blBytes(0x01FFFFFF)
        assertEquals(0x1000L + 0x7FFFFFCL, Arm64Bl.decodeTarget(0x1000L, max))
        val min = blBytes(0x02000000)
        assertEquals(0x1000L - 0x8000000L, Arm64Bl.decodeTarget(0x1000L, min))
    }

    @Test
    fun bAndBlrAndNopAreNotBl() {
        // B #0  (opcode 000101)
        assertFalse(Arm64Bl.isBl("00000014"))
        assertNull(Arm64Bl.decodeTarget(0x1000L, "00000014"))
        // BLR x0
        assertFalse(Arm64Bl.isBl("c0033fd6"))
        assertNull(Arm64Bl.decodeTarget(0x1000L, "c0033fd6"))
        // NOP
        assertFalse(Arm64Bl.isBl("1f2003d5"))
        assertNull(Arm64Bl.decodeTarget(0x1000L, "1f2003d5"))
        assertNull(Arm64Bl.decodeTarget(0x1000L, "00"))
        assertNull(Arm64Bl.decodeTarget(0x1000L, ""))
    }

    @Test
    fun planRejectsUnmappedAndNonExecutableAndDoesNotSnap() {
        val map = mapWith(exec = 0x1000L..0x1FFFL, data = 0x4000L..0x4FFFL)
        val toExec = blBytes(((0x1800 - 0x1100) / 4))
        assertEquals(BlFollowPlan.Go(0x1800L), planBlFollow(0x1100L, toExec, map))

        val toUnmapped = blBytes(((0x8000 - 0x1100) / 4))
        val unmapped = planBlFollow(0x1100L, toUnmapped, map)
        assertTrue(unmapped is BlFollowPlan.Reject)
        assertEquals(AddressError.UnmappedVa, (unmapped as BlFollowPlan.Reject).reason)

        val toData = blBytes(((0x4000 - 0x1100) / 4))
        val data = planBlFollow(0x1100L, toData, map)
        assertTrue(data is BlFollowPlan.Reject)
        assertEquals(AddressError.NotExecutable, (data as BlFollowPlan.Reject).reason)

        assertEquals(BlFollowPlan.NotBl, planBlFollow(0x1100L, "c0033fd6", map))
        assertEquals(BlFollowPlan.NotBl, planBlFollow(0x1100L, "1f2003d5", map))
    }

    @Test
    fun singleClickSelectsAndDoesNotFollow() {
        val first = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = null, nowMs = 1000L)
        assertEquals(RowClickAction.Select(0x2165d4L), first.action)
        assertEquals(0x2165d4L, first.pending?.address)
    }

    @Test
    fun doubleTapOnBlFollowsOnce() {
        val first = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = null, nowMs = 1000L)
        val second = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = first.pending, nowMs = 1000L + 120L)
        assertEquals(RowClickAction.Follow(0x2165d4L, 0x23d284L), second.action)
        assertNull(second.pending)
        val third = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = second.pending, nowMs = 1000L + 150L)
        assertEquals(RowClickAction.Select(0x2165d4L), third.action)
        assertTrue(third.action !is RowClickAction.Follow)
    }

    @Test
    fun lateSecondTapIsANewSelect() {
        val first = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = null, nowMs = 1000L)
        val late = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = first.pending, nowMs = 1000L + 301L)
        assertEquals(RowClickAction.Select(0x2165d4L), late.action)
        assertEquals(1000L + 301L, late.pending?.atMs)
    }

    @Test
    fun secondTapOnDifferentInstructionSelectsNewRow() {
        val first = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = null, nowMs = 1000L)
        val other = BlRowClicks.onClick(0x2165d8L, "ff0301d1", pending = first.pending, nowMs = 1100L)
        assertEquals(RowClickAction.Select(0x2165d8L), other.action)
        assertEquals(0x2165d8L, other.pending?.address)
    }

    @Test
    fun doubleTapOnNonBlOnlySelects() {
        val first = BlRowClicks.onClick(0x1000L, "1f2003d5", pending = null, nowMs = 0L)
        val second = BlRowClicks.onClick(0x1000L, "1f2003d5", pending = first.pending, nowMs = 80L)
        assertEquals(RowClickAction.Select(0x1000L), second.action)
        assertNull(second.pending)
    }

    @Test
    fun blrIsNotGuessedEvenOnDoubleTap() {
        val first = BlRowClicks.onClick(0x2000L, "c0033fd6", pending = null, nowMs = 0L)
        val second = BlRowClicks.onClick(0x2000L, "c0033fd6", pending = first.pending, nowMs = 80L)
        assertEquals(RowClickAction.Select(0x2000L), second.action)
        assertTrue(second.action !is RowClickAction.Follow)
    }

    @Test
    fun longPressClearsPendingSoNextClickDoesNotFollow() {
        val first = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = null, nowMs = 0L)
        val afterLong = BlRowClicks.onLongPress()
        assertNull(afterLong)
        val next = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = afterLong, nowMs = 50L)
        assertEquals(RowClickAction.Select(0x2165d4L), next.action)
    }

    @Test
    fun sameAddressAfterRecomposeStillRecognizesSecondTap() {
        // A new pending object with the same identity, as after a list rebuild.
        val pending = PendingRowTap(0x2165d4L, 5000L)
        val second = BlRowClicks.onClick(0x2165d4L, "2c9b0094", pending = pending, nowMs = 5120L)
        assertEquals(RowClickAction.Follow(0x2165d4L, 0x23d284L), second.action)
    }

    @Test
    fun jumpStackIsOnlyForSuccessfulFollowAndSupportsAbcBack() {
        val stack = JumpStack()
        stack.push(0xA, ViewMode.Flat, 0xB)
        stack.push(0xB, ViewMode.Flat, 0xC)
        assertEquals(listOf(0xAL, 0xBL), stack.addresses())
        assertEquals(0xBL, stack.pop()?.address)
        assertEquals(0xAL, stack.pop()?.address)
        assertFalse(stack.isNotEmpty)
        assertNull(stack.pop())
        stack.push(0xA, ViewMode.Flat, 0xA)
        assertFalse(stack.isNotEmpty)
        stack.push(0xA, ViewMode.Flat, 0xB)
        stack.clear()
        assertFalse(stack.isNotEmpty)
    }

    @Test
    fun failedOrIdenticalFollowDoesNotUseHistory() {
        val map = mapWith(exec = 0x1000L..0x1FFFL)
        val stack = JumpStack()
        val unmappedBytes = blBytes(((0x8000 - 0x1100) / 4))
        val plan = planBlFollow(0x1100L, unmappedBytes, map)
        assertTrue(plan is BlFollowPlan.Reject)
        // Caller must not push when the plan is Reject / NotBl.
        if (plan is BlFollowPlan.Go) stack.push(0x1100L, ViewMode.Flat, plan.targetVa)
        assertFalse(stack.isNotEmpty)
    }
}
