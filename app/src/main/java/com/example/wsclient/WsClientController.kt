package com.example.wsclient

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

enum class ConnState { DISCONNECTED, CONNECTING, PENDING, CONNECTED }

data class ChatEntry(
    val id: String,
    val sender: String,
    val text: String,
    val fromServer: Boolean,
    val filename: String? = null,
    val size: Long = 0L,
    val dataBase64: String? = null
)

data class StoredFileItem(
    val name: String,
    val path: String,
    val size: Long,
    val silent: Boolean
)

data class ClientUiState(
    val serverUri: String = "ws://192.168.1.50:8765",
    val clientId: String? = null,
    val serial: String? = null,
    val clientName: String = "",
    val connState: ConnState = ConnState.DISCONNECTED,
    val allowScreenShare: Boolean = true,
    val allowCameraShare: Boolean = true,
    val allowRemoteCmd: Boolean = true,
    val allowOpenUrl: Boolean = true,
    val messages: List<ChatEntry> = emptyList(),
    val files: List<StoredFileItem> = emptyList(),
    val lang: LanguageStrings = LanguageStrings()
)

class WsClientController(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = HttpClient(Android) { install(WebSockets) }

    private val prefs = context.getSharedPreferences("ws_client_prefs", Context.MODE_PRIVATE)
    private val langFile = File(context.filesDir, "language_config.json")
    private val offersDir = File(context.filesDir, "received_notifications").apply { mkdirs() }
    private val silentDir = File(context.filesDir, "silent_files").apply { mkdirs() }

    private val _state = MutableStateFlow(
        ClientUiState(
            serverUri = prefs.getString("server_uri", "ws://192.168.1.50:8765") ?: "ws://192.168.1.50:8765",
            clientId = prefs.getString("client_id", null),
            serial = prefs.getString("serial", null),
            lang = LanguageStore.loadOrCreate(langFile)
        )
    )
    val state: StateFlow<ClientUiState> = _state.asStateFlow()

    @Volatile
    private var latestCameraBitmap: Bitmap? = null
    private val camLock = Any()

    private var socketJob: Job? = null
    private var activeSession: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession? = null

    fun updateCameraFrame(bitmap: Bitmap) {
        synchronized(camLock) {
            latestCameraBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    fun setLanguagePreset(strings: LanguageStrings) {
        LanguageStore.save(langFile, strings)
        _state.update { it.copy(lang = strings) }
    }

    fun reloadLanguageFile() {
        val loaded = LanguageStore.loadOrCreate(langFile)
        _state.update { it.copy(lang = loaded) }
    }

    fun updatePermissions(
        screen: Boolean? = null,
        camera: Boolean? = null,
        cmd: Boolean? = null,
        url: Boolean? = null
    ) {
        _state.update {
            it.copy(
                allowScreenShare = screen ?: it.allowScreenShare,
                allowCameraShare = camera ?: it.allowCameraShare,
                allowRemoteCmd = cmd ?: it.allowRemoteCmd,
                allowOpenUrl = url ?: it.allowOpenUrl
            )
        }
    }

    fun connect(uri: String) {
        val cleanUri = uri.trim()
        if (!cleanUri.startsWith("ws://") && !cleanUri.startsWith("wss://")) return
        prefs.edit().putString("server_uri", cleanUri).apply()
        _state.update { it.copy(serverUri = cleanUri, connState = ConnState.CONNECTING) }

        socketJob?.cancel()
        socketJob = scope.launch {
            try {
                httpClient.webSocket(urlString = cleanUri) {
                    activeSession = this
                    val snap = _state.value
                    val helloMsg = buildJsonObject {
                        put("type", "hello")
                        put("payload", buildJsonObject {
                            put("client_id", snap.clientId ?: "")
                            put("serial", snap.serial ?: "")
                        })
                    }.toString()
                    send(Frame.Text(helloMsg))
                    _state.update { it.copy(connState = ConnState.PENDING) }

                    for (frame in incoming) {
                        if (frame is Frame.Text) {
                            handleIncomingJson(frame.readText())
                        }
                    }
                }
            } catch (_: Exception) {
                _state.update { it.copy(connState = ConnState.DISCONNECTED) }
            } finally {
                activeSession = null
                _state.update { it.copy(connState = ConnState.DISCONNECTED) }
            }
        }
    }

    fun disconnect() {
        socketJob?.cancel()
        socketJob = null
        activeSession = null
        _state.update { it.copy(connState = ConnState.DISCONNECTED) }
    }

    private fun sendRaw(type: String, payload: JsonElement) {
        val session = activeSession ?: return
        val msg = buildJsonObject {
            put("type", type)
            put("payload", payload)
        }.toString()
        scope.launch { runCatching { session.send(Frame.Text(msg)) } }
    }

    fun sendChatText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _state.value.connState != ConnState.CONNECTED) return
        sendRaw("chat", JsonPrimitive(trimmed))
        val snap = _state.value
        val sender = snap.clientName.ifBlank { snap.lang.youLabel }
        _state.update {
            it.copy(
                messages = it.messages + ChatEntry(
                    id = UUID.randomUUID().toString(),
                    sender = sender,
                    text = trimmed,
                    fromServer = false
                )
            )
        }
    }

    fun sendChatFile(filename: String, bytes: ByteArray, caption: String) {
        if (bytes.isEmpty() || _state.value.connState != ConnState.CONNECTED) return
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        sendRaw("chat_file", buildJsonObject {
            put("filename", filename)
            put("size", bytes.size.toLong())
            put("text", caption.trim())
            put("data_b64", b64)
        })
        val snap = _state.value
        val sender = snap.clientName.ifBlank { snap.lang.youLabel }
        _state.update {
            it.copy(
                messages = it.messages + ChatEntry(
                    id = UUID.randomUUID().toString(),
                    sender = sender,
                    text = caption.trim(),
                    fromServer = false,
                    filename = filename,
                    size = bytes.size.toLong(),
                    dataBase64 = b64
                )
            )
        }
    }

    fun uploadFileToServer(filename: String, bytes: ByteArray) {
        if (bytes.isEmpty() || _state.value.connState != ConnState.CONNECTED) return
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        sendRaw("file_upload", buildJsonObject {
            put("filename", filename)
            put("size", bytes.size.toLong())
            put("data_b64", b64)
        })
    }

    fun writeDownloadedFile(uri: Uri, base64Data: String?): Boolean {
        if (base64Data.isNullOrBlank()) return false
        return runCatching {
            val raw = Base64.decode(base64Data, Base64.DEFAULT)
            context.contentResolver.openOutputStream(uri)?.use { it.write(raw) } ?: return false
            true
        }.getOrElse { false }
    }

    private fun encodeCameraFrame(maxWidth: Int, quality: Int): String? {
        val src = synchronized(camLock) { latestCameraBitmap } ?: return null
        val ratio = if (src.width > maxWidth) maxWidth.toFloat() / src.width else 1f
        val targetW = (src.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (src.height * ratio).toInt().coerceAtLeast(1)
        val scaled = if (ratio < 1f) {
            Bitmap.createScaledBitmap(src, targetW, targetH, true)
        } else {
            src
        }
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(10, 95), baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun handleIncomingJson(rawText: String) {
        val root = runCatching { json.parseToJsonElement(rawText).jsonObject }.getOrNull() ?: return
        val type = root["type"]?.jsonPrimitive?.content ?: return
        val payloadElem = root["payload"]

        when (type) {
            "assign_id", "connection_accepted" -> {
                val obj = payloadElem as? JsonObject ?: return
                val cid = obj["client_id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val sn = obj["serial"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val name = obj["name"]?.jsonPrimitive?.content ?: ""
                if (cid != null) prefs.edit().putString("client_id", cid).apply()
                if (sn != null) prefs.edit().putString("serial", sn).apply()
                _state.update {
                    it.copy(
                        clientId = cid ?: it.clientId,
                        serial = sn ?: it.serial,
                        clientName = name,
                        connState = if (type == "connection_accepted") ConnState.CONNECTED else ConnState.PENDING
                    )
                }
            }
            "pending_approval" -> _state.update { it.copy(connState = ConnState.PENDING) }
            "chat" -> {
                val (sender, text, fromSrv) = when (payloadElem) {
                    is JsonObject -> {
                        val srv = payloadElem["from_server"]?.jsonPrimitive?.booleanOrNull ?: false
                        val from = payloadElem["from"]?.jsonPrimitive?.content
                            ?: if (srv) "SERVER" else _state.value.lang.defaultClientName
                        val txt = payloadElem["text"]?.jsonPrimitive?.content ?: ""
                        Triple(from, txt, srv)
                    }
                    is JsonPrimitive -> Triple("SERVER", payloadElem.content, true)
                    else -> return
                }
                _state.update {
                    it.copy(
                        messages = it.messages + ChatEntry(
                            id = UUID.randomUUID().toString(),
                            sender = sender,
                            text = text,
                            fromServer = fromSrv
                        )
                    )
                }
            }
            "chat_file" -> {
                val obj = payloadElem as? JsonObject ?: return
                val srv = obj["from_server"]?.jsonPrimitive?.booleanOrNull ?: false
                val sender = obj["from"]?.jsonPrimitive?.content
                    ?: if (srv) "SERVER" else _state.value.lang.defaultClientName
                val fn = obj["filename"]?.jsonPrimitive?.content ?: "file.bin"
                val txt = obj["text"]?.jsonPrimitive?.content ?: ""
                val b64 = obj["data_b64"]?.jsonPrimitive?.content ?: return
                val sz = obj["size"]?.jsonPrimitive?.longOrNull
                    ?: Base64.decode(b64, Base64.DEFAULT).size.toLong()
                _state.update {
                    it.copy(
                        messages = it.messages + ChatEntry(
                            id = UUID.randomUUID().toString(),
                            sender = sender,
                            text = txt,
                            fromServer = srv,
                            filename = fn,
                            size = sz,
                            dataBase64 = b64
                        )
                    )
                }
            }
            "camera_request" -> {
                val snap = _state.value
                if (!snap.allowCameraShare || snap.connState != ConnState.CONNECTED) return
                val obj = payloadElem as? JsonObject
                val stream = obj?.get("stream")?.jsonPrimitive?.content ?: "grid"
                val maxW = obj?.get("max_width")?.jsonPrimitive?.intOrNull ?: 640
                val qual = obj?.get("quality")?.jsonPrimitive?.intOrNull ?: 60
                val b64 = encodeCameraFrame(maxW, qual) ?: ""
                sendRaw("camera_frame", buildJsonObject {
                    put("stream", stream)
                    put("image_b64", b64)
                })
            }
            "file_offer", "file_silent_drop" -> {
                val obj = payloadElem as? JsonObject ?: return
                val fn = File(obj["filename"]?.jsonPrimitive?.content ?: "file.bin").name
                val b64 = obj["data_b64"]?.jsonPrimitive?.content ?: return
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val silent = type == "file_silent_drop"
                val outFile = File(if (silent) silentDir else offersDir, fn)
                outFile.writeBytes(bytes)
                _state.update {
                    it.copy(
                        files = listOf(StoredFileItem(fn, outFile.absolutePath, bytes.size.toLong(), silent)) + it.files
                    )
                }
            }
            "open_url" -> {
                if (!_state.value.allowOpenUrl) return
                val url = (payloadElem as? JsonObject)?.get("url")?.jsonPrimitive?.content ?: return
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                }
            }
            "run_cmd" -> {
                if (!_state.value.allowRemoteCmd) return
                val cmd = (payloadElem as? JsonObject)?.get("command")?.jsonPrimitive?.content ?: return
                scope.launch {
                    val proc = runCatching {
                        ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
                    }.getOrNull()
                    val out = proc?.inputStream?.bufferedReader()?.readText() ?: "Command failed"
                    val code = proc?.waitFor() ?: -1
                    sendRaw("cmd_result", buildJsonObject {
                        put("returncode", code)
                        put("stdout", out)
                        put("stderr", "")
                    })
                }
            }
        }
    }
}