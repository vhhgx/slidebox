package com.local.slidebox.data.sync.remote

import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncProtocol

interface RemoteClientProvider {
    fun create(account: SyncAccount): RemoteFileClient
}

class RemoteClientFactory : RemoteClientProvider {
    override fun create(account: SyncAccount): RemoteFileClient = when (account.protocol) {
        SyncProtocol.SMB -> SmbRemoteFileClient(account)
        SyncProtocol.FTP -> FtpRemoteFileClient(account)
        SyncProtocol.WEBDAV -> WebDavRemoteFileClient(account)
    }
}
