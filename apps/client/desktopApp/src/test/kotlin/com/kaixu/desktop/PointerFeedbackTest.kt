package com.kaixu.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.ui.scheduling.calendarLift
import com.kaixu.desktop.presentation.ui.scheduling.rememberCalendarPointerFx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PointerFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun hoverKeepsBottomEdgeClickable() {
        var hovered = false
        var clicks = 0
        compose.setContent {
            val fx = rememberCalendarPointerFx()
            SideEffect { hovered = fx.isHovered }
            Box(
                Modifier.size(80.dp, 32.dp)
                    .calendarLift(fx, RectangleShape, Color.Black)
                    .testTag("button")
                    .clickable(fx.interaction, indication = null) { clicks++ },
            )
        }
        val button = compose.onNodeWithTag("button")
        val bounds = button.fetchSemanticsNode().boundsInRoot
        button.performMouseInput { moveTo(bottomCenter) }
        compose.waitForIdle()
        assertTrue(hovered)
        assertEquals(bounds, button.fetchSemanticsNode().boundsInRoot)
        button.performMouseInput { click(bottomCenter) }
        compose.runOnIdle { assertEquals(1, clicks) }
    }
}
