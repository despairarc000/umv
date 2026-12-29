package com.umv.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private const val releases = "https://github.com/despairarc000/umv/releases"
private const val qaBuilds = "https://github.com/despairarc000/umv/actions/workflows/android.yml?query=branch%3Amain+is%3Asuccess"

/** Deliberately user-initiated, with no app-install permission, APK downloader or automatic installation. */
@Composable
fun UpdatesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val id = context.packageName
    @Suppress("DEPRECATION")
    val installed = remember(id) {
        val info = context.packageManager.getPackageInfo(id, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        "${info.versionName} ($code)"
    }
    var error by remember { mutableStateOf<String?>(null) }
    fun open(url: String) {
        error = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .exceptionOrNull()?.let { "Couldn't open a browser. Visit github.com/despairarc000/umv directly." }
    }
    BackHandler(onBack = onBack)
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Updates", style = MaterialTheme.typography.headlineMedium)
        Text("Installed: $installed\n$id")
        Text(when (id) {
            "com.umv.app.stable" -> "Stable releases update this vault in place when the signer matches and the version is newer."
            "com.umv.app.qa" -> "This is a QA build. A newer QA build can have a different signer. Stable installs separately with an empty library."
            else -> "This is the original channel. Stable installs alongside it, with a separate library."
        })
        Text("Keep your existing app and its data. If Android refuses an update, do not uninstall or clear the vault to force it.")
        Button(onClick = { open(releases) }) { Text("View stable releases") }
        Text("No compatible update is guaranteed. Only install a stable ZIP posted by the project. Android checks the signer before updating.")
        OutlinedButton(onClick = { open(qaBuilds) }) { Text("View QA builds") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedButton(onClick = onBack) { Text("Back") }
    }
}
