package com.kaixu.android.presentation.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.AndroidHairlineDivider
import com.kaixu.android.presentation.components.AndroidPanelCard
import com.kaixu.android.presentation.components.AndroidPillButton
import com.kaixu.android.presentation.components.AndroidPillTone
import com.kaixu.android.presentation.theme.AndroidKaiXuColors

/** View 仅接收返回事件；导航控制器留在 AndroidNavigation。 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AndroidKaiXuColors.CanvasBg)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AndroidPanelCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("设置与说明", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                AndroidPillButton("返回任务", onBack, tone = AndroidPillTone.SECONDARY, minHeight = 36.dp)
            }
        }
        AndroidPanelCard {
            Text("数据存储与账号空间", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
            AndroidHairlineDivider()
            Text(
                "已保存任务存放在本机数据库中，关闭应用后仍会保留；未保存草稿不会持久化。",
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                color = AndroidKaiXuColors.Ink,
            )
            Text(
                "返回任务页后，可以继续编辑刚才未保存的标题。",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = AndroidKaiXuColors.Muted,
            )
            Text(
                "在线工作区使用独立账号。登录后可修改云端任务和日程，返回本机不会退出账号。请在在线工作区点击“退出”结束会话。",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = AndroidKaiXuColors.Muted,
            )
        }
    }
}
