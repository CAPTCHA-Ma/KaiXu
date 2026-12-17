package com.kaixu.android.presentation.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** View 仅接收返回事件；导航控制器留在 AndroidNavigation。 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("设置与说明", style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = onBack) { Text("返回任务") }
        Text("当前为学习示例", style = MaterialTheme.typography.titleMedium)
        Text("已保存任务存放在本机数据库中，关闭应用后仍会保留；未保存草稿不会持久化。")
        Text("返回任务页后，可以继续编辑刚才未保存的标题。")
        Text("在线工作区使用独立账号。登录后可修改云端任务和日程，返回本机不会退出账号。请在在线工作区点击“退出”结束会话。")
    }
}
