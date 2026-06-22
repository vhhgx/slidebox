package com.local.slidebox.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.viewmodel.AlbumUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumScreen(
    state: AlbumUiState,
    onRefresh: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenMore: () -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("相册") },
                actions = { IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, contentDescription = "刷新") } }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = false, onClick = onOpenHome, icon = { Icon(Icons.Default.Home, null) }, label = { Text("整理") })
                NavigationBarItem(selected = true, onClick = {}, icon = { Icon(Icons.Default.PhotoLibrary, null) }, label = { Text("相册") })
                NavigationBarItem(selected = false, onClick = onOpenMore, icon = { Icon(Icons.Default.MoreHoriz, null) }, label = { Text("更多") })
            }
        }
    ) { padding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(state.albums, key = { it.id }) { album ->
                    AlbumCard(album = album, onClick = { onOpenAlbum(album) })
                }
            }
        }
    }
}
