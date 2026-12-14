package com.amresalehin.emregallery.face

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

enum class CorrectionActionType(val wireValue: String) {
    MERGE_PEOPLE("MERGE_PEOPLE"),
    RENAME_PERSON("RENAME_PERSON"),
    ASSIGN_FACES("ASSIGN_FACES"),
    SPLIT_FACES("SPLIT_FACES"),
    DISMISS_FACES("DISMISS_FACES"),
    UPDATE_PRIVACY("UPDATE_PRIVACY"),
    UPDATE_FACE_BOX("UPDATE_FACE_BOX");

    companion object {
        fun fromWire(value: String?): CorrectionActionType =
            entries.firstOrNull { it.wireValue == value } ?: RENAME_PERSON
    }
}

data class CorrectionHistoryEntry(
    val id: String,
    val engineId: String,
    val actionType: CorrectionActionType,
    val summary: String,
    val status: String = STATUS_APPLIED,
    val createdAt: Long = System.currentTimeMillis(),
    val revertedAt: Long? = null
) {
    val isApplied: Boolean get() = status == STATUS_APPLIED
    val isReverted: Boolean get() = status == STATUS_REVERTED

    companion object {
        const val STATUS_APPLIED = "applied"
        const val STATUS_REVERTED = "reverted"
    }
}

data class RenameUndoPayload(
    val personId: String,
    val previousName: String,
    val newName: String
)

data class AssignFacesUndoPayload(
    val targetPersonId: String,
    val engineId: String,
    val previousFaces: List<StoredFace>
)

data class SplitFacesUndoPayload(
    val createdPersonId: String,
    val engineId: String,
    val previousFaces: List<StoredFace>
)

data class DismissFacesUndoPayload(
    val engineId: String,
    val dismissedFaces: List<StoredFace>
)

data class PrivacyUndoPayload(
    val personId: String,
    val prevAllowRecognition: Boolean,
    val prevAllowMemories: Boolean,
    val prevAllowSearch: Boolean,
    val newAllowRecognition: Boolean,
    val newAllowMemories: Boolean,
    val newAllowSearch: Boolean
)

data class FaceBoxUndoPayload(
    val mediaUri: String,
    val faceIndex: Int,
    val engineId: String,
    val prevLeft: Float,
    val prevTop: Float,
    val prevRight: Float,
    val prevBottom: Float
)

/**
 * Lossless JSON codec for persisting and recovering face correction snapshots across app restarts.
 */
object CorrectionHistoryCodec {

    fun encodeMergeSnapshot(snapshot: MergeUndoSnapshot): String {
        val root = JSONObject()
        root.put("targetPersonId", snapshot.targetPersonId)
        root.put("engineId", snapshot.engineId)
        root.put("previousTargetName", snapshot.previousTargetName)
        root.put("removedPeople", JSONArray().apply {
            snapshot.removedPeople.forEach { put(encodePerson(it)) }
        })
        root.put("movedFaces", JSONArray().apply {
            snapshot.movedFaces.forEach { put(encodeFace(it, includeEmbedding = false)) }
        })
        return root.toString()
    }

    fun decodeMergeSnapshot(json: String): MergeUndoSnapshot {
        val root = JSONObject(json)
        val removedArr = root.optJSONArray("removedPeople") ?: JSONArray()
        val removed = buildList {
            for (i in 0 until removedArr.length()) {
                add(decodePerson(removedArr.getJSONObject(i)))
            }
        }
        val movedArr = root.optJSONArray("movedFaces") ?: JSONArray()
        val moved = buildList {
            for (i in 0 until movedArr.length()) {
                add(decodeFace(movedArr.getJSONObject(i)))
            }
        }
        return MergeUndoSnapshot(
            targetPersonId = root.getString("targetPersonId"),
            engineId = root.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
            removedPeople = removed,
            movedFaces = moved,
            previousTargetName = root.optString("previousTargetName", "")
        )
    }

    fun encodeRenamePayload(payload: RenameUndoPayload): String = JSONObject().apply {
        put("personId", payload.personId)
        put("previousName", payload.previousName)
        put("newName", payload.newName)
    }.toString()

    fun decodeRenamePayload(json: String): RenameUndoPayload {
        val obj = JSONObject(json)
        return RenameUndoPayload(
            personId = obj.getString("personId"),
            previousName = obj.optString("previousName", ""),
            newName = obj.optString("newName", "")
        )
    }

    fun encodeAssignFacesPayload(payload: AssignFacesUndoPayload): String = JSONObject().apply {
        put("targetPersonId", payload.targetPersonId)
        put("engineId", payload.engineId)
        put("previousFaces", JSONArray().apply {
            payload.previousFaces.forEach { put(encodeFace(it, includeEmbedding = false)) }
        })
    }.toString()

    fun decodeAssignFacesPayload(json: String): AssignFacesUndoPayload {
        val obj = JSONObject(json)
        val arr = obj.optJSONArray("previousFaces") ?: JSONArray()
        val faces = buildList {
            for (i in 0 until arr.length()) add(decodeFace(arr.getJSONObject(i)))
        }
        return AssignFacesUndoPayload(
            targetPersonId = obj.getString("targetPersonId"),
            engineId = obj.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
            previousFaces = faces
        )
    }

    fun encodeSplitFacesPayload(payload: SplitFacesUndoPayload): String = JSONObject().apply {
        put("createdPersonId", payload.createdPersonId)
        put("engineId", payload.engineId)
        put("previousFaces", JSONArray().apply {
            payload.previousFaces.forEach { put(encodeFace(it, includeEmbedding = false)) }
        })
    }.toString()

    fun decodeSplitFacesPayload(json: String): SplitFacesUndoPayload {
        val obj = JSONObject(json)
        val arr = obj.optJSONArray("previousFaces") ?: JSONArray()
        val faces = buildList {
            for (i in 0 until arr.length()) add(decodeFace(arr.getJSONObject(i)))
        }
        return SplitFacesUndoPayload(
            createdPersonId = obj.getString("createdPersonId"),
            engineId = obj.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
            previousFaces = faces
        )
    }

    fun encodeDismissFacesPayload(payload: DismissFacesUndoPayload): String = JSONObject().apply {
        put("engineId", payload.engineId)
        put("dismissedFaces", JSONArray().apply {
            payload.dismissedFaces.forEach { put(encodeFace(it)) }
        })
    }.toString()

    fun decodeDismissFacesPayload(json: String): DismissFacesUndoPayload {
        val obj = JSONObject(json)
        val arr = obj.optJSONArray("dismissedFaces") ?: JSONArray()
        val faces = buildList {
            for (i in 0 until arr.length()) add(decodeFace(arr.getJSONObject(i)))
        }
        return DismissFacesUndoPayload(
            engineId = obj.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
            dismissedFaces = faces
        )
    }

    fun encodePrivacyPayload(payload: PrivacyUndoPayload): String = JSONObject().apply {
        put("personId", payload.personId)
        put("prevAllowRecognition", payload.prevAllowRecognition)
        put("prevAllowMemories", payload.prevAllowMemories)
        put("prevAllowSearch", payload.prevAllowSearch)
        put("newAllowRecognition", payload.newAllowRecognition)
        put("newAllowMemories", payload.newAllowMemories)
        put("newAllowSearch", payload.newAllowSearch)
    }.toString()

    fun decodePrivacyPayload(json: String): PrivacyUndoPayload {
        val obj = JSONObject(json)
        return PrivacyUndoPayload(
            personId = obj.getString("personId"),
            prevAllowRecognition = obj.optBoolean("prevAllowRecognition", true),
            prevAllowMemories = obj.optBoolean("prevAllowMemories", true),
            prevAllowSearch = obj.optBoolean("prevAllowSearch", true),
            newAllowRecognition = obj.optBoolean("newAllowRecognition", true),
            newAllowMemories = obj.optBoolean("newAllowMemories", true),
            newAllowSearch = obj.optBoolean("newAllowSearch", true)
        )
    }

    fun encodeFaceBoxPayload(payload: FaceBoxUndoPayload): String = JSONObject().apply {
        put("mediaUri", payload.mediaUri)
        put("faceIndex", payload.faceIndex)
        put("engineId", payload.engineId)
        put("prevLeft", payload.prevLeft.toDouble())
        put("prevTop", payload.prevTop.toDouble())
        put("prevRight", payload.prevRight.toDouble())
        put("prevBottom", payload.prevBottom.toDouble())
    }.toString()

    fun decodeFaceBoxPayload(json: String): FaceBoxUndoPayload {
        val obj = JSONObject(json)
        return FaceBoxUndoPayload(
            mediaUri = obj.getString("mediaUri"),
            faceIndex = obj.getInt("faceIndex"),
            engineId = obj.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
            prevLeft = obj.optDouble("prevLeft", 0.0).toFloat(),
            prevTop = obj.optDouble("prevTop", 0.0).toFloat(),
            prevRight = obj.optDouble("prevRight", 0.0).toFloat(),
            prevBottom = obj.optDouble("prevBottom", 0.0).toFloat()
        )
    }

    private fun encodePerson(p: RestorablePersonRecord): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("coverFaceId", p.coverFaceId ?: JSONObject.NULL)
        put("coverMediaUri", p.coverMediaUri ?: JSONObject.NULL)
        put("isHidden", p.isHidden)
        put("isPinned", p.isPinned)
        put("isMe", p.isMe)
        put("isPet", p.isPet)
        put("entityType", p.entityType)
        put("petSpecies", p.petSpecies)
        put("isAutoDetectedPet", p.isAutoDetectedPet)
        put("petConfidence", p.petConfidence.toDouble())
        put("showLess", p.showLess)
        put("allowRecognition", p.allowRecognition)
        put("allowMemories", p.allowMemories)
        put("allowSearch", p.allowSearch)
        put("relationship", p.relationship)
        put("aliases", p.aliases)
        put("birthday", p.birthday)
        put("engineId", p.engineId)
        put("createdAt", p.createdAt)
    }

    private fun decodePerson(obj: JSONObject): RestorablePersonRecord = RestorablePersonRecord(
        id = obj.getString("id"),
        name = obj.optString("name", ""),
        coverFaceId = obj.optString("coverFaceId").takeIf { it.isNotEmpty() && !obj.isNull("coverFaceId") },
        coverMediaUri = obj.optString("coverMediaUri").takeIf { it.isNotEmpty() && !obj.isNull("coverMediaUri") },
        isHidden = obj.optBoolean("isHidden", false),
        isPinned = obj.optBoolean("isPinned", false),
        isMe = obj.optBoolean("isMe", false),
        isPet = obj.optBoolean("isPet", false),
        entityType = obj.optString("entityType", "human"),
        petSpecies = obj.optString("petSpecies", ""),
        isAutoDetectedPet = obj.optBoolean("isAutoDetectedPet", false),
        petConfidence = obj.optDouble("petConfidence", 0.0).toFloat(),
        showLess = obj.optBoolean("showLess", false),
        allowRecognition = obj.optBoolean("allowRecognition", true),
        allowMemories = obj.optBoolean("allowMemories", true),
        allowSearch = obj.optBoolean("allowSearch", true),
        relationship = obj.optString("relationship", ""),
        aliases = obj.optString("aliases", ""),
        birthday = obj.optString("birthday", ""),
        engineId = obj.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
        createdAt = obj.optLong("createdAt", System.currentTimeMillis())
    )

    private fun encodeFace(f: StoredFace, includeEmbedding: Boolean = true): JSONObject = JSONObject().apply {
        put("mediaUri", f.mediaUri)
        put("faceIndex", f.faceIndex)
        put("clusterId", f.clusterId)
        put("personId", f.personId ?: JSONObject.NULL)
        if (includeEmbedding && f.embedding.isNotEmpty()) {
            put("embeddingB64", Base64.getEncoder().encodeToString(FaceClusterStore.floatsToBytes(f.embedding)))
        }
        put("boxLeft", f.boxLeft.toDouble())
        put("boxTop", f.boxTop.toDouble())
        put("boxRight", f.boxRight.toDouble())
        put("boxBottom", f.boxBottom.toDouble())
        put("confidence", f.confidence.toDouble())
        put("quality", f.quality.toDouble())
        put("engineId", f.engineId)
        put("modelVersion", f.modelVersion)
    }

    private fun decodeFace(obj: JSONObject): StoredFace {
        val b64 = obj.optString("embeddingB64", "")
        val emb = if (b64.isNotEmpty()) {
            FaceClusterStore.bytesToFloats(Base64.getDecoder().decode(b64))
        } else {
            FloatArray(0)
        }
        return StoredFace(
            mediaUri = obj.getString("mediaUri"),
            faceIndex = obj.getInt("faceIndex"),
            clusterId = obj.optString("clusterId", ""),
            embedding = emb,
            personId = obj.optString("personId").takeIf { it.isNotEmpty() && !obj.isNull("personId") },
            boxLeft = obj.optDouble("boxLeft", 0.0).toFloat(),
            boxTop = obj.optDouble("boxTop", 0.0).toFloat(),
            boxRight = obj.optDouble("boxRight", 0.0).toFloat(),
            boxBottom = obj.optDouble("boxBottom", 0.0).toFloat(),
            confidence = obj.optDouble("confidence", 1.0).toFloat(),
            quality = obj.optDouble("quality", 1.0).toFloat(),
            engineId = obj.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
            modelVersion = obj.optString("modelVersion", BuffaloLFaceEngine.MODEL_VERSION)
        )
    }
}
