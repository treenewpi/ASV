package com.icode.asmviewer.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.icode.asmviewer.data.ViewMode
import com.icode.asmviewer.decompiler.mappedCode

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.icode.asmviewer.R
import com.icode.asmviewer.data.ViewerViewModel
import com.icode.asmviewer.data.formatAddr
import com.icode.asmviewer.decompiler.DecompileIssue
import com.icode.asmviewer.decompiler.alignDecompiledNames
import com.icode.asmviewer.decompiler.presentDecompiledCode
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DecompilePage(viewModel: ViewerViewModel, modifier: Modifier = Modifier) {
    val state = viewModel.decompilerUi
    val target = state.target
    val result = state.result
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.action_copied)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    val rawCode = result?.code.orEmpty()
    val presented = remember(rawCode) { presentDecompiledCode(rawCode) }
    val functions = viewModel.functions
    val mapped = remember(rawCode, result?.spans, functions) {
        alignDecompiledNames(mappedCode(rawCode, result?.spans.orEmpty()), functions)
    }
    val code = mapped.code
    val copyPayload = code
    val addresses = viewModel.cursor.addresses
    var textLayout by remember(target?.entry, code) { mutableStateOf<TextLayoutResult?>(null) }
    val selectedColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    val annotated = remember(mapped, addresses, selectedColor) {
        buildAnnotatedString {
            append(code)
            val starts = mapped.spans.filter { it.address in addresses }.map { it.start }.distinct()
            val rows = starts.map { offset ->
                val a = code.lastIndexOf('\n', (offset - 1).coerceAtLeast(-1)) + 1
                val b = code.indexOf('\n', offset).let { if (it < 0) code.length else it }
                a to b
            }.distinct()
            rows.forEach { (a, b) -> if (b > a) addStyle(SpanStyle(background = selectedColor), a, b) }
        }
    }

    // Opaque independent page: parent listing/CFG stay composed underneath
    // so Back can restore their exact state, but they must not be visible.
    Surface(
        modifier = modifier
            .fillMaxSize()
            // Absorb all presses so nothing in the hidden parent is clickable.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .testTag("decompile_page"),
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.decompile_title),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.testTag("decompile_title"),
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = { viewModel.navigateBack() },
                            modifier = Modifier.testTag("decompile_back"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.showSynchronizedView(ViewMode.Flat) }, modifier = Modifier.testTag("decompile_to_listing")) {
                            Icon(Icons.Filled.ViewList, contentDescription = stringResource(R.string.cd_nav_listing))
                        }
                        IconButton(onClick = { viewModel.showSynchronizedView(ViewMode.Cfg) }, modifier = Modifier.testTag("decompile_to_cfg")) {
                            Icon(Icons.Filled.AccountTree, contentDescription = stringResource(R.string.cd_nav_cfg))
                        }
                        IconButton(
                            onClick = {
                                if (copyPayload.isNotBlank()) {
                                    copyText(context, copyPayload)
                                    scope.launch { snackbar.showSnackbar(copied) }
                                }
                            },
                            enabled = copyPayload.isNotBlank(),
                            modifier = Modifier.testTag("decompile_copy"),
                        ) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy),
                            )
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 20.dp),
            ) {
                if (target != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = target.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.testTag("decompile_header"),
                    )
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .testTag("decompile_issues"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (viewModel.selectedAddress != null && viewModel.selectedAddress != target.entry)
                                "${formatAddr(target.entry)}  →  ${formatAddr(viewModel.selectedAddress!!)}"
                            else formatAddr(target.entry),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!target.known) {
                            QuietBadge(stringResource(R.string.decompile_kind_candidate))
                        }
                        for (issue in presented.issues) {
                            QuietBadge(
                                text = stringResource(
                                    when (issue) {
                                        DecompileIssue.JUMP_TABLE -> R.string.decompile_issue_jumptable
                                        DecompileIssue.INDIRECT_JUMP -> R.string.decompile_issue_indirect
                                    },
                                ),
                            )
                        }
                        if (code.isNotBlank() && state.statusText.isNotBlank() && !state.loading) {
                            QuietBadge(state.statusText)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                if (state.loading) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("decompile_progress"),
                    )
                } else if (code.isNotBlank()) {
                    val v = rememberScrollState()
                    LaunchedEffect(mapped, viewModel.cursor.revision, textLayout) {
                        val layout = textLayout ?: return@LaunchedEffect
                        val offset = mapped.firstOffset(addresses) ?: return@LaunchedEffect
                        val line = layout.getLineForOffset(offset)
                        v.scrollTo((layout.getLineTop(line) - 96).toInt().coerceAtLeast(0))
                    }
                    SelectionContainer(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("decompile_code"),
                    ) {
                        Text(
                            text = annotated,
                            onTextLayout = { textLayout = it },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 15.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onBackground,
                            softWrap = true,
                            modifier = Modifier.verticalScroll(v).pointerInput(mapped, textLayout) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    // Observe without consuming: SelectionContainer owns long-press and drag.
                                    var released: androidx.compose.ui.input.pointer.PointerInputChange? = null
                                    var moved = false
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        moved = moved || (change.position - down.position).getDistance() >= viewConfiguration.touchSlop || event.changes.size > 1
                                        if (!change.pressed) released = change
                                    } while (released == null)
                                    val up = released
                                    if (up != null && !moved && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                                        val layout = textLayout
                                        if (layout != null) {
                                            val offset = layout.getOffsetForPosition(up.position)
                                            val hits = mapped.atLine(offset)
                                            val precise = hits.firstOrNull { offset in it.start until it.end }?.address
                                            viewModel.selectPseudocodeAddresses(hits.map { it.address }.toSet(), precise, result?.requestId ?: -1)
                                        }
                                    }
                                }
                            },
                        )
                    }
                } else {
                    val phrase = state.statusText.ifBlank {
                        stringResource(R.string.decompile_empty)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("decompile_status"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = phrase,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuietBadge(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(percent = 50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
