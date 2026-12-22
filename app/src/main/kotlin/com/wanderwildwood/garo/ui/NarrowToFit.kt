package com.wanderwildwood.garo.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints

/**
 * For a one-line text that must not be cut: when it is wider than its room, which happens with a
 * wide phone font, its letters are drawn narrower so all of it shows. One that fits is untouched.
 * The text itself needs maxLines = 1 and softWrap = false. [from]: 0 keeps the start in place, 0.5 the middle.
 */
internal fun Modifier.narrowToFit(from: Float = 0.5f): Modifier = layout { measurable, constraints ->
    val text = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
    val width = text.width.coerceIn(constraints.minWidth, constraints.maxWidth)
    layout(width, text.height) {
        text.placeWithLayer(((width - text.width) * from).toInt(), 0) {
            scaleX = if (text.width > width) width.toFloat() / text.width else 1f
            transformOrigin = TransformOrigin(from, 0.5f)
        }
    }
}
