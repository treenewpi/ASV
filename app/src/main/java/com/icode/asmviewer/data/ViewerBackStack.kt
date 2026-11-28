package com.icode.asmviewer.data

/**
 * Chronological UI back stack for system / toolbar back.
 *
 * Address-level BL / jump history stays in [JumpStack] (the in-app History
 * button). This stack records the views the user actually opened or switched
 * to — function list, listing, CFG, decompile, replay details, and browse
 * screens — so back pops in open order instead of leaving the activity.
 */
enum class ViewerRoute {
    Home,
    InstalledApps,
    LibraryPicker,
    FunctionList,
    Listing,
    Cfg,
    Decompile,
    ReplayDetails,
}

data class ViewerBackState(
    val route: ViewerRoute,
    val viewMode: ViewMode = ViewMode.Cfg,
    val functionStart: Long? = null,
    val address: Long? = null,
    val listingAnchor: Long? = null,
    val listingOffset: Int = 0,
) {
    fun isSamePlace(other: ViewerBackState): Boolean =
        route == other.route &&
            viewMode == other.viewMode &&
            functionStart == other.functionStart &&
            address == other.address
}

class ViewerBackStack(private val maxSize: Int = 64) {
    private val frames = ArrayDeque<ViewerBackState>()

    val isNotEmpty: Boolean get() = frames.isNotEmpty()
    val size: Int get() = frames.size
    val last: ViewerBackState? get() = frames.lastOrNull()

    fun push(state: ViewerBackState) {
        val prev = frames.lastOrNull()
        if (prev != null && prev.isSamePlace(state)) return
        frames.addLast(state)
        while (frames.size > maxSize) frames.removeFirst()
    }

    fun pop(): ViewerBackState? = if (frames.isEmpty()) null else frames.removeLast()

    fun clear() {
        frames.clear()
    }

    fun snapshot(): List<ViewerBackState> = frames.toList()

    /** Drop listing / CFG / decompile / replay / address frames, keep browse + function list. */
    fun dropIntraFunctionFrames() {
        val keep = frames.filter {
            it.route == ViewerRoute.Home ||
                it.route == ViewerRoute.InstalledApps ||
                it.route == ViewerRoute.LibraryPicker ||
                it.route == ViewerRoute.FunctionList
        }
        frames.clear()
        // Re-push so adjacent duplicates stay collapsed.
        keep.forEach { push(it) }
    }
}
