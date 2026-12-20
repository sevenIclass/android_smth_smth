package com.example.wsclient

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class LanguageStrings(
    val appTitle: String = "WebSocket Клиент",
    val defaultClientName: String = "Клиент",
    val youLabel: String = "Вы",
    val navConnect: String = "Подключение",
    val navChat: String = "Сообщения",
    val navFiles: String = "Файлы",
    val statusDisconnected: String = "● Отключено",
    val statusConnecting: String = "● Подключение...",
    val statusPending: String = "● Ожидание подтверждения",
    val statusConnected: String = "● Подключено",
    val uriLabel: String = "WebSocket URL сервера (ws://...)",
    val saveAndConnect: String = "Сохранить и подключиться",
    val disconnectBtn: String = "Отключиться",
    val allowScreenShare: String = "Разрешить запросы снимков экрана сервером",
    val allowCameraShare: String = "Разрешить серверу просматривать камеру",
    val allowRemoteCmd: String = "Разрешить удалённые команды сервера",
    val allowOpenUrl: String = "Разрешить серверу открывать ссылки в браузере",
    val sendPlaceholder: String = "Введите сообщение...",
    val sendBtn: String = "Отправить",
    val attachFileBtn: "Файл + текст",
    val captionTitle: String = "Текст к файлу",
    val captionPrompt: String = "Необязательный текст вместе с файлом:",
    val downloadBtn: "Скачать",
    val savedTo: String = "Сохранено в: ",
    val sendToServerBtn: "Отправить файл серверу",
    val receivedOffersTitle: "Полученные файлы (с уведомлением)",
    val langPresetEn: String = "English",
    val langPresetRu: String = "Русский",
    val reloadLangJson: String = "Перезагрузить language_config.json",
    val cameraReady: String = "Камера готова к запросам сервера",
    val cameraPermissionNeeded: String = "Нужно разрешение на камеру"
) {
    companion object {
        val English = LanguageStrings(
            appTitle = "WebSocket Client",
            defaultClientName = "Client",
            youLabel = "You",
            navConnect = "Connect",
            navChat = "Messages",
            navFiles = "Files",
            statusDisconnected = "● Disconnected",
            statusConnecting = "● Connecting...",
            statusPending = "● Pending Approval",
            statusConnected = "● Connected",
            uriLabel = "Server WebSocket URL (ws://...)",
            saveAndConnect = "Save & Connect",
            disconnectBtn = "Disconnect",
            allowScreenShare = "Allow server screen capture requests",
            allowCameraShare = "Allow server to view my camera when requested",
            allowRemoteCmd = "Allow server remote commands",
            allowOpenUrl = "Allow server to open URLs in browser",
            sendPlaceholder = "Write a message...",
            sendBtn = "Send",
            attachFileBtn = "File + Text",
            captionTitle = "Text with File",
            captionPrompt = "Optional message to send with file:",
            downloadBtn = "Download",
            savedTo = "Saved to: ",
            sendToServerBtn = "Send File to Server",
            receivedOffersTitle = "Received Files (With Notification)",
            langPresetEn = "English",
            langPresetRu = "Русский",
            reloadLangJson = "Reload language_config.json",
            cameraReady = "Camera ready for server requests",
            cameraPermissionNeeded = "Camera permission required"
        )
    }
}

object LanguageStore {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun loadOrCreate(file: File): LanguageStrings {
        if (!file.exists()) {
            file.writeText(json.encodeToString(LanguageStrings()), Charsets.UTF_8)
            return LanguageStrings()
        }
        return runCatching {
            json.decodeFromString<LanguageStrings>(file.readText(Charsets.UTF_8))
        }.getOrElse { LanguageStrings() }
    }

    fun save(file: File, strings: LanguageStrings) {
        file.writeText(json.encodeToString(strings), Charsets.UTF_8)
    }
}