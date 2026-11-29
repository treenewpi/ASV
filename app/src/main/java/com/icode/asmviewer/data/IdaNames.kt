package com.icode.asmviewer.data

/**
 * IDA default names: prefix + uppercase hex address, no 0x and no extra leading zeros.
 * Real symbols such as JNI_OnLoad stay. Decimal engine labels such as sub_3372
 * are normalized from the function address.
 */
object IdaNames {
    private val AUTO = Regex(
        """^(dword|qword|byte|word|sub|loc|unk|off|asc|func|view)_((?:0[xX])?[0-9A-Fa-f]+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val TOKEN = Regex(
        """(?<![A-Za-z0-9_$.])(dword|qword|byte|word|sub|loc|unk|off|asc|func|view)_((?:0[xX])?[0-9A-Fa-f]+)(?![A-Za-z0-9_])""",
        RegexOption.IGNORE_CASE,
    )

    fun hex(address: Long): String = address.toULong().toString(16).uppercase()

    fun autoName(prefix: String, address: Long): String = "${canonicalPrefix(prefix)}_${hex(address)}"

    fun isCanonicalAutoName(shown: String, start: Long): Boolean {
        val match = AUTO.matchEntire(shown.trim()) ?: return false
        return match.groupValues[2].equals(hex(start), ignoreCase = true)
    }

    fun functionDisplayName(
        name: String,
        start: Long,
        source: String,
        fromSymbol: Boolean = false,
    ): String {
        val trimmed = name.trim()
        val match = AUTO.matchEntire(trimmed)
        if (match != null && isGeneratedAutoName(match, start, fromSymbol, source)) {
            val prefix = if (source == "executable_view") "view" else canonicalPrefix(match.groupValues[1])
            return autoName(prefix, start)
        }
        if (trimmed.isEmpty()) {
            val prefix = if (source == "executable_view") "view" else "sub"
            return autoName(prefix, start)
        }
        return name
    }

    fun rewrite(text: String, functions: List<FunctionItem>): String = rewriteTracked(text, functions).text

    fun rewriteTracked(text: String, functions: List<FunctionItem>): RewrittenAutoText {
        if (text.isEmpty() || '_' !in text) return RewrittenAutoText(text, emptyList())
        val index = NameIndex(functions)
        val sb = StringBuilder(text.length)
        val edits = ArrayList<TextEdit>()
        var i = 0
        var out = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '"' || c == '\'') {
                val end = endOfQuoted(text, i)
                sb.append(text, i, end)
                out += end - i
                i = end
                continue
            }
            if (isTokenStart(text, i)) {
                val match = TOKEN.matchAt(text, i)
                if (match != null) {
                    val raw = match.value
                    val repl = replacement(match.groupValues[1], match.groupValues[2], raw, index)
                    if (repl != null && repl != raw) {
                        edits.add(TextEdit(i, i + raw.length, out, out + repl.length))
                        sb.append(repl)
                        out += repl.length
                    } else {
                        sb.append(raw)
                        out += raw.length
                    }
                    i += raw.length
                    continue
                }
            }
            sb.append(c)
            out += 1
            i += 1
        }
        return if (edits.isEmpty()) RewrittenAutoText(text, emptyList()) else RewrittenAutoText(sb.toString(), edits)
    }

    private fun isGeneratedAutoName(
        match: MatchResult,
        address: Long,
        fromSymbol: Boolean,
        source: String,
    ): Boolean {
        val suffix = match.groupValues[2]
        val body = stripHexPrefix(suffix)
        val styledHex = suffixHasRadix(suffix) ||
            body.any { it in 'a'..'f' || it in 'A'..'F' } ||
            (body.length > 1 && body[0] == '0')
        val pureDecimal = body.isNotEmpty() && body.all { it.isDigit() } && !styledHex
        val symbolOwned = fromSymbol || source == "symbol"
        // Keep a symbol whose spelling is already hex (sub_dead, sub_D2C).
        // Decimal engine labels (sub_3372) are still rewritten.
        if (symbolOwned && !pureDecimal) return false
        val resolved = resolveSuffix(suffix, NameIndex.of(address))
        if (resolved == address) return true
        return pureDecimal && !symbolOwned
    }

    private fun suffixHasRadix(suffix: String): Boolean =
        suffix.length > 2 && suffix[0] == '0' && (suffix[1] == 'x' || suffix[1] == 'X')

    private fun replacement(prefix: String, suffix: String, raw: String, index: NameIndex): String? {
        val address = resolveSuffix(suffix, index) ?: return null
        val canonical = canonicalPrefix(prefix)
        val useFunction = canonical == "sub" || canonical == "view"
        val fn = if (useFunction) index.functionAt(address) else null
        val repl = if (fn != null) fn.displayName else "${canonical}_${hex(address)}"
        if (repl == raw) return repl
        if (!shouldNormalize(prefix, suffix, address, index)) return null
        return repl
    }

    private fun shouldNormalize(prefix: String, suffix: String, address: Long, index: NameIndex): Boolean {
        val p = prefix.lowercase()
        if (p == "func") return true
        if (suffix.length > 2 && suffix[0] == '0' && (suffix[1] == 'x' || suffix[1] == 'X')) return true
        val body = stripHexPrefix(suffix)
        if (body.length > 1 && body[0] == '0') return true
        val canonical = canonicalPrefix(prefix)
        if ((canonical == "sub" || canonical == "view") && index.has(address)) return true
        val ida = hex(address)
        val addressShaped = body.any { it.isDigit() } && body.any { it in 'a'..'f' || it in 'A'..'F' }
        if (addressShaped && body != ida) return true
        if (body.all { it.isDigit() } && index.has(address)) {
            val asHex = body.toULongOrNull(16)?.toLong()
            if (asHex != address) return true
        }
        return false
    }

    /**
     * Plain digits are decimal when that address is a known function and the
     * same digits are not also a known hex address. 0x, leading zeros, and
     * A–F are hex. Ambiguous digit strings are left as hex so a second pass
     * does not retarget an already IDA-shaped name.
     */
    private fun resolveSuffix(suffix: String, index: NameIndex): Long? {
        val forceHex = suffix.length > 2 && suffix[0] == '0' && (suffix[1] == 'x' || suffix[1] == 'X')
        val body = if (forceHex) suffix.substring(2) else suffix
        if (body.isEmpty() || body.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        val hexVal = body.toULongOrNull(16)?.toLong() ?: return null
        if (forceHex || body.any { it in 'a'..'f' || it in 'A'..'F' }) return hexVal
        if (body.length > 1 && body[0] == '0') return hexVal
        val decVal = body.toULongOrNull(10)?.toLong()
        val decKnown = decVal != null && index.has(decVal)
        val hexKnown = index.has(hexVal)
        return when {
            decKnown && !hexKnown -> decVal
            hexKnown && !decKnown -> hexVal
            decKnown && hexKnown && decVal == hexVal -> decVal
            else -> if (decKnown && hexKnown) null else hexVal
        }
    }

    private fun stripHexPrefix(suffix: String): String =
        if (suffix.length > 2 && suffix[0] == '0' && (suffix[1] == 'x' || suffix[1] == 'X')) suffix.substring(2) else suffix

    private fun canonicalPrefix(prefix: String): String = when (prefix.lowercase()) {
        "func" -> "sub"
        else -> prefix.lowercase()
    }

    private fun isTokenStart(text: String, index: Int): Boolean {
        val c = text[index]
        if (!c.isLetter()) return false
        if (index == 0) return true
        val prev = text[index - 1]
        return prev !in 'A'..'Z' && prev !in 'a'..'z' && prev !in '0'..'9' && prev != '_' && prev != '$' && prev != '.'
    }

    private fun endOfQuoted(text: String, start: Int): Int {
        val quote = text[start]
        var i = start + 1
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                i += 2
                continue
            }
            if (c == quote) return i + 1
            if (c == '\n') return i
            i++
        }
        return text.length
    }
}

class RewrittenAutoText internal constructor(
    val text: String,
    private val edits: List<TextEdit>,
) {
    fun mapStart(offset: Int): Int = map(offset, exclusiveEnd = false)

    fun mapEnd(offset: Int): Int = map(offset, exclusiveEnd = true)

    private fun map(index: Int, exclusiveEnd: Boolean): Int {
        var delta = 0
        for (edit in edits) {
            if (index < edit.oldStart) return index + delta
            val inside = index < edit.oldEnd || (exclusiveEnd && index == edit.oldEnd)
            if (inside) {
                if (exclusiveEnd && index == edit.oldEnd) return edit.newEnd
                if (index <= edit.oldStart) return edit.newStart
                val oldLen = (edit.oldEnd - edit.oldStart).coerceAtLeast(1)
                val newLen = edit.newEnd - edit.newStart
                val rel = ((index - edit.oldStart).toLong() * newLen / oldLen).toInt()
                return edit.newStart + rel
            }
            delta += (edit.newEnd - edit.newStart) - (edit.oldEnd - edit.oldStart)
        }
        return index + delta
    }
}

internal data class TextEdit(val oldStart: Int, val oldEnd: Int, val newStart: Int, val newEnd: Int)

private class NameIndex(functions: List<FunctionItem>) {
    private val byAddress: Map<Long, FunctionItem>
    private val addresses: Set<Long>

    init {
        val chosen = LinkedHashMap<Long, FunctionItem>()
        for (fn in functions) {
            val current = chosen[fn.start]
            chosen[fn.start] = if (current == null || (!current.hasRealSymbolName() && fn.hasRealSymbolName())) fn else current
        }
        byAddress = chosen
        addresses = chosen.keys
    }

    fun has(address: Long): Boolean = address in addresses

    fun functionAt(address: Long): FunctionItem? = byAddress[address]

    companion object {
        fun of(address: Long): NameIndex = NameIndex(listOf(placeholder(address)))

        private fun placeholder(address: Long) = FunctionItem(
            name = "",
            start = address,
            size = 0,
            source = "",
            fromSymbol = false,
            fromUnwind = false,
            fromEntry = false,
        )
    }
}

fun FunctionItem.hasRealSymbolName(): Boolean {
    val shown = displayName.trim()
    if (shown.isEmpty()) return false
    if (!IdaNames.isCanonicalAutoName(shown, start)) return true
    return (fromSymbol || source == "symbol") && name == shown
}

fun orderFunctions(
    functions: List<FunctionItem>,
    symbols: ElfFunctionSymbols? = null,
    imageBase: Long = 0L,
): List<FunctionItem> {
    return functions.sortedWith(
        compareBy<FunctionItem> { functionGroup(it, symbols, imageBase) }
            .thenBy { it.start.toULong() }
            .thenBy { it.displayName }
            .thenBy { it.name }
            .thenBy { it.source },
    )
}

fun prepareFunctionList(
    functions: List<FunctionItem>,
    symbols: ElfFunctionSymbols? = null,
    imageBase: Long = 0L,
): List<FunctionItem> = orderFunctions(applyExportNames(functions, symbols, imageBase), symbols, imageBase)

fun filterFunctions(functions: List<FunctionItem>, query: String): List<FunctionItem> {
    val raw = query.trim()
    if (raw.isEmpty()) return functions
    val q = raw.lowercase()
    val qHex = q.removePrefix("0x")
    return functions.filter { fn ->
        fn.displayName.lowercase().contains(q) ||
            fn.name.lowercase().contains(q) ||
            IdaNames.hex(fn.start).lowercase().contains(qHex) ||
            formatHex(fn.start, 8).lowercase().contains(q) ||
            formatHex(fn.start).lowercase().contains(q) ||
            formatAddr(fn.start).lowercase().contains(q)
    }
}

/** 0 exported symbol, 1 other symbol, 2 sub_/view_ auto name. */
internal fun functionGroup(fn: FunctionItem, symbols: ElfFunctionSymbols?, imageBase: Long): Int {
    if (!fn.hasRealSymbolName()) return 2
    if (symbols != null && symbols.isExport(fn.start, imageBase)) return 0
    return 1
}

private fun applyExportNames(
    functions: List<FunctionItem>,
    symbols: ElfFunctionSymbols?,
    imageBase: Long,
): List<FunctionItem> {
    if (symbols == null) return functions
    return functions.map { fn ->
        if (fn.hasRealSymbolName()) return@map fn
        val exportName = symbols.exportName(fn.start, imageBase) ?: return@map fn
        if (exportName.isBlank() || IdaNames.isCanonicalAutoName(exportName, fn.start)) return@map fn
        fn.copy(name = exportName, fromSymbol = true, source = "symbol")
    }
}

fun CfgSnapshot.withSharedAutoNames(
    functions: List<FunctionItem>,
    preferred: FunctionItem? = null,
): CfgSnapshot {
    val name = when {
        preferred != null && preferred.start == functionStart -> preferred.displayName
        else -> functions.firstOrNull { it.start == functionStart }?.displayName ?: functionName
    }
    return copy(
        functionName = name,
        blocks = blocks.map { block ->
            block.copy(
                instructions = block.instructions.map { insn ->
                    val operands = IdaNames.rewrite(insn.operands, functions)
                    if (operands == insn.operands) insn else insn.copy(operands = operands)
                },
            )
        },
    )
}

fun List<ListingRow>.withSharedAutoNames(functions: List<FunctionItem>): List<ListingRow> {
    if (isEmpty()) return this
    return map { row ->
        if (row.kind == ListingKind.FunctionLabel) return@map row
        val insn = row.insn?.let { snap ->
            val operands = IdaNames.rewrite(snap.operands, functions)
            if (operands == snap.operands) snap else snap.copy(operands = operands)
        }
        val title = IdaNames.rewrite(row.title, functions)
        val subtitle = IdaNames.rewrite(row.subtitle, functions)
        if (insn == row.insn && title == row.title && subtitle == row.subtitle) row
        else row.copy(insn = insn, title = title, subtitle = subtitle)
    }
}
