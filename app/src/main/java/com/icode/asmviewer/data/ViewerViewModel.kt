package com.icode.asmviewer.data

import android.app.Application
import android.net.Uri
import com.icode.asmviewer.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.File
import java.util.ArrayDeque
import com.icode.asmviewer.decompiler.DecompilerNative
import com.icode.asmviewer.decompiler.DecompileResult
import com.icode.asmviewer.decompiler.DecompileTarget
import com.icode.asmviewer.decompiler.DecompileUiState

class ViewerViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = EngineNative()

    var darkTheme by mutableStateOf(true)
        private set
    var busyMessage by mutableStateOf<String?>(null)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    var image by mutableStateOf<ImageInfo?>(null)
        private set
    var functions by mutableStateOf<List<FunctionItem>>(emptyList())
        private set
    var functionQuery by mutableStateOf("")
        private set
    var selectedFunction by mutableStateOf<FunctionItem?>(null)
        private set
    var snapshot by mutableStateOf<CfgSnapshot?>(null)
        private set
    var layout by mutableStateOf<CfgLayout?>(null)
        private set
    var viewMode by mutableStateOf(ViewMode.Cfg)
        private set
    private var cursorState by mutableStateOf(AnalysisCursor())
    var cursor: AnalysisCursor
        get() = cursorState
        private set(value) {
            if (value != cursorState) {
                cursorState = value
                android.util.Log.i("ASVSync", "cursor rev=${value.revision} origin=${value.origin} fn=${value.functionEntry?.toString(16)} address=${value.address?.toString(16)} set=${value.addresses.map { it.toString(16) }}")
            }
        }
    var selectedAddress: Long?
        get() = cursor.address
        private set(value) {
            if (cursor.address != value) cursor = cursor.select(value).copy(functionEntry = value?.let { functionContaining(it)?.start })
        }
    var browseScreen by mutableStateOf(BrowseScreen.Home)
        private set
    var pendingLibraries by mutableStateOf<List<NativeLibRef>>(emptyList())
        private set
    var pendingLibraryTitle by mutableStateOf("")
        private set
    var installedAppQuery by mutableStateOf("")
        private set
    var installedApps by mutableStateOf<List<InstalledAppEntry>?>(null)
        private set
    var installedAppsLoading by mutableStateOf(false)
        private set
    private var installedAppsJob: Job? = null
    var replayReport by mutableStateOf<ReplayReport?>(null)
        private set
    var replayPanelExpanded by mutableStateOf(false)
    var replayDetailsOpen by mutableStateOf(false)
        private set
    var addressKind by mutableStateOf(AppLocale.storedAddressKind(app))
        private set
    var viewportKind by mutableStateOf(ViewportRequest.None)
        private set
    var viewportSeq by mutableStateOf(0)
        private set
    var canJumpBack by mutableStateOf(false)
        private set
    var maxBlocks by mutableStateOf(4096L)
        private set
    var extractedLibraries by mutableStateOf<List<ApkImporter.ExtractedSo>>(emptyList())
        private set

    var listingRows by mutableStateOf<List<ListingRow>>(emptyList())
        private set
    var listingReachedStart by mutableStateOf(false)
        private set
    var listingReachedEnd by mutableStateOf(false)
        private set
    var listingLoadingBefore by mutableStateOf(false)
        private set
    var listingLoadingAfter by mutableStateOf(false)
        private set
    var listingAnchorAddress by mutableStateOf<Long?>(null)
        private set
    var listingAnchorSeq by mutableStateOf(0)
        private set

    private var previousBrowse: BrowseScreen = BrowseScreen.Home
    private var sessionHandle: Long = 0
    private var analysisJob: Job? = null
    private var cfgRequestId: Int = 0
    private var listingViewportAnchor: Long? = null
    private var listingViewportOffset: Int = 0
    var listingRestoreOffset: Int = 0
        private set
    private var decompileOpenRevision: Long = 0
    private var listingSelectionInViewport: Boolean = true
    private var listingJob: Job? = null
    private var listingEpoch: Int = 0
    private var listingRaw: List<ListingRow> = emptyList()
    private val jumpHistory = JumpStack()
    private val viewStack = ViewerBackStack()
    private var suppressViewRecord = false
    private var lastNavigateBackAtMs = 0L
    var canNavigateBack by mutableStateOf(false)
        private set
    private var pendingRowTap: PendingRowTap? = null
    var doubleTapTimeoutMs: Long = Arm64Bl.DOUBLE_TAP_TIMEOUT_DEFAULT_MS
    private val cfgCache = LinkedHashMap<String, CfgSnapshot>()
    private val decompiler = DecompilerNative()
    private val decompileCache = object : LinkedHashMap<String, DecompileResult>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DecompileResult>): Boolean = size > 24
    }
    private var decompileRequestId: Long = 0L
    private var decompileJob: Job? = null
    var decompilerUi by mutableStateOf(DecompileUiState())
        private set
    val decompilerOpen: Boolean get() = decompilerUi.open

    private companion object {
        const val LISTING_PAGE = 128L
        const val LISTING_MAX_ROWS = 4096
    }

    val filteredFunctions: List<FunctionItem>
        get() = filterFunctions(functions, functionQuery)

    val replayPathBlocks: Set<Long>
        get() = replayReport?.pathBlocks?.toSet().orEmpty()

    private fun str(id: Int, vararg args: Any): String =
        getApplication<Application>().getString(id, *args)

    private fun fail(error: Throwable) {
        errorMessage = EngineErrors.localize(getApplication(), error)
    }

    private fun fail(message: String) {
        errorMessage = message
    }

    private fun requestViewport(kind: ViewportRequest) {
        viewportKind = kind
        viewportSeq += 1
    }

    fun consumeViewportRequest() {
        if (viewportKind != ViewportRequest.None) {
            viewportKind = ViewportRequest.None
        }
    }

    private fun refreshJumpBack() {
        canJumpBack = jumpHistory.isNotEmpty
        refreshCanNavigateBack()
    }

    private fun currentViewerRoute(): ViewerRoute = when {
        decompilerUi.open -> ViewerRoute.Decompile
        replayDetailsOpen -> ViewerRoute.ReplayDetails
        browseScreen == BrowseScreen.Home -> ViewerRoute.Home
        browseScreen == BrowseScreen.InstalledApps -> ViewerRoute.InstalledApps
        browseScreen == BrowseScreen.LibraryPicker -> ViewerRoute.LibraryPicker
        selectedFunction == null && selectedAddress == null -> ViewerRoute.FunctionList
        viewMode == ViewMode.Flat -> ViewerRoute.Listing
        else -> ViewerRoute.Cfg
    }

    private fun captureViewState(): ViewerBackState = ViewerBackState(
        route = currentViewerRoute(),
        viewMode = viewMode,
        functionStart = selectedFunction?.start,
        address = selectedAddress,
        listingAnchor = listingViewportAnchor,
        listingOffset = listingViewportOffset,
    )

    private fun recordView() {
        if (suppressViewRecord) return
        viewStack.push(captureViewState())
        refreshCanNavigateBack()
    }

    private fun refreshCanNavigateBack() {
        canNavigateBack = viewStack.isNotEmpty ||
            decompilerUi.open ||
            replayDetailsOpen ||
            selectedFunction != null ||
            selectedAddress != null ||
            browseScreen != BrowseScreen.Home
    }

    private inline fun withoutViewRecord(block: () -> Unit) {
        val prev = suppressViewRecord
        suppressViewRecord = true
        try {
            block()
        } finally {
            suppressViewRecord = prev
        }
    }

    fun toggleTheme() { darkTheme = !darkTheme }
    fun dismissError() { errorMessage = null }
    fun dismissNotice() { notice = null }
    fun notifyCopied() { notice = str(R.string.action_copied) }
    fun setQuery(value: String) { functionQuery = value }

    fun selectCfgAddress(address: Long) {
        cursor = cursor.select(address, source = "cfg").copy(functionEntry = functionContaining(address)?.start)
        selectedFunction = functionContaining(address)
        replayReport = null
        replayDetailsOpen = false
    }

    fun selectPseudocodeAddresses(addresses: Set<Long>, preferred: Long?, expectedRequest: Long) {
        val result = decompilerUi.result ?: return
        if (result.requestId != expectedRequest) return
        val allowed = result.spans.map { it.address }.toSet()
        val actual = addresses.intersect(allowed)
        if (actual.isEmpty()) return
        android.util.Log.i("ASVSync", "pseudo request=$expectedRequest ops=${result.spans.filter { it.address in actual }.map { it.op }.distinct()} addresses=${actual.map { it.toString(16) }}")
        val address = preferred?.takeIf { it in actual } ?: selectedAddress?.takeIf { it in actual } ?: actual.first()
        cursor = cursor.select(address, actual, "pseudocode").copy(functionEntry = decompilerUi.target?.entry)
        selectedFunction = functionContaining(address)
        listingViewportAnchor = address
        listingSelectionInViewport = true
    }

    /** Three-view switch. Recorded for system back so tab changes can be unwound. */
    fun showSynchronizedView(mode: ViewMode) {
        android.util.Log.i("ASVSync", "switch $mode address=${selectedAddress?.toString(16)}")
        val address = selectedAddress
        val leavingDecompile = decompilerUi.open
        if (leavingDecompile || viewMode != mode) recordView()
        closeDecompiler()
        viewMode = mode
        if (mode == ViewMode.Flat) {
            if (address != null) ensureListingAround(address)
        } else syncCfgAtAddress(address)
    }

    fun updateViewMode(mode: ViewMode) {
        if (viewMode != mode) recordView()
        if (viewMode == mode) {
            if (mode == ViewMode.Flat) {
                val va = selectedAddress ?: selectedFunction?.start
                if (va != null) ensureListingAround(va)
            } else if (mode == ViewMode.Cfg) {
                syncCfgFromListingContext()
            }
            return
        }
        val fromListing = viewMode == ViewMode.Flat
        val anchor = if (fromListing) resolveCfgSyncAddress(selectedAddress, listingSelectionInViewport, listingViewportAnchor) else selectedAddress
        viewMode = mode
        if (mode == ViewMode.Cfg) {
            syncCfgAtAddress(anchor)
        }
        if (mode == ViewMode.Flat) {
            val va = selectedAddress ?: selectedFunction?.start
            if (va != null) ensureListingAround(va)
        }
    }

    fun updateListingViewport(firstVisibleCode: Long?, selectionInViewport: Boolean, offset: Int = 0) {
        listingViewportOffset = offset
        listingViewportAnchor = firstVisibleCode
        listingSelectionInViewport = selectionInViewport
    }

    /**
     * Tab switch only: resolve the function that the listing is actually
     * showing, then load/reuse that function's graph. Ordinary scrolling
     * reports a viewport but does not rebuild CFG.
     */

    /**
     * Prefer the selected instruction when it is still on screen; otherwise
     * use the first visible code address so CFG follows the listing the user
     * is actually looking at. Does not invent a function boundary.
     */
    internal fun resolveCfgSyncAddress(
        selectedAddress: Long?,
        selectionInViewport: Boolean,
        viewportAnchor: Long?,
    ): Long? {
        if (selectedAddress != null && selectionInViewport) return selectedAddress
        if (viewportAnchor != null) return viewportAnchor
        return selectedAddress
    }

    fun syncCfgFromListingContext() {
        val addr = if (viewMode == ViewMode.Flat) resolveCfgSyncAddress(
            selectedAddress, listingSelectionInViewport, listingViewportAnchor,
        ) else selectedAddress
        syncCfgAtAddress(addr)
    }

    private fun syncCfgAtAddress(addr: Long?) {
        if (addr == null) {
            if (selectedFunction != null && snapshot != null) {
                requestViewport(ViewportRequest.FitAll)
            }
            return
        }
        val fn = functionContaining(addr)
        if (fn == null) {
            showUnownedCfgState(addr)
            return
        }
        if (selectedFunction?.start == fn.start) {
            if (selectedAddress != addr) {
                replayReport = null
                replayDetailsOpen = false
            }
            selectedAddress = addr
            if (snapshot != null && snapshot?.functionStart == fn.start) {
                requestViewport(ViewportRequest.FitAll)
            } else {
                analyzeFunction(fn, addr)
            }
            return
        }
        selectedFunction = fn
        selectedAddress = addr
        replayReport = null
        replayDetailsOpen = false
        analyzeFunction(fn, addr)
    }

    private fun showUnownedCfgState(addr: Long) {
        ++cfgRequestId
        analysisJob?.cancel()
        selectedFunction = null
        selectedAddress = addr
        snapshot = null
        layout = null
        replayReport = null
        replayDetailsOpen = false
        notice = str(R.string.cfg_no_function)
    }
    fun updateAddressKind(kind: AddressKind) {
        addressKind = kind
        AppLocale.storeAddressKind(getApplication(), kind)
    }
    fun updateMaxBlocks(value: Long) { maxBlocks = value.coerceIn(16L, 50_000L) }

    fun openBuiltinSample() {
        viewModelScope.launch {
            try {
                busyMessage = str(R.string.busy_loading_sample)
                val file = withContext(Dispatchers.IO) { ApkImporter.installBuiltinSample(getApplication()) }
                openFileInternal(file, builtin = true, label = str(R.string.builtin_sample_label))
            } catch (t: Throwable) {
                fail(t)
            } finally {
                busyMessage = null
            }
        }
    }

    fun importApkUri(uri: Uri, displayName: String?) {
        viewModelScope.launch {
            try {
                busyMessage = str(R.string.busy_listing_apk)
                val dest = File(getApplication<Application>().filesDir, "imported/apk_${System.currentTimeMillis()}/container.apk")
                val label = displayName ?: str(R.string.chosen_apk)
                val libs = withContext(Dispatchers.IO) {
                    ApkImporter.listArm64LibrariesFromUri(getApplication(), uri, dest, label)
                }
                pendingLibraries = libs
                pendingLibraryTitle = str(R.string.libs_from_apk, label)
                previousBrowse = BrowseScreen.Home
                recordView()
                browseScreen = BrowseScreen.LibraryPicker
                refreshCanNavigateBack()
                notice = str(R.string.libs_listed_notice, libs.size)
            } catch (t: Throwable) {
                fail(t)
            } finally {
                busyMessage = null
            }
        }
    }

    fun importElfUri(uri: Uri, displayName: String?) {
        viewModelScope.launch {
            try {
                busyMessage = str(R.string.busy_opening_elf)
                val dest = File(getApplication<Application>().filesDir, "imported/elf_${System.currentTimeMillis()}.bin")
                val file = withContext(Dispatchers.IO) {
                    ApkImporter.copyUriToFile(getApplication(), uri, dest)
                }
                pendingLibraries = emptyList()
                openFileInternal(file, builtin = false, label = displayName ?: file.name)
            } catch (t: Throwable) {
                fail(t)
            } finally {
                busyMessage = null
            }
        }
    }

    /** Open an already-copied ELF/.so from local storage (used by tests and any local path). */
    fun openElfFromFile(file: File, label: String) {
        viewModelScope.launch {
            try {
                busyMessage = str(R.string.busy_opening_elf)
                pendingLibraries = emptyList()
                openFileInternal(file, builtin = false, label = label)
            } catch (t: Throwable) {
                fail(t)
            } finally {
                busyMessage = null
            }
        }
    }

    fun showInstalledApps() {
        installedAppQuery = ""
        recordView()
        browseScreen = BrowseScreen.InstalledApps
        refreshCanNavigateBack()
        // Set loading before the first frame of the list pane so a spinner
        // appears immediately; the actual query runs off the main thread.
        if (installedApps == null) {
            installedAppsLoading = true
        }
    }

    fun updateInstalledAppQuery(value: String) { installedAppQuery = value }

    fun refreshInstalledApps(pm: android.content.pm.PackageManager, selfPackage: String) {
        installedAppsJob?.cancel()
        installedAppsLoading = true
        installedAppsJob = viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    InstalledApps.loadVisibleApps(pm, selfPackage)
                }
                installedApps = list
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                fail(t)
                if (installedApps == null) installedApps = emptyList()
            } finally {
                installedAppsLoading = false
            }
        }
    }

    fun importInstalledApp(entry: InstalledAppEntry) {
        viewModelScope.launch {
            try {
                busyMessage = str(R.string.busy_listing_installed)
                val containers = InstalledApps.apkContainersFor(entry)
                val libs = withContext(Dispatchers.IO) { ApkImporter.listArm64Libraries(containers) }
                pendingLibraries = libs
                pendingLibraryTitle = "${entry.label}（${entry.packageName}）"
                previousBrowse = BrowseScreen.InstalledApps
                recordView()
                browseScreen = BrowseScreen.LibraryPicker
                refreshCanNavigateBack()
                notice = str(R.string.libs_installed_notice)
            } catch (t: Throwable) {
                fail(t)
            } finally {
                busyMessage = null
            }
        }
    }

    fun openSelectedLibrary(ref: NativeLibRef) {
        viewModelScope.launch {
            try {
                busyMessage = str(R.string.busy_opening_lib, ref.soName)
                val dir = File(getApplication<Application>().filesDir, "imported/so_${System.currentTimeMillis()}")
                val so = withContext(Dispatchers.IO) { ApkImporter.extractLibrary(ref, dir) }
                extractedLibraries = listOf(so)
                openFileInternal(so.file, builtin = false, label = "${pendingLibraryTitle} / ${ref.soName}")
            } catch (t: Throwable) {
                fail(t)
            } finally {
                busyMessage = null
            }
        }
    }

    fun goHome() {
        viewStack.clear()
        closeSession()
        pendingLibraries = emptyList()
        pendingLibraryTitle = ""
        browseScreen = BrowseScreen.Home
        refreshCanNavigateBack()
    }

    fun cancelLibraryPick() {
        pendingLibraries = emptyList()
        browseScreen = previousBrowse
        refreshCanNavigateBack()
    }

    fun navigateBack(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastNavigateBackAtMs < 50L) return true
        lastNavigateBackAtMs = now
        val prev = viewStack.pop()
        if (prev != null) {
            restoreView(prev)
            return true
        }
        // Fallback when a forward navigation was not recorded on the view stack.
        if (decompilerUi.open) {
            backFromDecompiler()
            refreshCanNavigateBack()
            return true
        }
        if (replayDetailsOpen) {
            closeReplayDetails()
            refreshCanNavigateBack()
            return true
        }
        if (selectedFunction != null || selectedAddress != null) {
            if (jumpBack()) return true
            clearFunctionSelection()
            refreshCanNavigateBack()
            return true
        }
        val handled = when (browseScreen) {
            BrowseScreen.Functions -> {
                closeSession()
                browseScreen = if (pendingLibraries.isNotEmpty()) BrowseScreen.LibraryPicker else BrowseScreen.Home
                true
            }
            BrowseScreen.LibraryPicker -> {
                cancelLibraryPick()
                true
            }
            BrowseScreen.InstalledApps -> {
                browseScreen = BrowseScreen.Home
                true
            }
            BrowseScreen.Home -> false
        }
        refreshCanNavigateBack()
        return handled
    }

    private fun restoreView(state: ViewerBackState) {
        withoutViewRecord {
            when (state.route) {
                ViewerRoute.Home -> {
                    closeSession()
                    pendingLibraries = emptyList()
                    pendingLibraryTitle = ""
                    browseScreen = BrowseScreen.Home
                }
                ViewerRoute.InstalledApps -> {
                    closeSession()
                    pendingLibraries = emptyList()
                    browseScreen = BrowseScreen.InstalledApps
                }
                ViewerRoute.LibraryPicker -> {
                    closeSession()
                    browseScreen = BrowseScreen.LibraryPicker
                }
                ViewerRoute.FunctionList -> {
                    closeDecompiler()
                    closeReplayDetails()
                    browseScreen = BrowseScreen.Functions
                    if (selectedFunction != null || selectedAddress != null) {
                        clearFunctionSelection()
                    }
                }
                ViewerRoute.Listing, ViewerRoute.Cfg, ViewerRoute.Decompile, ViewerRoute.ReplayDetails -> {
                    browseScreen = BrowseScreen.Functions
                    val wantMode = when (state.route) {
                        ViewerRoute.Listing -> ViewMode.Flat
                        ViewerRoute.Cfg -> ViewMode.Cfg
                        else -> state.viewMode
                    }
                    closeDecompiler()
                    closeReplayDetails()
                    val fn = state.functionStart?.let { start -> functions.firstOrNull { it.start == start } }
                        ?: state.address?.let { functionContaining(it) }
                    if (fn != null) {
                        if (selectedFunction?.start != fn.start || selectedAddress != (state.address ?: fn.start)) {
                            selectFunction(fn, focusAddress = state.address, clearHistory = false)
                        }
                    } else if (state.address != null) {
                        navigateToAddress(state.address, recordHistory = false)
                    }
                    if (viewMode != wantMode) {
                        viewMode = wantMode
                        if (wantMode == ViewMode.Flat) {
                            val va = state.listingAnchor ?: state.address ?: selectedAddress ?: selectedFunction?.start
                            if (va != null) ensureListingAround(va)
                            if (state.listingAnchor != null) listingRestoreOffset = state.listingOffset
                        } else {
                            syncCfgAtAddress(state.address ?: selectedAddress)
                        }
                    } else if (wantMode == ViewMode.Flat && state.listingAnchor != null) {
                        ensureListingAround(state.listingAnchor)
                        listingRestoreOffset = state.listingOffset
                    }
                    if (state.route == ViewerRoute.Decompile) {
                        openDecompiler(function = fn, address = state.address)
                    }
                    if (state.route == ViewerRoute.ReplayDetails) {
                        openReplayDetails()
                    }
                }
            }
        }
        refreshCanNavigateBack()
    }

    private suspend fun openFileInternal(file: File, builtin: Boolean, label: String) {
        val originBrowse = browseScreen
        ++cfgRequestId
        analysisJob?.cancel()
        cursor = AnalysisCursor(binary = file.absolutePath + ":" + System.nanoTime(), revision = cursor.revision + 1)
        if (sessionHandle != 0L) {
            engine.close(sessionHandle)
            sessionHandle = 0
        }
        snapshot = null
        layout = null
        selectedFunction = null
        selectedAddress = null
        replayReport = null
        replayDetailsOpen = false
        functionQuery = ""
        closeDecompiler(clearCache = true)
        jumpHistory.clear()
        pendingRowTap = null
        viewportKind = ViewportRequest.None
        cfgCache.clear()
        resetListing()
        val handle = withContext(Dispatchers.IO) { engine.open(file.absolutePath) }
        sessionHandle = handle
        val json = withContext(Dispatchers.IO) { engine.listFunctions(handle) }
        val symbols = withContext(Dispatchers.IO) { readElfFunctionSymbols(file) }
        val (info, list) = parseFunctionList(json)
        image = info.copy(
            isBuiltinSample = builtin,
            label = label,
            isArm64 = engine.isArm64(handle),
            arch = engine.archName(handle),
        )
        functions = prepareFunctionList(list, symbols, info.addressMap.imageBase)
        browseScreen = BrowseScreen.Functions
        viewMode = ViewMode.Cfg
        viewStack.clear()
        val originRoute = when (originBrowse) {
            BrowseScreen.InstalledApps -> ViewerRoute.InstalledApps
            BrowseScreen.LibraryPicker -> ViewerRoute.LibraryPicker
            BrowseScreen.Home -> ViewerRoute.Home
            BrowseScreen.Functions -> null
        }
        if (originRoute != null) viewStack.push(ViewerBackState(originRoute))
        refreshJumpBack()
        if (!engine.isArm64(handle)) {
            errorMessage = str(R.string.not_arm64_open, engine.archName(handle))
        }
    }

    fun selectFunction(item: FunctionItem, focusAddress: Long? = null, clearHistory: Boolean = true) {
        if (!suppressViewRecord && clearHistory) {
            viewStack.dropIntraFunctionFrames()
            recordView()
        }
        replayReport = null
        replayDetailsOpen = false
        if (selectedFunction?.start != item.start) { snapshot = null; layout = null }
        selectedFunction = item
        selectedAddress = focusAddress ?: item.start
        if (clearHistory) {
            jumpHistory.clear()
            pendingRowTap = null
            refreshJumpBack()
        }
        analyzeFunction(item, focusAddress)
        ensureListingAround(focusAddress ?: item.start)
    }

    fun clearFunctionSelection() {
        if (!suppressViewRecord && (selectedFunction != null || selectedAddress != null)) {
            recordView()
        }
        cancelAnalysis()
        selectedFunction = null
        snapshot = null
        layout = null
        selectedAddress = null
        replayReport = null
        replayDetailsOpen = false
        jumpHistory.clear()
        pendingRowTap = null
        refreshJumpBack()
        resetListing()
        refreshCanNavigateBack()
    }

    fun cancelAnalysis() {
        ++cfgRequestId
        val handle = sessionHandle
        if (handle != 0L) engine.cancel(handle)
        analysisJob?.cancel()
        busyMessage = null
    }

    private fun cacheKey(item: FunctionItem): String {
        val img = image
        return listOf(
            img?.fingerprint.orEmpty(),
            item.start.toString(),
            maxBlocks.toString(),
            img?.fileSize.toString(),
        ).joinToString("|")
    }

    private fun analyzeFunction(item: FunctionItem, focusAddress: Long? = null) {
        if (snapshot?.functionStart != item.start) { snapshot = null; layout = null }
        val handle = sessionHandle
        if (handle == 0L) return
        if (image?.isArm64 != true) {
            errorMessage = str(R.string.not_arm64_cfg)
            return
        }
        val requestId = ++cfgRequestId
        val key = cacheKey(item)
        val applySnap = { snap: CfgSnapshot ->
            if (requestId != cfgRequestId) {
                false
            } else if (selectedFunction?.start != item.start) {
                false
            } else {
                snapshot = snap
                layout = null
                if (selectedAddress == null) selectedAddress = focusAddress ?: item.start
                requestViewport(ViewportRequest.FitAll)
                true
            }
        }
        cfgCache[key]?.let { snap ->
            applySnap(snap)
            return
        }
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch {
            try {
                busyMessage = str(R.string.busy_analyzing, item.displayName)
                val json = withContext(Dispatchers.Default) {
                    engine.buildCfg(handle, item.start, maxBlocks, timeoutMs = 30_000)
                }
                if (requestId != cfgRequestId || selectedFunction?.start != item.start) {
                    return@launch
                }
                val snap = parseCfgSnapshot(json).withSharedAutoNames(functions, item)
                if (cfgCache.size > 16) {
                    val first = cfgCache.keys.first()
                    cfgCache.remove(first)
                }
                cfgCache[key] = snap
                if (!applySnap(snap)) {
                    return@launch
                }
                if (snap.truncated) {
                    notice = str(R.string.cfg_truncated, snap.truncationReason ?: str(R.string.cfg_truncated_default), snap.blockCount)
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (requestId == cfgRequestId) fail(t)
            } finally {
                if (requestId == cfgRequestId) busyMessage = null
            }
        }
    }

    fun selectFunctionLabel(name: String, start: Long) {
        val fn = functions.firstOrNull { it.start == start && (it.displayName == name || it.name == name) }
            ?: functions.firstOrNull { it.start == start }
            ?: functionContaining(start)
        if (fn != null) {
            selectFunction(fn, focusAddress = start, clearHistory = false)
        } else {
            navigateToAddress(start, recordHistory = true)
        }
    }

    fun selectAddress(address: Long, recordHistory: Boolean = true) {

        navigateToAddress(address, recordHistory)
    }

    fun onInstructionRowClick(instruction: InstructionSnap, nowMs: Long, timeoutMs: Long = doubleTapTimeoutMs) {
        val outcome = BlRowClicks.onClick(
            address = instruction.address,
            bytesHex = instruction.bytes,
            pending = pendingRowTap,
            nowMs = nowMs,
            timeoutMs = timeoutMs,
        )
        pendingRowTap = outcome.pending
        when (val action = outcome.action) {
            is RowClickAction.Select -> highlightInstructionInListing(action.address)
            is RowClickAction.Follow -> followBl(instruction)
        }
    }

    /**
     * First tap (and a non-follow second tap) only changes the selected
     * instruction. The row is already under the finger, so this must not
     * re-anchor or rebuild the listing: [ensureListingAround] would bump
     * [listingAnchorSeq] and [scrollToItem], which cancels or misroutes a
     * second tap inside the platform double-tap window.
     * History is not recorded. CFG analysis waits until the CFG tab is opened
     * or a successful follow navigates.
     */
    fun highlightInstructionInListing(address: Long) {
        if (selectedAddress != address) {
            replayReport = null
            replayDetailsOpen = false
        }
        cursor = cursor.select(address, source = "listing").copy(functionEntry = functionContaining(address)?.start)
        listingViewportAnchor = address
        listingSelectionInViewport = true
        val fn = functionContaining(address)
        selectedFunction = fn
    }

    fun onInstructionRowLongPress() {
        pendingRowTap = BlRowClicks.onLongPress()
    }

    /**
     * Follow a statically encoded ARM64 BL. History is recorded only when the
     * target is a mapped executable VA and navigation proceeds.
     */
    fun followBl(instruction: InstructionSnap): Boolean {
        pendingRowTap = null
        return when (val plan = planBlFollow(instruction.address, instruction.bytes, image?.addressMap)) {
            is BlFollowPlan.NotBl -> {
                selectAddress(instruction.address, recordHistory = false)
                false
            }
            is BlFollowPlan.Reject -> {
                fail(EngineErrors.message(getApplication(), plan.reason))
                false
            }
            is BlFollowPlan.Go -> {
                val current = selectedAddress
                val fromMode = viewMode
                if (current != null && current != plan.targetVa) {
                    recordView()
                    jumpHistory.push(current, fromMode, plan.targetVa, listingViewportAnchor, listingViewportOffset)
                    refreshJumpBack()
                }
                navigateToAddress(plan.targetVa, recordHistory = false)
                if (viewMode == ViewMode.Cfg) {
                    syncCfgFromListingContext()
                }
                true
            }
        }
    }

    fun jumpToBranch(instruction: InstructionSnap) {
        // Kept for older call sites; listing follow is double-tap only.
        followBl(instruction)
    }

    fun jumpBack(): Boolean {
        val prev = jumpHistory.pop()
        refreshJumpBack()
        pendingRowTap = null
        if (prev == null) return false
        val top = viewStack.last
        if (top != null && top.address == prev.address && top.viewMode == prev.viewMode) {
            viewStack.pop()
            refreshCanNavigateBack()
        }
        navigateToAddress(prev.address, recordHistory = false)
        if (viewMode != prev.viewMode) {
            // Do not resolve a stale viewport from the destination when restoring history.
            viewMode = prev.viewMode
            if (viewMode == ViewMode.Cfg) syncCfgAtAddress(prev.address)
        }
        if (prev.viewMode == ViewMode.Flat && prev.listingAnchor != null) {
            ensureListingAround(prev.listingAnchor)
            listingRestoreOffset = prev.listingOffset
        }
        return true
    }

    fun jumpToTypedAddress(text: String, kind: AddressKind = addressKind) {
        val map = image?.addressMap
        if (image == null || map == null) {
            fail(str(R.string.jump_need_file))
            return
        }
        val value = parseHexOffset(text)
        if (value == null) {
            fail(str(R.string.jump_bad_hex))
            return
        }
        when (val resolved = map.resolve(kind, value, requireCode = true, requireAligned = image?.isArm64 == true)) {
            is AddressResolve.Err -> fail(EngineErrors.message(getApplication(), resolved.reason))
            is AddressResolve.Ok -> navigateToAddress(resolved.va, recordHistory = true)
        }
    }

    fun functionContaining(va: Long): FunctionItem? {
        functions.firstOrNull { it.start == va }?.let { return it }
        return functions.filter { fn ->
            val end = fn.start + fn.size.coerceAtLeast(1)
            va >= fn.start && va < end
        }.minByOrNull { it.size.coerceAtLeast(1) }
    }

    fun navigateToAddress(address: Long, recordHistory: Boolean = true) {
        val current = selectedAddress
        if (recordHistory && current != null && current != address) {
            recordView()
            jumpHistory.push(current, viewMode, address, listingViewportAnchor, listingViewportOffset)
        }
        refreshJumpBack()

        val fn = functionContaining(address)
        val currentFn = selectedFunction
        if (fn != null) {
            if (currentFn?.start == fn.start) {
                if (selectedAddress != address) {
                    replayReport = null
                    replayDetailsOpen = false
                }
                selectedAddress = address
                if (snapshot != null) requestViewport(ViewportRequest.FitAll)
                ensureListingAround(address)
            } else {
                selectFunction(fn, focusAddress = address, clearHistory = false)
            }
            return
        }
        openExecutableView(address)
    }

    private fun openExecutableView(va: Long) {
        val map = image?.addressMap
        val seg = map?.executableSegmentForVa(va) ?: map?.segmentForVa(va)
        if (map == null || seg == null) {
            fail(str(R.string.jump_no_region))
            return
        }
        // Unowned gap/data is still a valid listing location. Do not invent a
        // synthetic function or reuse a stale function as the CFG/replay entry.
        selectedFunction = null
        snapshot = null
        layout = null
        ++cfgRequestId
        analysisJob?.cancel()
        selectedAddress = va
        if (viewMode != ViewMode.Flat) {
            viewMode = ViewMode.Flat
        }
        notice = str(R.string.jump_no_neighbor)
        ensureListingAround(va)
    }

    fun replayToSelected() {
        val handle = sessionHandle
        val addr = selectedAddress
        if (handle == 0L || addr == null) {
            fail(str(R.string.replay_need_selection))
            return
        }
        val fn = functionContaining(addr) ?: selectedFunction
        if (fn == null || !functionContains(fn, addr)) {
            fail(str(R.string.replay_not_in_function))
            return
        }
        if (fn.start != selectedFunction?.start) {
            selectedFunction = fn
        }
        if (image?.isArm64 != true) {
            fail(str(R.string.replay_need_arm64))
            return
        }
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch {
            try {
                busyMessage = str(R.string.replay_busy, formatAddr(addr))
                val json = withContext(Dispatchers.Default) {
                    engine.replayTo(handle, fn.start, addr, 15_000)
                }
                val report = parseReplayReport(json).let { parsed ->
                    parsed.copy(
                        steps = parsed.steps.map { step ->
                            val operands = IdaNames.rewrite(step.operands, functions)
                            if (operands == step.operands) step else step.copy(operands = operands)
                        },
                    )
                }
                replayReport = report
                replayPanelExpanded = true
                // Structured reach reports (reached, not reached, infeasible,
                // timeout, cancelled, unsupported) belong on the panel and
                // Details page. Do not pop a modal over them.
            } catch (t: Throwable) {
                fail(t)
            } finally {
                busyMessage = null
            }
        }
    }

    fun updateReplayPanelExpanded(expanded: Boolean) {
        replayPanelExpanded = expanded
    }

    fun openReplayDetails() {
        if (replayReport == null) return
        if (!replayDetailsOpen) recordView()
        replayDetailsOpen = true
        refreshCanNavigateBack()
    }

    fun closeReplayDetails() {
        replayDetailsOpen = false
        refreshCanNavigateBack()
    }

    private fun closeSession() {
        cancelAnalysis()
        if (sessionHandle != 0L) {
            engine.close(sessionHandle)
            sessionHandle = 0
        }
        image = null
        functions = emptyList()
        functionQuery = ""
        selectedFunction = null
        snapshot = null
        layout = null
        selectedAddress = null
        replayReport = null
        replayDetailsOpen = false
        closeDecompiler(clearCache = true)
        jumpHistory.clear()
        pendingRowTap = null
        refreshJumpBack()
        viewportKind = ViewportRequest.None
        cfgCache.clear()
        resetListing()
        refreshCanNavigateBack()
    }

    fun functionContains(fn: FunctionItem, va: Long): Boolean {
        if (fn.start == va) return true
        val end = fn.start + fn.size.coerceAtLeast(1)
        return va >= fn.start && va < end
    }

    private fun resetListing() {
        listingEpoch += 1
        listingJob?.cancel()
        listingJob = null
        listingRaw = emptyList()
        listingRows = emptyList()
        listingReachedStart = false
        listingReachedEnd = false
        listingLoadingBefore = false
        listingLoadingAfter = false
        listingAnchorAddress = null
        listingViewportAnchor = null
        listingSelectionInViewport = true
    }

    private fun requestListingAnchor(va: Long) {
        listingAnchorAddress = va
        listingAnchorSeq += 1
        // Explicit jump/click just asked the list to place this address on screen.
        // Until the listing reporter catches up, treat it as the viewport selection
        // so a fast tab switch to CFG cannot fall back to a stale off-screen flag.
        listingViewportAnchor = va
        listingSelectionInViewport = true
    }

    private fun publishListing(raw: List<ListingRow>) {
        val named = raw.withSharedAutoNames(functions)
        val evicted = ListingMerger.evict(named, LISTING_MAX_ROWS, selectedAddress)
        listingRaw = evicted.filter { it.kind != ListingKind.FunctionLabel }
        listingRows = ListingMerger.insertFunctionLabels(listingRaw, functions)
    }

    fun ensureListingAround(va: Long) {
        listingRestoreOffset = 0
        if (sessionHandle == 0L) return
        if (ListingMerger.covers(listingRaw, va)) {
            requestListingAnchor(va)
            return
        }
        val epoch = listingEpoch + 1
        listingEpoch = epoch
        listingJob?.cancel()
        listingJob = viewModelScope.launch {
            try {
                val handle = sessionHandle
                if (handle == 0L) return@launch
                val forward = withContext(Dispatchers.Default) {
                    parseListingWindow(engine.disasmWindow(handle, va, false, LISTING_PAGE))
                }
                if (epoch != listingEpoch) return@launch
                val backward = withContext(Dispatchers.Default) {
                    parseListingWindow(engine.disasmWindow(handle, va, true, LISTING_PAGE))
                }
                if (epoch != listingEpoch) return@launch
                val merged = ListingMerger.merge(backward.items, forward.items)
                listingReachedStart = backward.reachedStart
                listingReachedEnd = forward.reachedEnd
                publishListing(merged)
                requestListingAnchor(va)
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                if (listingRows.isEmpty()) fail(t)
            }
        }
    }

    fun loadListingBefore() {
        if (listingLoadingBefore || listingReachedStart) return
        val origin = listingRaw.firstOrNull()?.address ?: return
        val epoch = listingEpoch
        listingLoadingBefore = true
        viewModelScope.launch {
            try {
                val handle = sessionHandle
                if (handle == 0L || epoch != listingEpoch) return@launch
                val page = withContext(Dispatchers.Default) {
                    parseListingWindow(engine.disasmWindow(handle, origin, true, LISTING_PAGE))
                }
                if (epoch != listingEpoch) return@launch
                if (page.items.isEmpty()) {
                    listingReachedStart = true
                    return@launch
                }
                listingReachedStart = page.reachedStart
                publishListing(ListingMerger.merge(listingRaw, page.items))
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                fail(t)
            } finally {
                if (epoch == listingEpoch) listingLoadingBefore = false
            }
        }
    }

    fun loadListingAfter() {
        if (listingLoadingAfter || listingReachedEnd) return
        val last = listingRaw.lastOrNull() ?: return
        val origin = last.address + last.size.coerceAtLeast(1)
        val epoch = listingEpoch
        listingLoadingAfter = true
        viewModelScope.launch {
            try {
                val handle = sessionHandle
                if (handle == 0L || epoch != listingEpoch) return@launch
                val page = withContext(Dispatchers.Default) {
                    parseListingWindow(engine.disasmWindow(handle, origin, false, LISTING_PAGE))
                }
                if (epoch != listingEpoch) return@launch
                if (page.items.isEmpty()) {
                    listingReachedEnd = true
                    return@launch
                }
                listingReachedEnd = page.reachedEnd
                publishListing(ListingMerger.merge(listingRaw, page.items))
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                fail(t)
            } finally {
                if (epoch == listingEpoch) listingLoadingAfter = false
            }
        }
    }


    fun backFromDecompiler() {
        withoutViewRecord {
            if (cursor.revision == decompileOpenRevision) closeDecompiler()
            else showSynchronizedView(viewMode)
        }
        refreshCanNavigateBack()
    }

    fun closeDecompiler(clearCache: Boolean = false) {
        decompileJob?.cancel()
        decompileJob = null
        val rid = decompileRequestId
        if (rid != 0L) {
            runCatching { decompiler.cancel(rid) }
        }
        decompileRequestId += 1
        decompilerUi = DecompileUiState(open = false)
        if (clearCache) decompileCache.clear()
        refreshCanNavigateBack()
    }

    fun openDecompiler(function: FunctionItem? = null, address: Long? = null) {
        val img = image
        if (img == null) {
            notice = str(R.string.decompile_need_image)
            return
        }
        val alreadyOpen = decompilerOpen
        val contextAddress = address ?: if (function == null && viewMode == ViewMode.Flat && !alreadyOpen) {
            resolveCfgSyncAddress(selectedAddress, listingSelectionInViewport, listingViewportAnchor)
        } else selectedAddress
        val target = resolveDecompileTarget(function, if (function == null) contextAddress else null)
        if (target == null) {
            notice = str(R.string.decompile_need_target)
            return
        }
        if (!alreadyOpen) recordView()
        if (function != null) {
            selectedFunction = function
            selectedAddress = function.start
        } else if (contextAddress != null) {
            selectedAddress = contextAddress
            selectedFunction = functionContaining(contextAddress)
        }
        decompileOpenRevision = cursor.revision
        val requestId = ++decompileRequestId
        val cacheKey = decompileCacheKey(img, target)
        val cached = decompileCache[cacheKey]
        decompilerUi = DecompileUiState(
            open = true,
            loading = cached == null,
            target = target,
            result = cached,
            statusText = if (cached != null) {
                statusForDecompile(cached)
            } else {
                ""
            },
        )
        refreshCanNavigateBack()
        if (cached != null) return

        decompileJob?.cancel()
        decompileJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val home = DecompilerNative.prepareSleighHome(getApplication())
                    decompiler.init(home)
                    decompiler.decompile(
                        sleighHome = home,
                        imagePath = img.path,
                        entry = target.entry,
                        name = target.name,
                        known = target.known,
                        sizeHint = target.sizeHint,
                        timeoutMs = 20_000,
                        maxIns = 16_384,
                        requestId = requestId,
                    )
                }
                if (requestId != decompileRequestId || !decompilerUi.open || image?.fingerprint != img.fingerprint || decompilerUi.target?.entry != target.entry) {
                    return@launch
                }
                if (result.status == DecompileResult.STATUS_OK ||
                    result.status == DecompileResult.STATUS_UNSUPPORTED ||
                    result.status == DecompileResult.STATUS_NO_CODE
                ) {
                    decompileCache[cacheKey] = result
                }
                android.util.Log.i("ASVSync", "decompiled entry=${target.entry.toString(16)} request=$requestId spans=${result.spans.size}")
                decompilerUi = decompilerUi.copy(
                    loading = false,
                    result = result,
                    statusText = statusForDecompile(result),
                )
            } catch (_: CancellationException) {
                if (requestId == decompileRequestId) {
                    decompilerUi = decompilerUi.copy(
                        loading = false,
                        statusText = str(R.string.decompile_cancelled),
                    )
                }
            } catch (t: Throwable) {
                if (requestId == decompileRequestId && decompilerUi.open) {
                    decompilerUi = decompilerUi.copy(
                        loading = false,
                        statusText = str(R.string.decompile_error),
                        result = DecompileResult(
                            status = DecompileResult.STATUS_ERROR,
                            requestId = requestId,
                            entry = target.entry,
                            known = target.known,
                            name = target.name,
                            lang = "",
                            code = "",
                            diagnostics = t.message.orEmpty(),
                        ),
                    )
                }
            }
        }
    }

    fun resolveDecompileTarget(function: FunctionItem? = null, address: Long? = null): DecompileTarget? {
        if (function != null) {
            return DecompileTarget(
                entry = function.start,
                name = function.displayName,
                known = !function.isExecutableView,
                sizeHint = function.size.coerceAtLeast(0L),
            )
        }
        val addr = address ?: selectedAddress
        if (addr != null) {
            val owner = functionContaining(addr)?.takeIf { !it.isExecutableView }
            return if (owner != null) {
                DecompileTarget(owner.start, owner.displayName, true, owner.size.coerceAtLeast(0L))
            } else {
                DecompileTarget(
                    entry = addr,
                    name = IdaNames.functionDisplayName("", addr, ""),
                    known = false,
                    sizeHint = 0L,
                )
            }
        }
        val selected = selectedFunction
        if (selected != null) {
            return DecompileTarget(
                selected.start,
                selected.displayName,
                !selected.isExecutableView,
                selected.size.coerceAtLeast(0L),
            )
        }
        return null
    }

    private fun decompileCacheKey(img: ImageInfo, target: DecompileTarget): String {
        return listOf(
            img.fingerprint.ifBlank { img.path },
            target.entry.toString(16),
            if (target.known) "known" else "candidate",
            target.sizeHint.toString(),
            DecompilerNative.CONFIG_ID,
        ).joinToString("|")
    }

    private fun statusForDecompile(result: DecompileResult): String = when (result.status) {
        DecompileResult.STATUS_OK -> ""
        DecompileResult.STATUS_TIMEOUT -> str(R.string.decompile_timeout)
        DecompileResult.STATUS_CANCELLED -> str(R.string.decompile_cancelled)
        DecompileResult.STATUS_UNSUPPORTED -> str(R.string.decompile_unsupported)
        DecompileResult.STATUS_NO_CODE -> str(R.string.decompile_no_code)
        DecompileResult.STATUS_STALE -> str(R.string.decompile_stale)
        else -> str(R.string.decompile_error)
    }


    override fun onCleared() {
        super.onCleared()
        closeSession()
    }
}
