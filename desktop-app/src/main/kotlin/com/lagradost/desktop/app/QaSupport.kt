package com.lagradost.desktop.app

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import com.lagradost.desktop.app.state.DesktopAppState

/**
 * Records normalized `[relCenterX, relCenterY, relW, relH]` bounds in `0f..1f` relative to the
 * window content root when `state.qaMode` is enabled; no-op otherwise.
 */
fun Modifier.qaTag(state: DesktopAppState, id: String): Modifier =
    if (!state.qaMode) this else this.then(QaTagElement(state, id))

private class QaTagElement(
    private val state: DesktopAppState,
    private val tagId: String,
) : ModifierNodeElement<QaTagNode>() {
    override fun create(): QaTagNode = QaTagNode(state, tagId)

    override fun update(node: QaTagNode) {
        node.updateBinding(state, tagId)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "qaTag"
        value = tagId
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QaTagElement) return false
        return state === other.state && tagId == other.tagId
    }

    override fun hashCode(): Int = 31 * System.identityHashCode(state) + tagId.hashCode()
}

private class QaTagNode(
    private var state: DesktopAppState,
    private var tagId: String,
) : Modifier.Node(), GlobalPositionAwareModifierNode {
    private var lastCoordinates: LayoutCoordinates? = null

    fun updateBinding(newState: DesktopAppState, newId: String) {
        if (newState !== state || newId != tagId) {
            clearIfOwned()
            state = newState
            tagId = newId
            lastCoordinates?.takeIf { it.isAttached }?.let(::recordBounds)
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        lastCoordinates = coordinates
        recordBounds(coordinates)
    }

    private fun recordBounds(coordinates: LayoutCoordinates) {
        if (!state.qaMode || !coordinates.isAttached) return
        val root = coordinates.findRootCoordinates()
        val rootW = root.size.width.toFloat()
        val rootH = root.size.height.toFloat()
        if (rootW <= 0f || rootH <= 0f) return
        val bounds = coordinates.boundsInRoot()
        if (bounds.width <= 0f || bounds.height <= 0f) {
            clearIfOwned()
            return
        }
        val cx = ((bounds.left + bounds.right) * 0.5f / rootW).coerceIn(0f, 1f)
        val cy = ((bounds.top + bounds.bottom) * 0.5f / rootH).coerceIn(0f, 1f)
        val rw = (bounds.width / rootW).coerceIn(0f, 1f)
        val rh = (bounds.height / rootH).coerceIn(0f, 1f)
        state.qaBoundOwners[tagId] = this
        state.qaBounds[tagId] = floatArrayOf(cx, cy, rw, rh)
    }

    override fun onDetach() {
        lastCoordinates = null
        clearIfOwned()
    }

    private fun clearIfOwned() {
        if (state.qaBoundOwners.remove(tagId, this)) {
            state.qaBounds.remove(tagId)
        }
    }
}
