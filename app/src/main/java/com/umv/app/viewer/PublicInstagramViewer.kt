package com.umv.app.viewer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.text.Html
import android.widget.TextView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The owner has to choose Load preview or Open on Instagram. No network call occurs on navigation,
 * editing or rotation. Markup lives only in this composition; the Following sync never reads it.
 */
@Composable
fun PublicInstagramViewer(input: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var address by remember(input) { mutableStateOf(input) }
    val target = remember(address) { InstagramTarget.parse(address) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("Public Instagram viewer", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = address, onValueChange = { address = it.take(2048) },
            label = { Text("Instagram handle or link") },
            placeholder = { Text("@username or a post link") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("umv_instagram_input")
        )
        if (target == null) {
            Text("Enter a profile, post, or Reel. Stories and private content are not supported.")
        } else key(target.canonicalUrl) {
            TargetPreview(target)
        }
    }
}

@Composable
private fun TargetPreview(target: InstagramTarget) {
    val context = LocalContext.current
    var request by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<InstagramCard?>(null) }
    var noHandler by remember { mutableStateOf(false) }
    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        result = withContext(Dispatchers.IO) { InstagramPreview.fetch(target) }
        loading = false
    }

    Text(target.canonicalUrl, style = MaterialTheme.typography.bodyMedium)
    Text("Load a text-only card supplied by Meta for this ${target.kind.label}. Meta receives the link and your network address. UMV doesn’t sign in, download media, or check these previews for new posts.",
        style = MaterialTheme.typography.bodySmall)
    if (result !is InstagramCard.Loaded) {
        Button(onClick = { loading = true; result = null; request++ }, enabled = !loading,
            modifier = Modifier.testTag("umv_instagram_preview")) {
            Text(if (loading) "Loading…" else if (request > 0) "Retry text preview" else "Load text preview")
        }
    }
    when (val card = result) {
        is InstagramCard.Loaded -> {
            val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
            Text("Instagram • text preview", style = MaterialTheme.typography.titleSmall)
            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 2.dp) {
                AndroidView(factory = { staticCard(it, card.html) }, update = { it.setTextColor(textColor) },
                    modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("umv_instagram_card"))
            }
        }
        is InstagramCard.Problem -> Text(card.detail, color = MaterialTheme.colorScheme.error)
        null -> Unit
    }
    OutlinedButton(onClick = {
        noHandler = !openOnInstagram(context, target)
    }, modifier = Modifier.testTag("umv_instagram_external")) { Text("Open on Instagram") }
    Text("Opens Instagram or your browser for photos, video and sign-in. Its own privacy settings apply.",
        style = MaterialTheme.typography.labelSmall)
    if (noHandler) Text("No app could open this link.", color = MaterialTheme.colorScheme.error)
}

private fun openOnInstagram(context: Context, target: InstagramTarget): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target.canonicalUrl))
        .addCategory(Intent.CATEGORY_BROWSABLE))
    true
} catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

/** TextView, not a browser: official fallback markup is rendered for display only. An image
 * tag is resolved to an empty local drawable; scripts, frames, audio, and video cannot execute. */
@Suppress("DEPRECATION")
internal fun staticCard(context: Context, html: String): TextView {
    val noImages = Html.ImageGetter { ColorDrawable(Color.TRANSPARENT).apply { setBounds(0, 0, 0, 0) } }
    val styled = if (Build.VERSION.SDK_INT >= 24)
        Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT, noImages, null)
        else Html.fromHtml(html, noImages, null)
    val content = android.text.SpannableString(styled).apply {
        getSpans(0, length, android.text.style.ClickableSpan::class.java).forEach { removeSpan(it) }
    }
    return TextView(context).apply {
        textSize = 16f
        // Only the separate, canonical Open button can navigate, not markup in a remote response.
        linksClickable = false
        autoLinkMask = 0
        movementMethod = null
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        text = content.ifBlank { "No text preview is available for this page. Open the original on Instagram." }
    }
}
