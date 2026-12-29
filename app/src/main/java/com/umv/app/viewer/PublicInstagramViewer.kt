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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.umv.app.ui.FirstReadSkeleton

/** Standalone single-page viewer, including specific post/Reel links from Library. Never a timeline. */
@Composable
internal fun PublicInstagramViewer(input: String, preview: PreviewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var address by rememberSaveable(input) { mutableStateOf(input) }
    val target = remember(address) { InstagramTarget.parse(address) }
    var noHandler by remember(address) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack, modifier=Modifier.heightIn(min=48.dp)) { Text("Back") }
        Text("Instagram preview", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(value = address, onValueChange = {
            val next=it.take(2048)
            if(InstagramTarget.parse(next)?.canonicalUrl!=target?.canonicalUrl) preview.clear()
            address=next
        }, label = { Text("Instagram handle or link") }, placeholder = { Text("@handle, post or Reel") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("umv_instagram_input"))
        if (target == null) {
            Text("Enter an Instagram handle or a link to one public page.")
        } else key(target.canonicalUrl) {
            InstagramDisplayCard(target, preview)
            OutlinedButton(onClick = { noHandler = !openOnInstagram(context, target) },
                modifier = Modifier.heightIn(min=48.dp).testTag("umv_instagram_external")) { Text("Open on Instagram") }
            if (noHandler) Text("No app could open this link.", color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Accept only canonical target-matched state. Do not read titles, links, images or account data from this card. */
@Composable
internal fun InstagramDisplayCard(target: InstagramTarget, preview: PreviewModel) {
    val state = preview.state.forPage(target.canonicalUrl)
    OutlinedCard(Modifier.fillMaxWidth().testTag("umv_profile_card_section")) {
        Column(Modifier.padding(14.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text("Public preview · Instagram", style=MaterialTheme.typography.titleSmall)
            when {
                state.loading -> FirstReadSkeleton("Loading public preview from Instagram")
                state.card is InstagramCard.Loaded -> {
                    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
                    key(target.canonicalUrl, state.card) {
                        AndroidView(factory={staticCard(it, state.card.html)}, update={it.setTextColor(textColor)},
                            modifier=Modifier.fillMaxWidth().testTag("umv_instagram_card"))
                    }
                }
                else -> {
                    val problem=state.card as? InstagramCard.Problem
                    Text(problem?.detail ?: "Load Meta’s text card. Meta receives the page link and your network address.",
                        style=MaterialTheme.typography.bodySmall,
                        modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                    if (problem != InstagramCard.Problem.LIMITED) {
                        TextButton(onClick={preview.load(target,retry=problem!=null)},
                            modifier=Modifier.heightIn(min=48.dp).testTag("umv_instagram_preview")) {
                            Text(if(problem==null) "Load public preview" else "Retry preview")
                        }
                    }
                }
            }
        }
    }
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
