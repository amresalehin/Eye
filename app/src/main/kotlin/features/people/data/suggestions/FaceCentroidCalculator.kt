package com.amresalehin.emre.people.data.suggestions

import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.people.data.FaceClusterStore

/**
 * Computes L2-normalized per-person centroids from precomputed `cluster_summary` rows,
 * backfilling any missing people via chunked queries over `faces` without full-table scans.
 */
internal class FaceCentroidCalculator(
    private val readableDb: () -> SQLiteDatabase
) {
    fun computePersonCentroids(
        engineId: String,
        targetPersonIds: Set<String>
    ): Map<String, FloatArray> {
        if (targetPersonIds.isEmpty()) return emptyMap()
        val sums = HashMap<String, FloatArray>(targetPersonIds.size * 2)
        val summarySql = """
            SELECT cp.person_id, cs.avg, cs.count
            FROM cluster_person cp
            JOIN cluster_summary cs ON cp.cluster_id = cs.cluster_id
            WHERE cp.engine_id = ? AND cs.engine_id = ?
        """.trimIndent()
        readableDb().rawQuery(summarySql, arrayOf(engineId, engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0) ?: continue
                if (pid !in targetPersonIds) continue
                val vec = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(1)) }.getOrNull() ?: continue
                val weight = c.getInt(2).coerceAtLeast(1)
                if (vec.isEmpty()) continue
                val acc = sums[pid]
                if (acc == null) {
                    sums[pid] = FloatArray(vec.size) { i -> vec[i] * weight }
                } else if (acc.size == vec.size) {
                    for (i in acc.indices) acc[i] += vec[i] * weight
                }
            }
        }

        val missingIds = targetPersonIds.filter { it !in sums }
        if (missingIds.isNotEmpty()) {
            val db = readableDb()
            for (chunk in missingIds.chunked(SQL_CHUNK_SIZE)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val faceSql = """
                    SELECT cp.person_id, f.embedding
                    FROM cluster_person cp
                    JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id AND fc.engine_id = cp.engine_id
                    JOIN faces f ON fc.face_id = f.face_id AND f.engine_id = cp.engine_id
                    WHERE cp.engine_id = ? AND cp.person_id IN ($placeholders)
                """.trimIndent()
                val args = Array(chunk.size + 1) { idx -> if (idx == 0) engineId else chunk[idx - 1] }
                db.rawQuery(faceSql, args).use { c ->
                    while (c.moveToNext()) {
                        val pid = c.getString(0) ?: continue
                        val rawVec = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(1)) }.getOrNull() ?: continue
                        if (rawVec.isEmpty()) continue
                        val normVec = FaceClusterStore.normalize(rawVec)
                        val acc = sums[pid]
                        if (acc == null) {
                            sums[pid] = normVec.copyOf()
                        } else if (acc.size == normVec.size) {
                            for (i in acc.indices) acc[i] += normVec[i]
                        }
                    }
                }
            }
        }

        val normalized = HashMap<String, FloatArray>(sums.size * 2)
        for ((pid, vec) in sums) {
            var sumSq = 0.0
            for (k in vec.indices) {
                val x = vec[k].toDouble()
                sumSq += x * x
            }
            val norm = kotlin.math.sqrt(sumSq).toFloat()
            if (norm > 1e-6f) {
                for (k in vec.indices) vec[k] /= norm
                normalized[pid] = vec
            }
        }
        return normalized
    }

    companion object {
        const val SQL_CHUNK_SIZE = 100
    }
}
