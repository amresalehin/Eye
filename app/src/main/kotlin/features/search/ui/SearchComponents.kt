package com.amresalehin.emre.search

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeOff
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import java.text.SimpleDateFormat
import java.util.*
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import com.amresalehin.emre.core.catalog.MediaColorPaletteStore
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.home.GroupSelectAllCheckbox
import com.amresalehin.emre.gallery.viewer.FaceCropThumbnail

/**
 * Search components use the same Material 3 semantic color roles as every other
 * screen. The legacy isDark arguments are retained for existing call sites, but
 * color selection is now owned exclusively by the active app theme.
 */
@Composable
fun searchBgColor(@Suppress("UNUSED_PARAMETER") isDark: Boolean): Color =
    MaterialTheme.colorScheme.background

@Composable
fun searchBarSurfaceColor(@Suppress("UNUSED_PARAMETER") isDark: Boolean): Color =
    MaterialTheme.colorScheme.surfaceContainerHigh

@Composable
fun searchCardSurfaceColor(@Suppress("UNUSED_PARAMETER") isDark: Boolean): Color =
    MaterialTheme.colorScheme.surfaceContainer

@Composable
fun searchPrimaryTextColor(@Suppress("UNUSED_PARAMETER") isDark: Boolean): Color =
    MaterialTheme.colorScheme.onSurface

@Composable
fun searchSecondaryTextColor(@Suppress("UNUSED_PARAMETER") isDark: Boolean): Color =
    MaterialTheme.colorScheme.onSurfaceVariant

@Composable
fun searchSelectedSurfaceColor(@Suppress("UNUSED_PARAMETER") isDark: Boolean): Color =
    MaterialTheme.colorScheme.secondaryContainer

@Composable
fun searchDividerColor(@Suppress("UNUSED_PARAMETER") isDark: Boolean): Color =
    MaterialTheme.colorScheme.outlineVariant

/**
 * Compact, single-row rounded capsule search bar.
 * Contains: Back button, Search icon, text input, optional Clear button, and an always-visible
 * Search options button. Search options remain accessible in Discovery, Typing, and Results states.
 */
@Composable
fun SearchBarCapsule(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearchSubmit: (String) -> Unit,
    onClearQuery: () -> Unit,
    onBack: () -> Unit,
    // Retained for source compatibility; Search options are now available in every search stage.
    @Suppress("UNUSED_PARAMETER")
    showResultActions: Boolean = false,
    onOpenViewOptionsSheet: () -> Unit = {},
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    isDark: Boolean = false,
    placeholder: String = "Search naturally, e.g. beach last summer…",
    activeFilterLabel: String? = null,
    onClearActiveFilter: () -> Unit = {},
    onReverseImageSearch: (() -> Unit)? = null,
    isReverseImageSearchActive: Boolean = false
) {
    val barColor = searchBarSurfaceColor(isDark)
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val dividerCol = searchDividerColor(isDark)
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusInputAndShowKeyboard: () -> Unit = {
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }
    val voiceController = rememberVoiceInputController(
        onPartialResult = { partial -> onQueryChange(partial) },
        onFinalResult = { finalText ->
            onQueryChange(finalText)
            if (finalText.isNotBlank()) onSearchSubmit(finalText.trim())
        },
        onError = {}
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp),
        shape = CircleShape,
        color = barColor,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Inside Leading Back Button
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(44.dp)
                    .testTag("search_back_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = textColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            // Search Icon
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = secondaryText,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = focusInputAndShowKeyboard
                    )
                    .padding(start = 2.dp, end = 8.dp)
                    .size(20.dp)
            )

            if (!activeFilterLabel.isNullOrBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .clip(CircleShape)
                        .clickable { onClearActiveFilter() }
                        .testTag("search_bar_active_filter_chip")
                ) {
                    Text(
                        text = activeFilterLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .widthIn(max = 148.dp)
                            .padding(horizontal = 10.dp, vertical = 5.dp).basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }

            // Search Input with full-height tap target and reliable keyboard re-open
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = focusInputAndShowKeyboard
                    ),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(focusRequester)
                        .testTag("search_input_field"),
                    textStyle = TextStyle(
                        color = textColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Normal
                    ),
                    singleLine = true,
                    cursorBrush = SolidColor(textColor),
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Search
                    ),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (query.isNotBlank()) {
                                onSearchSubmit(query.trim())
                            } else {
                                keyboardController?.hide()
                            }
                        }
                    ),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = if (!activeFilterLabel.isNullOrBlank()) "Refine search…" else placeholder,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                    color = secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        }
                    }
                )
            }

            // Clear Query or Active Filter Action 'X'
            if (query.isNotEmpty() || !activeFilterLabel.isNullOrBlank()) {
                IconButton(
                    onClick = {
                        if (query.isNotEmpty()) {
                            onClearQuery()
                        } else {
                            onClearActiveFilter()
                        }
                    },
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("search_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear search",
                        tint = secondaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }


            // Reverse Image Search (CLIP / SigLIP2 embeddings with dHash + colour fallback)
            if (onReverseImageSearch != null) {
                IconButton(
                    onClick = onReverseImageSearch,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("search_reverse_image_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Image,
                        contentDescription = "Reverse image search",
                        tint = if (isReverseImageSearchActive) textColor else secondaryText,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Multilingual Voice Search (Local Whisper ONNX / Cloud / On-device)
            IconButton(
                onClick = voiceController.toggleListening,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("search_voice_button")
            ) {
                if (voiceController.isTranscribing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = textColor
                    )
                } else {
                    Icon(
                        imageVector = EmreMicIcon,
                        contentDescription = if (voiceController.isListening) "Stop listening" else "Voice search",
                        tint = if (voiceController.isListening) MaterialTheme.colorScheme.primary else secondaryText,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Keep Search options reachable before a query is submitted as well as in results.
            // This opens the existing options sheet without changing or submitting the query.
            IconButton(
                onClick = onOpenViewOptionsSheet,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("search_view_options_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.MoreVert,
                    contentDescription = "Search options",
                    tint = textColor,
                    modifier = Modifier.size(20.dp)
                )
            }


        }
    }
}

/**
 * Horizontally scrollable quick-filter chips row.
 * Includes interactive toggle pills: Videos, Images, Gifs, GPS, No GPS,
 * Text, Without Text, Face, No Face, Time, and dynamic entity chips.
 * Tap to select, tap again to unselect.
 */
@Composable
fun SearchFilterChipsRow(
    filterState: SearchFilterState,
    onFilterChange: (SearchFilterState) -> Unit,
    dynamicChips: List<DynamicEntityChip>,
    onToggleDynamicChip: (DynamicEntityChip) -> Unit,
    onRequestCustomDatePicker: () -> Unit = {},
    modifier: Modifier = Modifier,
    isDark: Boolean? = null
) {
    val scrollState = rememberScrollState()
    // Respect an explicit caller override; otherwise follow the active app theme,
    // including the user's in-app light/dark preference.
    val useDarkColors = isDark ?: (MaterialTheme.colorScheme.background.luminance() < 0.5f)

    val textColor = searchPrimaryTextColor(useDarkColors)
    val secondaryText = searchSecondaryTextColor(useDarkColors)
    val cardSurface = searchCardSurfaceColor(useDarkColors)
    val selectedSurface = searchSelectedSurfaceColor(useDarkColors)
    val dividerCol = searchDividerColor(useDarkColors)

    CenteredScrollablePillRow(
        modifier = modifier,
        spacing = 8.dp,
        contentPadding = PaddingValues(vertical = 4.dp),
        scrollState = scrollState
    ) {
        // 0. Active Color Pill (shown when filtering by a dominant color)
        val activeColorKey = filterState.selectedColor
        if (activeColorKey != null) {
            val namedColor = MediaColorPaletteStore.NAMED_COLORS.firstOrNull {
                it.key.equals(activeColorKey, ignoreCase = true)
            }
            val colorLabel = namedColor?.label ?: activeColorKey.replaceFirstChar { it.uppercaseChar() }
            Surface(
                onClick = { onFilterChange(filterState.copy(selectedColor = null)) },
                shape = CircleShape,
                color = selectedSurface,
                border = BorderStroke(1.dp, textColor.copy(alpha = 0.55f)),
                modifier = Modifier
                    .height(34.dp)
                    .testTag("filter_pill_color")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (namedColor != null) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(namedColor.sampleArgb))
                                .border(0.5.dp, dividerCol, CircleShape)
                        )
                    }
                    Text(
                        text = colorLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = textColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear $colorLabel color filter",
                        modifier = Modifier.size(14.dp),
                        tint = textColor.copy(alpha = 0.7f)
                    )
                }
            }
        }

        // 1. VIDEOS Pill (Icon only)
        val isVideosSelected = filterState.mediaType == MediaTypeFilter.VIDEOS
        SearchFilterPill(
            label = "Videos",
            isSelected = isVideosSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        mediaType = if (isVideosSelected) MediaTypeFilter.ALL else MediaTypeFilter.VIDEOS
                    )
                )
            },
            icon = Icons.Default.Videocam,
            contentDescription = "Videos",
            showLabel = false,
            testTag = "filter_pill_videos",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 2. IMAGES Pill (Icon only)
        val isImagesSelected = filterState.mediaType == MediaTypeFilter.PHOTOS
        SearchFilterPill(
            label = "Images",
            isSelected = isImagesSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        mediaType = if (isImagesSelected) MediaTypeFilter.ALL else MediaTypeFilter.PHOTOS
                    )
                )
            },
            icon = Icons.Default.Image,
            contentDescription = "Images",
            showLabel = false,
            testTag = "filter_pill_images",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 3. GIFS Pill (Icon only)
        val isGifsSelected = filterState.mediaType == MediaTypeFilter.GIFS
        SearchFilterPill(
            label = "Gifs",
            isSelected = isGifsSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        mediaType = if (isGifsSelected) MediaTypeFilter.ALL else MediaTypeFilter.GIFS
                    )
                )
            },
            icon = Icons.Default.Gif,
            contentDescription = "Gifs",
            showLabel = false,
            testTag = "filter_pill_gifs",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 4. FAVOURITES Pill (Icon only)
        val isFavSelected = filterState.favoritesOnly
        SearchFilterPill(
            label = "Favourites",
            isSelected = isFavSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(favoritesOnly = !isFavSelected)
                )
            },
            icon = if (isFavSelected) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = "Favourites",
            showLabel = false,
            testTag = "filter_pill_favourites",
            textColor = if (isFavSelected) MaterialTheme.colorScheme.primary else textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 5. GPS Pill (Icon only)
        val isGpsSelected = filterState.gpsFilter == GpsFilter.HAS_GPS
        SearchFilterPill(
            label = "With Location",
            isSelected = isGpsSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        gpsFilter = if (isGpsSelected) GpsFilter.ALL else GpsFilter.HAS_GPS
                    )
                )
            },
            icon = Icons.Outlined.LocationOn,
            contentDescription = "With Location",
            showLabel = false,
            testTag = "filter_pill_gps",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 6. NO GPS Pill (Icon only)
        val isNoGpsSelected = filterState.gpsFilter == GpsFilter.NO_GPS
        SearchFilterPill(
            label = "Without Location",
            isSelected = isNoGpsSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        gpsFilter = if (isNoGpsSelected) GpsFilter.ALL else GpsFilter.NO_GPS
                    )
                )
            },
            icon = Icons.Default.LocationOff,
            contentDescription = "Without Location",
            showLabel = false,
            testTag = "filter_pill_no_gps",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 7. WITH TEXT Pill (Icon only)
        val isTextSelected = filterState.ocrTextFilter == OcrTextFilter.HAS_TEXT
        SearchFilterPill(
            label = "With Text",
            isSelected = isTextSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        ocrTextFilter = if (isTextSelected) OcrTextFilter.ALL else OcrTextFilter.HAS_TEXT
                    )
                )
            },
            icon = Icons.Default.TextFields,
            contentDescription = "With text",
            showLabel = false,
            testTag = "filter_pill_text",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 8. WITHOUT TEXT Pill (Icon only)
        val isWithoutTextSelected = filterState.ocrTextFilter == OcrTextFilter.NO_TEXT
        SearchFilterPill(
            label = "Without Text",
            isSelected = isWithoutTextSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        ocrTextFilter = if (isWithoutTextSelected) OcrTextFilter.ALL else OcrTextFilter.NO_TEXT
                    )
                )
            },
            icon = Icons.Default.FontDownloadOff,
            contentDescription = "Without text",
            showLabel = false,
            testTag = "filter_pill_without_text",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 9. FACE Pill (Icon only)
        val isFaceSelected = filterState.faceFilter == FaceFilter.HAS_FACE
        SearchFilterPill(
            label = "Face",
            isSelected = isFaceSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        faceFilter = if (isFaceSelected) FaceFilter.ALL else FaceFilter.HAS_FACE
                    )
                )
            },
            icon = Icons.Outlined.Face,
            contentDescription = "Face",
            showLabel = false,
            testTag = "filter_pill_face",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 10. NO FACE Pill (Icon only)
        val isNoFaceSelected = filterState.faceFilter == FaceFilter.NO_FACE
        SearchFilterPill(
            label = "No Face",
            isSelected = isNoFaceSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        faceFilter = if (isNoFaceSelected) FaceFilter.ALL else FaceFilter.NO_FACE
                    )
                )
            },
            icon = Icons.Default.PersonOff,
            contentDescription = "No face",
            showLabel = false,
            testTag = "filter_pill_no_face",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 10b. AI ANALYZED Pill (Icon only)
        val isAiSelected = filterState.aiFilter == AiFilter.AI_ANALYZED
        SearchFilterPill(
            label = "AI Analyzed",
            isSelected = isAiSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        aiFilter = if (isAiSelected) AiFilter.ALL else AiFilter.AI_ANALYZED
                    )
                )
            },
            icon = Icons.Outlined.AutoAwesome,
            contentDescription = "AI Analyzed",
            showLabel = false,
            testTag = "filter_pill_ai_analyzed",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 10c. NOT AI ANALYZED Pill (Icon only)
        val isNotAiSelected = filterState.aiFilter == AiFilter.NOT_ANALYZED
        SearchFilterPill(
            label = "Not Analyzed",
            isSelected = isNotAiSelected,
            onToggle = {
                onFilterChange(
                    filterState.copy(
                        aiFilter = if (isNotAiSelected) AiFilter.ALL else AiFilter.NOT_ANALYZED
                    )
                )
            },
            icon = Icons.Outlined.AutoAwesomeOff,
            contentDescription = "Not AI Analyzed",
            showLabel = false,
            testTag = "filter_pill_ai_not_analyzed",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 10c. DATE / TIME RANGE Pill
        val isTimeSelected = filterState.timeRange != TimeRangeFilter.AllTime
        val timeLabel = when (val tr = filterState.timeRange) {
            is TimeRangeFilter.AllTime -> "Date"
            is TimeRangeFilter.Last30Days -> "30d"
            is TimeRangeFilter.Last90Days -> "90d"
            is TimeRangeFilter.Custom -> {
                if (tr.startMillis <= 0L) "Older >1y"
                else {
                    val fmt = SimpleDateFormat("MMM d", Locale.getDefault())
                    "${fmt.format(Date(tr.startMillis))}–${fmt.format(Date(tr.endMillis))}"
                }
            }
        }
        SearchFilterPill(
            label = timeLabel,
            isSelected = isTimeSelected,
            onToggle = {
                if (isTimeSelected) {
                    onFilterChange(filterState.copy(timeRange = TimeRangeFilter.AllTime))
                } else {
                    onRequestCustomDatePicker()
                }
            },
            icon = Icons.Outlined.DateRange,
            contentDescription = "Date range",
            showLabel = isTimeSelected,
            testTag = "filter_pill_date",
            textColor = textColor,
            secondaryText = secondaryText,
            cardSurface = cardSurface,
            selectedSurface = selectedSurface,
            dividerCol = dividerCol
        )

        // 11. Dynamic Entity Chips (Strictly derived from matching results)
        dynamicChips.forEach { chip ->
            val isChipSelected = when (chip.kind) {
                ChipKind.ALBUM -> filterState.selectedAlbumId == chip.value
                ChipKind.PERSON -> filterState.selectedPersonId == chip.value
                ChipKind.PLACE -> if (chip.id.startsWith("custom_place_")) {
                    filterState.selectedCustomPlaceId == chip.value
                } else {
                    filterState.selectedCustomPlaceId == null && filterState.selectedPlace == chip.value
                }
                ChipKind.TAG -> filterState.selectedTag == chip.value
            }

            Surface(
                modifier = Modifier
                    .height(34.dp)
                    .clip(CircleShape)
                    .clickable { onToggleDynamicChip(chip) }
                    .testTag("dynamic_chip_${chip.id}"),
                shape = CircleShape,
                color = if (isChipSelected) selectedSurface else cardSurface,
                border = BorderStroke(1.dp, if (isChipSelected) textColor.copy(alpha = 0.5f) else dividerCol)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val icon = when (chip.kind) {
                        ChipKind.ALBUM -> Icons.Outlined.PhotoAlbum
                        ChipKind.PERSON -> Icons.Outlined.Person
                        ChipKind.PLACE -> Icons.Outlined.Place
                        ChipKind.TAG -> Icons.Default.Tag
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = if (isChipSelected) textColor else secondaryText
                    )
                    Text(
                        text = chip.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isChipSelected) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = textColor
                    )
                    Text(
                        text = chip.count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = secondaryText
                    )
                }
            }
        }
    }
}

/**
 * Reusable filter pill with tap-to-select and tap-again-to-unselect behavior.
 * Supports both icon-only mode (showLabel = false) and icon+text mode (showLabel = true).
 */
@Composable
fun SearchFilterPill(
    label: String = "",
    isSelected: Boolean,
    onToggle: () -> Unit,
    icon: ImageVector? = null,
    contentDescription: String = label,
    showLabel: Boolean = true,
    testTag: String = "",
    textColor: Color,
    secondaryText: Color,
    cardSurface: Color,
    selectedSurface: Color,
    dividerCol: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(34.dp)
            .then(
                if (!showLabel) Modifier.width(38.dp) else Modifier
            )
            .clip(CircleShape)
            .clickable(onClick = onToggle)
            .testTag(testTag),
        shape = CircleShape,
        color = if (isSelected) selectedSurface else cardSurface,
        border = BorderStroke(
            width = if (isSelected) 1.2.dp else 1.dp,
            color = if (isSelected) textColor.copy(alpha = 0.55f) else dividerCol
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = if (showLabel) 12.dp else 0.dp),
            contentAlignment = Alignment.Center
        ) {
            if (showLabel) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = contentDescription,
                            modifier = Modifier.size(15.dp),
                            tint = if (isSelected) textColor else secondaryText
                        )
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = textColor
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear $label filter",
                            modifier = Modifier.size(13.dp),
                            tint = textColor.copy(alpha = 0.7f)
                        )
                    }
                }
            } else {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = contentDescription,
                        modifier = Modifier.size(18.dp),
                        tint = if (isSelected) textColor else secondaryText
                    )
                }
            }
        }
    }
}

/**
 * Compact Results Summary (State C):
 * Shows the query title and result count / content type summary below the fixed search toolbar.
 * Sort and view controls live in the search capsule while results are displayed.
 */
@Composable
fun SearchResultsHeader(
    queryTitle: String,
    totalCount: Int,
    photosCount: Int,
    videosCount: Int,
    modifier: Modifier = Modifier,
    isDark: Boolean = false,
    parsedSummary: String? = null
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = queryTitle.ifBlank { "All items" },
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                ),
                color = textColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )

            val summaryParts = mutableListOf<String>()
            if (photosCount > 0) summaryParts.add(if (photosCount == 1) "1 photo" else "$photosCount photos")
            if (videosCount > 0) summaryParts.add(if (videosCount == 1) "1 video" else "$videosCount videos")
            val countLabel = if (totalCount == 1) "1 item" else "$totalCount items"
            val summaryText = buildString {
                append(countLabel)
                if (summaryParts.isNotEmpty()) {
                    append(" · ")
                    append(summaryParts.joinToString(", "))
                }
                if (!parsedSummary.isNullOrBlank()) {
                    append(" · ")
                    append(parsedSummary)
                }
            }

            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = secondaryText,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

/**
 * Compact Live Suggestion Row (State B):
 * Height ~56-72 dp.
 * Shows thumbnail / entity icon, primary label, secondary context, and trailing northwest arrow affordance.
 */
@Composable
fun SearchSuggestionRow(
    suggestion: SearchSuggestion,
    onClick: () -> Unit,
    onFillQuery: () -> Unit,
    modifier: Modifier = Modifier,
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val barSurface = searchBarSurfaceColor(isDark)
    val context = LocalContext.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("suggestion_${suggestion.id}"),
        color = Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Leading Thumbnail or Category Icon
            if (suggestion.isPersonPortrait && suggestion.thumbnailUri != null && suggestion.personFaceIndex != null) {
                FaceCropThumbnail(
                    mediaUri = suggestion.thumbnailUri,
                    faceIndex = suggestion.personFaceIndex,
                    engineId = suggestion.personEngineId ?: FaceRecognitionSettings.getActiveEngine(context),
                    contentDescription = suggestion.title.takeIf { it.isNotBlank() } ?: "Person",
                    fallbackText = suggestion.title.takeIf { it.isNotBlank() },
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                )
            } else if (suggestion.thumbnailUri != null) {
                AsyncImage(
                    model = remember(suggestion.thumbnailUri, context) {
                        ThumbnailUtils.buildThumbnailRequest(context, suggestion.thumbnailUri)
                    },
                    contentDescription = null,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(if (suggestion.isPersonPortrait) CircleShape else RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop
                )
            } else {
                Surface(
                    modifier = Modifier.size(42.dp),
                    shape = if (suggestion.isPersonPortrait) CircleShape else RoundedCornerShape(8.dp),
                    color = barSurface
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val icon = when (suggestion.type) {
                            SuggestionType.RECENT -> Icons.Default.History
                            SuggestionType.PERSON -> Icons.Outlined.Person
                            SuggestionType.PLACE -> Icons.Outlined.Place
                            SuggestionType.ALBUM -> Icons.Outlined.PhotoAlbum
                            SuggestionType.FILE -> Icons.Default.Image
                            SuggestionType.TAG -> Icons.Default.Tag
                            SuggestionType.DOCUMENT -> Icons.Default.Description
                            SuggestionType.AI_MEDIA -> Icons.Outlined.AutoAwesome
                            SuggestionType.OPERATOR -> Icons.Outlined.Tune
                        }
                        Icon(icon, contentDescription = null, tint = secondaryText, modifier = Modifier.size(20.dp))
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            // Text column
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = suggestion.title,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    ),
                    color = textColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (!suggestion.subtitle.isNullOrBlank()) {
                    Text(
                        text = suggestion.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryText,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }

            // Fill the query without submitting it; the parent row remains a submit action.
            IconButton(
                onClick = onFillQuery,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(40.dp)
                    .testTag("suggestion_fill_${suggestion.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.NorthWest,
                    contentDescription = "Fill search",
                    tint = secondaryText.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Compact Date Header for grouping photo results by day/month/year.
 */
@Composable
fun SearchDateGroupHeader(
    label: String,
    count: Int,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier,
    isDark: Boolean = false,
    allSelected: Boolean = false,
    onToggleSelectGroup: (() -> Unit)? = null
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onToggleSelectGroup != null) {
            GroupSelectAllCheckbox(
                allSelected = allSelected,
                contentDescription = if (allSelected) "Deselect all in $label" else "Select all in $label",
                onClick = onToggleSelectGroup
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            ),
            color = textColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .weight(1f)
                .basicMarquee(iterations = Int.MAX_VALUE)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (count == 1) "1 item" else "$count items",
            style = MaterialTheme.typography.bodySmall,
            color = secondaryText,
            maxLines = 1
        )
        Icon(
            imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
            contentDescription = if (isExpanded) "Collapse group" else "Expand group",
            tint = secondaryText,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * Clean neutral empty state when no results match.
 */
@Composable
fun SearchEmptyState(
    query: String,
    hasActiveFilters: Boolean,
    onResetFilters: () -> Unit,
    modifier: Modifier = Modifier,
    isDark: Boolean = false
) {
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val barSurface = searchBarSurfaceColor(isDark)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 56.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            modifier = Modifier.size(64.dp),
            shape = CircleShape,
            color = barSurface
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.SearchOff,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = secondaryText
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = if (query.isNotBlank()) "No matches for “$query”" else "No matching items",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = textColor
        )

        Spacer(Modifier.height(6.dp))

        Text(
            text = if (hasActiveFilters) {
                "Try adjusting or clearing your filters to see more results."
            } else {
                "Check the spelling or try searching by person name, place, album, or file tag."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = secondaryText,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )

        if (hasActiveFilters) {
            Spacer(Modifier.height(16.dp))
            OutlinedButton(
                onClick = onResetFilters,
                shape = CircleShape,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = textColor)
            ) {
                Text("Clear active filters")
            }
        }
    }
}
