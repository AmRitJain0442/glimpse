package ai.glimpse.ui

import ai.glimpse.a11y.wake.GlimpseControllerHolder
import ai.glimpse.ui.components.PrimaryButton
import ai.glimpse.ui.components.SecondaryButton
import ai.glimpse.ui.components.GlimpseFieldShape
import ai.glimpse.ui.components.NoteFrame
import ai.glimpse.ui.components.glimpseTextFieldColors
import ai.glimpse.ui.theme.Glimpse
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction

/**
 * "Ask Glimpse": a text box for requests. Dictate into it with the Wispr Flow app's floating
 * bubble (your own Wispr Flow account, no API key needed) or type. Glimpse then handles the text
 * exactly as if you had spoken it: questions are answered aloud, errands keep every money gate.
 */
@Composable
fun AskGlimpseCard() {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }

    fun send(value: String = text) {
        val request = value.trim()
        if (request.isEmpty()) { status = "Type or dictate a request first."; return }
        val controller = GlimpseControllerHolder.controller
        if (controller == null) {
            status = "Turn on the Glimpse service in Setup first."
            return
        }
        controller.submitTypedRequest(request, source = "ask-box")
        status = "Asked: $request. Glimpse will answer out loud."
        if (value == text) text = ""
    }

    Column(verticalArrangement = Arrangement.spacedBy(Glimpse.spacing.m)) {
        Text("Ask Glimpse", style = MaterialTheme.typography.titleMedium, color = Glimpse.colors.onBackground, modifier = Modifier.semantics { heading() })
        Text(
            "Type a request, or tap the box and dictate with the Wispr Flow bubble. Then tap Ask. Glimpse answers out loud.",
            style = MaterialTheme.typography.bodyMedium, color = Glimpse.colors.onSurfaceVariant,
        )
        OutlinedTextField(
            colors = glimpseTextFieldColors(), shape = GlimpseFieldShape,
            value = text,
            onValueChange = { text = it },
            label = { Text("Your request") },
            placeholder = { Text("Is there a wallet in front of me?") },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Your request for Glimpse" },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            minLines = 2,
        )
        PrimaryButton(text = "Ask", accessibilityLabel = "Ask Glimpse", onClick = { send() })
        SecondaryButton(text = "Start Live View", onClick = { send("start live view") })
        SecondaryButton(
            text = "Start Read Mode",
            accessibilityLabel = "Start read mode: the camera stays open and Glimpse reads out any text in front of it.",
            onClick = { send("read mode") },
        )
        SecondaryButton(
            text = "Start Walk Mode",
            accessibilityLabel = "Start walk mode: camera and walking directions together. Type a place first to walk there.",
            onClick = { send(text.trim().takeIf { it.isNotEmpty() }?.let { "walk mode to $it" } ?: "walk mode") },
        )
        SecondaryButton(
            text = "Get Wispr Flow",
            accessibilityLabel = "Open Wispr Flow in the Play Store",
            onClick = {
                val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=Wispr%20Flow&c=apps"))
                try {
                    context.startActivity(market)
                } catch (_: ActivityNotFoundException) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wisprflow.ai/android")))
                }
            },
        )
        status?.let {
            NoteFrame(isError = !it.startsWith("Asked")) {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = Glimpse.colors.onBackground,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}
