package com.icode.asmviewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdaNamesTest {
    @Test
    fun unnamedFunctionsUseUpperHexWithoutPadding() {
        assertEquals("sub_D2C", IdaNames.functionDisplayName("sub_3372", 0xD2C, "unwind"))
        assertEquals("sub_D3C", IdaNames.functionDisplayName("sub_3388", 0xD3C, "unwind"))
        assertEquals("sub_D44", IdaNames.functionDisplayName("sub_3396", 0xD44, "heuristic"))
        assertEquals("sub_D4C", IdaNames.functionDisplayName("sub_3404", 0xD4C, "entry", fromSymbol = false))
        assertEquals("sub_D60", IdaNames.functionDisplayName("sub_3424", 0xD60, "unwind"))
        assertEquals("sub_16C8", IdaNames.functionDisplayName("sub_0x16c8", 0x16C8, "unwind"))
        assertEquals("sub_16C8", IdaNames.functionDisplayName("sub_000016c8", 0x16C8, "unwind"))
        assertEquals("sub_D2C", IdaNames.functionDisplayName("", 0xD2C, "unwind"))
        assertEquals("sub_0", IdaNames.functionDisplayName("", 0, "heuristic"))
        assertEquals("view_D2C", IdaNames.functionDisplayName("", 0xD2C, "executable_view"))
    }

    @Test
    fun realSymbolsStayAndRelatedPrefixesShareTheAddressForm() {
        assertEquals("JNI_OnLoad", IdaNames.functionDisplayName("JNI_OnLoad", 0x16C8, "symbol", fromSymbol = true))
        assertEquals("sub_dead", IdaNames.functionDisplayName("sub_dead", 0xDEAD, "symbol", fromSymbol = true))
        assertEquals("sub_10", IdaNames.functionDisplayName("sub_10", 0x2000, "symbol", fromSymbol = true))
        assertEquals("unk_D2C", IdaNames.functionDisplayName("unk_3372", 0xD2C, "unwind"))
        assertEquals("loc_D2C", IdaNames.functionDisplayName("loc_00000d2c", 0xD2C, "unwind"))
        assertEquals("byte_D2C", IdaNames.functionDisplayName("byte_0x00000d2c", 0xD2C, ""))
        assertEquals("word_16C8", IdaNames.functionDisplayName("word_000016c8", 0x16C8, ""))
        assertEquals("dword_16C8", IdaNames.functionDisplayName("dword_0x16c8", 0x16C8, ""))
        assertEquals("qword_D2C", IdaNames.functionDisplayName("qword_d2c", 0xD2C, ""))
        assertEquals("off_D2C", IdaNames.functionDisplayName("off_00000d2c", 0xD2C, ""))
        assertEquals("asc_D2C", IdaNames.functionDisplayName("asc_0xd2c", 0xD2C, ""))
    }

    @Test
    fun operandsAndDecompilerTokensShareTheFunctionName() {
        val fns = listOf(
            item("sub_3372", 0xD2C, "unwind"),
            item("JNI_OnLoad", 0x16C8, "symbol", fromSymbol = true),
        )
        assertEquals("bl sub_D2C", IdaNames.rewrite("bl sub_3372", fns))
        assertEquals("bl JNI_OnLoad", IdaNames.rewrite("bl func_000016c8", fns))
        assertEquals("bl JNI_OnLoad", IdaNames.rewrite("bl JNI_OnLoad", fns))
        assertEquals("ldr x0, [unk_D2C]", IdaNames.rewrite("ldr x0, [unk_00000d2c]", fns))
        assertEquals("puts(\"sub_3372\"); bl sub_D2C", IdaNames.rewrite("puts(\"sub_3372\"); bl sub_3372", fns))
        assertEquals("sub_dead", IdaNames.rewrite("sub_dead", emptyList()))
        assertEquals("sub_D2C", IdaNames.rewrite("sub_d2c", emptyList()))
        assertEquals("sub_D2C", IdaNames.rewrite("func_00000d2c", emptyList()))
    }

    @Test
    fun defaultOrderIsExportThenSymbolThenAutoByAddress() {
        val symbols = ElfFunctionSymbols(
            exportedAddresses = setOf(0x16C8, 0x5000),
            exportNamesByAddress = mapOf(0x16C8L to "JNI_OnLoad", 0x5000L to "JNI_OnUnload"),
            definedFunctionAddresses = setOf(0x16C8, 0x3000, 0x5000),
        )
        val ordered = prepareFunctionList(
            listOf(
                item("sub_3424", 0xD60, "unwind"),
                item("sub_3372", 0xD2C, "unwind"),
                item("JNI_OnLoad", 0x16C8, "symbol", fromSymbol = true),
                item("sub_3388", 0xD3C, "unwind"),
                item("local_helper", 0x3000, "symbol", fromSymbol = true),
                item("sub_3396", 0xD44, "unwind"),
                item("JNI_OnUnload", 0x5000, "symbol", fromSymbol = true),
                item("sub_3404", 0xD4C, "unwind"),
            ),
            symbols,
        )
        assertEquals(
            listOf("JNI_OnLoad", "JNI_OnUnload", "local_helper", "sub_D2C", "sub_D3C", "sub_D44", "sub_D4C", "sub_D60"),
            ordered.map { it.displayName },
        )
        assertEquals(listOf(0, 0, 1, 2, 2, 2, 2, 2), ordered.map { functionGroup(it, symbols, 0) })
    }

    @Test
    fun decimalEngineNameAtAnExportAddressUsesTheElfSymbol() {
        val symbols = ElfFunctionSymbols(
            exportedAddresses = setOf(0x16C8),
            exportNamesByAddress = mapOf(0x16C8L to "JNI_OnLoad"),
            definedFunctionAddresses = setOf(0x16C8),
        )
        val prepared = prepareFunctionList(
            listOf(item("sub_5832", 0x16C8, "unwind")),
            symbols,
        )
        assertEquals("JNI_OnLoad", prepared.single().displayName)
        assertEquals("JNI_OnLoad", prepared.single().name)
        assertEquals(0, functionGroup(prepared.single(), symbols, 0))
    }

    @Test
    fun searchMatchesEveryGroupAndKeepsOrder() {
        val symbols = ElfFunctionSymbols(
            exportedAddresses = setOf(0x16C8),
            exportNamesByAddress = mapOf(0x16C8L to "JNI_OnLoad"),
            definedFunctionAddresses = setOf(0x16C8, 0x3000),
        )
        val ordered = prepareFunctionList(
            listOf(
                item("sub_3372", 0xD2C, "unwind"),
                item("JNI_OnLoad", 0x16C8, "symbol", fromSymbol = true),
                item("local_helper", 0x3000, "symbol", fromSymbol = true),
                item("sub_3404", 0xD4C, "unwind"),
            ),
            symbols,
        )
        assertEquals(listOf("JNI_OnLoad"), filterFunctions(ordered, "jni").map { it.displayName })
        assertEquals(listOf("local_helper"), filterFunctions(ordered, "helper").map { it.displayName })
        assertEquals(listOf("sub_D2C"), filterFunctions(ordered, "d2c").map { it.displayName })
        assertEquals(listOf("sub_D2C"), filterFunctions(ordered, "3372").map { it.displayName })
        assertEquals(listOf("sub_D2C"), filterFunctions(ordered, "0x00000d2c").map { it.displayName })
        assertEquals(
            listOf("JNI_OnLoad", "local_helper", "sub_D2C", "sub_D4C"),
            filterFunctions(ordered, "c").map { it.displayName },
        )
        assertEquals(ordered.map { it.displayName }, filterFunctions(ordered, "  ").map { it.displayName })
    }

    @Test
    fun listingAndCfgUseTheSameDisplayNames() {
        val fns = listOf(
            item("sub_3372", 0xD2C, "unwind"),
            item("JNI_OnLoad", 0x16C8, "symbol", fromSymbol = true),
        )
        val rows = ListingMerger.insertFunctionLabels(
            listOf(
                ListingRow(
                    kind = ListingKind.Insn,
                    address = 0xD2C,
                    size = 4,
                    insn = InstructionSnap(0xD2C, 4, "00000000", "bl", "sub_3372", "call", 0x16C8),
                    title = "bl",
                    subtitle = "00000000",
                ),
            ).withSharedAutoNames(fns),
            fns,
        )
        val label = rows.first { it.kind == ListingKind.FunctionLabel }
        assertEquals("sub_D2C", label.title)
        assertEquals("sub_D2C", rows.first { it.kind == ListingKind.Insn }.insn?.operands)

        val cfg = CfgSnapshot(
            functionName = "sub_3372",
            functionStart = 0xD2C,
            functionSize = 16,
            source = "unwind",
            entry = 0xD2C,
            truncated = false,
            truncationReason = null,
            blockCount = 1,
            instructionCount = 1,
            sectionName = ".text",
            functionEnd = 0xD3C,
            blocks = listOf(
                CfgBlockSnap(
                    id = 0,
                    start = 0xD2C,
                    end = 0xD3C,
                    type = "code",
                    unknownTarget = false,
                    inFunctionBounds = true,
                    instructions = listOf(InstructionSnap(0xD2C, 4, "00000000", "bl", "func_000016c8", "call", 0x16C8)),
                    successors = emptyList(),
                ),
            ),
        ).withSharedAutoNames(fns, fns.first())
        assertEquals("sub_D2C", cfg.functionName)
        assertEquals("JNI_OnLoad", cfg.blocks.single().instructions.single().operands)
        assertFalse(cfg.functionName.startsWith("sub_3372"))
        assertTrue(fns[1].hasRealSymbolName())
        assertFalse(fns[0].hasRealSymbolName())
    }

    private fun item(
        name: String,
        start: Long,
        source: String,
        fromSymbol: Boolean = false,
    ) = FunctionItem(
        name = name,
        start = start,
        size = 16,
        source = source,
        fromSymbol = fromSymbol,
        fromUnwind = source == "unwind",
        fromEntry = source == "entry",
    )
}
