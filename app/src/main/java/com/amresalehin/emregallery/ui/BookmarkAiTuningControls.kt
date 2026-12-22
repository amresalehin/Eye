package com.amresalehin.emregallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.pkm.WebClipperSettings

@Composable
internal fun BookmarkAiTuningControls(
    settings: WebClipperSettings,
    onSettingsChange: ((WebClipperSettings) -> WebClipperSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    var timeoutSeconds by remember(settings.aiEnrichmentTimeoutMs) {
        mutableStateOf((settings.aiEnrichmentTimeoutMs / 1000L).toString())
    }
    var temperature by remember(settings.aiEnrichmentTemperature) {
        mutableStateOf(String.format(java.util.Locale.US, "%.2f", settings.aiEnrichmentTemperature))
    }
    var maxTokens by remember(settings.aiEnrichmentMaxTokens) {
        mutableStateOf(settings.aiEnrichmentMaxTokens.toString())
    }
    var excerptChars by remember(settings.aiEnrichmentMaxExcerptChars) {
        mutableStateOf(settings.aiEnrichmentMaxExcerptChars.toString())
    }
    var maxTags by remember(settings.aiEnrichmentMaxTags) {
        mutableStateOf(settings.aiEnrichmentMaxTags.toString())
    }

    val timeoutValue = timeoutSeconds.toLongOrNull()?.takeIf { it in 15L..300L }
    val temperatureValue = temperature.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f }
    val tokenValue = maxTokens.toIntOrNull()?.takeIf { it in 128..2048 }
    val excerptValue = excerptChars.toIntOrNull()?.takeIf { it in 1000..10000 }
    val tagValue = maxTags.toIntOrNull()?.takeIf { it in 1..10 }
    val allValid = timeoutValue != null && temperatureValue != null &&
        tokenValue != null && excerptValue != null && tagValue != null
    val hasChanges = timeoutValue?.times(1000L) != settings.aiEnrichmentTimeoutMs ||
        temperatureValue != settings.aiEnrichmentTemperature ||
        tokenValue != settings.aiEnrichmentMaxTokens ||
        excerptValue != settings.aiEnrichmentMaxExcerptChars ||
        tagValue != settings.aiEnrichmentMaxTags

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Applied to both cloud and local bookmark enrichment.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = timeoutSeconds,
                onValueChange = { timeoutSeconds = it },
                label = { Text("Timeout (sec)") },
                supportingText = { Text("15–300") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = temperature,
                onValueChange = { temperature = it },
                label = { Text("Temperature") },
                supportingText = { Text("0.00–1.00") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = maxTokens,
                onValueChange = { maxTokens = it },
                label = { Text("Max output tokens") },
                supportingText = { Text("128–2048") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = excerptChars,
                onValueChange = { excerptChars = it },
                label = { Text("Excerpt characters") },
                supportingText = { Text("1,000–10,000") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
        }
        OutlinedTextField(
            value = maxTags,
            onValueChange = { maxTags = it },
            label = { Text("Maximum generated tags") },
            supportingText = { Text("1–10 tags per bookmark") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                val timeout = timeoutValue ?: return@Button
                val temp = temperatureValue ?: return@Button
                val tokens = tokenValue ?: return@Button
                val chars = excerptValue ?: return@Button
                val tags = tagValue ?: return@Button
                onSettingsChange { current ->
                    current.copy(
                        aiEnrichmentTimeoutMs = timeout * 1000L,
                        aiEnrichmentTemperature = temp,
                        aiEnrichmentMaxTokens = tokens,
                        aiEnrichmentMaxExcerptChars = chars,
                        aiEnrichmentMaxTags = tags
                    )
                }
            },
            enabled = allValid && hasChanges,
            shape = RoundedCornerShape(20.dp)
        ) {
            Text("Save AI tuning")
        }
    }
}
