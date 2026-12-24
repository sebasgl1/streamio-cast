package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Una fila que se desliza, con flechas a los lados (con el ratón no se puede arrastrar). */
@Composable
fun ScrollRow(spacing: Dp = 16.dp, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun move(direction: Int) {
        scope.launch {
            val width = state.layoutInfo.viewportEndOffset - state.layoutInfo.viewportStartOffset
            state.animateScrollBy(width * 0.8f * direction)
        }
    }
    Box(Modifier.fillMaxWidth()) {
        LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(spacing), content = content)
        if (state.canScrollBackward) {
            FilledTonalIconButton(onClick = { move(-1) }, modifier = Modifier.align(Alignment.CenterStart).padding(4.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Anteriores")
            }
        }
        if (state.canScrollForward) {
            FilledTonalIconButton(onClick = { move(1) }, modifier = Modifier.align(Alignment.CenterEnd).padding(4.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Siguientes")
            }
        }
    }
}
