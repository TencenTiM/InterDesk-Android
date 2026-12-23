package com.interdesk.android.viewer.transport

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import com.interdesk.protocol.FileTransferFrame
import com.interdesk.protocol.FileTransferFrameType
import com.interdesk.protocol.FileTransferV2Protocol
import com.interdesk.protocol.InterDeskProtocolException
import com.interdesk.protocol.RemoteFileItem
import com.interdesk.protocol.RemoteQuickPathItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class FileTransferDirection(val label: String) {
    DOWNLOAD("下载"),
    UPLOAD("上传")
}

sealed class FileTransferTaskState {
    data object Queued : FileTransferTaskState()
    data object Transferring : FileTransferTaskState()
    data object Completed : FileTransferTaskState()
    data object Cancelled : FileTransferTaskState()
    data class Failed(val reason: String) : FileTransferTaskState()
}

data class FileTransferTaskItem(
    val id: UUID = UUID.randomUUID(),
    val direction: FileTransferDirection,
    val fileName: String,
    val remotePath: String,
    val localFile: File? = null,
    val totalBytes: Long = 0L,
    val transferredBytes: Long = 0L,
    val state: FileTransferTaskState = FileTransferTaskState.Queued
) {
    val progress: Float
        get() = when {
            state is FileTransferTaskState.Completed -> 1f
            totalBytes <= 0L -> 0f
            else -> (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }
}

/**
 * TCP 50003 (`IFT2`) File Transfer V2 client attached to an active `RemoteSessionClient`.
 */
class RemoteFileTransferClient(private val context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val browseMutex = Mutex()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _currentPath = MutableStateFlow("")
    val currentPath: StateFlow<String> = _currentPath.asStateFlow()

    private val _items = MutableStateFlow<List<RemoteFileItem>>(emptyList())
    val items: StateFlow<List<RemoteFileItem>> = _items.asStateFlow()

    private val _quickPaths = MutableStateFlow<List<RemoteQuickPathItem>>(emptyList())
    val quickPaths: StateFlow<List<RemoteQuickPathItem>> = _quickPaths.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _tasks = MutableStateFlow<List<FileTransferTaskItem>>(emptyList())
    val tasks: StateFlow<List<FileTransferTaskItem>> = _tasks.asStateFlow()

    private var channelOpener: (suspend () -> TlsFramedConnection)? = null
    private var sessionRecoveryHandler: (suspend () -> Boolean)? = null
    private var browseConn: TlsFramedConnection? = null
    private val activeJobs = mutableMapOf<UUID, Job>()

    val isAttached: Boolean get() = channelOpener != null

    val downloadsDir: File
        get() {
            val ext = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir
            return File(ext, "InterDesk").apply { mkdirs() }
        }

    fun attach(
        opener: suspend () -> TlsFramedConnection,
        onRecoverSession: (suspend () -> Boolean)? = null
    ) {
        disconnect()
        channelOpener = opener
        sessionRecoveryHandler = onRecoverSession
        scope.launch {
            loadQuickPaths()
            navigateTo("")
        }
    }

    /**
     * Called during automatic main-session reconnect: drops the broken file socket
     * without clearing `channelOpener`, `sessionRecoveryHandler`, or the current folder path.
     */
    fun suspendForSessionReconnect() {
        runCatching { browseConn?.close() }
        browseConn = null
        _isConnected.value = false
    }

    /** Called once the main control session transitions back to Connected. */
    fun onSessionRestored() {
        if (!isAttached) return
        if (_error.value != null) {
            _error.value = null
        }
        if (_quickPaths.value.isEmpty()) {
            scope.launch { loadQuickPaths() }
        }
    }

    fun disconnect() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        runCatching { browseConn?.close() }
        browseConn = null
        channelOpener = null
        sessionRecoveryHandler = null
        _isConnected.value = false
        _items.value = emptyList()
        _quickPaths.value = emptyList()
        _currentPath.value = ""
        _error.value = null
    }

    private suspend fun openAuthenticatedFileStream(): TlsFramedConnection {
        val opener = channelOpener ?: throw InterDeskProtocolException.InvalidPayload("远控会话未就绪")
        val conn = opener()
        return try {
            conn.send(FileTransferV2Protocol.prefaceData)
            FileTransferV2Protocol.readAndValidatePreface(conn)
            // Send authenticate frame (empty payload, ticket already validated by ICH1)
            conn.send(FileTransferV2Protocol.encodeFrame(FileTransferFrame(FileTransferFrameType.AUTHENTICATE)))
            val authResp = FileTransferV2Protocol.readFrame(conn)
            if (authResp.type != FileTransferFrameType.AUTHENTICATE_RESULT) {
                throw InterDeskProtocolException.InvalidPayload("文件传输认证响应无效")
            }
            conn
        } catch (e: Exception) {
            conn.close()
            throw e
        }
    }

    private suspend fun openFileStreamWithRecovery(): TlsFramedConnection {
        return try {
            openAuthenticatedFileStream()
        } catch (firstErr: Exception) {
            val recovery = sessionRecoveryHandler
            if (recovery == null || !isRecoverableFileError(firstErr)) throw firstErr
            val recovered = runCatching { recovery() }.getOrDefault(false)
            if (!recovered) throw firstErr
            openAuthenticatedFileStream()
        }
    }

    private fun isRecoverableFileError(e: Throwable): Boolean {
        if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) return false
        if (e is InterDeskProtocolException.AuthenticationFailed || e is InterDeskProtocolException.CertificateInvalid) return false
        return true
    }

    private suspend fun getOrOpenBrowseConn(): TlsFramedConnection {
        browseConn?.let { return it }
        val opened = openAuthenticatedFileStream()
        browseConn = opened
        _isConnected.value = true
        return opened
    }

    private suspend fun <T> executeBrowseWithAutoReconnect(block: suspend (TlsFramedConnection) -> T): T {
        return try {
            block(getOrOpenBrowseConn())
        } catch (firstErr: Exception) {
            if (!isRecoverableFileError(firstErr)) throw firstErr
            runCatching { browseConn?.close() }
            browseConn = null
            _isConnected.value = false
            // Retry 1: reopen file subchannel directly (handles stale browse stream)
            try {
                val reopened = openAuthenticatedFileStream()
                browseConn = reopened
                _isConnected.value = true
                block(reopened)
            } catch (secondErr: Exception) {
                runCatching { browseConn?.close() }
                browseConn = null
                _isConnected.value = false
                // Retry 2: if subchannel/ticket failed because the main control session is half-dead
                // or host changed IP, rebuild the main control session once and retry.
                val recovery = sessionRecoveryHandler
                if (recovery == null || !isRecoverableFileError(secondErr)) throw secondErr
                val recovered = runCatching { recovery() }.getOrDefault(false)
                if (!recovered) throw secondErr
                val rebuilt = openAuthenticatedFileStream()
                browseConn = rebuilt
                _isConnected.value = true
                block(rebuilt)
            }
        }
    }

    fun navigateTo(path: String) {
        scope.launch {
            browseMutex.withLock {
                _isLoading.value = true
                _error.value = null
                try {
                    val resp = executeBrowseWithAutoReconnect { conn ->
                        val frame = if (path.isBlank()) {
                            FileTransferFrame(FileTransferFrameType.LIST_DRIVES)
                        } else {
                            FileTransferFrame(
                                FileTransferFrameType.LIST_DIRECTORY,
                                payload = FileTransferV2Protocol.encodeStringPayload(path)
                            )
                        }
                        conn.send(FileTransferV2Protocol.encodeFrame(frame))
                        FileTransferV2Protocol.readFrame(conn)
                    }
                    if (resp.type == FileTransferFrameType.ERROR) {
                        _error.value = runCatching { FileTransferV2Protocol.decodeStringPayload(resp.payload) }
                            .getOrDefault("目录读取失败")
                    } else if (resp.type == FileTransferFrameType.DIRECTORY_RESULT) {
                        val jsonStr = FileTransferV2Protocol.decodeStringPayload(resp.payload)
                        val list = json.decodeFromString(ListSerializer(RemoteFileItem.serializer()), jsonStr)
                        _currentPath.value = path
                        _items.value = list.sortedWith(
                            compareByDescending<RemoteFileItem> { it.isFolder }
                                .thenBy { it.fileName.lowercase() }
                        )
                    }
                } catch (e: Exception) {
                    runCatching { browseConn?.close() }
                    browseConn = null
                    _isConnected.value = false
                    _error.value = e.message ?: "读取远端目录失败"
                } finally {
                    _isLoading.value = false
                }
            }
        }
    }

    fun navigateUp() {
        val cur = _currentPath.value.trimEnd('\\', '/')
        if (cur.isEmpty()) return
        val sep = maxOf(cur.lastIndexOf('\\'), cur.lastIndexOf('/'))
        if (sep < 0) {
            navigateTo("")
        } else if (sep == 2 && cur.length >= 2 && cur[1] == ':') {
            navigateTo("") // C:\ -> root drives
        } else {
            val parent = cur.substring(0, sep)
            val normalized = if (parent.length == 2 && parent[1] == ':') "$parent\\" else parent
            navigateTo(normalized)
        }
    }

    private suspend fun loadQuickPaths() {
        browseMutex.withLock {
            runCatching {
                val resp = executeBrowseWithAutoReconnect { conn ->
                    conn.send(FileTransferV2Protocol.encodeFrame(FileTransferFrame(FileTransferFrameType.LIST_QUICK_PATHS)))
                    FileTransferV2Protocol.readFrame(conn)
                }
                if (resp.type == FileTransferFrameType.QUICK_PATHS_RESULT) {
                    val jsonStr = FileTransferV2Protocol.decodeStringPayload(resp.payload)
                    val list = json.decodeFromString(ListSerializer(RemoteQuickPathItem.serializer()), jsonStr)
                    _quickPaths.value = list.filter { it.isAvailable }
                }
            }
        }
    }

    fun downloadFile(item: RemoteFileItem) {
        val remoteFullPath = joinRemotePath(_currentPath.value, item.fileName)
        val taskId = UUID.randomUUID()
        val destFile = File(downloadsDir, item.fileName)
        upsertTask(
            FileTransferTaskItem(
                id = taskId,
                direction = FileTransferDirection.DOWNLOAD,
                fileName = item.fileName,
                remotePath = remoteFullPath,
                localFile = destFile,
                totalBytes = item.fileSize,
                state = FileTransferTaskState.Transferring
            )
        )
        val job = scope.launch {
            var conn: TlsFramedConnection? = null
            try {
                conn = openFileStreamWithRecovery()
                val openPayload = FileTransferV2Protocol.encodeOpenPayload(remoteFullPath, item.fileSize)
                conn.send(
                    FileTransferV2Protocol.encodeFrame(
                        FileTransferFrame(FileTransferFrameType.DOWNLOAD_OPEN, 0u, taskId, openPayload)
                    )
                )
                val openResp = FileTransferV2Protocol.readFrame(conn)
                if (openResp.type != FileTransferFrameType.OPEN_RESULT) {
                    throw InterDeskProtocolException.InvalidPayload("远端拒绝打开文件")
                }
                val res = FileTransferV2Protocol.decodeResultPayload(openResp.payload)
                if (!res.success) throw InterDeskProtocolException.InvalidPayload(res.error.ifEmpty { "下载失败" })

                val total = if (res.length > 0) res.length else item.fileSize
                var received = 0L
                FileOutputStream(destFile).use { fos ->
                    while (isActive) {
                        val f = FileTransferV2Protocol.readFrame(conn)
                        when (f.type) {
                            FileTransferFrameType.DATA -> {
                                val dataChunk = FileTransferV2Protocol.decodeDataPayload(f.payload)
                                fos.write(dataChunk.chunk)
                                received += dataChunk.chunk.size
                                updateTask(taskId) { it.copy(totalBytes = total, transferredBytes = received) }
                            }
                            FileTransferFrameType.END -> break
                            FileTransferFrameType.ERROR -> {
                                val err = runCatching { FileTransferV2Protocol.decodeStringPayload(f.payload) }
                                    .getOrDefault("下载中断")
                                throw InterDeskProtocolException.InvalidPayload(err)
                            }
                            else -> Unit
                        }
                    }
                }
                updateTask(taskId) {
                    it.copy(totalBytes = total, transferredBytes = maxOf(received, total), state = FileTransferTaskState.Completed)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                updateTask(taskId) { it.copy(state = FileTransferTaskState.Cancelled) }
            } catch (e: Exception) {
                updateTask(taskId) { it.copy(state = FileTransferTaskState.Failed(e.message ?: "下载失败")) }
            } finally {
                runCatching { conn?.close() }
                activeJobs.remove(taskId)
            }
        }
        activeJobs[taskId] = job
    }

    fun uploadUri(uri: Uri) {
        val targetDir = _currentPath.value
        if (targetDir.isBlank()) {
            _error.value = "请先进入一个远端目录再上传文件"
            return
        }
        val (fileName, fileSize) = queryUriMetadata(uri)
        val remoteFullPath = joinRemotePath(targetDir, fileName)
        val taskId = UUID.randomUUID()
        upsertTask(
            FileTransferTaskItem(
                id = taskId,
                direction = FileTransferDirection.UPLOAD,
                fileName = fileName,
                remotePath = remoteFullPath,
                totalBytes = fileSize,
                state = FileTransferTaskState.Transferring
            )
        )
        val job = scope.launch {
            var conn: TlsFramedConnection? = null
            try {
                conn = openFileStreamWithRecovery()
                val openPayload = FileTransferV2Protocol.encodeOpenPayload(remoteFullPath, fileSize)
                conn.send(
                    FileTransferV2Protocol.encodeFrame(
                        FileTransferFrame(FileTransferFrameType.UPLOAD_OPEN, 0u, taskId, openPayload)
                    )
                )
                val openResp = FileTransferV2Protocol.readFrame(conn)
                if (openResp.type != FileTransferFrameType.OPEN_RESULT) {
                    throw InterDeskProtocolException.InvalidPayload("远端拒绝创建文件")
                }
                val res = FileTransferV2Protocol.decodeResultPayload(openResp.payload)
                if (!res.success) throw InterDeskProtocolException.InvalidPayload(res.error.ifEmpty { "上传失败" })

                val input = appContext.contentResolver.openInputStream(uri)
                    ?: throw InterDeskProtocolException.InvalidPayload("无法读取所选本地文件")
                var offset = 0L
                val chunkBuf = ByteArray(128 * 1024)
                input.use { stream ->
                    while (isActive) {
                        val n = stream.read(chunkBuf)
                        if (n <= 0) break
                        val slice = if (n == chunkBuf.size) chunkBuf else chunkBuf.copyOf(n)
                        val payload = FileTransferV2Protocol.encodeDataPayload(offset, slice)
                        conn.send(
                            FileTransferV2Protocol.encodeFrame(
                                FileTransferFrame(FileTransferFrameType.DATA, 0u, taskId, payload)
                            )
                        )
                        offset += n
                        updateTask(taskId) { it.copy(transferredBytes = offset) }
                    }
                }
                conn.send(
                    FileTransferV2Protocol.encodeFrame(FileTransferFrame(FileTransferFrameType.END, 0u, taskId))
                )
                val endResp = FileTransferV2Protocol.readFrame(conn)
                if (endResp.type == FileTransferFrameType.ERROR) {
                    val err = runCatching { FileTransferV2Protocol.decodeStringPayload(endResp.payload) }
                        .getOrDefault("上传校验失败")
                    throw InterDeskProtocolException.InvalidPayload(err)
                }
                updateTask(taskId) {
                    it.copy(transferredBytes = offset, totalBytes = maxOf(fileSize, offset), state = FileTransferTaskState.Completed)
                }
                navigateTo(targetDir)
            } catch (e: kotlinx.coroutines.CancellationException) {
                updateTask(taskId) { it.copy(state = FileTransferTaskState.Cancelled) }
            } catch (e: Exception) {
                updateTask(taskId) { it.copy(state = FileTransferTaskState.Failed(e.message ?: "上传失败")) }
            } finally {
                runCatching { conn?.close() }
                activeJobs.remove(taskId)
            }
        }
        activeJobs[taskId] = job
    }

    fun cancelTask(id: UUID) {
        activeJobs.remove(id)?.cancel()
    }

    private fun joinRemotePath(base: String, name: String): String {
        if (base.isEmpty()) return name
        val sep = if (base.contains('\\') || (base.length >= 2 && base[1] == ':')) '\\' else '/'
        return if (base.endsWith(sep)) "$base$name" else "$base$sep$name"
    }

    private fun queryUriMetadata(uri: Uri): Pair<String, Long> {
        var name = "upload_${System.currentTimeMillis()}"
        var size = 0L
        appContext.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) c.getString(nameIdx)?.let { if (it.isNotBlank()) name = it }
                if (sizeIdx >= 0) size = c.getLong(sizeIdx)
            }
        }
        return name to size
    }

    private fun upsertTask(task: FileTransferTaskItem) {
        _tasks.value = listOf(task) + _tasks.value.filterNot { it.id == task.id }
    }

    private fun updateTask(id: UUID, transform: (FileTransferTaskItem) -> FileTransferTaskItem) {
        _tasks.value = _tasks.value.map { if (it.id == id) transform(it) else it }
    }
}
