package com.amresalehin.emregallery.imagetoolbox

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Persists editable image-tool sessions without modifying the source media. */
object ImageToolboxDraftStore {
    private const val PREFS = "image_toolbox_drafts"
    private const val KEY = "drafts"

    data class HistoryMeta(val label: String, val createdAt: Long)

    data class Draft(
        val sourceUri: String,
        val sourceName: String,
        val snapshot: StudioEditSnapshot,
        val undo: List<StudioEditSnapshot>,
        val redo: List<StudioEditSnapshot>,
        val resize: ResizeConvertOptions,
        val activeTool: String,
        val studioTab: String,
        val updatedAt: Long,
        val history: List<HistoryMeta> = emptyList()
    )

    fun save(context: Context, draft: Draft) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = runCatching { JSONObject(prefs.getString(KEY, "{}") ?: "{}") }.getOrElse { JSONObject() }
        all.put(draft.sourceUri, encodeDraft(draft))
        prefs.edit().putString(KEY, all.toString()).apply()
    }

    fun load(context: Context, sourceUri: String): Draft? {
        val all = runCatching {
            JSONObject(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}")
        }.getOrNull() ?: return null
        val obj = all.optJSONObject(sourceUri) ?: return null
        return runCatching { decodeDraft(obj) }.getOrNull()
    }

    fun delete(context: Context, sourceUri: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = runCatching { JSONObject(prefs.getString(KEY, "{}") ?: "{}") }.getOrElse { JSONObject() }
        all.remove(sourceUri)
        prefs.edit().putString(KEY, all.toString()).apply()
    }

    private fun encodeDraft(d: Draft) = JSONObject().apply {
        put("sourceUri", d.sourceUri); put("sourceName", d.sourceName)
        put("snapshot", encodeSnapshot(d.snapshot))
        put("undo", JSONArray().apply { d.undo.forEach { put(encodeSnapshot(it)) } })
        put("redo", JSONArray().apply { d.redo.forEach { put(encodeSnapshot(it)) } })
        put("history", JSONArray().apply {
            d.history.forEach { entry ->
                put(JSONObject().apply {
                    put("label", entry.label)
                    put("createdAt", entry.createdAt)
                })
            }
        })
        put("resize", JSONObject().apply {
            put("mode", d.resize.mode.name); put("width", d.resize.widthPx); put("height", d.resize.heightPx)
            put("lock", d.resize.lockAspectRatio); put("percent", d.resize.scalePercent)
            put("targetKb", d.resize.targetSizeKb); put("format", d.resize.format.name)
            put("quality", d.resize.quality); put("exif", d.resize.preserveExif)
        })
        put("activeTool", d.activeTool); put("studioTab", d.studioTab); put("updatedAt", d.updatedAt)
    }

    private fun decodeDraft(o: JSONObject): Draft {
        val resize = o.getJSONObject("resize")
        return Draft(
            sourceUri = o.getString("sourceUri"), sourceName = o.optString("sourceName"),
            snapshot = decodeSnapshot(o.getJSONObject("snapshot")),
            undo = decodeSnapshots(o.optJSONArray("undo")), redo = decodeSnapshots(o.optJSONArray("redo")),
            resize = ResizeConvertOptions(
                mode = enumValue(resize.optString("mode"), ResizeMode.KEEP_SIZE),
                widthPx = resize.optInt("width", 1920), heightPx = resize.optInt("height", 1080),
                lockAspectRatio = resize.optBoolean("lock", true), scalePercent = resize.optInt("percent", 100),
                targetSizeKb = resize.optInt("targetKb", 500),
                format = enumValue(resize.optString("format"), OutputImageFormat.JPEG),
                quality = resize.optInt("quality", 90), preserveExif = resize.optBoolean("exif", true)
            ),
            activeTool = o.optString("activeTool", ImageToolboxTool.SINGLE_EDIT.name),
            studioTab = o.optString("studioTab", "FILTERS"),
            updatedAt = o.optLong("updatedAt"),
            history = (o.optJSONArray("history") ?: JSONArray()).let { array ->
                (0 until array.length()).mapNotNull { index ->
                    runCatching {
                        val item = array.getJSONObject(index)
                        HistoryMeta(
                            label = item.optString("label", "Edit"),
                            createdAt = item.optLong("createdAt")
                        )
                    }.getOrNull()
                }
            }
        )
    }

    private fun encodeSnapshot(s: StudioEditSnapshot) = JSONObject().apply {
        val t = s.transform
        put("transform", JSONObject().apply {
            put("left", t.cropRect.left); put("top", t.cropRect.top); put("right", t.cropRect.right); put("bottom", t.cropRect.bottom)
            put("aspect", t.aspectRatio.name); put("rotation", t.rotationDegrees); put("straighten", t.straightenDegrees)
            put("flipH", t.flipHorizontal); put("flipV", t.flipVertical)
        })
        val a = s.adjustments
        put("adjustments", JSONObject().apply {
            put("preset", a.preset.name); put("brightness", a.brightness); put("contrast", a.contrast)
            put("saturation", a.saturation); put("exposure", a.exposure); put("warmth", a.warmth)
            put("tint", a.tint); put("vignette", a.vignette); put("blur", a.blurRadius)
            put("sharpen", a.sharpen); put("pixelate", a.pixelateSize); put("grain", a.grain)
        })
        put("strokes", JSONArray().apply {
            s.strokes.forEach { stroke ->
                put(JSONObject().apply {
                    put("tool", stroke.tool.name); put("color", stroke.colorArgb); put("width", stroke.widthFraction); put("alpha", stroke.alpha)
                    put("points", JSONArray().apply { stroke.points.forEach { p -> put(JSONArray().put(p.x).put(p.y)) } })
                })
            }
        })
        val w = s.watermark
        put("watermark", JSONObject().apply {
            put("text", w.text); put("font", w.fontSizeRatio); put("opacity", w.opacity)
            put("rotation", w.rotationDegrees); put("anchor", w.anchor.name); put("tiled", w.tiled)
            put("dark", w.darkInk); put("pill", w.withPillBackdrop)
        })
    }

    private fun decodeSnapshot(o: JSONObject): StudioEditSnapshot {
        val t = o.getJSONObject("transform"); val a = o.getJSONObject("adjustments"); val w = o.getJSONObject("watermark")
        val points = mutableListOf<MarkupStroke>()
        val strokes = o.optJSONArray("strokes") ?: JSONArray()
        for (i in 0 until strokes.length()) {
            val st = strokes.getJSONObject(i); val arr = st.optJSONArray("points") ?: JSONArray()
            val pts = (0 until arr.length()).mapNotNull { idx ->
                val pair = arr.optJSONArray(idx) ?: return@mapNotNull null
                NormalizedPoint(pair.optDouble(0).toFloat(), pair.optDouble(1).toFloat())
            }
            points += MarkupStroke(enumValue(st.optString("tool"), MarkupToolType.PEN), pts,
                st.optInt("color"), st.optDouble("width", 0.012).toFloat(), st.optDouble("alpha", 1.0).toFloat())
        }
        return StudioEditSnapshot(
            transform = TransformState(
                cropRect = NormalizedCropRect(t.optDouble("left").toFloat(), t.optDouble("top").toFloat(),
                    t.optDouble("right", 1.0).toFloat(), t.optDouble("bottom", 1.0).toFloat()),
                aspectRatio = enumValue(t.optString("aspect"), CropAspectRatio.FREE),
                rotationDegrees = t.optInt("rotation"), straightenDegrees = t.optDouble("straighten").toFloat(),
                flipHorizontal = t.optBoolean("flipH"), flipVertical = t.optBoolean("flipV")
            ),
            adjustments = ImageAdjustments(
                preset = enumValue(a.optString("preset"), ImageFilterPreset.NONE),
                brightness = a.optDouble("brightness").toFloat(), contrast = a.optDouble("contrast", 1.0).toFloat(),
                saturation = a.optDouble("saturation", 1.0).toFloat(), exposure = a.optDouble("exposure").toFloat(),
                warmth = a.optDouble("warmth").toFloat(), tint = a.optDouble("tint").toFloat(),
                vignette = a.optDouble("vignette").toFloat(), blurRadius = a.optInt("blur"),
                sharpen = a.optDouble("sharpen").toFloat(), pixelateSize = a.optInt("pixelate"), grain = a.optDouble("grain").toFloat()
            ),
            strokes = points,
            watermark = WatermarkOptions(
                text = w.optString("text"), fontSizeRatio = w.optDouble("font", 0.045).toFloat(),
                opacity = w.optDouble("opacity", 0.72).toFloat(), rotationDegrees = w.optDouble("rotation").toFloat(),
                anchor = enumValue(w.optString("anchor"), WatermarkAnchor.BOTTOM_RIGHT),
                tiled = w.optBoolean("tiled"), darkInk = w.optBoolean("dark"), withPillBackdrop = w.optBoolean("pill", true)
            )
        )
    }

    private fun decodeSnapshots(array: JSONArray?): List<StudioEditSnapshot> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i -> runCatching { decodeSnapshot(array.getJSONObject(i)) }.getOrNull() }
    }

    private inline fun <reified T : Enum<T>> enumValue(value: String, fallback: T): T =
        runCatching { enumValueOf<T>(value) }.getOrDefault(fallback)
}
