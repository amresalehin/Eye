package com.amresalehin.emregallery.metadata

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class MetadataPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val author: String = "",
    val copyright: String = "",
    val label: String = "",
    val rating: Int? = null,
    val keywords: List<String> = emptyList()
) {
    fun toEditPatch(writeMode: MetadataWriteMode = MetadataWriteMode.AUTO): MetadataEditPatch =
        MetadataEditPatch(
            author = author.takeIf { it.isNotBlank() },
            copyright = copyright.takeIf { it.isNotBlank() },
            label = label.takeIf { it.isNotBlank() },
            rating = rating,
            keywordsAdd = keywords,
            writeMode = writeMode
        )
}

/**
 * Stores reusable user-defined metadata presets (e.g., Author + Copyright + Keywords)
 * for one-tap single or bulk application.
 */
object MetadataPresetStore {
    private const val PREFS_NAME = "emre_metadata_presets"
    private const val KEY_PRESETS = "presets_json"

    fun loadPresets(context: Context): List<MetadataPreset> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PRESETS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val kw = ArrayList<String>()
                val kwArr = o.optJSONArray("keywords")
                if (kwArr != null) {
                    for (k in 0 until kwArr.length()) kw.add(kwArr.optString(k))
                }
                MetadataPreset(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    name = o.optString("name"),
                    author = o.optString("author"),
                    copyright = o.optString("copyright"),
                    label = o.optString("label"),
                    rating = if (o.has("rating")) o.optInt("rating") else null,
                    keywords = kw
                )
            }
        }.getOrDefault(emptyList())
    }

    fun savePreset(context: Context, preset: MetadataPreset) {
        val current = loadPresets(context).filterNot { it.id == preset.id } + preset
        persist(context, current)
    }

    fun deletePreset(context: Context, presetId: String) {
        val current = loadPresets(context).filterNot { it.id == presetId }
        persist(context, current)
    }

    private fun persist(context: Context, presets: List<MetadataPreset>) {
        val arr = JSONArray()
        presets.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("author", p.author)
                    put("copyright", p.copyright)
                    put("label", p.label)
                    p.rating?.let { put("rating", it) }
                    put("keywords", JSONArray(p.keywords))
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_PRESETS, arr.toString()).apply()
    }
}
