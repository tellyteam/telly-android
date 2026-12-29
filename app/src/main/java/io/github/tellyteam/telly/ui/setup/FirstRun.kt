package io.github.tellyteam.telly.ui.setup

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tellyteam.telly.data.sync.SyncJoin
import io.github.tellyteam.telly.ui.DeviceKind
import io.github.tellyteam.telly.ui.components.QrCode
import io.github.tellyteam.telly.ui.home.PillButton
import io.github.tellyteam.telly.ui.theme.Telly
import io.github.tellyteam.telly.ui.theme.TellyWordmark
import io.github.tellyteam.telly.ui.theme.TvTextField
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The first run's and setup's page: one column, the same on every device, scrolling on a phone. */
@Composable
internal fun FirstRunPage(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = if (DeviceKind.isTv(LocalContext.current)) 32.dp else 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
    }
}

@Composable
internal fun FirstRunTitle(text: String) = Text(text, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Telly.Text)

/** One line of a list: the words keep clear of the dot when they wrap. */
@Composable
private fun Point(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.padding(top = 8.dp).size(5.dp).background(Telly.Muted, CircleShape))
        Text(text, fontSize = 16.sp, color = Telly.Text)
    }
}

/**
 * The first screen, the same words as on iPhone and LG: what telly is, and the two ways in.
 * Joining other devices waits with Sync for the hidden switch until telly Plus is on sale.
 */
@Composable
fun WelcomeScreen(canJoin: Boolean, onSetUp: () -> Unit, onJoin: () -> Unit) {
    val first = remember { FocusRequester() }
    FirstRunPage {
        TellyWordmark(fontSize = 40.sp)
        FirstRunTitle("Welcome to telly")
        Text("Watch the TV you already pay for, on all your devices.", fontSize = 18.sp, color = Telly.Muted)
        Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "No ads, no accounts, no tracking.",
                "Your login is never part of sync, and goes to another device only when you send it.",
                "Pick up where you left off on your other devices.",
            ).forEach { Point(it) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Set up telly", primary = true, onClick = onSetUp, modifier = Modifier.focusRequester(first))
            if (canJoin) PillButton("I use telly on another device", primary = false, onClick = onJoin)
        }
        Text("telly doesn't come with any channels: you'll need a TV provider.", fontSize = 13.sp, color = Telly.Faint)
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/**
 * Joining the household's other devices: this device shows a QR code for a phone or tablet in the
 * household to scan (nothing to type with a remote), or takes another device's code. The phone can
 * send a provider too: it goes on to setup's summary to check, held in memory only ([onReceived]).
 */
@Composable
fun JoinScreen(
    collect: suspend (SyncJoin) -> SyncJoin.Message?,
    onLink: suspend (String) -> String?,
    onReceived: (SyncJoin.Message) -> Unit,
    onSetUp: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    var typing by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var linking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }

    fun link(withCode: String) {
        linking = true
        error = null
        scope.launch {
            error = onLink(withCode)
            linking = false
        }
    }

    // While the QR code shows, the relay is asked every 3 seconds whether anything has been left.
    // A link code alone links here; a provider (with or without a code) goes to setup, which links
    // with the code first and then shows the provider's summary to check.
    val join = rememberJoinCode(
        label = "join",
        active = !linking,
        collect = collect,
        onMessage = { m ->
            val withCode = m.code
            if (m.provider != null) onReceived(m) else if (withCode != null) link(withCode)
        },
        onError = { error = it },
    )

    FirstRunPage {
        FirstRunTitle("Join your other devices")
        Text("Syncing is part of telly Plus. Without it, each device keeps its own progress.", fontSize = 16.sp, color = Telly.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            QrCode(join.url, size = 170.dp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Text(
                    "On your phone or tablet, open telly and go to Settings → Set up a TV. It can send your provider's details too, so there's nothing to type here.",
                    fontSize = 16.sp,
                    color = Telly.Muted,
                )
                Text(if (linking) "Linking…" else "Waiting for your other device…", fontSize = 14.sp, color = Telly.Faint)
            }
        }
        Text("Or use another device's code, from Settings → Sync → Show code.", fontSize = 14.sp, color = Telly.Muted, modifier = Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            PillButton("I have a code", primary = false, onClick = { typing = !typing }, modifier = Modifier.focusRequester(first))
            PillButton("Set up without syncing", primary = false, onClick = onSetUp)
            PillButton("Back", primary = false, onClick = onBack)
        }
        if (typing) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                TvTextField("Code, e.g. ABCD-EFGH-JKMN-PQRS", code, KeyboardType.Ascii, modifier = Modifier.widthIn(max = 380.dp)) { code = it }
                PillButton(if (linking) "Linking…" else "Link", primary = true, onClick = { if (!linking && code.isNotBlank()) link(code) })
            }
        }
        error?.let { Text(it, fontSize = 14.sp, color = Telly.Error) }
        Text(
            "Provider logins are never part of sync. Send yours from your phone when you link, sealed so only this device can read it, or sign in on this device next.",
            fontSize = 13.sp,
            color = Telly.Faint,
        )
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/**
 * telly Plus, offered once after the first proper watch, over Home. A TV shows a QR code for the
 * checkout on a phone; a phone opens the checkout itself.
 */
@Composable
fun PlusOfferScreen(checkout: suspend () -> String, refresh: suspend () -> Unit, plusOn: Boolean, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val phone = remember { DeviceKind.isTouch(context) }
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(plusOn) { if (plusOn) onClose() }
    val done = remember { FocusRequester() }
    // While the TV's QR code shows, the relay is asked every few seconds whether the payment's come
    // through. Get telly Plus has gone, so focus moves to Done.
    LaunchedEffect(link) {
        if (link == null) return@LaunchedEffect
        runCatching { done.requestFocus() }
        repeat(120) { delay(5_000); refresh() }
    }

    fun get() {
        if (asking) return
        asking = true
        error = null
        scope.launch {
            try {
                val url = checkout()
                if (phone) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) else link = url
            } catch (e: Exception) {
                error = e.message ?: "Couldn't get a link."
            }
            asking = false
        }
    }

    Box(Modifier.fillMaxSize().background(Telly.Background)) {
        FirstRunPage {
            FirstRunTitle("telly Plus")
            Text("Pick up where you left off on your other devices: your phone, tablet and other TVs.", fontSize = 18.sp, color = Telly.Muted)
            Text("Free for 3 days, then £4.99 a year, for every device in your household. Everything else in telly stays free.", fontSize = 16.sp, color = Telly.Text)
            val shown = link
            if (shown != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    QrCode(shown, size = 170.dp)
                    Text(
                        "Scan with your phone to get telly Plus. Paddle takes the payment; telly turns on here once it's done.",
                        fontSize = 15.sp,
                        color = Telly.Muted,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (shown == null) PillButton(if (asking) "Getting a link…" else "Get telly Plus", primary = true, onClick = ::get, modifier = Modifier.focusRequester(first))
                PillButton(if (shown == null) "Not now" else "Done", primary = false, onClick = onClose, modifier = Modifier.focusRequester(done))
            }
            error?.let { Text(it, fontSize = 14.sp, color = Telly.Error) }
            Text("You'll find it later in Settings → Sync.", fontSize = 13.sp, color = Telly.Faint)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}
