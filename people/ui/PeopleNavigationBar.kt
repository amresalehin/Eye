package com.amresalehin.emregallery.people.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal enum class PeopleTab(val label: String) {
    HOME("People"),
    HIDDEN("Hidden"),
    HISTORY("History")
}

internal val PEOPLE_FLOATING_BAR_CLEARANCE = 88.dp

@Composable
internal fun PeopleFloatingNavigationBar(
    current: PeopleTab,
    hiddenBadgeCount: Int,
    onSelect: (PeopleTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PeopleTab.entries.forEach { tab ->
                Surface(
                    onClick = { onSelect(tab) },
                    shape = CircleShape,
                    color = if (current == tab) MaterialTheme.colorScheme.inverseSurface
                    else MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = if (current == tab) MaterialTheme.colorScheme.inverseOnSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(tab.label, style = MaterialTheme.typography.labelLarge)
                        if (tab == PeopleTab.HIDDEN && hiddenBadgeCount > 0) {
                            Badge { Text(hiddenBadgeCount.coerceAtMost(99).toString()) }
                        }
                    }
                }
            }
        }
    }
}
