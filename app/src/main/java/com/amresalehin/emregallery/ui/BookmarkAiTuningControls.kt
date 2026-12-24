package com.amresalehin.emregallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS
import com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
import com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS
import com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE
import com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS
import com.amresalehin.emregallery.pkm.WebClipperSettings

@Composable
internal fun BookmarkAiTuningControls(
    settings: WebClipperSettings,
    onSettingsChange: ((WebClipperSettings) -> WebClipperSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val keyboardController = LocalSoftwareKeyboardController.current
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
    var feedback by remember { mutableStateOf<String?>(null) }

    val timeoutValue = timeoutSeconds.toLongOrNull()?.takeIf { it in 15L..600L }
    val temperatureValue = temperature.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..2f }
    val tokenValue = maxTokens.toIntOrNull()?.takeIf { it in 128..32_768 }
    val excerptValue = excerptChars.toIntOrNull()?.takeIf { it in 1000..100_000 }
    val tagValue = maxTags.toIntOrNull()?.takeIf { it in 1..30 }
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = timeoutSeconds,
                onValueChange = { timeoutSeconds = it; feedback = null },
                label = { Text("Timeout (sec)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingText = { Text("15–600", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = temperature,
                onValueChange = { temperature = it; feedback = null },
                label = { Text("Temperature", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingText = { Text("0.00–2.00", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = maxTokens,
                onValueChange = { maxTokens = it; feedback = null },
                label = { Text("Max tokens", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingText = { Text("128–32,768", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = excerptChars,
                onValueChange = { excerptChars = it; feedback = null },
                label = { Text("Excerpt chars", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingText = { Text("1,000–100,000", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
        }
        OutlinedTextField(
            value = maxTags,
            onValueChange = { maxTags = it; feedback = null },
            label = { Text("Max tags", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingText = { Text("1–30", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    keyboardController?.hide()
                    timeoutSeconds = (DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS / 1000L).toString()
                    temperature = String.format(java.util.Locale.US, "%.2f", DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE)
                    maxTokens = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS.toString()
                    excerptChars = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS.toString()
                    maxTags = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS.toString()
                    onSettingsChange { current ->
                        current.copy(
                            aiEnrichmentTimeoutMs = DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS,
                            aiEnrichmentTemperature = DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE,
                            aiEnrichmentMaxTokens = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS,
                            aiEnrichmentMaxExcerptChars = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS,
                            aiEnrichmentMaxTags = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
                        )
                    }
                    feedback = "Reset"
                },
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai_bookmark_tuning_reset_button")
            ) {
                Text("Reset")
            }
            Button(
                onClick = {
                    keyboardController?.hide()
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
                    feedback = "Saved"
                },
                enabled = allValid && hasChanges,
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai_bookmark_tuning_save_button")
            ) {
                Text("Save")
            }
        }
        feedback?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("ai_bookmark_tuning_feedback")
            )
        }
    }
}
