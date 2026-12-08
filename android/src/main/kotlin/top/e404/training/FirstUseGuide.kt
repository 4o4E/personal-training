package top.e404.training

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation

@Composable fun FirstUseGuide(viewModel: TrainingViewModel, permissionRevision: Int, onSkip: () -> Unit, onFinish: (Boolean) -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val connection = remember { viewModel.repository.vault.load() }
    var url by rememberSaveable { mutableStateOf(connection.url) }
    // 与设置页一致：token 仅留内存草稿，确认后交由系统保护的凭据存储管理。
    var token by remember { mutableStateOf(connection.token) }
    var saving by remember { mutableStateOf(false) }
    FormDialog("开始使用 · ${step + 1}/4", onSkip, dismissLabel = "跳过教程", dismissOnClickOutside = false, scrollKey = step) {
        when (step) {
            0 -> {
                Text("按照列表训练，完成一组后进入组间休息", style = MaterialTheme.typography.headlineSmall)
                InfoCard("开始训练") { Text("进入当日训练页面即可逐组记录。完成一组后按该组要求计时休息；实际训练和拉伸分别统计。") }
                InfoCard("运动记录") { Text("查看实际完成的组、原始 kg/lb 读数和训练反馈；计划组不会自动算作完成组。") }
                Text("在分化设置中选好每项训练的部位和动作。缺少的器械可以在选动作时标记，相关动作会排在最后。")
            }
            1 -> {
                Text("连接自己的后端", style = MaterialTheme.typography.headlineSmall)
                Text("后端保存并同步训练资料，也提供给助手使用的同一套开放接口。应用不注册账号，使用后端地址和唯一 token。")
                TextInput("后端地址", url, { url = it }, keyboardType = KeyboardType.Uri)
                OutlinedTextField(token, { token = it }, label = { Text("唯一 token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                Text("填写完整服务地址，例如 https://training.example.com:3443。token 使用部署后端时配置的同一份，输入后以掩码显示。")
                Text("可以稍后连接：离线也能选择方案、训练、计时和查看本机记录；以后从菜单中的设置连接并同步。")
                Button(enabled = !saving, onClick = {
                    saving = true
                    viewModel.action {
                        try { viewModel.repository.saveConnection(BackendConnection(url, token.trim())); step = 2 }
                        finally { saving = false }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("保存连接") }
                TextButton(onClick = { step = 2 }) { Text(if (connection.token.isBlank()) "稍后连接" else "保留现有连接并继续") }
            }
            2 -> {
                Text("选择初始分化动作", style = MaterialTheme.typography.headlineSmall)
                Text("首次配置推、拉、腿时，每项至少选择一个力量动作。下次练同一项时，完成组沿用实绩，未完成组沿用计划。")
            }
            3 -> {
                Text("训练计时通知", style = MaterialTheme.typography.headlineSmall)
                Text("倒计时开始后即可从同一条通知结束计时，到时原地更新并按设置提醒。")
                TimerPermissionSettings(permissionRevision)
                Button(onClick = { onFinish(true) }, modifier = Modifier.fillMaxWidth()) { Text("配置分化动作") }
                TextButton(onClick = { onFinish(false) }) { Text("完成教程，进入应用") }
            }
        }
        if (step != 1 && step < 3) Button(onClick = { step++ }, modifier = Modifier.fillMaxWidth()) { Text("继续") }
        if (step > 0) TextButton(onClick = { step-- }) { Text("返回上一步") }
    }
}
