package com.umv.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ShareActivity : ComponentActivity() {
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme { Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text("Saving to your vault…")
                }
            }}
        }
        if (intent.action !in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) { finish(); return }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                var saved = 0; var duplicates = 0; var failed = 0
                val streams = linkedSetOf<Uri>()
                if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(streams::addAll)
                } else {
                    intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(streams::add)
                }
                val clip = intent.clipData
                val text = StringBuilder(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())
                if (clip != null) for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i).uri?.let(streams::add)
                    clip.getItemAt(i).text?.let { text.append(' ').append(it) }
                }
                VaultStore(applicationContext).use { store ->
                    fun attempt(operation: () -> Boolean) {
                        runCatching(operation).onSuccess { if (it) saved++ else duplicates++ }.onFailure { failed++ }
                    }
                    streams.forEach { uri ->
                        if (uri.scheme == "content") attempt { store.saveFile(uri, intent.type) }
                        else if (MediaRules.validUrl(uri.toString())) text.append(' ').append(uri)
                        else failed++
                    }
                    MediaRules.urls(text.toString()).forEach { url ->
                        attempt { store.saveUrl(url, intent.getStringExtra(Intent.EXTRA_SUBJECT)) }
                    }
                }
                if (saved + duplicates + failed == 0) "No supported media found"
                else "$saved saved · $duplicates duplicates · $failed failed"
            }
            Toast.makeText(this@ShareActivity, result, Toast.LENGTH_LONG).show()
            setResult(Activity.RESULT_OK)
            finish()
        }
    }
}
