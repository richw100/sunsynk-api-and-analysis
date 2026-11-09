package com.richw.sunsynk.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.richw.sunsynk.DataSourcesViewModel
import com.richw.sunsynk.SignInStep
import com.richw.sunsynk.SourceUi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataSourcesScreen(vm: DataSourcesViewModel, onBack: () -> Unit) {
    val sunsynk by vm.sunsynk.collectAsStateWithLifecycle()
    val fuse by vm.fuse.collectAsStateWithLifecycle()
    val indra by vm.indra.collectAsStateWithLifecycle()
    val eon by vm.eon.collectAsStateWithLifecycle()
    val electroverse by vm.electroverse.collectAsStateWithLifecycle()
    val backup by vm.backup.collectAsStateWithLifecycle()
    var evSignIn by remember { mutableStateOf(false) }
    if (evSignIn) {
        ElectroverseSignIn(
            onCookies = { raw -> vm.electroverseSignedIn(raw).also { if (it) evSignIn = false } },
            onDismiss = { evSignIn = false })
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Data sources") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SunsynkCard(vm, sunsynk)
            FuseCard(vm, fuse)
            IndraCard(vm, indra)
            EonCard(vm, eon)
            ElectroverseCard(vm, electroverse, onSignIn = { evSignIn = true })
            BackupCard(vm, backup)
        }
    }
}

@Composable
private fun SourceCard(title: String, subtitle: String, ui: SourceUi, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
            Text(ui.summary, style = MaterialTheme.typography.bodyMedium)
            content()
            if (ui.busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (ui.progress.isNotBlank()) Text(ui.progress, style = MaterialTheme.typography.bodySmall)
            }
            if (ui.message.isNotBlank()) Text(ui.message, style = MaterialTheme.typography.bodySmall)
            ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun BackupCard(vm: DataSourcesViewModel, ui: SourceUi) {
    var keyId by rememberSaveable { mutableStateOf(vm.backupKeyId) }
    var secret by remember { mutableStateOf("") }
    var bucket by rememberSaveable { mutableStateOf(vm.backupBucket) }
    var region by rememberSaveable { mutableStateOf(vm.backupRegion) }
    var monthly by rememberSaveable { mutableStateOf(vm.backupMonthly) }
    var editing by rememberSaveable { mutableStateOf(ui.step != SignInStep.SIGNED_IN) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val f = vm.backupImport(uri)
        f["accessKeyId"]?.let { keyId = it }
        f["secretAccessKey"]?.let { secret = it }
        f["bucket"]?.let { bucket = it }
        f["region"]?.let { region = it }
    }
    SourceCard(
        "Backup to S3",
        "Zips this phone's downloaded data, inverter data and settings and uploads it to your S3 bucket " +
            "under ${com.richw.sunsynk.backup.PhoneBackup.PREFIX}, keeping the newest " +
            "${com.richw.sunsynk.backup.PhoneBackup.KEEP}. Use an access key that can only reach that folder.",
        ui,
    ) {
        if (ui.step == SignInStep.SIGNED_IN && !editing) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Back up monthly (on Wi-Fi)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(monthly, { monthly = it; vm.backupSetMonthly(it) })
            }
            Button(onClick = vm::backupNow, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Back up now")
            }
            TextButton(onClick = { editing = true }, enabled = !ui.busy) { Text("Change key or bucket") }
        } else {
            OutlinedButton(onClick = { picker.launch(arrayOf("text/*", "application/json", "application/octet-stream")) },
                modifier = Modifier.fillMaxWidth()) { Text("Import access-key file (.csv / .json)") }
            OutlinedTextField(keyId, { keyId = it }, label = { Text("Access key ID") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            OutlinedTextField(secret, { secret = it }, singleLine = true,
                label = { Text(if (ui.step == SignInStep.SIGNED_IN) "Secret access key (blank = keep)" else "Secret access key") },
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(bucket, { bucket = it }, label = { Text("Bucket") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            OutlinedTextField(region, { region = it }, label = { Text("Region") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.backupSave(keyId, secret, bucket, region); secret = ""; editing = false },
                enabled = keyId.isNotBlank() && bucket.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Save") }
            if (ui.step == SignInStep.SIGNED_IN) TextButton(onClick = { editing = false }) { Text("Cancel") }
        }
    }
}

@Composable
private fun SunsynkCard(vm: DataSourcesViewModel, ui: SourceUi) {
    var username by rememberSaveable { mutableStateOf(vm.sunsynkUser) }
    var password by remember { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    SourceCard(
        "Sunsynk — inverter",
        "PV, load, battery and grid every 5 minutes: the data every analysis is built on. " +
            "Downloaded days are cached, so the analysis only reads them from the phone.",
        ui,
    ) {
        if (ui.step == SignInStep.SIGNED_IN && !editing) {
            Text("Signed in as ${vm.sunsynkUser}", style = MaterialTheme.typography.bodySmall)
            Button(onClick = vm::sunsynkDownload, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Download inverter data")
            }
            TextButton(onClick = { editing = true }, enabled = !ui.busy) { Text("Change account") }
        } else {
            OutlinedTextField(username, { username = it }, label = { Text("Username (email)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.sunsynkSignIn(username, password); editing = false },
                enabled = !ui.busy && username.isNotBlank() && password.isNotBlank(),
                modifier = Modifier.fillMaxWidth()) { Text("Sign in") }
            if (editing) TextButton(onClick = { editing = false }) { Text("Cancel") }
        }
    }
}

@Composable
private fun FuseCard(vm: DataSourcesViewModel, ui: SourceUi) {
    var phone by rememberSaveable { mutableStateOf(vm.fusePhone) }
    var code by rememberSaveable { mutableStateOf("") }
    SourceCard(
        "Fuse Energy — export meter",
        "Your SEG supplier's smart-meter export, compared with the inverter's export estimate.",
        ui,
    ) {
        when (ui.step) {
            SignInStep.SIGNED_IN -> {
                Button(onClick = vm::fuseDownload, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Download meter data")
                }
                TextButton(onClick = { vm.fuseSendCode(phone) }, enabled = !ui.busy && phone.isNotBlank()) {
                    Text("Sign in again")
                }
            }
            else -> {
                OutlinedTextField(phone, { phone = it }, label = { Text("Phone (+447…)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                Button(onClick = { vm.fuseSendCode(phone) }, enabled = !ui.busy && phone.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()) { Text("Text me a sign-in code") }
                if (ui.step == SignInStep.AWAITING_CONFIRMATION) {
                    OutlinedTextField(code, { code = it }, label = { Text("SMS code") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth())
                    Button(onClick = { vm.fuseVerify(code) }, enabled = !ui.busy && code.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()) { Text("Sign in") }
                }
            }
        }
    }
}

@Composable
private fun IndraCard(vm: DataSourcesViewModel, ui: SourceUi) {
    var email by rememberSaveable { mutableStateOf(vm.indraEmail) }
    var link by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    SourceCard(
        "Indra — EV charger",
        "Car charging happens beyond the inverter's CT, so Sunsynk never sees it. Once downloaded, " +
            "it is added to load and import when EV charging is ON in Config.",
        ui,
    ) {
        when (ui.step) {
            SignInStep.SIGNED_IN -> {
                Button(onClick = vm::indraDownload, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Download charging history")
                }
                TextButton(onClick = { vm.indraSendLink(email) }, enabled = !ui.busy && email.isNotBlank()) {
                    Text("Sign in again")
                }
            }
            else -> {
                OutlinedTextField(email, { email = it }, label = { Text("Indra account email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                Button(onClick = { vm.indraSendLink(email) }, enabled = !ui.busy && email.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()) { Text("Email me a sign-in link") }
                if (ui.step == SignInStep.AWAITING_CONFIRMATION) {
                    Text(
                        "In the email, long-press the link and copy it, then paste it here. " +
                            "(If you tapped it and the Indra app opened, just press Sign in.)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(link, { link = it }, label = { Text("Sign-in link") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            TextButton(onClick = { link = clipboard.getText()?.text ?: link }) { Text("Paste") }
                        })
                    Button(onClick = { vm.indraFinish(link) }, enabled = !ui.busy,
                        modifier = Modifier.fillMaxWidth()) { Text("Sign in") }
                }
            }
        }
    }
}

@Composable
private fun EonCard(vm: DataSourcesViewModel, ui: SourceUi) {
    var signInUrl by remember { mutableStateOf<String?>(null) }
    var pasted by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    SourceCard(
        "E.ON Next — import, export and gas meters",
        "Half-hourly smart-meter readings and your bills. Gas is used in the Tariffs tab's overall " +
            "comparison; your password is typed into E.ON's own sign-in page and never seen by this app.",
        ui,
    ) {
        if (ui.step == SignInStep.SIGNED_IN) {
            Button(onClick = vm::eonDownload, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Download meter data and bills")
            }
        }
        val label = if (ui.step == SignInStep.SIGNED_IN) "Sign in again" else "Sign in to E.ON Next"
        if (ui.step == SignInStep.SIGNED_IN) {
            TextButton(onClick = { signInUrl = vm.eonSignInUrl() }, enabled = !ui.busy) { Text(label) }
        } else {
            Button(onClick = { signInUrl = vm.eonSignInUrl() }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text(label)
            }
        }
        if (signInUrl != null && ui.step != SignInStep.SIGNED_IN) {
            Text("If the sign-in page closed without signing you in (e.g. the E.ON app opened instead), " +
                "copy the callback URL and paste it here.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(pasted, { pasted = it }, label = { Text("Callback URL") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = { TextButton(onClick = { pasted = clipboard.getText()?.text ?: pasted }) { Text("Paste") } })
            Button(onClick = { vm.eonFinish(pasted) }, enabled = !ui.busy && pasted.isNotBlank(),
                modifier = Modifier.fillMaxWidth()) { Text("Finish sign-in") }
        }
    }
    signInUrl?.let { url ->
        EonSignInDialog(url,
            onCallback = { cb -> vm.eonFinish(cb); signInUrl = null },
            onDismiss = { signInUrl = null })
    }
}

/** E.ON's Auth0 sign-in page in a WebView. Auth0 finishes by redirecting to the E.ON Next app's
 *  scheme; we catch that navigation and hand the URL (with the code) back instead. */
@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EonSignInDialog(url: String, onCallback: (String) -> Unit, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("E.ON Next sign-in", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
                androidx.compose.ui.viewinterop.AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        android.webkit.WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = object : android.webkit.WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: android.webkit.WebView,
                                                                      request: android.webkit.WebResourceRequest): Boolean {
                                    val target = request.url.toString()
                                    if (target.startsWith(com.richw.sunsynk.api.EonClient.REDIRECT_SCHEME + "://")) {
                                        onCallback(target)
                                        return true
                                    }
                                    return false
                                }
                            }
                            loadUrl(url)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ElectroverseCard(vm: DataSourcesViewModel, ui: SourceUi, onSignIn: () -> Unit) {
    SourceCard(
        "Electroverse — public charging",
        "Your public charging receipts, for the EV tab. Sign in on Electroverse's own page (magic link, " +
            "Google or password); the app keeps the session, never your password.",
        ui,
    ) {
        if (ui.step == SignInStep.SIGNED_IN) {
            Button(onClick = vm::electroverseDownload, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Download charging receipts")
            }
            TextButton(onClick = onSignIn, enabled = !ui.busy) { Text("Sign in again") }
        } else {
            Button(onClick = onSignIn, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Sign in to Electroverse")
            }
        }
    }
}

private const val ELECTROVERSE_UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
    "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

/** Electroverse's own log-in page in a full-screen WebView (not a Dialog). Google sign-in opens
 *  in a pop-up window, shown on top as a second WebView (as ElectroFind does); when it closes the
 *  session cookies are polled for. A magic link from the email can be pasted and opened here. */
@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ElectroverseSignIn(onCookies: (String?) -> Boolean, onDismiss: () -> Unit) {
    var link by remember { mutableStateOf("") }
    var web by remember { mutableStateOf<android.webkit.WebView?>(null) }
    var popup by remember { mutableStateOf<android.webkit.WebView?>(null) }
    val clipboard = LocalClipboardManager.current
    val handler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    androidx.activity.compose.BackHandler(onBack = { if (popup != null) popup = null else onDismiss() })

    fun check(): Boolean {
        val cm = android.webkit.CookieManager.getInstance()
        cm.flush()
        return onCookies(cm.getCookie(com.richw.sunsynk.api.ElectroverseClient.SITE))
    }
    fun poll(attempt: Int = 0) {
        if (attempt > 20 || check()) return
        handler.postDelayed({ poll(attempt + 1) }, 500)
    }
    fun android.webkit.WebView.setUp() {
        // A wrap-content WebView makes the page's 100vh = 0, and the page then lays itself out to nothing.
        layoutParams = android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.userAgentString = ELECTROVERSE_UA          // as ElectroFind; Google refuses the WebView default
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: android.webkit.WebView, url: String) { check() }
            // A single-page app: sign-in can finish without a full page load.
            override fun doUpdateVisitedHistory(view: android.webkit.WebView, url: String, isReload: Boolean) {
                if ("electroverse.com" in url && "log-in" !in url) check()
            }
        }
        webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onCreateWindow(view: android.webkit.WebView, isDialog: Boolean, isUserGesture: Boolean,
                                        resultMsg: android.os.Message): Boolean {
                val child = android.webkit.WebView(view.context).apply { setUp() }
                popup = child
                (resultMsg.obj as android.webkit.WebView.WebViewTransport).webView = child
                resultMsg.sendToTarget()
                return true
            }
            override fun onCloseWindow(window: android.webkit.WebView) {
                popup = null
                poll()
            }
        }
    }

    Surface(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.fillMaxSize()) {
            Column {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Electroverse sign-in", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
                Text("Sign in with Google, Apple or your password below. Using a magic link instead? Long-press the " +
                    "link in the email, copy it, then paste and open it here.",
                    Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    OutlinedTextField(link, { link = it }, Modifier.weight(1f), label = { Text("Sign-in link") }, singleLine = true,
                        trailingIcon = { TextButton(onClick = { link = clipboard.getText()?.text ?: link }) { Text("Paste") } })
                    TextButton(onClick = { web?.loadUrl(link.trim()) }, enabled = link.trim().startsWith("https://")) { Text("Open") }
                }
                androidx.compose.ui.viewinterop.AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                        android.webkit.WebView(ctx).apply {
                            setUp()
                            loadUrl(com.richw.sunsynk.api.ElectroverseClient.LOGIN_URL)
                            web = this
                        }
                    },
                )
            }
            // Google's sign-in pop-up, on top of the page while it is open.
            popup?.let { p ->
                androidx.compose.ui.viewinterop.AndroidView(modifier = Modifier.fillMaxSize(), factory = { p })
            }
        }
    }
}
