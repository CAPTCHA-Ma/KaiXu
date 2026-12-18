package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette


@Composable
internal fun ScheduleSwitch(
    label: String, checked: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit,
) {
    val palette = currentKaiXuPalette
    val offset by animateDpAsState(if (checked) 14.dp else 0.dp, label = "schedule-switch")
    Row(modifier
        .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .pointerHoverIcon(PointerIcon.Hand).padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = palette.muted, fontSize = 13.sp)
        Box(Modifier.size(34.dp, 20.dp).background(
            if (checked) palette.primary else palette.subtle.copy(alpha = .52f), CircleShape).padding(3.dp)) {
            Box(Modifier.offset(x = offset).size(14.dp).background(Color.White, CircleShape))
        }
    }
}
