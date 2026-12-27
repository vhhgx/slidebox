package com.local.slidebox.data.sync

import java.io.FilterInputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveTransfer(
    val items: List<SyncOperation>,
    val totalBytes: Long,
    val activeBytes: Map<String, Long> = emptyMap(),
    val finished: Map<String, SyncOperationStatus> = emptyMap(),
    val finishedBytes: Long = 0,
    val bytesPerSecond: Long = 0,
    val paused: Boolean = false,
    val current: SyncOperation? = items.firstOrNull()
) {
    val completedBytes get() = finishedBytes + activeBytes.values.sum()
    val percent get() = if (totalBytes > 0L) (completedBytes * 100.0 / totalBytes).toInt().coerceIn(0, 100)
        else finished.size * 100 / items.size.coerceAtLeast(1)
}

internal val SyncOperation.transfer: Boolean get() =
    matchingRemoteHash == null && (type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE || type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)

/** Counts bytes on the file streams. The UI never advances a timer to simulate progress. */
internal class TransferMonitor {
    private val lock = ReentrantLock()
    private val resumed = lock.newCondition()
    private val _state = MutableStateFlow<LiveTransfer?>(null)
    val state = _state.asStateFlow()
    private var cancelled = false
    private var since = 0L
    private var counted = 0L
    private var firstPending = 0
    private val activeFiles = linkedMapOf<String, SyncOperation>()

    fun start(plan: SyncExecutionPlan) = lock.withLock {
        cancelled = false
        activeFiles.clear()
        firstPending = 0
        counted = 0L
        since = System.nanoTime()
        val queue = plan.operations.filter { it.transfer }
        _state.value = if (queue.isEmpty()) null else LiveTransfer(queue, queue.sumOf { it.size.coerceAtLeast(0) })
    }

    fun pause(paused: Boolean) = lock.withLock {
        _state.value = _state.value?.copy(paused = paused, bytesPerSecond = 0)
        if (!paused) {
            since = System.nanoTime()
            counted = _state.value?.completedBytes ?: 0L
            resumed.signalAll()
        }
    }

    fun close() = lock.withLock {
        _state.value = null
        activeFiles.clear()
        cancelled = false
        resumed.signalAll()
    }

    fun cancel() = lock.withLock {
        cancelled = true
        _state.value = _state.value?.copy(paused = false)
        resumed.signalAll()
    }

    fun awaitResume() = lock.withLock {
        while (_state.value?.paused == true && !cancelled) resumed.await()
    }

    fun complete(result: SyncOperationResult) = lock.withLock {
        val record = _state.value ?: return
        val op = result.operation
        if (!op.transfer || op.id in record.finished) return
        val bytes = if (result.status == SyncOperationStatus.SUCCESS) op.size else 0L
        activeFiles.remove(op.id)
        val finished = record.finished + (op.id to result.status)
        while (firstPending < record.items.size && record.items[firstPending].id in finished) firstPending++
        _state.value = record.copy(
            finished = finished,
            current = activeFiles.values.firstOrNull() ?: record.items.getOrNull(firstPending),
            activeBytes = record.activeBytes - op.id,
            finishedBytes = record.finishedBytes + bytes
        )
    }

    private fun report(op: SyncOperation, bytes: Long) = lock.withLock {
        val record = _state.value ?: return
        if (op.id in record.finished) return
        val active = record.activeBytes + (op.id to bytes.coerceIn(0, op.size.coerceAtLeast(0L)))
        val elapsed = System.nanoTime() - since
        val total = record.finishedBytes + active.values.sum()
        var speed = record.bytesPerSecond
        if (elapsed >= 400_000_000) {
            speed = ((total - counted).coerceAtLeast(0L) * 1_000_000_000.0 / elapsed).toLong()
            since = System.nanoTime()
            counted = total
        }
        activeFiles[op.id] = op
        _state.value = record.copy(activeBytes = active, bytesPerSecond = speed, current = activeFiles.values.first())
    }

    fun track(input: InputStream, op: SyncOperation?): InputStream {
        if (op == null || _state.value == null) return input
        report(op, 0)
        return object : FilterInputStream(input) {
            var total = 0L
            var last = 0L

            private fun proceed() {
                lock.withLock {
                    while (_state.value?.paused == true && !cancelled) resumed.await()
                    if (cancelled) throw InterruptedIOException("同步已取消")
                }
            }

            private fun add(n: Int) {
                if (n > 0) total += n
                val now = System.nanoTime()
                if (now - last > 120_000_000 || total == op.size) {
                    report(op, total)
                    last = now
                }
            }

            override fun read(): Int {
                proceed()
                val value = super.read()
                add(if (value >= 0) 1 else 0)
                return value
            }

            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                proceed()
                return super.read(bytes, off, len).also(::add)
            }
        }
    }
}
