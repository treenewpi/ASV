package com.icode.asmviewer.data
import org.junit.Assert.*
import org.junit.Test

class AnalysisCursorTest {
    @Test fun repeatedSelectionHasNoFeedbackRevision() {
        val a = AnalysisCursor(binary = "a", functionEntry = 0x100).select(0x104, source = "listing")
        assertSame(a, a.select(0x104, source = "listing"))
        val b = a.select(0x108, setOf(0x108, 0x10c), "pseudocode")
        assertEquals(setOf(0x108L, 0x10cL), b.addresses)
        assertEquals(a.revision + 1, b.revision)
    }
    @Test fun historyPreservesCallsiteModeAndViewportOneEntry() {
        val h = JumpStack()
        h.push(0x1808, ViewMode.Flat, 0x1910, 0x1800, 17)
        assertEquals(1, h.size)
        val a = h.pop()!!
        assertEquals(0x1808L, a.address)
        assertEquals(0x1800L, a.listingAnchor)
        assertEquals(17, a.listingOffset)
        assertEquals(ViewMode.Flat, a.viewMode)
        assertFalse(h.isNotEmpty)
    }
    @Test fun importIdentityIsNotAnAddressAlias() {
        val a = AnalysisCursor(binary = "one", address = 0x100)
        val b = AnalysisCursor(binary = "two", address = 0x100)
        assertNotEquals(a, b)
    }
}
