package com.amresalehin.emregallery.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.*
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Unified screen for:
 * 1. Dynamic Smart Albums (saved live queries evaluated in SearchScreen)
 * 2. Smart Auto-Tagging & Inbox Automation Rules
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationRulesScreen(
    allMedia: List<MediaItem>,
    onAddTag: (uri: String, tag: String) -> Unit,
    onArchive: (uri: String) -> Unit,
    onFavourite: (uri: String) -> Unit,
    onOpenSmartAlbumQuery: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rulesVersion by AutomationRuleEvents.version.collectAsState()
    val smartAlbumsVersion by SmartAlbumEvents.version.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    val rules = remember(rulesVersion) { AutomationRuleEngine.loadRules(context) }
    val smartAlbums = remember(smartAlbumsVersion) { SmartAlbumStore.loadAll(context) }

    var isRunningRules by remember { mutableStateOf(false) }
    var showCreateRuleDialog by remember { mutableStateOf(false) }
    var showCreateSmartAlbumDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                title = { Text("Smart Albums & Rules", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (selectedTab == 1) {
                        TextButton(
                            enabled = !isRunningRules,
                            onClick = {
                                isRunningRules = true
                                scope.launch {
                                    val summary = AutomationRuleEngine.runAllEnabledRules(
                                        context = context,
                                        media = allMedia,
                                        onAddTag = onAddTag,
                                        onArchive = onArchive,
                                        onFavourite = onFavourite
                                    )
                                    isRunningRules = false
                                    Toast.makeText(
                                        context,
                                        "Ran ${summary.rulesEvaluated} rules: ${summary.itemsMatched} matched, ${summary.actionsApplied} actions applied",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isRunningRules) "Running…" else "Run Now")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (selectedTab == 0) showCreateSmartAlbumDialog = true
                    else showCreateRuleDialog = true
                }
            ) {
                Icon(Icons.Default.Add, contentDescription = "Create")
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Smart Albums (${smartAlbums.size})") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Auto Rules (${rules.size})") }
                )
            }

            if (selectedTab == 0) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(smartAlbums, key = { it.id }) { album ->
                        ElevatedCard(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.elevatedCardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenSmartAlbumQuery(album.query) }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                        Text(album.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    }
                                    Text(
                                        text = "Query: ${album.query}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (album.description.isNotBlank()) {
                                        Text(
                                            text = album.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (!album.isBuiltIn) {
                                    IconButton(onClick = { SmartAlbumStore.delete(context, album.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete")
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(rules, key = { it.id }) { rule ->
                        ElevatedCard(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.elevatedCardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(rule.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    val condSuffix = if (rule.conditionValue.isNotBlank()) " (" + rule.conditionValue + ")" else ""
                                    val actSuffix = if (rule.actionValue.isNotBlank()) " #" + rule.actionValue else ""
                                    Text(
                                        text = "IF ${rule.conditionType.label}$condSuffix",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "THEN ${rule.actionType.label}$actSuffix",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { AutomationRuleEngine.toggleRule(context, rule.id, it) }
                                    )
                                    IconButton(onClick = { AutomationRuleEngine.deleteRule(context, rule.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete rule")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateSmartAlbumDialog) {
        var name by remember { mutableStateOf("") }
        var query by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateSmartAlbumDialog = false },
            title = { Text("New Smart Album") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Album name") }, singleLine = true)
                    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Live query (e.g. has:ocr receipt)") }, singleLine = true)
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description (optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && query.isNotBlank(),
                    onClick = {
                        SmartAlbumStore.upsert(context, name, query, desc)
                        showCreateSmartAlbumDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateSmartAlbumDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showCreateRuleDialog) {
        var name by remember { mutableStateOf("") }
        var condType by remember { mutableStateOf(RuleConditionType.OCR_CONTAINS) }
        var condVal by remember { mutableStateOf("") }
        var actType by remember { mutableStateOf(RuleActionType.ADD_TAG) }
        var actVal by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateRuleDialog = false },
            title = { Text("New Automation Rule") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Rule name") }, singleLine = true)
                    Text("Condition", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            RuleConditionType.OCR_CONTAINS,
                            RuleConditionType.FILENAME_OR_FOLDER,
                            RuleConditionType.IS_SCREENSHOT
                        ).forEach { ct ->
                            FilterChip(selected = condType == ct, onClick = { condType = ct }, label = { Text(ct.label.take(10)) })
                        }
                    }
                    if (condType != RuleConditionType.IS_SCREENSHOT && condType != RuleConditionType.IS_VIDEO) {
                        OutlinedTextField(
                            value = condVal,
                            onValueChange = { condVal = it },
                            label = { Text("Keywords (comma-separated)") },
                            singleLine = true
                        )
                    }
                    Text("Action", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RuleActionType.entries.forEach { at ->
                            FilterChip(selected = actType == at, onClick = { actType = at }, label = { Text(at.label) })
                        }
                    }
                    if (actType == RuleActionType.ADD_TAG) {
                        OutlinedTextField(value = actVal, onValueChange = { actVal = it }, label = { Text("Tag path (e.g. work/notes)") }, singleLine = true)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        AutomationRuleEngine.addRule(
                            context,
                            AutomationRule(
                                id = "rule_${UUID.randomUUID().toString().take(8)}",
                                name = name.trim(),
                                enabled = true,
                                conditionType = condType,
                                conditionValue = condVal.trim(),
                                actionType = actType,
                                actionValue = actVal.trim()
                            )
                        )
                        showCreateRuleDialog = false
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateRuleDialog = false }) { Text("Cancel") }
            }
        )
    }
}
