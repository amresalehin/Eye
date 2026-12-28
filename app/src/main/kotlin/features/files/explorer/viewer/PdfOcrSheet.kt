package com.amresalehin.emre.files.explorer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.ai.documents.PdfOcrExtractor
import com.amresalehin.emre.ai.documents.PdfTextExtractionResult
import com.amresalehin.emre.ai.ocr.MlKitLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Monochrome bottom sheet for one-tap PDF text extraction (fast embedded text layer
 * with automatic on-device ML Kit OCR fallback, script selector, and Copy / Save .txt / Share).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PdfOcrExtractBottomSheet(
    entry: FileEntry,
    onDismiss: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedLanguage by remember(entry.path) { mutableStateOf(MlKitLanguage.LATIN) }
    var forceOcr by remember(entry.path) { mutableStateOf(false) }
    var runNonce by remember(entry.path) { mutableIntStateOf(0) }

    var isExtracting by remember(entry.path) { mutableStateOf(true) }
    var progressPage by remember(entry.path) { mutableIntStateOf(0) }
    var progressTotal by remember(entry.path) { mutableIntStateOf(0) }
    var result by remember(entry.path) { mutableStateOf<PdfTextExtractionResult?>(null) }
    var errorMessage by remember(entry.path) { mutableStateOf<String?>(null) }
    var copied by remember(entry.path) { mutableStateOf(false) }

    val saveTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val extractedText = result?.text.orEmpty()
        if (uri == null || extractedText.isBlank()) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(extractedText.toByteArray(Charsets.UTF_8))
                    } != null
                }.getOrDefault(false)
            }
            if (saved) {
                onShowMessage("Saved extracted text")
            } else {
                onShowMessage("Could not save text file")
            }
        }
    }

    LaunchedEffect(entry.path, selectedLanguage, forceOcr, runNonce) {
        isExtracting = true
        progressPage = 0
        progressTotal = 0
        errorMessage = null
        copied = false

        val pdfFile = File(entry.path)
        if (!pdfFile.exists() || !pdfFile.isFile || !pdfFile.canRead()) {
            result = null
            errorMessage = "This PDF file could not be read on device."
            isExtracting = false
            return@LaunchedEffect
        }

        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                PdfOcrExtractor.extractPdfTextWithOcrFallback(
                    context = context,
                    pdfFile = pdfFile,
                    forceOcr = forceOcr,
                    language = selectedLanguage,
                    onPageProgress = { current, total ->
                        progressPage = current
                        progressTotal = total
                    }
                )
            }
        }

        outcome
            .onSuccess { extracted ->
                result = extracted
                errorMessage = null
            }
            .onFailure { err ->
                result = null
                errorMessage = err.message ?: "Unable to extract text from this PDF."
            }
        isExtracting = false
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .testTag("pdf_ocr_extract_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Extract text",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.basicMarquee()
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Script selector pills
            CenteredScrollablePillRow(spacing = 8.dp) {
                MlKitLanguage.entries.forEach { lang ->
                    val selected = lang == selectedLanguage
                    PdfOcrFilterPill(
                        label = lang.title,
                        selected = selected,
                        enabled = !isExtracting,
                        onClick = {
                            if (lang != selectedLanguage) {
                                selectedLanguage = lang
                                if (lang != MlKitLanguage.LATIN) {
                                    forceOcr = true
                                }
                            }
                        }
                    )
                }
            }

            // Body
            when {
                isExtracting -> {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = if (progressTotal > 0) {
                                    "Scanning page $progressPage of $progressTotal…"
                                } else {
                                    "Extracting text…"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                errorMessage != null -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = errorMessage ?: "Extraction failed.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            PdfOcrActionPill(
                                label = "Retry",
                                icon = Icons.Outlined.Refresh,
                                filled = true,
                                onClick = { runNonce++ }
                            )
                        }
                    }
                }

                result?.text.isNullOrBlank() -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "No readable text found in this PDF.",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "Try choosing another script above or re-running OCR.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            PdfOcrActionPill(
                                label = "Run OCR",
                                icon = Icons.Outlined.Refresh,
                                filled = true,
                                onClick = {
                                    forceOcr = true
                                    runNonce++
                                }
                            )
                        }
                    }
                }

                else -> {
                    val currentResult = result!!
                    // Metadata + optional Force OCR toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = PdfOcrExtractor.formatExtractionSummary(currentResult),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!currentResult.usedOcr) {
                            PdfOcrFilterPill(
                                label = "Force OCR",
                                selected = false,
                                enabled = true,
                                onClick = {
                                    forceOcr = true
                                    runNonce++
                                }
                            )
                        }
                    }

                    // Selectable extracted text preview
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp, max = 360.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp)
                        ) {
                            SelectionContainer {
                                Text(
                                    text = currentResult.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Primary actions: Copy, Save .txt, Share
                    CenteredScrollablePillRow(spacing = 8.dp) {
                        PdfOcrActionPill(
                            label = if (copied) "Copied" else "Copy",
                            icon = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                            filled = true,
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText(entry.name, currentResult.text))
                                copied = true
                                onShowMessage("Text copied to clipboard")
                            }
                        )
                        PdfOcrActionPill(
                            label = "Save .txt",
                            icon = Icons.Default.Download,
                            filled = false,
                            onClick = {
                                saveTxtLauncher.launch(PdfOcrExtractor.suggestedTxtFileName(entry.name))
                            }
                        )
                        PdfOcrActionPill(
                            label = "Share",
                            icon = Icons.Outlined.Share,
                            filled = false,
                            onClick = {
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, entry.name)
                                    putExtra(Intent.EXTRA_TEXT, currentResult.text)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(shareIntent, "Share extracted text"))
                                }.onFailure {
                                    onShowMessage("No app available to share text")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfOcrFilterPill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun PdfOcrActionPill(
    label: String,
    icon: ImageVector,
    filled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (filled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (filled) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        border = if (filled) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
