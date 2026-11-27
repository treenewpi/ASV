package com.icode.asmviewer.data

data class AnalysisCursor(
    val binary: String = "",
    val functionEntry: Long? = null,
    val address: Long? = null,
    val addresses: Set<Long> = emptySet(),
    val origin: String = "none",
    val revision: Long = 0,
) {
    fun select(primary: Long?, all: Set<Long> = primary?.let { setOf(it) }.orEmpty(), source: String = origin): AnalysisCursor {
        if (primary == address && all == addresses && source == origin) return this
        return copy(address = primary, addresses = all, origin = source, revision = revision + 1)
    }
}
