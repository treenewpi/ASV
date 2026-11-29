package com.icode.asmviewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ElfFunctionSymbolsTest {
    @Test
    fun sampleLocalFunctionsAreNotExports() {
        val file = sampleSo()
        val symbols = readElfFunctionSymbols(file)
        assertTrue("parser failed for ${file.absolutePath}", symbols != null)
        val parsed = symbols!!
        assertTrue(0x159cL in parsed.definedFunctionAddresses)
        assertFalse(parsed.isExport(0x159cL))
        assertFalse(parsed.exportNamesByAddress.containsValue("linear_add"))
        assertNull(parsed.exportName(0x159cL))
    }

    @Test
    fun dynsymGlobalFunctionIsAnExportAndLocalIsNot() {
        val symbols = readElfFunctionSymbols(elfWithExportAndLocal())
        assertTrue(symbols != null)
        val parsed = symbols!!
        assertEquals("JNI_OnLoad", parsed.exportName(0x16C8))
        assertTrue(parsed.isExport(0x16C8))
        assertFalse(parsed.isExport(0xD2C))
        assertTrue(0xD2C in parsed.definedFunctionAddresses)
        assertTrue(0x16C8 in parsed.definedFunctionAddresses)
        assertFalse(0L in parsed.exportedAddresses)
        assertEquals("JNI_OnLoad", parsed.exportName(0x10000 + 0x16C8, imageBase = 0x10000))
    }

    @Test
    fun nonElfReturnsNull() {
        assertNull(readElfFunctionSymbols(byteArrayOf(0, 1, 2, 3)))
    }

    private fun sampleSo(): File {
        val candidates = listOf(
            File("src/main/assets/samples/libicode_android_sample.so"),
            File("app/src/main/assets/samples/libicode_android_sample.so"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("sample so not found in ${candidates.joinToString { it.path }}")
    }

    private fun elfWithExportAndLocal(): ByteArray {
        val dynStr = byteArrayOf(0) + "JNI_OnLoad".encodeToByteArray() + byteArrayOf(0) +
            "import_fn".encodeToByteArray() + byteArrayOf(0)
        val strtab = byteArrayOf(0) + "local_helper".encodeToByteArray() + byteArrayOf(0)
        val shstr = ByteArray(43)
        fun putName(at: Int, text: String) {
            text.encodeToByteArray().copyInto(shstr, at)
        }
        putName(1, ".dynsym")
        putName(9, ".dynstr")
        putName(17, ".symtab")
        putName(25, ".strtab")
        putName(33, ".shstrtab")

        val dynStrOff = 64
        val strOff = dynStrOff + dynStr.size
        val shStrOff = strOff + strtab.size
        val dynSymOff = align8(shStrOff + shstr.size)
        val symOff = dynSymOff + 3 * 24
        val shOff = align8(symOff + 2 * 24)

        val buf = ByteBuffer.allocate(shOff + 6 * 64).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0x7f); buf.put('E'.code.toByte()); buf.put('L'.code.toByte()); buf.put('F'.code.toByte())
        buf.put(2); buf.put(1); buf.put(1)
        buf.position(16)
        buf.putShort(3) // ET_DYN
        buf.putShort(183) // EM_AARCH64
        buf.putInt(1)
        buf.putLong(0)
        buf.putLong(0)
        buf.putLong(shOff.toLong())
        buf.putInt(0)
        buf.putShort(64)
        buf.putShort(0)
        buf.putShort(0)
        buf.putShort(64)
        buf.putShort(6)
        buf.putShort(5)

        buf.position(dynStrOff)
        buf.put(dynStr)
        buf.position(strOff)
        buf.put(strtab)
        buf.position(shStrOff)
        buf.put(shstr)

        buf.position(dynSymOff)
        putSym(buf, 0, 0, 0, 0, 0, 0)
        putSym(buf, 1, 1, 2, 1, 0x16C8, 0x1C0)
        putSym(buf, 12, 1, 2, 0, 0, 0)
        buf.position(symOff)
        putSym(buf, 0, 0, 0, 0, 0, 0)
        putSym(buf, 1, 0, 2, 1, 0xD2C, 16)

        buf.position(shOff)
        repeat(6) { putShdr(buf, 0, 0, 0, 0, 0, 0, 0) }
        fun shdr(index: Int, name: Int, type: Int, offset: Int, size: Int, link: Int, info: Int, entsize: Int) {
            buf.position(shOff + index * 64)
            putShdr(buf, name, type, offset.toLong(), size.toLong(), link, info, entsize.toLong())
        }
        shdr(1, 1, 11, dynSymOff, 3 * 24, link = 2, info = 1, entsize = 24)
        shdr(2, 9, 3, dynStrOff, dynStr.size, link = 0, info = 0, entsize = 0)
        shdr(3, 17, 2, symOff, 2 * 24, link = 4, info = 1, entsize = 24)
        shdr(4, 25, 3, strOff, strtab.size, link = 0, info = 0, entsize = 0)
        shdr(5, 33, 3, shStrOff, shstr.size, link = 0, info = 0, entsize = 0)
        return buf.array()
    }

    private fun putSym(buf: ByteBuffer, name: Int, bind: Int, type: Int, shndx: Int, value: Long, size: Long) {
        buf.putInt(name)
        buf.put(((bind shl 4) or type).toByte())
        buf.put(0)
        buf.putShort(shndx.toShort())
        buf.putLong(value)
        buf.putLong(size)
    }

    private fun putShdr(
        buf: ByteBuffer,
        name: Int,
        type: Int,
        offset: Long,
        size: Long,
        link: Int,
        info: Int,
        entsize: Long,
    ) {
        buf.putInt(name)
        buf.putInt(type)
        buf.putLong(0)
        buf.putLong(0)
        buf.putLong(offset)
        buf.putLong(size)
        buf.putInt(link)
        buf.putInt(info)
        buf.putLong(1)
        buf.putLong(entsize)
    }

    private fun align8(value: Int): Int = (value + 7) and 7.inv()
}
