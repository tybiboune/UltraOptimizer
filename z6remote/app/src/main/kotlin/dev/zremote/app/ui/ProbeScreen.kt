package dev.zremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import dev.zremote.camera.ProbeComparison
import dev.zremote.camera.ProbeDiff
import dev.zremote.camera.ProbeGroup
import dev.zremote.camera.ProbeItem
import dev.zremote.camera.ProbeOffer
import dev.zremote.camera.ProbeOfferKind
import dev.zremote.camera.ProbeOptions
import dev.zremote.camera.ProbePhase
import dev.zremote.camera.ProbeRecord
import dev.zremote.camera.Verdict

/**
 * Essai du boîtier (docs/maquettes/sonde-boitier.html, sonde-memoire.html), page ouverte depuis Réglages de l'appli ›
 * Diagnostic ou par la proposition à la connexion : choix des essais, avancement (phases, journal, réglages touchés et
 * rétablis, arrêt), puis résultats par liaison (enregistrés sur le téléphone) et leurs différences Wi-Fi · USB.
 */
@Composable
fun ProbeContent(d: DiagnosticUi, actions: CameraActions, connected: Boolean) {
    val p = d.probe
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when {
            p.finder != null -> FinderContent(p.finder, actions)
            p.running -> ProbeRunning(p, actions)
            p.results.isNotEmpty() && !p.choosing -> ProbeResults(d, actions, connected)
            else -> ProbeChoices(actions, connected, hasResults = p.results.isNotEmpty())
        }
    }
}

/** Nom de la liaison tel qu'affiché. */
internal fun linkName(link: String) = if (link == "USB") "USB" else "Wi-Fi"

private fun date(at: Long): String =
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(at))

/** Choix des essais : lecture toujours faite ; essais avec photos décochés d'office et confirmés avant de partir. */
@Composable
private fun ProbeChoices(actions: CameraActions, connected: Boolean, hasResults: Boolean) {
    var writes by rememberSaveable { mutableStateOf(true) }
    var priority by rememberSaveable { mutableStateOf(true) }
    var photos by rememberSaveable { mutableStateOf(false) }
    var ask by rememberSaveable { mutableStateOf(false) }
    val options = ProbeOptions(silent = writes, writes = writes, priority = priority, photos = photos)
    ZNote(stringResource(R.string.probe_intro))
    ZSection(stringResource(R.string.probe_tests)) {
        ProbeCheck(R.string.probe_opt_read, R.string.probe_opt_read_text, checked = true, locked = true) {}
        ProbeCheck(R.string.probe_opt_writes, R.string.probe_opt_writes_text, writes) { writes = it }
        ProbeCheck(R.string.probe_opt_priority, R.string.probe_opt_priority_text, priority) { priority = it }
        ProbeCheck(R.string.probe_opt_photos, R.string.probe_opt_photos_text, photos, Modifier.testTag("probe-photos")) { photos = it }
        if (photos) ZNote(stringResource(R.string.probe_photos_hint), warn = true)
    }
    ZButton(stringResource(R.string.probe_start), { if (photos) ask = true else actions.probeCamera(options) }, Modifier.fillMaxWidth().testTag("probe-start"),
        enabled = connected, primary = true)
    if (!connected) ZNote(stringResource(R.string.probe_offline))
    ZButton(stringResource(R.string.finder_open), { actions.openFinder(true) }, Modifier.fillMaxWidth().testTag("finder-open"), enabled = connected)
    if (hasResults) ZButton(stringResource(R.string.probe_back_results), { actions.chooseProbe(false) }, Modifier.fillMaxWidth(), quiet = true)
    if (ask) ZConfirm(stringResource(R.string.probe_opt_photos), stringResource(R.string.probe_photos_go),
        onConfirm = { ask = false; actions.probeCamera(options) }, onDismiss = { ask = false }, dismiss = stringResource(R.string.cancel_action)) {
        Text(stringResource(R.string.probe_photos_confirm), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
    }
}

/** Case à cocher du choix des essais : intitulé et ce que l'essai fait ; [locked] : toujours fait. */
@Composable
private fun ProbeCheck(title: Int, text: Int, checked: Boolean, modifier: Modifier = Modifier, locked: Boolean = false, onChange: (Boolean) -> Unit) {
    val box = RoundedCornerShape(4.dp)
    Row(modifier.fillMaxWidth().clip(ZShape).background(ZVeil).toggleable(checked, enabled = !locked, role = Role.Checkbox, onValueChange = onChange)
        .padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.padding(top = 2.dp).size(20.dp).clip(box).background(if (checked) Amber.copy(alpha = if (locked) 0.5f else 1f) else Color.Transparent)
            .border(1.5.dp, if (checked) Color.Transparent else Color.White.copy(alpha = 0.4f), box), contentAlignment = Alignment.Center) {
            if (checked) Text("✓", color = Color.Black, style = MaterialTheme.typography.labelMedium)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
        }
    }
}

private fun phaseLabel(p: ProbePhase) = when (p) {
    ProbePhase.READ -> R.string.probe_opt_read
    ProbePhase.WRITES -> R.string.probe_opt_writes
    ProbePhase.PRIORITY -> R.string.probe_opt_priority
    ProbePhase.PHOTOS -> R.string.probe_opt_photos
}

/** Essai en cours : phases (faite, en cours avec sa barre, à venir), dernières lignes du journal, réglages touchés, arrêt. */
@Composable
private fun ProbeRunning(p: ProbeUi, actions: CameraActions) {
    val cur = p.progress
    val at = cur?.let { p.phases.indexOf(it.phase) }?.coerceAtLeast(0) ?: 0
    ZCard(Modifier.testTag("probe-running")) {
        p.phases.forEachIndexed { i, ph ->
            val (mark, color) = when {
                i < at -> "✓" to OkGreen
                i == at -> "●" to Amber
                else -> "○" to Color.White.copy(alpha = 0.4f)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(mark, Modifier.widthIn(min = 16.dp), color = color, style = MaterialTheme.typography.bodyMedium)
                val step = if (i == at && cur != null && cur.total > 0) " · ${cur.done} / ${cur.total}" else ""
                Text(stringResource(phaseLabel(ph)) + step, style = MaterialTheme.typography.bodyMedium,
                    color = if (i <= at) Color.White else Color.White.copy(alpha = 0.5f))
            }
            if (i == at && cur != null && cur.total > 0) LinearProgressIndicator(progress = { cur.done.toFloat() / cur.total },
                Modifier.fillMaxWidth().padding(start = 26.dp), color = Amber, trackColor = ZVeil)
        }
    }
    if (p.log.isNotEmpty()) ZCard {
        p.log.takeLast(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f)) }
    }
    cur?.takeIf { it.touched > 0 }?.let { ZNote(stringResource(R.string.probe_touched, it.touched, it.restored)) }
    ZButton(stringResource(if (p.stopping) R.string.probe_stopping else R.string.probe_stop), actions::stopProbe,
        Modifier.fillMaxWidth().testTag("probe-stop"), enabled = !p.stopping, danger = true, busy = p.stopping)
}

private fun groupLabel(g: ProbeGroup) = when (g) {
    ProbeGroup.PILOT -> R.string.probe_group_pilot
    ProbeGroup.RELEASE -> R.string.probe_group_release
    ProbeGroup.SERIES -> R.string.probe_group_series
    ProbeGroup.IMAGE -> R.string.probe_group_image
    ProbeGroup.CARD -> R.string.probe_group_card
}

/**
 * Résultats de ce boîtier : onglets Différences (quand Wi-Fi et USB ont été essayés), Wi-Fi, USB. Par liaison :
 * date (enregistré, ou arrêté), décompte possibles / impossibles / à voir, réglages rétablis, vues de test effacées,
 * puis les capacités par groupe avec ce que l'appli en fait et les blocs tranchés.
 */
@Composable
private fun ProbeResults(d: DiagnosticUi, actions: CameraActions, connected: Boolean) {
    val p = d.probe
    val wifi = p.results["WIFI"]; val usb = p.results["USB"]
    val both = wifi != null && usb != null
    val first = if (both) "DIFF" else if (p.link in p.results) p.link else p.results.keys.first()
    var tab by rememberSaveable(both) { mutableStateOf(first) }
    val shown: ProbeRecord? = if (tab == "DIFF" && both) null else p.results[tab] ?: p.results.values.first()
    val any = shown ?: wifi ?: usb ?: p.results.values.first()
    ZNote(listOf(any.model, any.firmware.takeIf { it.isNotBlank() }?.let { "firmware $it" }).filterNotNull().joinToString(" · "))
    // Onglets : différences, puis chaque liaison (pas encore essayée : grisée)
    ZChoices(listOfNotNull(
        if (both) MenuOption(stringResource(R.string.probe_diffs_tab), tab == "DIFF") { tab = "DIFF" } else null,
    ) + listOf("WIFI", "USB").map { l ->
        val r = p.results[l]
        MenuOption(if (r != null) linkName(l) else stringResource(R.string.probe_not_tested, linkName(l)), shown?.link == l && tab != "DIFF", enabled = r != null) { tab = l }
    })
    if (shown == null) ProbeDiffView(ProbeComparison(wifi!!, usb!!))
    else ProbeRecordView(shown, extra = if (shown.link == p.link) listOfNotNull(d.cycle, d.timer) else emptyList())
    ZButton(stringResource(R.string.finder_open), { actions.openFinder(true) }, Modifier.fillMaxWidth().testTag("finder-open"))
    var full by rememberSaveable { mutableStateOf(false) }
    ZButton(stringResource(R.string.probe_full), { full = true }, Modifier.fillMaxWidth().testTag("probe-full"), enabled = connected, primary = true)
    ZNote(stringResource(R.string.probe_full_note))
    if (full) ZConfirm(stringResource(R.string.probe_full), stringResource(R.string.probe_photos_go),
        onConfirm = { full = false; actions.probeCamera(ProbeOptions.FULL) }, onDismiss = { full = false }, dismiss = stringResource(R.string.cancel_action)) {
        Text(stringResource(R.string.probe_photos_confirm), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
    }
    ZButtons {
        ZButton(stringResource(R.string.probe_redo), { actions.chooseProbe(true) }, Modifier.weight(1f))
        ZButton(stringResource(R.string.probe_share), actions::shareDiagnostic, Modifier.weight(1f), primary = true)
    }
    ZNote(stringResource(R.string.probe_share_note, any.found.size))
}

/** Un essai : date, décompte, réglages rétablis, vues de test, capacités par groupe ; [extra] : mesures de cette session. */
@Composable
private fun ProbeRecordView(r: ProbeRecord, extra: List<ProbeItem>) {
    val items = r.items + extra
    ZNote(stringResource(if (r.stopped) R.string.probe_unsaved else R.string.probe_saved, linkName(r.link), remember(r.at) { date(r.at) }),
        Modifier.testTag("probe-saved"), warn = r.stopped)
    Row(Modifier.fillMaxWidth().testTag("probe-summary"), horizontalArrangement = ZGap) {
        SummaryCell(items.count { it.verdict == Verdict.YES }, R.string.probe_sum_yes, OkGreen, Modifier.weight(1f))
        SummaryCell(items.count { it.verdict == Verdict.NO }, R.string.probe_sum_no, ErrorRed, Modifier.weight(1f))
        SummaryCell(items.count { it.verdict == Verdict.UNKNOWN }, R.string.probe_sum_unknown, Color.White.copy(alpha = 0.6f), Modifier.weight(1f))
    }
    if (r.stopped) ZNote(stringResource(R.string.probe_stopped), warn = true)
    val total = r.restored.size + r.unrestored.size
    if (total > 0) ZNote(stringResource(R.string.probe_restored, r.restored.size, total), Modifier.testTag("probe-restored"))
    if (r.unrestored.isNotEmpty()) ZNote(stringResource(R.string.probe_unrestored, r.unrestored.joinToString()), error = true)
    if (r.leftOnCard.isNotEmpty()) ZNote(stringResource(R.string.probe_left_names, r.leftOnCard.joinToString()), error = true)
    else if (r.shots > 0) ZNote(stringResource(R.string.probe_shots_deleted, r.shots))
    ProbeGroup.entries.forEach { g ->
        val list = items.filter { it.group == g }
        if (list.isNotEmpty()) ZSection(stringResource(groupLabel(g))) { list.forEach { ProbeRow(it) } }
    }
}

/** Wi-Fi et USB comparés : capacités au résultat différent, côte à côte ; identiques en une ligne ; réglages trouvés. */
@Composable
private fun ProbeDiffView(c: ProbeComparison) {
    ZNote(stringResource(R.string.probe_both_dates, linkName(c.a.link), remember(c.a.at) { date(c.a.at) }, linkName(c.b.link), remember(c.b.at) { date(c.b.at) }))
    ZSection(stringResource(R.string.probe_diffs_title, c.diffs.size, c.diffs.size + c.same.size), Modifier.testTag("probe-diffs")) {
        c.diffs.forEach { DiffRow(it, c) }
    }
    if (c.same.isNotEmpty()) ZSection(stringResource(R.string.probe_same_title, c.same.size)) {
        ZNote(stringResource(R.string.probe_same_text, c.same.joinToString { it.label }))
    }
    ZSection(stringResource(R.string.probe_found_title)) {
        ZNote(stringResource(R.string.probe_found_cmp, linkName(c.a.link), c.a.found.size, linkName(c.b.link), c.b.found.size))
        fun codes(l: List<Int>) = l.joinToString { "%X".format(it) }
        if (c.onlyA.isNotEmpty()) ZNote(stringResource(R.string.probe_found_only, linkName(c.a.link), codes(c.onlyA)), warn = true)
        if (c.onlyB.isNotEmpty()) ZNote(stringResource(R.string.probe_found_only, linkName(c.b.link), codes(c.onlyB)), warn = true)
        if (c.writableDiff.isNotEmpty()) ZNote(stringResource(R.string.probe_found_rw, codes(c.writableDiff)), warn = true)
    }
}

@Composable
private fun DiffRow(diff: ProbeDiff, c: ProbeComparison) {
    val any = diff.a ?: diff.b ?: return
    Row(Modifier.fillMaxWidth().clip(ZShape).background(ZVeil).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("≠", Modifier.widthIn(min = 18.dp), color = Amber, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(any.label, style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Row(horizontalArrangement = ZGap) {
                DiffCell(linkName(c.a.link), diff.a, Modifier.weight(1f))
                DiffCell(linkName(c.b.link), diff.b, Modifier.weight(1f))
            }
            (diff.b?.then ?: diff.a?.then)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Amber.copy(alpha = 0.9f)) }
        }
        if (any.decisions.isNotEmpty()) Text(any.decisions, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.45f))
    }
}

@Composable
private fun DiffCell(link: String, item: ProbeItem?, modifier: Modifier = Modifier) =
    Column(modifier.clip(ZShape).background(Color.White.copy(alpha = 0.04f)).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(link, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.55f))
        val text = item?.let { i ->
            val mark = when (i.verdict) { Verdict.YES -> "✓"; Verdict.NO -> "✗"; Verdict.UNKNOWN -> "?" }
            "$mark ${i.detail}"
        } ?: stringResource(R.string.probe_not_tried)
        Text(text, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f), maxLines = 3)
    }

@Composable
private fun SummaryCell(n: Int, label: Int, color: Color, modifier: Modifier = Modifier) =
    Column(modifier.clip(ZShape).background(ZVeil).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$n", style = MaterialTheme.typography.titleLarge, color = color)
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f), maxLines = 2)
    }

/** Une capacité : ✓ ✗ ? (ou le nombre de vues d'une rafale), libellé, valeurs relevées, ce que l'appli en fait, blocs tranchés. */
@Composable
private fun ProbeRow(item: ProbeItem) {
    val (mark, color) = when {
        item.count != null -> "${item.count}" to (if (item.verdict == Verdict.YES) OkGreen else Color.White.copy(alpha = 0.8f))
        item.verdict == Verdict.YES -> "✓" to OkGreen
        item.verdict == Verdict.NO -> "✗" to ErrorRed
        else -> "?" to Color.White.copy(alpha = 0.5f)
    }
    Row(Modifier.fillMaxWidth().clip(ZShape).background(ZVeil).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(mark, Modifier.widthIn(min = 18.dp), color = color, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.label, style = MaterialTheme.typography.bodyMedium, color = Color.White)
            Text(item.detail, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f), maxLines = 4)
            item.then?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Amber.copy(alpha = 0.9f)) }
        }
        if (item.decisions.isNotEmpty()) Text(item.decisions, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.45f))
    }
}

/**
 * Proposition d'essai à la connexion (sonde-memoire.html), en verre au-dessus de la visée : jamais essayé sur cette
 * liaison, essayé par l'autre seulement, ou firmware changé. « Tester » : essai complet, vues de test comprises
 * (effacées ensuite), après une confirmation.
 */
@Composable
fun ProbeOfferCard(offer: ProbeOffer, onTest: () -> Unit, onLater: () -> Unit, onNever: () -> Unit, modifier: Modifier = Modifier) {
    var ask by rememberSaveable { mutableStateOf(false) }
    val link = linkName(offer.link)
    val (title, text, go) = when (offer.kind) {
        ProbeOfferKind.FIRST -> Triple(stringResource(R.string.probe_offer_first_title, offer.model, link),
            stringResource(R.string.probe_offer_first_text), stringResource(R.string.probe_test))
        ProbeOfferKind.OTHER_LINK -> Triple(stringResource(R.string.probe_offer_other_title, offer.model, linkName(offer.otherLink.orEmpty()), link),
            stringResource(R.string.probe_offer_other_text, link), stringResource(R.string.probe_test_on, link))
        ProbeOfferKind.FIRMWARE -> Triple(stringResource(R.string.probe_offer_fw_title, offer.oldFirmware.orEmpty(), offer.firmware),
            stringResource(R.string.probe_offer_fw_text, offer.model, link, offer.oldFirmware.orEmpty()), stringResource(R.string.probe_redo))
        // Essais mis à jour (codes ajoutés, modifiés, retirés) : toute la batterie reproposée, nouveautés nommées
        ProbeOfferKind.UPDATED -> Triple(stringResource(R.string.probe_offer_new_title),
            stringResource(R.string.probe_offer_new_text, offer.news, offer.model, link), stringResource(R.string.probe_redo))
    }
    Glass(modifier.widthIn(max = 420.dp).fillMaxWidth().testTag("probe-offer"), shape = RoundedCornerShape(14.dp), veil = 0.62f) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Color.White)
            Text(text, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
            ZButtons {
                ZButton(stringResource(R.string.probe_later), onLater, Modifier.weight(1f))
                ZButton(go, { ask = true }, Modifier.weight(1f), primary = true)
            }
            if (offer.kind != ProbeOfferKind.FIRMWARE) Text(stringResource(R.string.probe_never),
                Modifier.align(Alignment.CenterHorizontally).clickable(role = Role.Button, onClick = onNever).padding(6.dp),
                style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.55f), textDecoration = TextDecoration.Underline)
        }
    }
    if (ask) ZConfirm(stringResource(R.string.probe_title), stringResource(R.string.probe_start),
        onConfirm = { ask = false; onTest() }, onDismiss = { ask = false }, dismiss = stringResource(R.string.cancel_action)) {
        Text(stringResource(R.string.probe_photos_confirm), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
    }
}
