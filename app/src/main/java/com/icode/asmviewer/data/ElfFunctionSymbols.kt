package com.icode.asmviewer.data

import java.io.File
import java.io.RandomAccessFile

/**
 * Defined function symbols from a linked ELF. Exports are GLOBAL/WEAK
 * FUNC/IFUNC entries in .dynsym. The engine JSON has no export flag.
 */
data class ElfFunctionSymbols(
    val exportedAddresses: Set<Long>,
    val exportNamesByAddress: Map<Long, String>,
    val definedFunctionAddresses: Set<Long>,
) {
    fun isExport(address: Long, imageBase: Long = 0L): Boolean {
        if (address in exportedAddresses) return true
        return imageBase != 0L && (address - imageBase) in exportedAddresses
    }

    fun exportName(address: Long, imageBase: Long = 0L): String? {
        exportNamesByAddress[address]?.let { return it }
        if (imageBase != 0L) return exportNamesByAddress[address - imageBase]
        return null
    }
}

fun readElfFunctionSymbols(file: File): ElfFunctionSymbols? {
    if (!file.isFile) return null
    val length = file.length()
    if (length < 64L || length > 96L * 1024L * 1024L) return null
    return try {
        RandomAccessFile(file, "r").use { raf -> parseElfFunctionSymbols(FileRange(raf)) }
    } catch (_: Exception) {
        null
    }
}

fun readElfFunctionSymbols(bytes: ByteArray): ElfFunctionSymbols? {
    if (bytes.size < 64) return null
    return try {
        parseElfFunctionSymbols(BytesRange(bytes))
    } catch (_: Exception) {
        null
    }
}

private interface BinaryRange {
    val size: Long
    fun read(offset: Long, length: Int): ByteArray?
}

private class BytesRange(private val bytes: ByteArray) : BinaryRange {
    override val size: Long get() = bytes.size.toLong()
    override fun read(offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length < 0 || offset > bytes.size || offset + length > bytes.size) return null
        return bytes.copyOfRange(offset.toInt(), (offset + length).toInt())
    }
}

private class FileRange(private val file: RandomAccessFile) : BinaryRange {
    override val size: Long get() = file.length()
    override fun read(offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length < 0 || offset > file.length() || offset + length > file.length()) return null
        val buf = ByteArray(length)
        file.seek(offset)
        var got = 0
        while (got < length) {
            val n = file.read(buf, got, length - got)
            if (n <= 0) return null
            got += n
        }
        return buf
    }
}

private const val SHT_SYMTAB = 2
private const val SHT_STRTAB = 3
private const val SHT_DYNSYM = 11
private const val STT_FUNC = 2
private const val STT_GNU_IFUNC = 10
private const val SHN_UNDEF = 0
private const val SHN_ABS = 0xfff1
private const val SHN_LORESERVE = 0xff00

private fun parseElfFunctionSymbols(src: BinaryRange): ElfFunctionSymbols? {
    val header = src.read(0, 64) ?: return null
    if (header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
        header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()
    ) {
        return null
    }
    if (header[4] != 2.toByte() || header[5] != 1.toByte()) return null
    val shoff = u64(header, 40)
    var shentsize = u16(header, 58)
    var shnum = u16(header, 60)
    var shstrndx = u16(header, 62)
    if (shoff <= 0L || shentsize < 64 || shnum == 0) return null
    if (shoff > src.size || shnum.toLong() * shentsize > src.size - shoff) return null
    val table = src.read(shoff, shnum * shentsize) ?: return null
    if (shstrndx >= shnum) return null

    data class Section(
        val name: Int,
        val type: Int,
        val offset: Long,
        val size: Long,
        val link: Int,
        val entsize: Long,
    )

    val sections = ArrayList<Section>(shnum)
    for (i in 0 until shnum) {
        val at = i * shentsize
        sections.add(
            Section(
                name = u32(table, at).toInt(),
                type = u32(table, at + 4).toInt(),
                offset = u64(table, at + 24),
                size = u64(table, at + 32),
                link = u32(table, at + 40).toInt(),
                entsize = u64(table, at + 56),
            ),
        )
    }
    val exports = LinkedHashMap<Long, String>()
    val defined = LinkedHashSet<Long>()
    for (section in sections) {
        val dyn = section.type == SHT_DYNSYM
        if (!dyn && section.type != SHT_SYMTAB) continue
        if (section.entsize != 24L || section.link !in sections.indices) continue
        val count = (section.size / 24L).toInt()
        if (count <= 0 || count > 1_000_000) continue
        val syms = src.read(section.offset, count * 24) ?: continue
        val link = sections[section.link]
        if (link.type != SHT_STRTAB || link.size <= 0L || link.size > 32L * 1024L * 1024L) continue
        val strings = src.read(link.offset, link.size.toInt()) ?: continue
        for (i in 0 until count) {
            val at = i * 24
            val nameOff = u32(syms, at).toInt()
            val info = syms[at + 4].toInt() and 0xff
            val other = syms[at + 5].toInt() and 0xff
            val shndx = u16(syms, at + 6)
            val value = u64(syms, at + 8)
            val bind = info ushr 4
            val type = info and 0xf
            if (type != STT_FUNC && type != STT_GNU_IFUNC) continue
            if (!isDefined(shndx)) continue
            val name = cString(strings, nameOff)
            if (name.isEmpty()) continue
            defined.add(value)
            if (!dyn || bind == 0) continue
            val visibility = other and 0x3
            if (visibility == 1 || visibility == 2) continue
            if (value !in exports) exports[value] = name
        }
    }
    return ElfFunctionSymbols(
        exportedAddresses = exports.keys.toSet(),
        exportNamesByAddress = exports.toMap(),
        definedFunctionAddresses = defined.toSet(),
    )
}

private fun isDefined(shndx: Int): Boolean {
    if (shndx == SHN_UNDEF) return false
    if (shndx == SHN_ABS) return true
    return shndx < SHN_LORESERVE
}

private fun cString(bytes: ByteArray, offset: Int): String {
    if (offset < 0 || offset >= bytes.size) return ""
    var end = offset
    while (end < bytes.size && bytes[end] != 0.toByte()) end++
    return bytes.decodeToString(offset, end)
}

private fun u16(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

private fun u32(bytes: ByteArray, offset: Int): Long =
    (bytes[offset].toLong() and 0xff) or
        ((bytes[offset + 1].toLong() and 0xff) shl 8) or
        ((bytes[offset + 2].toLong() and 0xff) shl 16) or
        ((bytes[offset + 3].toLong() and 0xff) shl 24)

private fun u64(bytes: ByteArray, offset: Int): Long {
    var value = 0L
    for (i in 0 until 8) {
        value = value or ((bytes[offset + i].toLong() and 0xff) shl (8 * i))
    }
    return value
}
