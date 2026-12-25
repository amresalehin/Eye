package com.amresalehin.emregallery.studio.metadata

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
    val keywords: List<String> = emptyList(),
    val make: String = "",
    val model: String = "",
    val lens: String = "",
    val software: String = "",
    val rawExifTags: Map<String, String> = emptyMap()
) {
    fun toEditPatch(writeMode: MetadataWriteMode = MetadataWriteMode.AUTO): MetadataEditPatch =
        MetadataEditPatch(
            author = author.takeIf { it.isNotBlank() },
            copyright = copyright.takeIf { it.isNotBlank() },
            label = label.takeIf { it.isNotBlank() },
            rating = rating,
            keywordsAdd = keywords,
            make = make.takeIf { it.isNotBlank() },
            model = model.takeIf { it.isNotBlank() },
            lensModel = lens.takeIf { it.isNotBlank() },
            software = software.takeIf { it.isNotBlank() },
            rawExifTags = rawExifTags,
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
                val rawTags = LinkedHashMap<String, String>()
                val rawObj = o.optJSONObject("rawExifTags")
                if (rawObj != null) {
                    val keys = rawObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        rawTags[k] = rawObj.optString(k)
                    }
                }
                MetadataPreset(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    name = o.optString("name"),
                    author = o.optString("author"),
                    copyright = o.optString("copyright"),
                    label = o.optString("label"),
                    rating = if (o.has("rating")) o.optInt("rating") else null,
                    keywords = kw,
                    make = o.optString("make"),
                    model = o.optString("model"),
                    lens = o.optString("lens"),
                    software = o.optString("software"),
                    rawExifTags = rawTags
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
                    if (p.make.isNotBlank()) put("make", p.make)
                    if (p.model.isNotBlank()) put("model", p.model)
                    if (p.lens.isNotBlank()) put("lens", p.lens)
                    if (p.software.isNotBlank()) put("software", p.software)
                    if (p.rawExifTags.isNotEmpty()) put("rawExifTags", JSONObject(p.rawExifTags))
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_PRESETS, arr.toString()).apply()
    }
}
