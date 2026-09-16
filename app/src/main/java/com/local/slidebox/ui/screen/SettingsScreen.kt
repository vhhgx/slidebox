package com.local.slidebox.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.slidebox.util.PhotoReadAccess

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    photoReadAccess: PhotoReadAccess,
    onBack: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSyncSettings: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("更多") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") } }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("照片权限", style = MaterialTheme.typography.titleLarge)
            Text(
                when (photoReadAccess) {
                    PhotoReadAccess.FULL -> "已允许访问所有本地图片"
                    PhotoReadAccess.PARTIAL -> "当前只允许访问部分照片；完整整理和同步需要允许所有照片。"
                    PhotoReadAccess.NONE -> "需要照片访问权限才能整理本地图片。"
                }
            )
            Button(onClick = onRequestPermission) { Text("请求权限") }
            Button(onClick = onOpenSettings) { Text("打开系统设置") }
            Text("移动和删除照片会使用 Android 系统确认流程，不申请文件管理权限。")
            Text("同步", style = MaterialTheme.typography.titleLarge)
            Button(onClick = onOpenSyncSettings) { Text("同步设置") }
        }
    }
}
