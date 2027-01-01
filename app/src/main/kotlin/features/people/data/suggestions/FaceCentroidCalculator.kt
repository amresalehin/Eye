package com.amresalehin.emre.people.data.suggestions

import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.people.data.FaceClusterStore
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt

internal data class PersonPrototypes(
    val centroid: FloatArray,
    val prototypes: List<FloatArray>
)

/**
 * Computes L2-normalized per-person centroids and diverse multi-prototype vectors from
 * precomputed `cluster_summary` rows, backfilling any missing people via chunked,
 * quality-weighted queries over `faces` (Ente-style frontal/sharpness weighting)
 * without full-table scans or schema migrations.
 */
internal class FaceCentroidCalculator(
    private val readableDb: () -> SQLiteDatabase
) {
    fun computePersonCentroids(
        engineId: String,
        targetPersonIds: Set<String>
    ): Map<String, FloatArray> {
        val protos = computePersonPrototypes(engineId, targetPersonIds, maxPrototypesPerPerson = 1)
        val out = HashMap<String, FloatArray>(protos.size * 2)
        for ((pid, p) in protos) {
            out[pid] = p.centroid
        }
        return out
    }

    fun computePersonPrototypes(
        engineId: String,
        targetPersonIds: Set<String>,
        maxPrototypesPerPerson: Int = DEFAULT_MAX_PROTOTYPES
    ): Map<String, PersonPrototypes> {
        if (targetPersonIds.isEmpty()) return emptyMap()
        val sums = HashMap<String, FloatArray>(targetPersonIds.size * 2)
        val clusterVectorsByPerson = if (maxPrototypesPerPerson > 1) {
            HashMap<String, ArrayList<Pair<Int, FloatArray>>>(targetPersonIds.size * 2)
        } else {
            null
        }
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
                val normVec = FaceClusterStore.normalize(vec)
                val acc = sums[pid]
                if (acc == null) {
                    sums[pid] = FloatArray(normVec.size) { i -> normVec[i] * weight }
                } else if (acc.size == normVec.size) {
                    for (i in acc.indices) acc[i] += normVec[i] * weight
                }
                if (clusterVectorsByPerson != null) {
                    clusterVectorsByPerson.getOrPut(pid) { ArrayList() }.add(weight to normVec)
                }
            }
        }

        val missingIds = targetPersonIds.filter { it !in sums }
        if (missingIds.isNotEmpty()) {
            val db = readableDb()
            for (chunk in missingIds.chunked(SQL_CHUNK_SIZE)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val faceSql = """
                    SELECT cp.person_id, f.embedding, f.score, f.blur, f.is_sideways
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
                        val score = c.getFloat(2)
                        val blur = c.getDouble(3)
                        val isSideways = c.getInt(4) != 0
                        val qWeight = computeFaceQualityWeight(score, blur, isSideways)
                        val normVec = FaceClusterStore.normalize(rawVec)
                        val acc = sums[pid]
                        if (acc == null) {
                            sums[pid] = FloatArray(normVec.size) { i -> normVec[i] * qWeight }
                        } else if (acc.size == normVec.size) {
                            for (i in acc.indices) acc[i] += normVec[i] * qWeight
                        }
                    }
                }
            }
        }

        val result = HashMap<String, PersonPrototypes>(sums.size * 2)
        for ((pid, vec) in sums) {
            var sumSq = 0.0
            for (k in vec.indices) {
                val x = vec[k].toDouble()
                sumSq += x * x
            }
            val norm = sqrt(sumSq).toFloat()
            if (norm <= 1e-6f) continue
            for (k in vec.indices) vec[k] /= norm

            val protos = if (clusterVectorsByPerson == null || maxPrototypesPerPerson <= 1) {
                listOf(vec)
            } else {
                selectDiversePrototypes(
                    centroid = vec,
                    candidates = clusterVectorsByPerson[pid].orEmpty(),
                    maxCount = maxPrototypesPerPerson
                )
            }
            result[pid] = PersonPrototypes(centroid = vec, prototypes = protos)
        }
        return result
    }

    /**
     * Selects up to [maxCount] diverse normalized cluster vectors via greedy farthest-point
     * sampling starting from the global centroid, applying a mild density bonus so stronger
     * multi-face pose/lighting clusters rank ahead of isolated outlier clusters.
     */
    private fun selectDiversePrototypes(
        centroid: FloatArray,
        candidates: List<Pair<Int, FloatArray>>,
        maxCount: Int
    ): List<FloatArray> {
        if (candidates.size <= 1 || maxCount <= 1) return listOf(centroid)
        val dim = centroid.size
        val selected = ArrayList<FloatArray>(maxCount)
        selected.add(centroid)

        // Prefer stronger clusters first when distances are comparable
        val sorted = candidates
            .filter { it.second.size == dim }
            .sortedByDescending { it.first }
        if (sorted.isEmpty()) return selected

        while (selected.size < maxCount) {
            var bestVec: FloatArray? = null
            var bestScore = MIN_PROTOTYPE_SEPARATION
            for ((weight, cand) in sorted) {
                var minDistToSelected = Float.POSITIVE_INFINITY
                for (s in selected) {
                    val d = 1f - fastDot(s, cand)
                    if (d < minDistToSelected) minDistToSelected = d
                }
                if (minDistToSelected <= MIN_PROTOTYPE_SEPARATION) continue
                // Mild density boost capped at 1.15x so strong multi-face clusters beat 1-face outliers.
                val sizeBoost = min(1.15f, 1f + 0.03f * ln(1.0 + weight.coerceAtLeast(1)).toFloat())
                val score = minDistToSelected * sizeBoost
                if (score > bestScore) {
                    bestScore = score
                    bestVec = cand
                }
            }
            if (bestVec == null) break
            selected.add(bestVec)
        }
        return selected
    }

    companion object {
        const val SQL_CHUNK_SIZE = 100
        const val DEFAULT_MAX_PROTOTYPES = 4
        private const val MIN_PROTOTYPE_SEPARATION = 0.16f

        /**
         * Quality weight for raw face embeddings (Ente-style): favors frontal (`!isSideways`),
         * high detection `score`, and sharp `blur` (Laplacian variance).
         */
        fun computeFaceQualityWeight(score: Float, blur: Double, isSideways: Boolean): Float {
            val safeScore = if (score.isFinite()) score.coerceIn(0.20f, 1.0f) else 0.70f
            val orientationFactor = if (isSideways) 0.45f else 1.0f
            val sharpnessFactor = when {
                !blur.isFinite() || blur <= 0.0 -> 0.50f
                blur >= 150.0 -> 1.0f
                blur >= 60.0 -> 0.75f
                else -> 0.45f
            }
            return (safeScore * orientationFactor * sharpnessFactor).coerceIn(0.08f, 1.0f)
        }

        fun fastDot(a: FloatArray, b: FloatArray): Float {
            val dim = a.size
            if (b.size != dim) return -1f
            var dot = 0f
            var k = 0
            val limit4 = dim - 3
            while (k < limit4) {
                dot += a[k] * b[k] +
                    a[k + 1] * b[k + 1] +
                    a[k + 2] * b[k + 2] +
                    a[k + 3] * b[k + 3]
                k += 4
            }
            while (k < dim) {
                dot += a[k] * b[k]
                k++
            }
            return dot
        }
    }
}
