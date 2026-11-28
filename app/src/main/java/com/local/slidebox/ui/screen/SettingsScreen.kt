package com.local.slidebox.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.slidebox.ui.component.LightSystemBarsEffect
import com.local.slidebox.ui.component.LinearColors
import com.local.slidebox.ui.component.LinearIconButton
import com.local.slidebox.ui.component.linearGridBackground
import com.local.slidebox.util.PhotoReadAccess

@Composable
fun SettingsScreen(
    photoReadAccess: PhotoReadAccess,
    onBack: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSyncSettings: () -> Unit
) {
    LightSystemBarsEffect()

    val (statusLabel, statusDesc, statusBg, statusColor) = when (photoReadAccess) {
        PhotoReadAccess.FULL -> Quadruple(
            "已授权",
            "已允许访问所有本地图片",
            LinearColors.SuccessBg,
            LinearColors.Success
        )
        PhotoReadAccess.PARTIAL -> Quadruple(
            "部分授权",
            "当前只允许访问部分照片；完整整理和同步需要允许所有照片",
            LinearColors.WarningBg,
            LinearColors.Warning
        )
        PhotoReadAccess.NONE -> Quadruple(
            "未授权",
            "需要照片访问权限才能整理本地图片",
            LinearColors.Danger.copy(alpha = 0.10f),
            LinearColors.Danger
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .linearGridBackground()
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LinearColors.HeaderBg)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LinearIconButton(
                            onClick = onBack,
                            contentColor = LinearColors.TextMain
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回",
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Text(
                            text = "更多",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.3).sp,
                            color = LinearColors.TextMain
                        )
                    }
                    HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp)
            ) {
                Text(
                    text = "系统权限",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp,
                    color = LinearColors.TextMuted,
                    modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
                )

                val cardShape = RoundedCornerShape(18.dp)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(
                            elevation = 6.dp,
                            shape = cardShape,
                            ambientColor = Color.Black.copy(alpha = 0.04f),
                            spotColor = Color.Black.copy(alpha = 0.05f)
                        ),
                    shape = cardShape,
                    color = LinearColors.CardBg,
                    border = BorderStroke(1.dp, LinearColors.CardBorder)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(11.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(LinearColors.BadgeBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Image,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = LinearColors.TextMain
                                    )
                                }
                                Column {
                                    Text(
                                        text = "照片权限",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = LinearColors.TextMain
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = statusDesc,
                                        fontSize = 12.sp,
                                        color = LinearColors.TextMuted,
                                        lineHeight = 17.sp
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(statusBg)
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(statusColor)
                                )
                                Text(
                                    text = statusLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = statusColor
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SettingsSecondaryButton(
                                label = "请求权限",
                                icon = Icons.Rounded.VerifiedUser,
                                onClick = onRequestPermission,
                                modifier = Modifier.weight(1f)
                            )
                            SettingsSecondaryButton(
                                label = "打开系统设置",
                                icon = Icons.Rounded.Settings,
                                onClick = onOpenSettings,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black.copy(alpha = 0.025f))
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "移动和删除照片会使用 Android 系统确认流程，不申请文件管理权限。",
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                                color = LinearColors.TextMuted
                            )
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))

                Text(
                    text = "远程同步",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp,
                    color = LinearColors.TextMuted,
                    modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(
                            elevation = 6.dp,
                            shape = cardShape,
                            ambientColor = Color.Black.copy(alpha = 0.04f),
                            spotColor = Color.Black.copy(alpha = 0.05f)
                        )
                        .clip(cardShape)
                        .clickable(onClick = onOpenSyncSettings),
                    shape = cardShape,
                    color = LinearColors.CardBg,
                    border = BorderStroke(1.dp, LinearColors.CardBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(LinearColors.AccentLight),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Sync,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = LinearColors.Accent
                                )
                            }
                            Column {
                                Text(
                                    text = "同步设置",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = LinearColors.TextMain
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "管理 SMB / FTP 账号、同步规则与回收站",
                                    fontSize = 12.sp,
                                    color = LinearColors.TextMuted
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = LinearColors.TextPlaceholder
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSecondaryButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        modifier = modifier
            .shadow(
                elevation = 3.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.03f),
                spotColor = Color.Black.copy(alpha = 0.04f)
            )
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = Color.White,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = LinearColors.TextMain
            )
            Spacer(Modifier.size(6.dp))
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = LinearColors.TextMain
            )
        }
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
