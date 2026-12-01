package dev.zremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.ui.unit.dp
import dev.zremote.camera.AutoTransfer
import dev.zremote.camera.FocusDirection
import dev.zremote.camera.FocusStackPlan
import dev.zremote.camera.Script
import dev.zremote.camera.Step
import dev.zremote.camera.SunEvent

/** Modèles de scénarios prêts à l'emploi (modifiables par export / import JSON). */
object ScriptTemplates {
    fun all(lat: Double?, lon: Double?): List<Script> = listOfNotNull(
        Script("Piège photo", listOf(Step.Repeat(0, listOf(Step.WaitMotion(0.6f), Step.Capture(3, 300), Step.Wait(2_000))))),
        Script("Orage", listOf(Step.Repeat(0, listOf(Step.WaitFlash(), Step.Capture())))),
        if (lat != null && lon != null) Script("Coucher de soleil", listOf(Step.WaitSun(SunEvent.SUNSET, -45, lat, lon), Step.Repeat(180, listOf(Step.Capture(), Step.Wait(10_000))))) else null,
        Script("Macro empilée ×3", listOf(Step.Repeat(3, listOf(Step.FocusStack(15, 150), Step.Wait(5_000))))),
    )
}

/** Outils du niveau Pro : empilement, séquenceur, studio, plusieurs boîtiers, sauvegarde. */
@Composable
fun ProTools(ui: CameraUi, actions: CameraActions, onStarted: () -> Unit) {
    val canStart = ui.connected && !ui.sequenceRunning
    HorizontalDivider()
    FocusStackSection(canStart) { actions.startFocusStack(it); onStarted() }
    HorizontalDivider()
    SequencerSection(canStart, actions, onStarted)
    HorizontalDivider()
    StudioSection(ui, actions)
    HorizontalDivider()
    MultiCameraSection(ui, actions)
    HorizontalDivider()
    Section("Réglages du boîtier") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = actions::backupConfig, enabled = ui.connected) { Text("Sauvegarder") }
            OutlinedButton(onClick = actions::restoreConfig, enabled = ui.connected) { Text("Restaurer") }
        }
        Text("Toutes les propriétés modifiables, dans un fichier JSON.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FocusStackSection(canStart: Boolean, onStart: (FocusStackPlan) -> Unit) = Section("Empilement de mises au point") {
    var frames by rememberSaveable { mutableStateOf("20") }
    var step by rememberSaveable { mutableStateOf("150") }
    var settle by rememberSaveable { mutableStateOf("0.3") }
    var towardInfinity by rememberSaveable { mutableStateOf(true) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("Vues", frames, { frames = it }, Modifier.weight(1f))
        NumberField("Pas moteur", step, { step = it }, Modifier.weight(1f))
        NumberField("Pause (s)", settle, { settle = it }, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(towardInfinity, { towardInfinity = true }, label = { Text("Vers l'infini") })
        FilterChip(!towardInfinity, { towardInfinity = false }, label = { Text("Vers le proche") })
    }
    val plan = FocusStackPlan(frames.toIntOrNull() ?: 0, step.toIntOrNull() ?: 0,
        if (towardInfinity) FocusDirection.TOWARD_INFINITY else FocusDirection.TOWARD_NEAR, ((settle.seconds() ?: 0.0) * 1000).toLong())
    val error = plan.validate()
    Text(error ?: "Mise au point au plus proche du sujet, puis ${plan.frames} vues. Retour au point de départ à la fin.",
        style = MaterialTheme.typography.bodySmall, color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { onStart(plan) }, enabled = canStart && error == null) { Text("Lancer l'empilement") }
}

@Composable
private fun SequencerSection(canStart: Boolean, actions: CameraActions, onStarted: () -> Unit) = Section("Séquenceur") {
    var lat by rememberSaveable { mutableStateOf("") }
    var lon by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("Latitude", lat, { lat = it }, Modifier.weight(1f))
        NumberField("Longitude", lon, { lon = it }, Modifier.weight(1f))
    }
    Text("Coordonnées pour les scénarios solaires (ex. 48.8566 / 2.3522). Valeurs négatives : ouest et sud.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    ScriptTemplates.all(lat.seconds(), lon.seconds()).forEach { script ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text(script.name, style = MaterialTheme.typography.titleSmall)
                script.steps.forEach { st ->
                    Text("• ${st.describe()}", style = MaterialTheme.typography.bodySmall)
                    if (st is Step.Repeat) st.steps.forEach { Text("    – ${it.describe()}", style = MaterialTheme.typography.bodySmall) }
                }
                Row {
                    TextButton(onClick = { actions.startScript(script); onStarted() }, enabled = canStart) { Text("Lancer") }
                    TextButton(onClick = { actions.exportScript(script) }) { Text("Exporter") }
                }
            }
        }
    }
    OutlinedButton(onClick = actions::importScript, enabled = canStart) { Text("Importer et lancer un scénario (JSON)") }
}

@Composable
private fun StudioSection(ui: CameraUi, actions: CameraActions) = Section("Studio") {
    val st = ui.studio
    if (st != null) {
        Text("Séance « ${st.session} » : ${st.files} fichier(s)" + (st.lastFile?.let { ", dernier $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
        st.uploadTarget?.let {
            Text("Envoi vers $it : ${st.uploadsDone} fait(s), ${st.uploadsPending} en cours, ${st.uploadsFailed} en échec", style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = actions::reconcileStudio, enabled = ui.connected) { Text("Vérifier la carte") }
            if (st.uploadsFailed > 0) OutlinedButton(onClick = actions::retryUploads) { Text("Renvoyer") }
            Button(onClick = actions::stopStudio) { Text("Clore") }
        }
        return@Section
    }
    var form by rememberSaveable(stateSaver = StudioFormSaver) { mutableStateOf(StudioForm()) }
    val password = rememberTextFieldState() // hors du formulaire sauvegardé : jamais conservé
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(form.session, { form = form.copy(session = it) }, Modifier.weight(1f), label = { Text("Séance") }, singleLine = true)
        OutlinedTextField(form.pattern, { form = form.copy(pattern = it) }, Modifier.weight(1f), label = { Text("Nom des fichiers") }, singleLine = true)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(form.creator, { form = form.copy(creator = it) }, Modifier.weight(1f), label = { Text("Auteur") }, singleLine = true)
        OutlinedTextField(form.copyright, { form = form.copy(copyright = it) }, Modifier.weight(1f), label = { Text("Copyright") }, singleLine = true)
    }
    OutlinedTextField(form.keywords, { form = form.copy(keywords = it) }, Modifier.fillMaxWidth(), label = { Text("Mots-clés (séparés par des virgules)") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Fichiers", style = MaterialTheme.typography.labelMedium)
        FilterChip(form.formats == AutoTransfer.JPEG, { form = form.copy(formats = AutoTransfer.JPEG) }, label = { Text("JPEG") })
        FilterChip(form.formats == AutoTransfer.ALL, { form = form.copy(formats = AutoTransfer.ALL) }, label = { Text("Tout (RAW, vidéo)") })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Envoi", style = MaterialTheme.typography.labelMedium)
        UploadKind.entries.forEach { k -> FilterChip(form.upload == k, { form = form.copy(upload = k) }, label = { Text(when (k) { UploadKind.NONE -> "Non"; UploadKind.FTP -> "FTP"; UploadKind.SMB -> "Partage (SMB)" }) }) }
    }
    if (form.upload != UploadKind.NONE) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(form.host, { form = form.copy(host = it) }, Modifier.weight(2f), label = { Text("Serveur") }, singleLine = true)
            NumberField("Port", form.port, { form = form.copy(port = it) }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(form.user, { form = form.copy(user = it) }, Modifier.weight(1f), label = { Text("Utilisateur") }, singleLine = true)
            OutlinedSecureTextField(password, Modifier.weight(1f), label = { Text("Mot de passe") })
        }
        OutlinedTextField(form.path, { form = form.copy(path = it) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(if (form.upload == UploadKind.SMB) "Partage/dossier (ex. Photos/Clients)" else "Dossier distant") })
    }
    Text("Fichiers enregistrés dans Téléchargements/ZRemote/<séance>, renommés, avec auteur, copyright et mots-clés (XMP), plus journal.csv.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(onClick = { actions.startStudio(form.copy(password = password.text.toString())) }, enabled = ui.connected && form.session.isNotBlank()) { Text("Ouvrir la séance") }
}

/** Le formulaire survit à la rotation ; le mot de passe n'est jamais conservé. */
private val StudioFormSaver = androidx.compose.runtime.saveable.listSaver<StudioForm, String>(
    save = { listOf(it.session, it.pattern, it.creator, it.copyright, it.keywords, it.formats.name, it.upload.name, it.host, it.port, it.user, it.path) },
    restore = { l -> StudioForm(l[0], l[1], l[2], l[3], l[4], AutoTransfer.valueOf(l[5]), UploadKind.valueOf(l[6]), l[7], l[8], l[9], "", l[10]) },
)

@Composable
private fun MultiCameraSection(ui: CameraUi, actions: CameraActions) = Section("Plusieurs boîtiers (mode routeur)") {
    var host by rememberSaveable { mutableStateOf("") }
    ui.extras.forEach { c ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${c.host} — ${c.status}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = if (c.connected) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { actions.removeCamera(c.host) }) { Text("Retirer") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(host, { host = it.trim() }, Modifier.weight(1f), label = { Text("Adresse IP d'un autre boîtier") }, singleLine = true)
        OutlinedButton(onClick = { actions.addCamera(host); host = "" }, enabled = host.isNotBlank()) { Text("Ajouter") }
    }
    Button(onClick = actions::captureAll, enabled = ui.connected && ui.extras.any { it.connected }) {
        Text("Déclencher les ${1 + ui.extras.count { it.connected }} boîtiers")
    }
}

