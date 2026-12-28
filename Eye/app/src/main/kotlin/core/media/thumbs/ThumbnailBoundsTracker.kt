package com.amresalehin.emregallery.core.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.dp

/**
 * Tracks thumbnail bounds for shared-element viewer transitions.
 *
 * Registrations belong to individual composed modifiers and are removed when their lazy item
 * leaves composition. Multiple screens may show the same URI, so registrations use owner tokens
 * rather than retaining one coordinate reference per URI indefinitely.
 */
object ThumbnailBoundsTracker {
    private const val MAX_CACHED_BOUNDS = 256
    private val lock = Any()
    private val coordinatesMap = mutableMapOf<String, LinkedHashMap<Any, LayoutCoordinates>>()
    private val cachedBounds = object : LinkedHashMap<String, Rect>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Rect>?): Boolean {
            return size > MAX_CACHED_BOUNDS
        }
    }
    private var activeViewerOwner: Any? = null

    /** URI whose source thumbnail is hidden behind the fullscreen viewer. */
    var activeViewerUri by mutableStateOf<String?>(null)

    fun setActiveViewer(owner: Any, uri: String?) {
        synchronized(lock) {
            activeViewerOwner = if (uri != null) owner else null
        }
        activeViewerUri = uri
    }

    fun clearActiveViewer(owner: Any) {
        val shouldClear = synchronized(lock) {
            if (activeViewerOwner === owner) {
                activeViewerOwner = null
                true
            } else {
                false
            }
        }
        if (shouldClear) {
            activeViewerUri = null
        }
    }

    fun registerCoordinates(uri: String, owner: Any, coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        // Defer coordinates.boundsInRoot() to getBounds() on demand so scrolling never
        // walks the layout tree or allocates Rects for every entering thumbnail tile.
        synchronized(lock) {
            coordinatesMap.getOrPut(uri) { LinkedHashMap() }[owner] = coordinates
        }
    }

    fun unregisterCoordinates(uri: String, owner: Any) {
        val removedCoords = synchronized(lock) {
            val owners = coordinatesMap[uri] ?: return
            val coords = owners.remove(owner)
            if (owners.isEmpty()) {
                coordinatesMap.remove(uri)
                if (activeViewerUri != uri) {
                    cachedBounds.remove(uri)
                }
            }
            coords
        }
        // Only snapshot bounds on detach if this tile is the active viewer transition target.
        if (activeViewerUri == uri && removedCoords != null && removedCoords.isAttached) {
            val rootBounds = runCatching { removedCoords.boundsInRoot() }.getOrNull()
            if (rootBounds != null && rootBounds.width > 5f && rootBounds.height > 5f) {
                synchronized(lock) {
                    cachedBounds[uri] = rootBounds
                }
            }
        }
    }

    fun updateBounds(uri: String, bounds: Rect) {
        if (bounds.width > 5f && bounds.height > 5f) {
            synchronized(lock) {
                cachedBounds[uri] = bounds
            }
        }
    }

    fun getBounds(uri: String): Rect? {
        val snapshotCoords = synchronized(lock) {
            coordinatesMap[uri]?.values?.toList()
        }
        if (snapshotCoords != null) {
            for (index in snapshotCoords.indices.reversed()) {
                val coordinates = snapshotCoords[index]
                if (!coordinates.isAttached) continue
                val rootBounds = runCatching { coordinates.boundsInRoot() }.getOrNull()
                if (rootBounds != null && rootBounds.width > 5f && rootBounds.height > 5f) {
                    return rootBounds
                }
            }
        }
        return synchronized(lock) { cachedBounds[uri] }
    }

    /** Remove all registrations for a URI after explicit media deletion. */
    fun removeBounds(uri: String) {
        synchronized(lock) {
            coordinatesMap.remove(uri)
            cachedBounds.remove(uri)
        }
    }

    fun clear() {
        synchronized(lock) {
            coordinatesMap.clear()
            cachedBounds.clear()
            activeViewerOwner = null
        }
        activeViewerUri = null
    }
}

/**
 * The registration is tied to this particular composed thumbnail instance. Disposing one screen
 * cannot unregister a second screen that is displaying the same media URI.
 */
fun Modifier.trackThumbnailBounds(uri: String): Modifier =
    this then TrackThumbnailBoundsElement(uri)

private data class TrackThumbnailBoundsElement(val uri: String) :
    ModifierNodeElement<TrackThumbnailBoundsNode>() {
    override fun create(): TrackThumbnailBoundsNode = TrackThumbnailBoundsNode(uri)
    override fun update(node: TrackThumbnailBoundsNode) {
        node.updateUri(uri)
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "trackThumbnailBounds"
        properties["uri"] = uri
    }
}

private class TrackThumbnailBoundsNode(private var uri: String) :
    Modifier.Node(), LayoutAwareModifierNode {
    private val owner = Any()
    private var lastCoordinates: LayoutCoordinates? = null
    private var registeredUri: String? = null

    fun updateUri(newUri: String) {
        if (uri == newUri) return
        ThumbnailBoundsTracker.unregisterCoordinates(uri, owner)
        registeredUri = null
        uri = newUri
        val coords = lastCoordinates
        if (coords != null && coords.isAttached) {
            ThumbnailBoundsTracker.registerCoordinates(uri, owner, coords)
            registeredUri = uri
        }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        if (lastCoordinates === coordinates && registeredUri == uri) return
        lastCoordinates = coordinates
        if (coordinates.isAttached) {
            ThumbnailBoundsTracker.registerCoordinates(uri, owner, coordinates)
            registeredUri = uri
        }
    }

    override fun onDetach() {
        ThumbnailBoundsTracker.unregisterCoordinates(uri, owner)
        lastCoordinates = null
        registeredUri = null
    }
}

/**
 * Coordinated top bar entrance modifier with progress provider to avoid recomposing caller.
 */
fun Modifier.destinationTopBarEntrance(progressProvider: () -> Float): Modifier = this.graphicsLayer {
    val progress = progressProvider()
    if (progress > 0.001f) {
        translationY = -(size.height + 60.dp.toPx()) * progress
        alpha = (1f - progress * 1.15f).coerceIn(0f, 1f)
    }
}

fun Modifier.destinationTopBarEntrance(progress: Float): Modifier = this.graphicsLayer {
    if (progress > 0.001f) {
        translationY = -(size.height + 60.dp.toPx()) * progress
        alpha = (1f - progress * 1.15f).coerceIn(0f, 1f)
    }
}

/**
 * Coordinated bottom bar entrance modifier with progress provider.
 */
fun Modifier.destinationBottomBarEntrance(progressProvider: () -> Float): Modifier = this.graphicsLayer {
    val progress = progressProvider()
    if (progress > 0.001f) {
        translationY = (size.height + 60.dp.toPx()) * progress
        alpha = (1f - progress * 1.15f).coerceIn(0f, 1f)
    }
}

fun Modifier.destinationBottomBarEntrance(progress: Float): Modifier = this.graphicsLayer {
    if (progress > 0.001f) {
        translationY = (size.height + 60.dp.toPx()) * progress
        alpha = (1f - progress * 1.15f).coerceIn(0f, 1f)
    }
}
