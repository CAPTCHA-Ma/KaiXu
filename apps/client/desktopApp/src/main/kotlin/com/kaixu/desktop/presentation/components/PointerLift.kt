package com.kaixu.desktop.presentation.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp

// 只移动绘制内容和阴影。若直接移动 graphicsLayer，底边会离开鼠标并反复触发进入和退出。
internal fun Modifier.pointerLift(
    shape: Shape,
    shadowTint: Color,
    lift: Dp,
    restElevation: Dp,
    hoverElevation: Dp,
    pressScale: Float,
    restShadowAlpha: Float,
    hoverShadowAlpha: Float,
    hover: () -> Float,
    press: () -> Float,
): Modifier = drawWithContent {
    val p = press()
    val offset = -lift.toPx() * hover() * (1f - p * .65f)
    val factor = 1f - (1f - pressScale) * p
    withTransform({
        translate(top = offset)
        scale(factor, factor)
    }) {
        this@drawWithContent.drawContent()
    }
}.graphicsLayer {
    val h = hover()
    val settle = 1f - press() * .65f
    shadowElevation = restElevation.toPx() + (hoverElevation - restElevation).toPx() * h * settle
    this.shape = shape
    clip = false
    val a = restShadowAlpha + (hoverShadowAlpha - restShadowAlpha) * h
    ambientShadowColor = shadowTint.copy(alpha = a * .55f)
    spotShadowColor = shadowTint.copy(alpha = a)
}
