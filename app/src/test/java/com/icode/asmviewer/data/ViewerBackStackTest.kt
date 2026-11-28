package com.icode.asmviewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerBackStackTest {
    private fun frame(
        route: ViewerRoute,
        mode: ViewMode = ViewMode.Cfg,
        fn: Long? = 0x1000L,
        addr: Long? = 0x1000L,
    ) = ViewerBackState(route, mode, fn, addr)

    @Test
    fun functionListCfgDecompilePopsInOpenOrder() {
        val stack = ViewerBackStack()
        stack.push(frame(ViewerRoute.FunctionList, fn = null, addr = null))
        stack.push(frame(ViewerRoute.Cfg))
        stack.push(frame(ViewerRoute.Decompile))

        assertEquals(ViewerRoute.Decompile, stack.pop()?.route)
        assertEquals(ViewerRoute.Cfg, stack.pop()?.route)
        assertEquals(ViewerRoute.FunctionList, stack.pop()?.route)
        assertNull(stack.pop())
        assertFalse(stack.isNotEmpty)
    }

    @Test
    fun tabSwitchListingToCfgIsRecorded() {
        val stack = ViewerBackStack()
        stack.push(frame(ViewerRoute.FunctionList, fn = null, addr = null))
        stack.push(frame(ViewerRoute.Listing, ViewMode.Flat))
        stack.push(frame(ViewerRoute.Cfg, ViewMode.Cfg))

        assertEquals(ViewerRoute.Cfg, stack.pop()?.route)
        val listing = stack.pop()
        assertEquals(ViewerRoute.Listing, listing?.route)
        assertEquals(ViewMode.Flat, listing?.viewMode)
        assertEquals(ViewerRoute.FunctionList, stack.pop()?.route)
    }

    @Test
    fun duplicatePlaceIsNotPushed() {
        val stack = ViewerBackStack()
        val cfg = frame(ViewerRoute.Cfg)
        stack.push(cfg)
        stack.push(cfg.copy())
        assertEquals(1, stack.size)
    }

    @Test
    fun addressChangeIsNotADuplicate() {
        val stack = ViewerBackStack()
        stack.push(frame(ViewerRoute.Cfg, addr = 0x1000L))
        stack.push(frame(ViewerRoute.Cfg, addr = 0x2000L))
        assertEquals(2, stack.size)
        assertEquals(0x2000L, stack.pop()?.address)
        assertEquals(0x1000L, stack.pop()?.address)
    }

    @Test
    fun dropIntraFunctionKeepsBrowseAndList() {
        val stack = ViewerBackStack()
        stack.push(frame(ViewerRoute.Home, fn = null, addr = null))
        stack.push(frame(ViewerRoute.FunctionList, fn = null, addr = null))
        stack.push(frame(ViewerRoute.Cfg))
        stack.push(frame(ViewerRoute.Decompile))
        stack.dropIntraFunctionFrames()
        assertEquals(
            listOf(ViewerRoute.Home, ViewerRoute.FunctionList),
            stack.snapshot().map { it.route },
        )
    }

    @Test
    fun onlyCfgThenBackLeavesFunctionList() {
        val stack = ViewerBackStack()
        stack.push(frame(ViewerRoute.LibraryPicker, fn = null, addr = null))
        stack.push(frame(ViewerRoute.FunctionList, fn = null, addr = null))
        stack.push(frame(ViewerRoute.Cfg))
        assertEquals(ViewerRoute.Cfg, stack.pop()?.route)
        assertEquals(ViewerRoute.FunctionList, stack.pop()?.route)
        assertEquals(ViewerRoute.LibraryPicker, stack.pop()?.route)
        assertTrue(stack.size == 0)
    }
}
