package com.amresalehin.emre.files.explorer

import com.amresalehin.emre.core.ui.EmreTextField
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.amresalehin.emre.core.ui.LocalEmreDarkTheme
import com.amresalehin.emre.docviewer.FileKind
import com.amresalehin.emre.docviewer.DocumentViewerCallbacks
import com.amresalehin.emre.docviewer.DocumentViewerController
import com.amresalehin.emre.docviewer.DocumentOutlineItem
import java.util.Locale
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior

/**
 * Native Compose document viewer backed by the integrated offline document rendering engine
 * (pdf.js, docx-preview, SheetJS, PPTXjs, marked + KaTeX, DOMPurify, EPUB, STL, DXF,
 * and isolated-process PdfRenderer fallback), hosted directly inside Emre's
 * floating-pill chrome with zero Activity transition.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentViewerContent(
    entry: FileEntry,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onShowMessage: (String) -> Unit,
    onOpenRawText: (() -> Unit)? = null,
    directUri: Uri? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val appDarkTheme = LocalEmreDarkTheme.current

    val statusBarTopDp = with(density) { WindowInsets.statusBars.getTop(this).toDp().value.toInt() }
    val navBarBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp().value.toInt() }
    val topBarClearanceDp = statusBarTopDp + 72
    val footClearanceDp = navBarBottomDp + 16

    var reloadNonce by remember(entry.path) { mutableIntStateOf(0) }
    var autoRecoveryAttempts by remember(entry.path) { mutableIntStateOf(0) }
    var docKind by remember(entry.path) { mutableStateOf(FileKind.UNSUPPORTED) }
    var supportsSearch by remember(entry.path) { mutableStateOf(false) }
    var supportsNightMode by remember(entry.path) { mutableStateOf(false) }
    var supportsPrint by remember(entry.path) { mutableStateOf(false) }
    var isBook by remember(entry.path) { mutableStateOf(false) }

    var currentPage by remember(entry.path) { mutableIntStateOf(0) }
    var totalPages by remember(entry.path) { mutableIntStateOf(0) }
    var nightMode by remember(entry.path) { mutableStateOf(false) }
    var outlineItems by remember(entry.path) { mutableStateOf<List<DocumentOutlineItem>>(emptyList()) }
    var pageCovered by remember(entry.path) { mutableStateOf(false) }
    var renderError by remember(entry.path, reloadNonce) { mutableStateOf<String?>(null) }
    var pendingLinkOffer by remember(entry.path) { mutableStateOf<String?>(null) }

    var showSearchBar by remember(entry.path) { mutableStateOf(false) }
    var searchQuery by remember(entry.path) { mutableStateOf("") }
    var searchMatchAt by remember(entry.path) { mutableIntStateOf(0) }
    var searchMatchTotal by remember(entry.path) { mutableIntStateOf(0) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showContentsSheet by remember { mutableStateOf(false) }
    var showGoToPageDialog by remember { mutableStateOf(false) }
    var showOcrSheet by remember(entry.path) { mutableStateOf(false) }
    var showPageExtractSheet by remember(entry.path) { mutableStateOf(false) }
    var showTranscribeSheet by remember(entry.path) { mutableStateOf(false) }

    val resolvedUri = remember(entry.path, directUri) { directUri ?: DocumentViewerBridge.resolveDocumentUri(context, entry) }
    val ext = remember(entry.name, entry.extension) {
        entry.extension
            .ifBlank { if (entry.name.contains('.')) entry.name.substringAfterLast('.') else "" }
            .lowercase(Locale.ROOT)
    }
    val isPdf = remember(ext, entry.mimeType) {
        ext == "pdf" || entry.mimeType.equals("application/pdf", ignoreCase = true)
    }
    val isAudio = remember(ext, entry.name, entry.mimeType) {
        AudioTranscriptionHelper.isTranscribableAudioFile(
            fileName = entry.name,
            extension = ext,
            mimeType = entry.mimeType
        )
    }

    val controller = remember(entry.path, reloadNonce) {
        DocumentViewerController(
            context = context,
            callbacks = object : DocumentViewerCallbacks {
                override fun onReady(
                    kind: FileKind,
                    canSearch: Boolean,
                    canNightMode: Boolean,
                    canPrint: Boolean,
                    book: Boolean
                ) {
                    docKind = kind
                    supportsSearch = canSearch
                    supportsNightMode = canNightMode
                    supportsPrint = canPrint
                    isBook = book
                }

                override fun onPageChanged(page: Int, total: Int) {
                    currentPage = page
                    totalPages = total
                    if (isPdf && page > 0 && total > 0) {
                        val actions = com.amresalehin.emre.files.telegram.TelegramViewerCloudBridge.currentActions
                        val cloudFile = actions?.filesById?.values?.firstOrNull {
                            it.name.equals(entry.name, ignoreCase = true) || it.localPath == entry.path
                        }
                        if (actions != null && cloudFile != null) {
                            actions.onSavePdfPage(cloudFile.id, page, total)
                        }
                    }
                }

                override fun onSearchCount(currentMatch: Int, totalMatches: Int, done: Boolean) {
                    searchMatchAt = currentMatch
                    searchMatchTotal = totalMatches
                }

                override fun onContentsReady(items: List<DocumentOutlineItem>) {
                    outlineItems = items
                }

                override fun onNightModeChanged(enabled: Boolean) {
                    nightMode = enabled
                }

                override fun onCoveredChanged(covered: Boolean) {
                    pageCovered = covered
                }

                override fun onLinkOffer(address: String) {
                    pendingLinkOffer = address
                }

                override fun onRenderFailed(message: String) {
                    renderError = message
                }

                override fun onRenderReclaimed(message: String) {
                    if (autoRecoveryAttempts < 2) {
                        autoRecoveryAttempts += 1
                        renderError = null
                        reloadNonce += 1
                    } else {
                        renderError = message
                    }
                }

                override fun onOpenElsewhere() {
                    onOpenExternal()
                }
            }
        )
    }
    var restoredTelegramPdfPage by remember(entry.path) { mutableStateOf(false) }
    LaunchedEffect(docKind, isPdf, entry.path) {
        if (isPdf && docKind != null && !restoredTelegramPdfPage) {
            restoredTelegramPdfPage = true
            val actions = com.amresalehin.emre.files.telegram.TelegramViewerCloudBridge.currentActions
            val cloudFile = actions?.filesById?.values?.firstOrNull {
                it.name.equals(entry.name, ignoreCase = true) || it.localPath == entry.path
            }
            if (actions != null && cloudFile != null) {
                val savedPage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    actions.getResumePdfPage(cloudFile.id)
                }
                if (savedPage > 1) {
                    controller.goToPage(savedPage)
                }
            }
        }
    }

    DisposableEffect(controller) {
        onDispose {
            controller.release()
        }
    }

    BackHandler(enabled = showSearchBar || showContentsSheet || showOcrSheet || showPageExtractSheet || showTranscribeSheet || pageCovered) {
        when {
            showTranscribeSheet -> showTranscribeSheet = false
            showPageExtractSheet -> showPageExtractSheet = false
            showOcrSheet -> showOcrSheet = false
            showContentsSheet -> showContentsSheet = false
            showSearchBar -> {
                showSearchBar = false
                searchQuery = ""
                controller.clearSearch()
            }
            pageCovered -> {
                if (!controller.handleBack()) onBack()
            }
        }
    }

    val subtitle = remember(currentPage, totalPages, isBook, ext, entry.sizeBytes) {
        when {
            isBook && totalPages > 0 -> {
                val pct = ((currentPage.toFloat() / totalPages.coerceAtLeast(1)) * 100f).toInt().coerceIn(0, 100)
                "$pct% · ${ext.uppercase(Locale.ROOT)}"
            }
            currentPage > 0 && totalPages > 0 -> "Page $currentPage / $totalPages"
            else -> buildString {
                if (ext.isNotBlank()) {
                    append(ext.uppercase(Locale.ROOT))
                    append(" · ")
                }
                append(formatDocumentBytes(entry.sizeBytes))
            }
        }
    }

    val viewerBackdropColor = when {
        nightMode -> Color(0xFF101010)
        appDarkTheme -> MaterialTheme.colorScheme.background
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    FileViewerFloatingScaffold(
        title = entry.name,
        subtitle = subtitle,
        onBack = {
            if (!controller.handleBack()) onBack()
        },
        backgroundColor = viewerBackdropColor,
        topActions = {
            if (isPdf && renderError == null) {
                IconButton(
                    onClick = { showOcrSheet = true },
                    modifier = Modifier.size(38.dp).testTag("document_viewer_extract_text_button")
                ) {
                    Icon(
                        Icons.Outlined.Description,
                        contentDescription = "Extract text (OCR)",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (isAudio) {
                IconButton(
                    onClick = { showTranscribeSheet = true },
                    modifier = Modifier.size(38.dp).testTag("document_viewer_transcribe_button")
                ) {
                    Icon(
                        Icons.Default.ClosedCaption,
                        contentDescription = "Transcribe audio",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (onOpenRawText != null) {
                IconButton(
                    onClick = onOpenRawText,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = "View source / Edit",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (supportsSearch && renderError == null) {
                IconButton(
                    onClick = {
                        showSearchBar = !showSearchBar
                        if (!showSearchBar) {
                            searchQuery = ""
                            controller.clearSearch()
                        }
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.Outlined.Search, contentDescription = "Search document", modifier = Modifier.size(20.dp))
                }
            }
            if (supportsNightMode && renderError == null) {
                IconButton(
                    onClick = { controller.setNightMode(!nightMode) },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = if (nightMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = if (nightMode) "Disable night mode" else "Enable night mode",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (outlineItems.isNotEmpty() && renderError == null) {
                IconButton(
                    onClick = { showContentsSheet = true },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.Outlined.Menu, contentDescription = "Table of contents", modifier = Modifier.size(20.dp))
                }
            }
            Box {
                IconButton(
                    onClick = { showOverflowMenu = true },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "More options", modifier = Modifier.size(20.dp))
                }
                DropdownMenu(
                    expanded = showOverflowMenu,
                    onDismissRequest = { showOverflowMenu = false }
                ) {
                    if (isPdf) {
                        DropdownMenuItem(
                            text = { Text("Extract text (OCR)") },
                            leadingIcon = { Icon(Icons.Outlined.Description, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                showOcrSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Extract pages as images") },
                            leadingIcon = { Icon(Icons.Default.AutoAwesomeMosaic, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                showPageExtractSheet = true
                            }
                        )
                    }
                    if (isAudio) {
                        DropdownMenuItem(
                            text = { Text("Transcribe audio") },
                            leadingIcon = { Icon(Icons.Default.ClosedCaption, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                showTranscribeSheet = true
                            }
                        )
                    }
                    if (!isBook && totalPages > 1 && renderError == null) {
                        DropdownMenuItem(
                            text = { Text("Go to page…") },
                            onClick = {
                                showOverflowMenu = false
                                showGoToPageDialog = true
                            }
                        )
                    }
                    if (supportsPrint && renderError == null) {
                        DropdownMenuItem(
                            text = { Text("Print") },
                            onClick = {
                                showOverflowMenu = false
                                val activity = context.findHostActivity()
                                if (activity == null || !controller.print(activity)) {
                                    onShowMessage("Printing is unavailable for this document")
                                }
                            }
                        )
                    }
                    if (onOpenRawText != null) {
                        DropdownMenuItem(
                            text = { Text("View raw / Edit") },
                            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                onOpenRawText()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Reload") },
                        leadingIcon = { Icon(Icons.Default.RestartAlt, contentDescription = null) },
                        onClick = {
                            showOverflowMenu = false
                            renderError = null
                            reloadNonce++
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Share") },
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                        onClick = {
                            showOverflowMenu = false
                            onShare()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Open with…") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                        onClick = {
                            showOverflowMenu = false
                            onOpenExternal()
                        }
                    )
                }
            }
        }
    ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                resolvedUri == null -> {
                    FileViewerStatePlaceholder(
                        errorMessage = "Could not open ${entry.name}. The file may have been moved or removed.",
                        onOpenExternal = onOpenExternal
                    )
                }
                renderError != null -> {
                    FileViewerStatePlaceholder(
                        errorMessage = renderError,
                        onOpenExternal = onOpenExternal,
                        secondaryActionLabel = "Reload",
                        onSecondaryAction = {
                            autoRecoveryAttempts = 0
                            renderError = null
                            reloadNonce++
                        }
                    )
                }
                else -> {
                    key(entry.path, reloadNonce) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { viewCtx ->
                                controller.createWebView(viewCtx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    setBackgroundColor(viewerBackdropColor.toArgb())
                                    controller.load(
                                        uri = resolvedUri,
                                        name = entry.name,
                                        ext = ext,
                                        mime = entry.mimeType.ifBlank { null },
                                        topBarHeightDp = topBarClearanceDp,
                                        footRoomDp = footClearanceDp,
                                        initialNightMode = appDarkTheme,
                                        appDarkTheme = appDarkTheme
                                    )
                                }
                            },
                            update = { webView ->
                                webView.setBackgroundColor(viewerBackdropColor.toArgb())
                                controller.setAppTheme(appDarkTheme)
                            }
                        )
                    }
                }
            }

            // Right-edge interactive fast page scrollbar for multi-page documents
            if (!isBook && totalPages > 1 && resolvedUri != null && renderError == null) {
                DocumentPageFastScrollbar(
                    currentPage = currentPage.coerceIn(1, totalPages),
                    totalPages = totalPages,
                    onJumpToPage = { page ->
                        currentPage = page
                        controller.goToPage(page)
                    },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .padding(
                            top = (topBarClearanceDp + 12).dp,
                            bottom = (footClearanceDp + 16).dp
                        )
                )
            }

            // Floating search pill directly beneath Emre's floating top bar
            AnimatedVisibility(
                visible = showSearchBar && renderError == null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 66.dp, start = 14.dp, end = 14.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { q ->
                                searchQuery = q
                                controller.search(q)
                            },
                            placeholder = { Text("Find in document…", style = MaterialTheme.typography.bodyMedium) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { controller.searchNext() }),
                            modifier = Modifier.weight(1f)
                        )
                        if (searchQuery.isNotBlank()) {
                            Text(
                                text = if (searchMatchTotal > 0) "$searchMatchAt/$searchMatchTotal" else "0",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                            IconButton(onClick = { controller.searchPrev() }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Previous match", modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = { controller.searchNext() }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Next match", modifier = Modifier.size(20.dp))
                            }
                        }
                        IconButton(
                            onClick = {
                                showSearchBar = false
                                searchQuery = ""
                                controller.clearSearch()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close search", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    if (showContentsSheet && outlineItems.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { showContentsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Text(
                text = "Contents",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            val outlineListState = rememberLazyListState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .navigationBarsPadding()
            ) {
                LazyColumn(
                    state = outlineListState,
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(outlineItems, key = { it.index }) { item ->
                        val indent = (item.depth.coerceIn(0, 5) * 16).dp
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = item.place > 0) {
                                    showContentsSheet = false
                                    controller.goToContentsEntry(item.index)
                                }
                                .padding(start = 20.dp + indent, end = 20.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (item.place > 0) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            if (!isBook && item.place > 0) {
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = item.place.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Box(modifier = Modifier.matchParentSize()) {
                    HomeFastScrollbar(
                        listState = outlineListState,
                        topContentPadding = 0.dp,
                        bottomContentPadding = 24.dp,
                        thumbColor = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }

    if (showOcrSheet) {
        PdfOcrExtractBottomSheet(
            entry = entry,
            onDismiss = { showOcrSheet = false },
            onShowMessage = onShowMessage
        )
    }

    if (showPageExtractSheet) {
        PdfPageExtractBottomSheet(
            entry = entry,
            onDismiss = { showPageExtractSheet = false },
            onShowMessage = onShowMessage
        )
    }

    if (showTranscribeSheet) {
        AudioTranscribeBottomSheet(
            entry = entry,
            onDismiss = { showTranscribeSheet = false },
            onShowMessage = onShowMessage
        )
    }

    if (showGoToPageDialog && totalPages > 1) {
        var pageInput by remember(showGoToPageDialog) {
            mutableStateOf(if (currentPage > 0) currentPage.toString() else "1")
        }
        AlertDialog(
            onDismissRequest = { showGoToPageDialog = false },
            icon = { Icon(Icons.Outlined.Menu, contentDescription = null) },
            title = { Text("Go to page") },
            text = {
                EmreTextField(
                    value = pageInput,
                    onValueChange = { pageInput = it.filter(Char::isDigit) },
                    label = { Text("Page (1–$totalPages)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            val target = pageInput.toIntOrNull()
                            if (target != null && target in 1..totalPages) {
                                controller.goToPage(target)
                                showGoToPageDialog = false
                            }
                        }
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = pageInput.toIntOrNull()
                        if (target != null && target in 1..totalPages) {
                            controller.goToPage(target)
                            showGoToPageDialog = false
                        } else {
                            onShowMessage("Enter a page between 1 and $totalPages")
                        }
                    }
                ) { Text("Go") }
            },
            dismissButton = {
                TextButton(onClick = { showGoToPageDialog = false }) { Text("Cancel") }
            }
        )
    }

    pendingLinkOffer?.let { address ->
        AlertDialog(
            onDismissRequest = { pendingLinkOffer = null },
            icon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
            title = { Text("Open link?", maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)) },
            text = {
                Text(
                    text = address,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingLinkOffer = null
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
                        }.onFailure {
                            onShowMessage("No app found to open link")
                        }
                    }
                ) { Text("Open") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Link", address))
                            pendingLinkOffer = null
                            onShowMessage("Link copied")
                        }
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy")
                    }
                    TextButton(onClick = { pendingLinkOffer = null }) { Text("Cancel") }
                }
            }
        )
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

private fun formatDocumentBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

@Composable
private fun DocumentPageFastScrollbar(
    currentPage: Int,
    totalPages: Int,
    onJumpToPage: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalPages <= 1) return
    val density = LocalDensity.current
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var lastDispatchedPage by remember { mutableIntStateOf(-1) }
    var isRecentlyActive by remember { mutableStateOf(false) }

    LaunchedEffect(currentPage, isDragging) {
        isRecentlyActive = true
        if (!isDragging) {
            delay(2000L)
            isRecentlyActive = false
        }
    }

    val pageFraction = ((currentPage - 1).coerceAtLeast(0).toFloat() / (totalPages - 1).coerceAtLeast(1).toFloat())
        .coerceIn(0f, 1f)
    val effectiveFraction = if (isDragging) dragFraction else pageFraction
    val displayedPage = (effectiveFraction * (totalPages - 1)).roundToInt().coerceIn(0, totalPages - 1) + 1
    val thumbAlpha by animateFloatAsState(
        targetValue = when {
            isDragging -> 1f
            isRecentlyActive -> 0.86f
            else -> 0.42f
        },
        label = "doc_scrollbar_alpha"
    )

    BoxWithConstraints(
        modifier = modifier
            .width(34.dp)
            .padding(end = 2.dp),
        contentAlignment = Alignment.TopEnd
    ) {
        val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val thumbHeightDp = 46.dp
        val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
        val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val thumbOffsetY = (effectiveFraction * usableTrackPx).roundToInt()

        fun fractionFromY(yPx: Float): Float =
            ((yPx - thumbHeightPx / 2f) / usableTrackPx).coerceIn(0f, 1f)

        fun dispatchFraction(fraction: Float) {
            val targetPage = (fraction * (totalPages - 1)).roundToInt().coerceIn(0, totalPages - 1) + 1
            if (targetPage != lastDispatchedPage) {
                lastDispatchedPage = targetPage
                onJumpToPage(targetPage)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(totalPages, usableTrackPx) {
                    detectTapGestures { offset ->
                        val f = fractionFromY(offset.y)
                        lastDispatchedPage = -1
                        dispatchFraction(f)
                    }
                }
                .pointerInput(totalPages, usableTrackPx) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            lastDispatchedPage = currentPage
                            val f = fractionFromY(offset.y)
                            dragFraction = f
                            dispatchFraction(f)
                        },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            val f = fractionFromY(change.position.y)
                            dragFraction = f
                            dispatchFraction(f)
                        },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false }
                    )
                }
        ) {
            // Subtle vertical track line while dragging
            if (isDragging) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 5.dp)
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
                            CircleShape
                        )
                )
            }

            // Draggable monochrome thumb pill
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = 0, y = thumbOffsetY) }
                    .padding(end = 3.dp)
                    .width(if (isDragging) 8.dp else 5.dp)
                    .height(thumbHeightDp)
                    .alpha(thumbAlpha)
                    .background(
                        color = if (isDragging) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        shape = CircleShape
                    )
            )
        }

        // Floating page indicator bubble while dragging
        if (isDragging) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset {
                        val bubbleY = (thumbOffsetY + (thumbHeightPx / 2f).roundToInt() - with(density) { 16.dp.roundToPx() })
                            .coerceIn(0, (trackHeightPx - with(density) { 32.dp.toPx() }).roundToInt().coerceAtLeast(0))
                        IntOffset(x = -with(density) { 38.dp.roundToPx() }, y = bubbleY)
                    }
            ) {
                Text(
                    text = "$displayedPage / $totalPages",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}
