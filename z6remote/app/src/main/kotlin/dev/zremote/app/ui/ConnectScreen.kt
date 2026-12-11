package dev.zremote.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.em
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import dev.zremote.app.R

/** Paramètres saisis pour la connexion Wi-Fi. */
data class WifiRequest(val ssid: String, val host: String, val passphrase: String, val routerMode: Boolean)

/**
 * Connexion : le câble USB s'il est branché (le plus simple), sinon le Wi-Fi du boîtier en connexion
 * directe, guidé une étape par écran à la manière de l'appli Nikon (boîtier, réseau, clé), puis
 * reconnexion d'un appui ; la démo en dernier recours.
 */
@Composable
fun ConnectScreen(
    ui: ConnectUi,
    onConnect: (WifiRequest) -> Unit,
    onDemo: () -> Unit = {},
    onSony: () -> Unit = {},
    onUsb: () -> Unit = {},
    onScan: () -> Unit = {},
    onForget: () -> Unit = {},
    onShareLog: () -> Unit = {},
    onRedoPairing: () -> Unit = {},
    passphrase: TextFieldState = rememberTextFieldState(),
) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Text(stringResource(R.string.app_name).uppercase(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = DisplayFont, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold, letterSpacing = 0.14.em), color = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(R.string.app_tagline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Titre expressif et diaphragme dans une forme festonnée
            Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.connect_title), Modifier.weight(1f), style = MaterialTheme.typography.displaySmall)
                Box(Modifier.size(84.dp).clip(ScallopShape()).background(Amber), contentAlignment = Alignment.Center) {
                    ApertureMark(40.dp, MaterialTheme.colorScheme.onPrimary)
                }
            }
            Spacer(Modifier.height(16.dp))
            // Marque du boîtier, dès le lancement : Nikon (cet écran) ou Sony RX10 IV (son propre écran)
            CameraBrandSwitch(sony = false, onNikon = {}, onSony = onSony, enabled = !ui.connecting)
            Spacer(Modifier.height(16.dp))

            // Bento : les trois façons de commencer ; le câble branché passe en tête
            val usbName = ui.usbCamera
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                color = if (usbName != null) MaterialTheme.colorScheme.primaryContainer else Graphite.mid) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(if (usbName != null) Amber.copy(alpha = 0.18f) else Graphite.highest),
                            contentAlignment = Alignment.Center) {
                            Icon(ZIcons.Usb, null, Modifier.size(24.dp), tint = if (usbName != null) Amber else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(stringResource(R.string.connect_usb_title), style = MaterialTheme.typography.titleMedium)
                            Text(if (usbName != null) stringResource(R.string.usb_detected, usbName) else stringResource(R.string.connect_usb_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (usbName != null) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (usbName != null) {
                        ZButton(stringResource(R.string.usb_offer_accept), onUsb, Modifier.padding(top = 12.dp).fillMaxWidth().height(52.dp),
                            enabled = !ui.connecting, primary = true)
                    }
                }
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BentoTile(ZIcons.Wifi, stringResource(R.string.connect_wifi_tile), stringResource(R.string.connect_wifi_sub), active = true, onClick = null)
                BentoTile(ZIcons.Play, stringResource(R.string.connect_demo), stringResource(R.string.connect_demo_sub), active = false,
                    onClick = onDemo.takeIf { !ui.connecting })
            }
            Spacer(Modifier.height(20.dp))

            WifiPanel(ui, onConnect, onScan, onForget, passphrase, onShareLog, onRedoPairing)
            Text(stringResource(R.string.demo_hint), Modifier.padding(top = 16.dp, start = 8.dp, end = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Choix du boîtier en tête des écrans de connexion : Nikon (Wi-Fi direct, câble, démo) ou Sony RX10 IV (Camera
 * Remote API, expérimental). Même sélecteur sur les deux écrans : on passe de l'un à l'autre d'un toucher.
 */
@Composable
internal fun CameraBrandSwitch(sony: Boolean, onNikon: () -> Unit, onSony: () -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth().testTag("camera-brand"), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BrandCell(stringResource(R.string.brand_nikon), stringResource(R.string.brand_nikon_sub), !sony, enabled, onNikon, "brand-nikon")
        BrandCell(stringResource(R.string.connect_sony), stringResource(R.string.connect_sony_sub), sony, enabled, onSony, "brand-sony")
    }
}

/** Case du choix du boîtier : contour ambre quand elle est choisie ; la toucher n'a d'effet que sur l'autre. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.BrandCell(title: String, sub: String, chosen: Boolean, enabled: Boolean, onClick: () -> Unit, tag: String) {
    Surface(onClick = { if (!chosen) onClick() }, enabled = enabled, modifier = Modifier.weight(1f).testTag(tag)
        .semantics { selected = chosen }, shape = MaterialTheme.shapes.large,
        color = if (chosen) Color(0xFF2B2410) else Graphite.mid, border = if (chosen) BorderStroke(2.dp, Amber) else null) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (chosen) Amber else MaterialTheme.colorScheme.onSurface)
            Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Tuile du bento : icône en haut, titre et sous-titre en bas ; contour ambre quand elle est la voie active. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.BentoTile(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, active: Boolean, onClick: (() -> Unit)?) {
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(16.dp).height(80.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(icon, null, Modifier.size(24.dp), tint = if (active) Amber else MaterialTheme.colorScheme.onSurfaceVariant)
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val color = if (active) Color(0xFF2B2410) else Graphite.mid
    val border = if (active) BorderStroke(2.dp, Amber) else null
    if (onClick != null) Surface(onClick = onClick, modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.extraLarge, color = color, border = border) { content() }
    else Surface(Modifier.weight(1f), shape = MaterialTheme.shapes.extraLarge, color = color, border = border) { content() }
}

/**
 * Wi-Fi : boîtier déjà connu → carte de reconnexion d'un appui ; sinon assistant en trois écrans
 * (préparer le boîtier, choisir son réseau, saisir sa clé). Mode routeur dans les options avancées.
 */
@Composable
private fun WifiPanel(ui: ConnectUi, onConnect: (WifiRequest) -> Unit, onScan: () -> Unit, onForget: () -> Unit, passphrase: TextFieldState,
    onShareLog: () -> Unit = {}, onRedoPairing: () -> Unit = {}) {
    var ssid by rememberSaveable(ui.ssid) { mutableStateOf(ui.ssid) }
    var host by rememberSaveable(ui.host) { mutableStateOf(ui.host) }
    var router by rememberSaveable(ui.routerMode) { mutableStateOf(ui.routerMode) }
    var advanced by rememberSaveable { mutableStateOf(ui.routerMode) }
    // Assistant tant qu'aucun boîtier n'est connu, ou à la demande (« Autre boîtier »)
    var wizard by rememberSaveable(ui.ssid) { mutableStateOf(ui.ssid.isBlank()) }
    var step by rememberSaveable(ui.ssid) { mutableIntStateOf(0) }
    val connect = { key: String -> onConnect(WifiRequest(ssid.trim(), host.trim(), key, router)) }

    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = Graphite.mid) {
        Column(Modifier.padding(16.dp).animateContentSize()) {
            when {
                router -> RouterForm(ui, host, { host = it }) { connect("") }
                !wizard -> SavedCamera(ui, passphrase, onReconnect = { connect(passphrase.text.toString()) },
                    onOther = { wizard = true; step = 0; ssid = ""; passphrase.clearText() }, onForget = onForget)
                else -> {
                    Text(stringResource(R.string.connect_wifi_title), style = MaterialTheme.typography.titleLarge)
                    StepProgress(step, 3, Modifier.padding(top = 10.dp, bottom = 14.dp))
                    AnimatedContent(step, label = "wifi-step", transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally { it * dir / 4 } + fadeIn()) togetherWith (slideOutHorizontally { -it * dir / 4 } + fadeOut())
                    }) { s ->
                        when (s) {
                            0 -> PrepareStep { step = 1 }
                            1 -> NetworkStep(ui, ssid, { ssid = it }, onScan, onBack = { step = 0 }, onNext = { step = 2 })
                            else -> KeyStep(ui, ssid, passphrase, onBack = { step = 1 }) { connect(passphrase.text.toString()) }
                        }
                    }
                }
            }
            if (ui.error != null && (router || !wizard || step == 2)) ErrorHelp(ui.error, ui.log, onShareLog, onRedoPairing)
            ZButton(stringResource(R.string.connect_advanced), { advanced = !advanced }, Modifier.padding(top = 6.dp), quiet = true)
            AnimatedVisibility(advanced) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ZChoices(listOf(MenuOption(stringResource(R.string.connect_router), router) { router = !router }))
                    if (!router) ZField(stringResource(R.string.connect_host), host, { host = it }, keyboard = KeyboardType.Uri)
                }
            }
        }
    }
}

/** « Étape n sur N » et barre segmentée. */
@Composable
private fun StepProgress(step: Int, count: Int, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(stringResource(R.string.wifi_step_of, step + 1, count), style = CapsLabel, color = Amber)
        Row(Modifier.padding(top = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(count) { i ->
                val c by animateColorAsState(if (i <= step) Amber else Graphite.highest, label = "seg")
                Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(c))
            }
        }
    }
}

/** Titre d'étape et explication courte. */
@Composable
private fun StepHeader(title: String, sub: String?) {
    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
    if (sub != null) Text(sub, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Écran 1 : les menus du boîtier à parcourir, puis ce qu'il affichera. */
@Composable
private fun PrepareStep(onDone: () -> Unit) {
    Column {
        StepHeader(stringResource(R.string.wifi_prepare_title), stringResource(R.string.wifi_prepare_sub))
        Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            CameraStep(1, stringResource(R.string.wifi_prepare_1), listOf("MENU") + listOf(R.string.menu_network, R.string.menu_connect_pc,
                R.string.menu_network_settings, R.string.menu_create_profile).map { stringResource(it) }, null)
            CameraStep(2, stringResource(R.string.wifi_prepare_2), emptyList(), stringResource(R.string.wifi_prepare_2_sub))
            CameraStep(3, stringResource(R.string.wifi_prepare_3), listOf(R.string.menu_connect_pc, R.string.menu_enable).map { stringResource(it) },
                stringResource(R.string.wifi_prepare_3_sub))
        }
        ZNote(stringResource(R.string.wifi_prepare_note), Modifier.padding(top = 12.dp))
        CameraLcd(Modifier.padding(top = 16.dp))
        ZButton(stringResource(R.string.wifi_prepare_done), onDone, Modifier.padding(top = 16.dp).fillMaxWidth().height(56.dp), primary = true)
    }
}

/** Une étape sur le boîtier : numéro, consigne, chemin de menus en pastilles. */
@Composable
private fun CameraStep(n: Int, text: String, path: List<String>, sub: String?) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(Amber.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Text("$n", style = MaterialTheme.typography.labelLarge, color = Amber)
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            if (path.isNotEmpty()) MenuPath(path, Modifier.padding(top = 6.dp))
            if (sub != null) Text(sub, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Chemin de menus du boîtier : MENU › Réseau › … (dernier élément en ambre). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MenuPath(items: List<String>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { i, label ->
            val last = i == items.lastIndex
            Text(label, Modifier.clip(RoundedCornerShape(8.dp)).background(if (last) Amber.copy(alpha = 0.16f) else Graphite.highest)
                .padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = if (last) Amber else MaterialTheme.colorScheme.onSurface)
            if (!last) Icon(ZIcons.ChevronRight, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Écran du boîtier tel qu'il apparaîtra : nom du réseau et clé, à laisser affiché. */
@Composable
private fun CameraLcd(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.Black)
        .border(1.dp, Graphite.highest, RoundedCornerShape(18.dp)).padding(16.dp)) {
        Text(stringResource(R.string.wifi_lcd_caption).uppercase(), style = CapsLabel, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ZIcons.Wifi, null, Modifier.size(18.dp), tint = Amber)
            Text("SSID", Modifier.padding(start = 8.dp).width(48.dp), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Z6III_••••••", fontFamily = ValueFont, style = MaterialTheme.typography.titleMedium)
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp))
            Text(stringResource(R.string.wifi_lcd_key), Modifier.padding(start = 8.dp).width(48.dp), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("••••••••", fontFamily = ValueFont, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Écran 2 : réseaux trouvés autour (boîtier probable en tête, choisi d'office s'il est seul), ou saisie du nom. */
@Composable
private fun NetworkStep(ui: ConnectUi, ssid: String, onSsid: (String) -> Unit, onScan: () -> Unit, onBack: () -> Unit, onNext: () -> Unit) {
    LaunchedEffect(Unit) { onScan() }
    LaunchedEffect(ui.nearby) {
        if (ssid.isBlank()) ui.nearby?.filter { it.likelyCamera }?.singleOrNull()?.let { onSsid(it.ssid) }
    }
    var manual by rememberSaveable { mutableStateOf(false) }
    Column {
        StepHeader(stringResource(R.string.wifi_network_title), stringResource(R.string.wifi_network_sub))
        Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val nets = ui.nearby.orEmpty().take(6)
            nets.forEach { n -> NetworkRow(n, n.ssid == ssid) { onSsid(n.ssid); manual = false } }
            if (ui.scanning) {
                Row(Modifier.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Amber)
                    Text(stringResource(R.string.connect_scanning), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                if (ui.nearby != null && nets.isEmpty()) Text(ui.scanIssue ?: stringResource(R.string.connect_scan_none), Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ZButton(stringResource(R.string.connect_scan), onScan, Modifier.fillMaxWidth())
            }
            if (manual) ZField(stringResource(R.string.connect_ssid), ssid, onSsid)
            else ZButton(stringResource(R.string.wifi_manual), { manual = true }, quiet = true)
        }
        StepButtons(onBack, stringResource(R.string.wifi_continue), enabled = ssid.isNotBlank(), onNext = onNext)
    }
}

/** Réseau trouvé : icône, nom, badge « boîtier » s'il en a l'air ; coche quand il est choisi. */
@Composable
private fun NetworkRow(n: NearbyNetwork, chosen: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large,
        color = if (chosen) Color(0xFF2B2410) else Graphite.high,
        border = if (chosen) BorderStroke(2.dp, Amber) else null) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ZIcons.Wifi, null, Modifier.size(20.dp), tint = if (n.likelyCamera) Amber else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(n.ssid, Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (n.likelyCamera) Text(stringResource(R.string.connect_likely), Modifier.padding(start = 8.dp).clip(CircleShape)
                .background(Amber.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall, color = Amber)
            if (chosen) Icon(ZIcons.Check, null, Modifier.padding(start = 8.dp).size(20.dp), tint = Amber)
        }
    }
}

/** Écran 3 : la clé affichée par le boîtier ; elle sera retenue. */
@Composable
private fun KeyStep(ui: ConnectUi, ssid: String, passphrase: TextFieldState, onBack: () -> Unit, onConnect: () -> Unit) {
    Column {
        StepHeader(stringResource(R.string.wifi_key_title), null)
        Row(Modifier.padding(top = 10.dp).clip(CircleShape).background(Graphite.high).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(ZIcons.Wifi, null, Modifier.size(16.dp), tint = Amber)
            Text(ssid, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
        ZSecureField(stringResource(R.string.connect_password), passphrase, Modifier.padding(top = 12.dp), stringResource(R.string.wifi_key_hint))
        StepButtons(onBack, stringResource(if (ui.connecting) R.string.connect_connecting else R.string.connect_button),
            enabled = !ui.connecting, busy = ui.connecting, onNext = onConnect)
    }
}

/** Retour à gauche, action principale à droite. */
@Composable
private fun StepButtons(onBack: () -> Unit, next: String, enabled: Boolean, busy: Boolean = false, onNext: () -> Unit) {
    Row(Modifier.padding(top = 16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ZButton(stringResource(R.string.wifi_back), onBack, Modifier.height(56.dp))
        ZButton(next, onNext, Modifier.weight(1f).height(56.dp), enabled = enabled, primary = true, busy = busy)
    }
}

/** Boîtier déjà configuré : reconnexion d'un appui (clé retenue), autre boîtier, oubli. */
@Composable
private fun SavedCamera(ui: ConnectUi, passphrase: TextFieldState, onReconnect: () -> Unit, onOther: () -> Unit, onForget: () -> Unit) {
    Column {
        Text(stringResource(R.string.saved_title), style = MaterialTheme.typography.titleLarge)
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(ScallopShape(lobes = 8, depth = 0.06f)).background(Amber), contentAlignment = Alignment.Center) {
                Icon(ZIcons.Wifi, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                Text(ui.ssid, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(stringResource(if (ui.savedKey) R.string.saved_key else R.string.saved_nokey), style = MaterialTheme.typography.bodySmall,
                    color = if (ui.savedKey) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Clé à saisir si aucune n'est retenue, ou à corriger après un échec (vide : la clé retenue)
        if (!ui.savedKey || ui.error != null) ZSecureField(stringResource(R.string.connect_password), passphrase, Modifier.padding(top = 12.dp),
            stringResource(R.string.wifi_key_hint))
        ZButton(stringResource(if (ui.connecting) R.string.connect_connecting else R.string.saved_reconnect), onReconnect,
            Modifier.padding(top = 14.dp).fillMaxWidth().height(56.dp), enabled = !ui.connecting, primary = true, busy = ui.connecting)
        Row(Modifier.padding(top = 5.dp).fillMaxWidth(), horizontalArrangement = ZGap) {
            ZButton(stringResource(R.string.saved_other), onOther, Modifier.weight(1f), enabled = !ui.connecting)
            ZButton(stringResource(R.string.saved_forget), onForget, Modifier.weight(1f), enabled = !ui.connecting, danger = true)
        }
    }
}

/** Mode routeur : seule l'adresse du boîtier. */
@Composable
private fun RouterForm(ui: ConnectUi, host: String, onHost: (String) -> Unit, onConnect: () -> Unit) {
    Column {
        Text(stringResource(R.string.connect_wifi_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.connect_router_hint), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        ZField(stringResource(R.string.connect_host), host, onHost, Modifier.padding(top = 12.dp), KeyboardType.Uri)
        ZButton(stringResource(if (ui.connecting) R.string.connect_connecting else R.string.connect_button), onConnect,
            Modifier.padding(top = 14.dp).fillMaxWidth().height(56.dp), enabled = !ui.connecting, primary = true, busy = ui.connecting)
    }
}

/** Échec : la cause, puis les vérifications les plus fréquentes (dépliables). */
@Composable
private fun ErrorHelp(error: String, log: List<String> = emptyList(), onShareLog: () -> Unit = {}, onRedoPairing: () -> Unit = {}) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.padding(top = 14.dp).fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(ZIcons.Alert, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.connect_failed, error), Modifier.padding(start = 10.dp).weight(1f),
                    color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.padding(top = 6.dp).clip(ZShape).clickable(role = Role.Button) { open = !open }.heightIn(min = 44.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.wifi_help), color = MaterialTheme.colorScheme.onErrorContainer,
                    style = CapsLabel.copy(fontSize = 12.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold))
                Icon(ZIcons.ChevronDown, null, Modifier.padding(start = 4.dp).size(16.dp).rotate(if (open) 180f else 0f),
                    tint = MaterialTheme.colorScheme.onErrorContainer)
            }
            AnimatedVisibility(open) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(R.string.wifi_help_1, R.string.wifi_help_2, R.string.wifi_help_3, R.string.wifi_help_4, R.string.wifi_help_5, R.string.wifi_help_6, R.string.wifi_help_7).forEach {
                        Row {
                            Text("•", Modifier.padding(end = 8.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
            if (log.isNotEmpty()) {
                Text(stringResource(R.string.log_title), Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.onErrorContainer,
                    style = CapsLabel.copy(fontSize = 12.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold))
                Text(log.takeLast(14).joinToString("\n"), Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp))
            }
            Column(Modifier.padding(top = 10.dp)) {
                ZButtons {
                    ZButton(stringResource(R.string.pair_redo), onRedoPairing, Modifier.weight(1f))
                    ZButton(stringResource(R.string.log_share), onShareLog, Modifier.weight(1f), enabled = log.isNotEmpty())
                }
            }
        }
    }
}
