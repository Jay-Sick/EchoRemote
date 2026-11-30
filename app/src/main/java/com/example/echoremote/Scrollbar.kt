package com.example.echoremote

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Draws an always-visible scroll bar on the right edge when the content can scroll.
 * Put it BEFORE .verticalScroll(state) in the modifier chain.
 */
fun Modifier.verticalScrollbar(state: ScrollState, thumb: Color, track: Color): Modifier =
    drawWithContent {
        drawContent()
        val max = state.maxValue
        if (max <= 0 || max == Int.MAX_VALUE) return@drawWithContent

        val width = 6.dp.toPx()
        val x = size.width - width
        val viewport = size.height
        val thumbHeight = (viewport * viewport / (viewport + max)).coerceAtLeast(32.dp.toPx())
        val thumbY = (viewport - thumbHeight) * state.value / max
        val radius = CornerRadius(width / 2)

        drawRoundRect(track, Offset(x, 0f), Size(width, viewport), radius)
        drawRoundRect(thumb, Offset(x, thumbY), Size(width, thumbHeight), radius)
    }
