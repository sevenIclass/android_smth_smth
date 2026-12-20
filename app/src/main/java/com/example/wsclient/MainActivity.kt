package com.example.wsclient

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val controller = WsClientController(applicationContext)
        setContent {
            MaterialTheme {
                WsClientScreen(controller = controller)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WsClientScreen(controller: WsClientController) {
    val state by controller.state.collectAsStateWithLifecycle()
    val lang = state.lang
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(lang.appTitle, fontWeight = FontWeight.Bold)
                        val status = when (state.connState) {
                            ConnState.DISCONNECTED -> lang.statusDisconnected
                            ConnState.CONNECTING -> lang.statusConnecting
                            ConnState.PENDING -> lang.statusPending
                            ConnState.CONNECTED -> lang.statusConnected
                        }
                        val idPart = state.clientId?.let { " • $it" } ?: ""
                        val snPart = state.serial?.let { " [$it]" } ?: ""
                        Text("$status$idPart$snPart", fontSize = 12.sp)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Link, contentDescription = null) },
                    label = { Text(lang.navConnect) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Message, contentDescription = null) },
                    label = { Text(lang.navChat) }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.CloudUpload, contentDescription = null) },
                    label = { Text(lang.navFiles) }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
            when (selectedTab) {
                0 -> ConnectTab(state = state, controller = controller)
                1 -> ChatTab(state = state, controller = controller)
                2 -> FilesTab(state = state, controller = controller)
            }
        }
    }
}

@Composable
private fun ConnectTab(state: ClientUiState, controller: WsClientController) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lang = state.lang
    var uriInput by remember(state.serverUri) { mutableStateOf(state.serverUri) }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val requestCamPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        controller.updatePermissions(camera = granted)
    }

    LaunchedEffect(state.allowCameraShare) {
        if (state.allowCameraShare && !hasCameraPermission) {
            requestCamPermission.launch(Manifest.permission.CAMERA)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OutlinedTextField(
                value = uriInput,
                onValueChange = { uriInput = it },
                label = { Text(lang.uriLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { controller.connect(uriInput) }) { Text(lang.saveAndConnect) }
                OutlinedButton(onClick = { controller.disconnect() }) { Text(lang.disconnectBtn) }
            }
        }
        item { HorizontalDivider() }
        item {
            PermissionRow(lang.allowScreenShare, state.allowScreenShare) {
                controller.updatePermissions(screen = it)
            }
            PermissionRow(lang.allowCameraShare, state.allowCameraShare) {
                if (it && !hasCameraPermission) {
                    requestCamPermission.launch(Manifest.permission.CAMERA)
                } else {
                    controller.updatePermissions(camera = it)
                }
            }
            PermissionRow(lang.allowRemoteCmd, state.allowRemoteCmd) {
                controller.updatePermissions(cmd = it)
            }
            PermissionRow(lang.allowOpenUrl, state.allowOpenUrl) {
                controller.updatePermissions(url = it)
            }
        }
        item {
            if (state.allowCameraShare && hasCameraPermission) {
                Text(lang.cameraReady, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(160.dp),
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        val executor = Executors.newSingleThreadExecutor()
                        val future = ProcessCameraProvider.getInstance(ctx)
                        future.addListener({
                            val provider = future.get()
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                            analysis.setAnalyzer(executor) { imageProxy ->
                                previewView.bitmap?.let { bmp ->
                                    controller.updateCameraFrame(bmp)
                                }
                                imageProxy.close()
                            }
                            runCatching {
                                provider.unbindAll()
                                provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_FRONT_CAMERA,
                                    preview,
                                    analysis
                                )
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    }
                )
            } else if (state.allowCameraShare) {
                Text(lang.cameraPermissionNeeded, color = MaterialTheme.colorScheme.error)
            }
        }
        item {
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { controller.setLanguagePreset(LanguageStrings.English) }) {
                    Text(lang.langPresetEn)
                }
                OutlinedButton(onClick = { controller.setLanguagePreset(LanguageStrings()) }) {
                    Text(lang.langPresetRu)
                }
            }
            TextButton(onClick = { controller.reloadLanguageFile() }) {
                Text(lang.reloadLangJson)
            }
        }
    }
}

@Composable
private fun PermissionRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun ChatTab(state: ClientUiState, controller: WsClientController) {
    val context = LocalContext.current
    val lang = state.lang
    var draftText by remember { mutableStateOf("") }
    var pendingFile by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var showCaptionDialog by remember { mutableStateOf(false) }
    var captionText by remember { mutableStateOf("") }
    var pendingDownloadBase64 by remember { mutableStateOf<String?>(null) }
    var saveBanner by remember { mutableStateOf<String?>(null) }

    val pickChatFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val read = readUriBytes(context, uri)
            if (read != null) {
                pendingFile = read
                captionText = draftText
                showCaptionDialog = true
            }
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { destUri: Uri? ->
        if (destUri != null && controller.writeDownloadedFile(destUri, pendingDownloadBase64)) {
            saveBanner = "${lang.savedTo}${destUri.lastPathSegment ?: destUri}"
        }
        pendingDownloadBase64 = null
    }

    if (showCaptionDialog && pendingFile != null) {
        AlertDialog(
            onDismissRequest = { showCaptionDialog = false; pendingFile = null },
            title = { Text("${lang.captionTitle} (${pendingFile!!.first})") },
            text = {
                OutlinedTextField(
                    value = captionText,
                    onValueChange = { captionText = it },
                    label = { Text(lang.captionPrompt) },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val (fn, bytes) = pendingFile!!
                    controller.sendChatFile(fn, bytes, captionText)
                    if (captionText == draftText) draftText = ""
                    showCaptionDialog = false
                    pendingFile = null
                }) { Text(lang.sendBtn) }
            },
            dismissButton = {
                TextButton(onClick = { showCaptionDialog = false; pendingFile = null }) { Text("Cancel") }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        saveBanner?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.messages, key = { it.id }) { item ->
                val bgColor = if (item.fromServer) Color(0xFFFEF3C7) else MaterialTheme.colorScheme.surfaceVariant
                val borderColor = if (item.fromServer) Color(0xFFF59E0B) else Color.Transparent
                val textColor = if (item.fromServer) Color(0xFF78350F) else MaterialTheme.colorScheme.onSurfaceVariant

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bgColor, RoundedCornerShape(10.dp))
                        .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    val prefix = if (item.fromServer) "★ " else ""
                    Text("$prefix${item.sender}", fontWeight = FontWeight.Bold, color = textColor, fontSize = 13.sp)
                    if (item.text.isNotBlank()) Text(item.text, color = textColor, modifier = Modifier.padding(top = 2.dp))
                    if (item.filename != null && item.dataBase64 != null) {
                        Text("${item.filename} (${item.size} B)", fontSize = 12.sp, color = textColor, modifier = Modifier.padding(top = 4.dp))
                        FilledTonalButton(
                            onClick = { pendingDownloadBase64 = item.dataBase64; saveAsLauncher.launch(item.filename) },
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(lang.downloadBtn)
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = { pickChatFile.launch(arrayOf("*/*")) }) {
                Icon(Icons.Default.AttachFile, contentDescription = lang.attachFileBtn)
            }
            OutlinedTextField(
                value = draftText,
                onValueChange = { draftText = it },
                placeholder = { Text(lang.sendPlaceholder) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = { controller.sendChatText(draftText); draftText = "" }) {
                Icon(Icons.Default.Send, contentDescription = lang.sendBtn)
            }
        }
    }
}

@Composable
private fun FilesTab(state: ClientUiState, controller: WsClientController) {
    val context = LocalContext.current
    val lang = state.lang
    var selectedFile by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    val pickUploadFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) selectedFile = readUriBytes(context, uri)
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pickUploadFile.launch(arrayOf("*/*")) }) {
                Text(selectedFile?.first ?: lang.attachFileBtn)
            }
            Button(
                onClick = { selectedFile?.let { (n, b) -> controller.uploadFileToServer(n, b); selectedFile = null } },
                enabled = selectedFile != null
            ) { Text(lang.sendToServerBtn) }
        }
        HorizontalDivider()
        Text(lang.receivedOffersTitle, fontWeight = FontWeight.Bold)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(state.files) { f ->
                Surface(tonalElevation = 1.dp, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(f.name, fontWeight = FontWeight.SemiBold)
                        Text("${f.size} B • ${f.path}", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

private fun readUriBytes(context: Context, uri: Uri): Pair<String, ByteArray>? {
    return runCatching {
        var name = "upload.bin"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx) ?: name
            }
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        name to bytes
    }.getOrNull()
}