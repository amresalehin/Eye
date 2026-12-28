package com.amresalehin.emre.files.disktree

import kotlin.math.max
import kotlin.math.min

/**
 * Bruls-Huizing-van Wijk Squarified Treemap layout algorithms (flat and nested).
 */
internal object DiskTreeTreemapLayout {

    fun computeSquarifiedTreemap(
        nodes: List<DiskTreeNode>,
        width: Float,
        height: Float,
        maxBlocks: Int = 64
    ): List<TreemapRect> {
        if (nodes.isEmpty() || width <= 1f || height <= 1f) return emptyList()
        val positive = nodes.filter { it.sizeBytes > 0L }.sortedByDescending { it.sizeBytes }
        if (positive.isEmpty()) return emptyList()

        val displayNodes: List<Pair<DiskTreeNode, Boolean>> = if (positive.size > maxBlocks) {
            val head = positive.take(maxBlocks - 1).map { it to false }
            val tail = positive.drop(maxBlocks - 1)
            val tailBytes = tail.sumOf { it.sizeBytes }
            val tailAlloc = tail.sumOf { it.allocatedBytes }
            val tailFiles = tail.sumOf { it.fileCount }
            val tailFolders = tail.sumOf { it.folderCount }
            val otherNode = DiskTreeNode(
                path = "${positive.first().parentPath}/__other__",
                parentPath = positive.first().parentPath,
                name = "Other (${tail.size} items)",
                isDirectory = false,
                extension = "",
                sizeBytes = tailBytes,
                allocatedBytes = tailAlloc,
                fileCount = tailFiles,
                folderCount = tailFolders,
                lastModifiedMillis = 0L
            )
            head + (otherNode to true)
        } else {
            positive.map { it to false }
        }

        val totalSize = displayNodes.sumOf { it.first.sizeBytes }.toDouble()
        if (totalSize <= 0.0) return emptyList()

        val totalArea = width.toDouble() * height.toDouble()
        val items = displayNodes.map { (node, isOther) ->
            Triple(node, isOther, (node.sizeBytes.toDouble() / totalSize) * totalArea)
        }

        val result = ArrayList<TreemapRect>(items.size)
        var x = 0.0
        var y = 0.0
        var remW = width.toDouble()
        var remH = height.toDouble()
        var idx = 0

        fun worstAspect(rowAreas: List<Double>, shortSide: Double): Double {
            if (rowAreas.isEmpty() || shortSide <= 0.0) return Double.MAX_VALUE
            val sum = rowAreas.sum()
            if (sum <= 0.0) return Double.MAX_VALUE
            var worst = 0.0
            val sideSq = shortSide * shortSide
            val sumSq = sum * sum
            for (area in rowAreas) {
                if (area <= 0.0) continue
                val ratio1 = (sideSq * area) / sumSq
                val ratio2 = sumSq / (sideSq * area)
                worst = max(worst, max(ratio1, ratio2))
            }
            return worst
        }

        while (idx < items.size && remW > 0.5 && remH > 0.5) {
            val shortSide = min(remW, remH)
            val row = ArrayList<Triple<DiskTreeNode, Boolean, Double>>()
            val rowAreas = ArrayList<Double>()

            row.add(items[idx])
            rowAreas.add(items[idx].third)
            var currentWorst = worstAspect(rowAreas, shortSide)
            idx++

            while (idx < items.size) {
                val candidate = items[idx]
                rowAreas.add(candidate.third)
                val newWorst = worstAspect(rowAreas, shortSide)
                if (newWorst <= currentWorst) {
                    row.add(candidate)
                    currentWorst = newWorst
                    idx++
                } else {
                    rowAreas.removeAt(rowAreas.lastIndex)
                    break
                }
            }

            val rowSum = rowAreas.sum()
            if (remW >= remH) {
                val stripWidth = if (remH > 0.0) rowSum / remH else 0.0
                var curY = y
                for ((node, isOther, area) in row) {
                    val rectH = if (stripWidth > 0.0) area / stripWidth else 0.0
                    result.add(
                        TreemapRect(
                            node = node,
                            left = x.toFloat(),
                            top = curY.toFloat(),
                            right = (x + stripWidth).toFloat(),
                            bottom = (curY + rectH).toFloat(),
                            isGroupedOther = isOther
                        )
                    )
                    curY += rectH
                }
                x += stripWidth
                remW = (remW - stripWidth).coerceAtLeast(0.0)
            } else {
                val stripHeight = if (remW > 0.0) rowSum / remW else 0.0
                var curX = x
                for ((node, isOther, area) in row) {
                    val rectW = if (stripHeight > 0.0) area / stripHeight else 0.0
                    result.add(
                        TreemapRect(
                            node = node,
                            left = curX.toFloat(),
                            top = y.toFloat(),
                            right = (curX + rectW).toFloat(),
                            bottom = (y + stripHeight).toFloat(),
                            isGroupedOther = isOther
                        )
                    )
                    curX += rectW
                }
                y += stripHeight
                remH = (remH - stripHeight).coerceAtLeast(0.0)
            }
        }

        return result
    }

    fun computeNestedSquarifiedTreemap(
        nodes: List<DiskTreeNode>,
        width: Float,
        height: Float,
        maxDepth: Int = 3,
        headerHeightPx: Float = 24f,
        maxBlocksPerLevel: Int = 36,
        minSubdivideWidthPx: Float = 64f,
        minSubdivideHeightPx: Float = 52f,
        syntheticPaths: Set<String> = emptySet()
    ): List<TreemapRect> {
        if (nodes.isEmpty() || width <= 1f || height <= 1f) return emptyList()
        val out = ArrayList<TreemapRect>(96)

        fun recurse(
            levelNodes: List<DiskTreeNode>,
            originX: Float,
            originY: Float,
            w: Float,
            h: Float,
            depth: Int
        ) {
            if (levelNodes.isEmpty() || w <= 2f || h <= 2f) return
            val levelMax = when (depth) {
                0 -> maxBlocksPerLevel
                1 -> 20
                else -> 12
            }
            val localRects = computeSquarifiedTreemap(levelNodes, w, h, maxBlocks = levelMax)
            for (r in localRects) {
                val absLeft = originX + r.left
                val absTop = originY + r.top
                val absRight = originX + r.right
                val absBottom = originY + r.bottom
                val isSynthetic = r.node.path in syntheticPaths
                val canSubdivide = !r.isGroupedOther &&
                    !isSynthetic &&
                    r.node.isDirectory &&
                    r.node.children.isNotEmpty() &&
                    depth + 1 < maxDepth &&
                    r.width >= minSubdivideWidthPx &&
                    r.height >= minSubdivideHeightPx

                out.add(
                    TreemapRect(
                        node = r.node,
                        left = absLeft,
                        top = absTop,
                        right = absRight,
                        bottom = absBottom,
                        isGroupedOther = r.isGroupedOther,
                        depth = depth,
                        isSyntheticVolumeSlice = isSynthetic,
                        hasNestedChildren = canSubdivide
                    )
                )

                if (canSubdivide) {
                    val pad = 3f
                    val innerLeft = absLeft + pad
                    val innerTop = absTop + headerHeightPx
                    val innerW = (absRight - absLeft) - pad * 2f
                    val innerH = (absBottom - absTop) - headerHeightPx - pad
                    if (innerW >= 18f && innerH >= 16f) {
                        recurse(
                            levelNodes = r.node.children,
                            originX = innerLeft,
                            originY = innerTop,
                            w = innerW,
                            h = innerH,
                            depth = depth + 1
                        )
                    }
                }
            }
        }

        recurse(nodes, 0f, 0f, width, height, 0)
        return out
    }
}
