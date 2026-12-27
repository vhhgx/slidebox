package com.local.slidebox.data.sync

import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TransferRate(val bytesPerSecond: Long = 0, val sampledAt: Long = 0) {
    fun at(now: Long): Long = if (now - sampledAt > 2_000_000_000L) 0 else bytesPerSecond
}

data class LiveTransfer(
    val items: List<SyncOperation>,
    val totalBytes: Long,
    val activeBytes: Map<String, Long> = emptyMap(),
    val finished: Map<String, SyncOperationStatus> = emptyMap(),
    val finishedBytes: Long = 0,
    val paused: Boolean = false,
    val current: SyncOperation? = items.firstOrNull(),
    val activeFiles: List<SyncOperation> = emptyList(),
    val fileRates: Map<String, TransferRate> = emptyMap(),
    val rate: TransferRate = TransferRate(),
    val failedCount: Int = 0
) {
    val completedBytes get() = finishedBytes + activeBytes.values.sum()
    val percent get() = if (totalBytes > 0L) (completedBytes * 100.0 / totalBytes).toInt().coerceIn(0, 100)
        else finished.size * 100 / items.size.coerceAtLeast(1)
    val finishing get() = finished.size == items.size
    // Keep the total in sync with the visible lanes. A batch of small files may
    // finish before any single stream has a sample, so retain a batch rate too.
    fun speedAt(now: Long): Long {
        if (paused || finishing) return 0L
        val active = fileRates.values.sumOf { it.at(now) }
        return if (active > 0L) active else rate.at(now)
    }

    fun remainingSeconds(now: Long): Long? {
        val speed = speedAt(now)
        val remaining = totalBytes - completedBytes
        if (paused || finishing || failedCount > 0 || remaining <= 0 || speed <= 0) return null
        return 1 + (remaining - 1) / speed
    }
}

internal val SyncOperation.transfer: Boolean get() =
    matchingRemoteHash == null && (type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE || type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)

private class RateWindow(private var since: Long) {
    private var bytes = 0L
    private var rate = TransferRate()
    fun add(delta: Long, now: Long): TransferRate {
        bytes += delta
        val elapsed = now - since
        if (elapsed >= 400_000_000L) {
            rate = TransferRate((bytes * 1_000_000_000.0 / elapsed).toLong(), now)
            since = now
            bytes = 0
        }
        return rate
    }
}

/** Count bytes on the stream, independently of the eventual verification result. */
internal class TransferMonitor(private val clock: () -> Long = System::nanoTime) {
    private val lock = ReentrantLock()
    private val resumed = lock.newCondition()
    private val _state = MutableStateFlow<LiveTransfer?>(null)
    val state = _state.asStateFlow()
    private var cancelled = false
    private var aggregate = RateWindow(0)
    private val windows = mutableMapOf<String, RateWindow>()
    private var firstPending = 0
    private val activeFiles = linkedMapOf<String, SyncOperation>()

    fun start(plan: SyncExecutionPlan) = lock.withLock {
        cancelled = false
        activeFiles.clear()
        windows.clear()
        firstPending = 0
        aggregate = RateWindow(clock())
        val queue = plan.operations.filter { it.transfer }
        _state.value = if (queue.isEmpty()) null else LiveTransfer(queue, queue.sumOf { it.size.coerceAtLeast(0) })
    }

    fun pause(paused: Boolean) = lock.withLock {
        _state.value = _state.value?.copy(paused = paused, rate = TransferRate(), fileRates = emptyMap())
        if (!paused) {
            aggregate = RateWindow(clock())
            windows.clear()
            activeFiles.keys.forEach { windows[it] = RateWindow(clock()) }
            resumed.signalAll()
        }
    }

    fun close() = lock.withLock {
        _state.value = null
        activeFiles.clear()
        windows.clear()
        cancelled = false
        resumed.signalAll()
    }

    fun cancel() = lock.withLock {
        cancelled = true
        _state.value = _state.value?.copy(paused = false, rate = TransferRate(), fileRates = emptyMap())
        resumed.signalAll()
    }

    fun awaitResume() = lock.withLock {
        while (_state.value?.paused == true && !cancelled) resumed.await()
    }

    fun complete(result: SyncOperationResult) = lock.withLock {
        val record = _state.value ?: return
        val op = result.operation
        if (!op.transfer || op.id in record.finished) return
        val bytes = if (result.status == SyncOperationStatus.SUCCESS) op.size.coerceAtLeast(0L) else 0L
        activeFiles.remove(op.id)
        windows.remove(op.id)
        val finished = record.finished + (op.id to result.status)
        while (firstPending < record.items.size && record.items[firstPending].id in finished) firstPending++
        _state.value = record.copy(
            finished = finished,
            current = activeFiles.values.firstOrNull() ?: record.items.getOrNull(firstPending),
            activeFiles = activeFiles.values.toList(),
            activeBytes = record.activeBytes - op.id,
            fileRates = record.fileRates - op.id,
            failedCount = record.failedCount + if (result.status == SyncOperationStatus.FAILED) 1 else 0,
            rate = if (finished.size == record.items.size) TransferRate() else record.rate,
            finishedBytes = record.finishedBytes + bytes
        )
    }

    private fun report(op: SyncOperation, bytes: Long, now: Long) = lock.withLock {
        val record = _state.value ?: return
        if (op.id in record.finished || cancelled) return
        val value = bytes.coerceIn(0, op.size.coerceAtLeast(0L))
        val delta = (value - (record.activeBytes[op.id] ?: 0L)).coerceAtLeast(0L)
        if (bytes == 0L) windows.remove(op.id) // A reconnect restarts just this stream.
        val window = windows.getOrPut(op.id) { RateWindow(now) }
        activeFiles[op.id] = op
        _state.value = record.copy(
            activeFiles = activeFiles.values.toList(), current = activeFiles.values.first(),
            activeBytes = record.activeBytes + (op.id to value),
            fileRates = if (record.paused) emptyMap() else record.fileRates + (op.id to window.add(delta, now)),
            rate = if (record.paused) TransferRate() else aggregate.add(delta, now)
        )
    }

    private inner class Counter(val op: SyncOperation) {
        private var total = 0L
        private var last = 0L
        init { report(op, 0, clock()) }

        fun add(n: Int) {
            if (n <= 0) return
            total += n
            val now = clock()
            if (total == n.toLong() || now - last >= 120_000_000L || total == op.size) {
                report(op, total, now)
                last = now
            }
        }
    }

    private fun proceed() = lock.withLock {
        while (_state.value?.paused == true && !cancelled) resumed.await()
        if (cancelled) throw InterruptedIOException("同步已取消")
    }

    // Local import still obeys pause/cancel, but its bytes were already counted over the network.
    fun guardImport(input: InputStream): InputStream = controlledInput(input, null)

    fun track(input: InputStream, op: SyncOperation?): InputStream {
        if (op == null || _state.value == null) return input
        return controlledInput(input, Counter(op))
    }

    private fun controlledInput(input: InputStream, counter: Counter?): InputStream {
        return object : FilterInputStream(input) {
            override fun read(): Int {
                proceed()
                val value = super.read()
                if (value >= 0) counter?.add(1)
                return value
            }

            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                proceed()
                return super.read(bytes, off, len).also { counter?.add(it) }
            }
        }
    }

    fun trackDownload(output: OutputStream, op: SyncOperation?): OutputStream {
        if (op == null || _state.value == null) return output
        val counter = Counter(op)
        return object : FilterOutputStream(output) {
            override fun write(b: Int) {
                proceed()
                out.write(b)
                counter.add(1)
            }

            override fun write(bytes: ByteArray, off: Int, len: Int) {
                proceed()
                out.write(bytes, off, len)
                counter.add(len)
            }
        }
    }
}
