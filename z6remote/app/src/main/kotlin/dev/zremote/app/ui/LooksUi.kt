package dev.zremote.app.ui

import dev.zremote.camera.Look
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import dev.zremote.app.LookImaging
import dev.zremote.app.R
import dev.zremote.camera.LookParams
import dev.zremote.camera.LookRenderer
import dev.zremote.camera.HueBands
import dev.zremote.camera.LookKinds
import dev.zremote.camera.LookKind
import dev.zremote.camera.Looks
import dev.zremote.camera.Rgb
import dev.zremote.camera.Tones
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val PanelShape = RoundedCornerShape(5.dp)
private fun veil(docked: Boolean) = if (docked) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.55f)

/**
 * Vignettes calculées sur l'image de visée (sans look), une par recette ; renouvelées au plus toutes les 1,5 s
 * pendant que la visée défile.
 */
@Composable
internal fun rememberLookThumbs(source: ImageBitmap?, items: List<Triple<String, LookParams, Float>>, width: Int = 120): Map<String, ImageBitmap> {
    val src by rememberUpdatedState(source)
    var map by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    val tick = remember(source) { if (source == null) -1L else System.currentTimeMillis() / 1_500 }
    LaunchedEffect(items, tick) {
        val s = src ?: return@LaunchedEffect
        map = withContext(Dispatchers.Default) {
            runCatching {
                val small = LookImaging.thumb(s.asAndroidBitmap(), LookParams(), 1f, width)
                items.associate { (id, p, k) -> id to LookImaging.render(small, p, k).asImageBitmap() }
            }.getOrDefault(emptyMap())
        }
    }
    return map
}

/** Nom affiché du look en cours : « Chrome doux (modifié) 80 % ». */
@Composable
internal fun lookLabel(st: LookState): String =
    st.look().name.toString() + (if (st.edit != null) " (" + stringResource(R.string.look_modified) + ")" else "") + (if (st.k() < 100) " ${st.k()} %" else "")

/** Pastille du look en cours, posée dans la barre du haut : un toucher ouvre les looks. */
@Composable
internal fun LookChip(st: LookState, onClick: () -> Unit) {
    val label = lookLabel(st)
    Row(Modifier.heightIn(min = 44.dp).clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 6.dp)
        .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
        Icon(ZIcons.Look, null, Modifier.size(14.dp), tint = Amber)
        Text(label, Modifier.padding(start = 4.dp).widthIn(max = 180.dp), color = Amber, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Panneau des looks : carrousel (chaque vignette montre la visée avec le look), intensité, et trois actions :
 * avant · après (rideau sur la visée), recette, ce que garde le téléphone.
 */
@Composable
internal fun LooksPanel(
    ui: CameraUi, actions: CameraActions, docked: Boolean, compare: Boolean, onCompare: () -> Unit, onRecipe: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val st = ui.looks
    val thumbs = rememberLookThumbs(ui.original ?: ui.frame, st.all.map { Triple(it.id, if (it.id == st.current) st.params else st.base(it.id), 1f) })
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (st.all.indexOfFirst { it.id == st.current } - 1).coerceAtLeast(0))   // le look en cours, avec son voisin de gauche
    Column(modifier.fillMaxWidth().clip(PanelShape).background(veil(docked)).padding(8.dp).testTag("looks"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(st.all, key = { it.id }) { l ->
                LookCard(l.name.toString(), thumbs[l.id], l.id == st.current) { actions.setLook(l.id) }
            }
            item(key = "ambiance") { AddCard("◐", stringResource(R.string.look_ambiance), actions::pickAmbiance) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.look_intensity).uppercase(), style = CapsLabel, color = Color.White.copy(alpha = 0.7f))
            ThinSlider(st.k().toFloat(), { actions.setLookIntensity(st.current, (it / 5).roundToInt() * 5) }, Modifier.weight(1f).padding(horizontal = 8.dp).height(32.dp).testTag("look_k"),
                enabled = st.current != Looks.NATURAL, valueRange = 0f..100f)
            Text("${st.k()} %", Modifier.widthIn(min = 44.dp), style = MaterialTheme.typography.labelLarge.copy(fontFamily = ValueFont), color = Color.White)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton(stringResource(R.string.look_compare), compare, Modifier.weight(1f), enabled = ui.original != null, onClick = onCompare)
            PanelButton(stringResource(R.string.look_recipe), false, Modifier.weight(1f), onClick = onRecipe)
            PanelButton(stringResource(if (st.keepOriginal) R.string.look_keep_both else R.string.look_keep_look), false, Modifier.weight(1f)) {
                actions.setKeepOriginal(!st.keepOriginal)
            }
        }
    }
}

@Composable
internal fun LookCard(name: String, thumb: ImageBitmap?, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.width(76.dp).clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick)
        .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = name; this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(4.dp)).background(Graphite.high)
            .border(if (selected) 2.dp else 0.dp, if (selected) Amber else Color.Transparent, RoundedCornerShape(4.dp))) {
            thumb?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(1.5f), contentScale = ContentScale.Crop) }
        }
        Text(name, Modifier.padding(top = 3.dp), color = if (selected) Amber else Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Fin du carrousel : création d'un look (ambiance copiée d'une photo du téléphone). */
@Composable
private fun AddCard(symbol: String, label: String, onClick: () -> Unit) {
    Column(Modifier.width(76.dp).clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).testTag("look_ambiance")
        .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(4.dp)).border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center) {
            Text(symbol, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleLarge)
        }
        Text(label, Modifier.padding(top = 3.dp), color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PanelButton(text: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 44.dp).clip(PanelShape).background(Color.White.copy(alpha = if (enabled) 0.08f else 0.03f))
        .border(if (on) 1.5.dp else 0.dp, if (on) Amber else Color.Transparent, PanelShape)
        .clickable(enabled = enabled, onClick = onClick).semantics { role = Role.Button; selected = on }.padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = when { !enabled -> Color.White.copy(alpha = 0.35f); on -> Amber; else -> Color.White.copy(alpha = 0.85f) },
            style = CapsLabel.copy(fontSize = 12.sp, lineHeight = 14.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold), maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/**
 * Curseur discret : trait de 2 dp (ambre jusqu'à la valeur) et petit bouton rond, pour garder la place à l'image.
 * Toucher ou glisser pour régler ; réglable aussi par l'accessibilité.
 */
@Composable
internal fun ThinSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                       valueRange: ClosedFloatingPointRange<Float> = 0f..1f) {
    val active = if (enabled) Amber else Color.White.copy(alpha = 0.3f)
    val change by rememberUpdatedState(onChange)
    val start = valueRange.start; val span = valueRange.endInclusive - start
    val f = if (span > 0f) ((value - start) / span).coerceIn(0f, 1f) else 0f
    fun at(x: Float, width: Int, pad: Float) = start + span * ((x - pad) / (width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
    Canvas(modifier
        .semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(valueRange), valueRange)
            if (enabled) setProgress { change(it.coerceIn(valueRange)); true } else disabled()
        }
        .pointerInput(enabled, valueRange) {
            if (enabled) detectTapGestures { change(at(it.x, size.width, 6.dp.toPx())) }
        }
        .pointerInput(enabled, valueRange) {
            if (enabled) detectHorizontalDragGestures { c, _ -> c.consume(); change(at(c.position.x, size.width, 6.dp.toPx())) }
        }) {
        val pad = 6.dp.toPx(); val y = size.height / 2; val stroke = 2.dp.toPx()
        val x = pad + (size.width - 2 * pad) * f
        drawLine(Color.White.copy(alpha = 0.2f), Offset(pad, y), Offset(size.width - pad, y), stroke)
        drawLine(active, Offset(pad, y), Offset(x, y), stroke)
        drawCircle(active, 6.dp.toPx(), Offset(x, y))
    }
}

private fun pct(v: Float) = "${(v * 100).roundToInt()}"
private fun signed(v: Float) = (if (v > 0.004f) "+" else "") + pct(v)

/**
 * Recette du look en cours, réglée en direct sur la visée : couleur, tonalité, virage, matière, optique (dont les dix
 * fuites de lumière, leurs miroirs et leurs variantes tirées au sort), cadre. Enregistrer crée un look personnel.
 */
@Composable
internal fun LookRecipe(ui: CameraUi, actions: CameraActions, docked: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val st = ui.looks
    val look = st.look()
    val p = st.params
    fun edit(np: LookParams) = actions.editLook(np)
    Column(modifier.fillMaxWidth().clip(PanelShape).background(veil(docked)).padding(horizontal = 10.dp, vertical = 6.dp).testTag("recipe"),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClose).semantics { role = Role.Button; contentDescription = "‹" }, contentAlignment = Alignment.Center) {
                Icon(ZIcons.Back, stringResource(R.string.close), Modifier.size(18.dp), tint = Color.White)
            }
            Text(stringResource(R.string.look_recipe_title, lookLabel(st)), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val desc = when {
            look.params.ref != null -> stringResource(R.string.look_ambiance_desc)
            look.custom -> stringResource(R.string.look_custom_desc)
            else -> look.description.toString()
        }
        Text(desc, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))

        RecipeControls(look, p, ui.original ?: ui.frame, ::edit)
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton(stringResource(R.string.rec_reset), false, Modifier.weight(1f), enabled = st.edit != null) { actions.editLook(null) }
            PanelButton(stringResource(R.string.rec_save_new), true, Modifier.weight(1f)) { actions.saveLookAs(p) }
        }
        if (look.custom) PanelButton(stringResource(R.string.rec_delete), false, Modifier.fillMaxWidth().padding(bottom = 4.dp)) { actions.deleteLook(look.id); onClose() }
    }
}

/** Réglages de la recette de [look] (valeurs [p]) dans l'ordre de son type ; [source] : vignettes des fuites de lumière. */
@Composable
private fun RecipeControls(look: Look, p: LookParams, source: ImageBitmap?, edit: (LookParams) -> Unit) {
    // Ordre selon le type du look (recette d'origine) : les réglages qui font le look d'abord
    val spec = LookKinds.SPECS.getValue(if (look.params.ref != null) LookKind.COLOR else look.params.kind)
    val sections = recipeSections(source, p, edit)
    val order = spec.order + sections.keys.filter { it !in spec.order }
    order.filter { it !in spec.hide }.forEach { key ->
        val sec = sections[key] ?: return@forEach
        Section(sec.title)
        sec.items.sortedBy { (k, _) -> if (k == "pcHint") -1 else spec.lead.indexOf(k).let { i -> if (i < 0) Int.MAX_VALUE else i } }.forEach { (_, item) -> item() }
    }
    Section(R.string.rec_frame)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(R.string.rec_frame_none, R.string.rec_frame_instant, R.string.rec_frame_film).forEachIndexed { i, s ->
            PanelButton(stringResource(s), p.frame == i, Modifier.weight(1f)) { edit(p.copy(frame = i)) }
        }
    }
}

/**
 * Retouches d'un look après la prise (relecture, galerie) : recette et intensité par look, propres à cette image —
 * le look de la visée n'est pas modifié (sauf « Enregistrer comme nouveau look »).
 */
@androidx.compose.runtime.Stable
internal class LookEdits {
    var params by mutableStateOf<Map<String, LookParams>>(emptyMap())
    var ks by mutableStateOf<Map<String, Int>>(emptyMap())
    fun params(st: LookState, id: String): LookParams = params[id] ?: if (id == st.current) st.params else st.base(id)
    fun k(st: LookState, id: String): Int = ks[id] ?: st.k(id)
    fun edited(id: String) = id in params || id in ks
    fun reset(id: String) { params = params - id; ks = ks - id }
}

/** Panneau de retouche du look [id] après la prise : intensité, recette complète, retour d'origine, nouveau look. */
@Composable
internal fun LookAdjust(st: LookState, id: String, edits: LookEdits, source: ImageBitmap?, onSaveNew: (LookParams) -> Unit,
                        modifier: Modifier = Modifier) {
    val look = st.look(id)
    val p = edits.params(st, id)
    Column(modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()).testTag("look_adjust"),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        RecSlider(R.string.look_intensity, edits.k(st, id) / 100f, 0f..1f, { pct(it) + " %" }) {
            edits.ks = edits.ks + (id to ((it * 100) / 5).roundToInt() * 5)
        }
        RecipeControls(look, p, source) { edits.params = edits.params + (id to it) }
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton(stringResource(R.string.rec_reset), false, Modifier.weight(1f), enabled = edits.edited(id)) { edits.reset(id) }
            PanelButton(stringResource(R.string.rec_save_new), false, Modifier.weight(1f)) { onSaveNew(p) }
        }
    }
}

/** Réglage de la recette : clé (champ de [LookParams]) et contenu. */
private fun recItem(key: String, content: @Composable () -> Unit): Pair<String, @Composable () -> Unit> = key to content

/** Section de la recette : titre et réglages (clé du champ de [LookParams], contenu). */
private class RecSection(val title: Int, val items: List<Pair<String, @Composable () -> Unit>>)

/** Toutes les sections de la recette, par clé (voir [LookKinds]) ; l'ordre vient du type de look. */
private fun recipeSections(source: ImageBitmap?, p: LookParams, edit: (LookParams) -> Unit): Map<String, RecSection> = mapOf(
    "partial" to RecSection(R.string.rec_partial, listOf(
        recItem("pcHint") { PickHint(p.pcH) },
        recItem("pcH") { RecSlider(R.string.rec_pc_hue, p.pcH, 0f..1f, { "${(it * 360).roundToInt()}°" }) { edit(p.copy(pcH = it)) } },
        recItem("pcW") { RecSlider(R.string.rec_pc_tol, p.pcW, .02f..0.25f, { "± ${(it * 360).roundToInt()}°" }) { edit(p.copy(pcW = it)) } },
        recItem("pcA") { RecSlider(R.string.rec_pc_amount, p.pcA, 0f..1f, { pct(it) + " %" }) { edit(p.copy(pcA = it)) } },
    )),
    "color" to RecSection(R.string.rec_color, listOf(
        recItem("temp") { RecSlider(R.string.rec_temp, p.temp, -1f..1f, ::signed) { edit(p.copy(temp = it)) } },
        recItem("tint") { RecSlider(R.string.rec_tint, p.tint, -1f..1f, ::signed) { edit(p.copy(tint = it)) } },
        recItem("sat") { RecSlider(R.string.rec_sat, p.sat, 0f..2f, { pct(it) + " %" }) { edit(p.copy(sat = it)) } },
        recItem("comp") { RecSlider(R.string.rec_comp, p.comp, 0f..1f, ::pct) { edit(p.copy(comp = it)) } },
        recItem("dens") { RecSlider(R.string.rec_dens, p.dens, 0f..1f, ::pct) { edit(p.copy(dens = it)) } },
        recItem("densB") { RecSlider(R.string.rec_densb, p.densB, 0f..1f, ::pct) { edit(p.copy(densB = it)) } },
        recItem("mono") { RecSlider(R.string.rec_mono, p.mono, 0f..1f, { pct(it) + " %" }) { edit(p.copy(mono = it)) } },
    )),
    "hue" to RecSection(R.string.rec_hue, listOf(recItem("hue") { HueBandEditor(p, edit) })),
    "tone" to RecSection(R.string.rec_tone, listOf(
        recItem("con") { RecSlider(R.string.rec_con, p.con, -.5f..1f, ::signed) { edit(p.copy(con = it)) } },
        recItem("fade") { RecSlider(R.string.rec_fade, p.fade, 0f..0.3f, ::pct) { edit(p.copy(fade = it)) } },
        recItem("shoulder") { RecSlider(R.string.rec_shoulder, p.shoulder, 0f..1f, ::pct) { edit(p.copy(shoulder = it)) } },
    )),
    "toning" to RecSection(R.string.rec_toning, listOf(
        recItem("shA") {
            RecSlider(R.string.rec_shadows, p.shA, 0f..1f, ::pct) { edit(p.copy(shA = it)) }
            ToneRow(p.shT) { edit(p.copy(shT = it, shA = if (p.shA > 0f) p.shA else .4f)) }
        },
        recItem("hiA") {
            RecSlider(R.string.rec_highlights, p.hiA, 0f..1f, ::pct) { edit(p.copy(hiA = it)) }
            ToneRow(p.hiT) { edit(p.copy(hiT = it, hiA = if (p.hiA > 0f) p.hiA else .4f)) }
        },
    )),
    "texture" to RecSection(R.string.rec_texture, listOf(
        recItem("grain") { RecSlider(R.string.rec_grain, p.grain, 0f..0.15f, { "${(it * 1000).roundToInt() / 10f}" }) { edit(p.copy(grain = it)) } },
        recItem("gsize") { RecSlider(R.string.rec_gsize, p.gsize, 1f..3f, { "%.1f".format(java.util.Locale.ROOT, it) }) { edit(p.copy(gsize = it)) } },
        recItem("gsh") { RecSlider(R.string.rec_gsh, p.gsh, 0f..1f, ::pct) { edit(p.copy(gsh = it)) } },
        recItem("clar") { RecSlider(R.string.rec_clar, p.clar, -1f..1f, ::signed) { edit(p.copy(clar = it)) } },
        recItem("glow") { RecSlider(R.string.rec_glow, p.glow, 0f..1f, ::pct) { edit(p.copy(glow = it)) } },
        recItem("glowT") { RecSlider(R.string.rec_glow_t, p.glowT, .2f..0.9f, ::pct) { edit(p.copy(glowT = it)) } },
        recItem("halo") { RecSlider(R.string.rec_halo, p.halo, 0f..0.6f, ::pct) { edit(p.copy(halo = it)) } },
        recItem("mottle") {
            RecSlider(R.string.rec_mottle, p.mottle, 0f..1f, ::pct) { edit(p.copy(mottle = it)) }
            ToneRow(p.motT) { edit(p.copy(motT = it, mottle = if (p.mottle > 0f) p.mottle else .4f)) }
        },
    )),
    "optics" to RecSection(R.string.rec_optics, listOf(
        recItem("tilt") { RecSlider(R.string.rec_tilt, p.tilt, 0f..1f, ::pct) { edit(p.copy(tilt = it)) } },
        recItem("tiltY") { RecSlider(R.string.rec_tilt_y, p.tiltY, .1f..0.9f, ::pct) { edit(p.copy(tiltY = it)) } },
        recItem("vig") { RecSlider(R.string.rec_vig, p.vig, 0f..1f, ::pct) { edit(p.copy(vig = it)) } },
        recItem("leak") {
            RecSlider(R.string.rec_leak, p.leak, 0f..1f, ::pct) { edit(p.copy(leak = it)) }
            LeakPicker(source, p) { edit(if (it.leak > 0f) it else it.copy(leak = .55f)) }
        },
    )),
)

/** Couleur partielle : pastille de la couleur gardée et consigne (toucher l'image). */
@Composable
private fun PickHint(hue: Float) {
    val c = FloatArray(3).also { LookRenderer.hsvToRgb(hue, .85f, .9f, it) }
    Row(Modifier.padding(vertical = 4.dp).testTag("pick-hint"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(Color(c[0], c[1], c[2])).border(2.dp, Color.White, CircleShape))
        Text(stringResource(R.string.rec_pc_hint), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f))
    }
}

/** Retour de la pipette (couleur gardée, ou trop neutre), effacé après un instant. */
@Composable
internal fun PickNote(note: Int?, onShown: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(note) { if (note != null) { kotlinx.coroutines.delay(1600); onShown() } }
    if (note != null) Text(stringResource(note), modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.7f))
        .padding(horizontal = 14.dp, vertical = 7.dp).testTag("pick-note"), color = Color.White, style = MaterialTheme.typography.labelLarge)
}

/** Couleur par teinte : choix d'une des 8 plages, puis teinte, saturation et luminosité de cette plage. */
@Composable
private fun HueBandEditor(p: LookParams, edit: (LookParams) -> Unit) {
    var band by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    val names = listOf(R.string.band_red, R.string.band_orange, R.string.band_yellow, R.string.band_green, R.string.band_cyan, R.string.band_blue,
        R.string.band_purple, R.string.band_magenta).map { stringResource(it) }
    Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HueBands.SWATCH.forEachIndexed { i, argb ->
            val on = i == band
            val changed = p.hH[i] != 0f || p.hS[i] != 0f || p.hL[i] != 0f
            Box(Modifier.size(26.dp).clip(CircleShape).background(Color(argb)).border(if (on) 2.dp else 1.dp, if (on) Amber else Color.White.copy(alpha = if (changed) 0.8f else 0.25f), CircleShape)
                .clickable { band = i }.semantics { role = Role.Button; contentDescription = names[i]; selected = on })
        }
    }
    fun set(l: List<Float>, v: Float) = l.toMutableList().also { it[band] = v }
    Text(stringResource(R.string.rec_band, names[band]), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f))
    RecSlider(R.string.rec_hue_shift, p.hH[band], -1f..1f, ::signed) { edit(p.copy(hH = set(p.hH, it))) }
    RecSlider(R.string.rec_sat, p.hS[band], -1f..1f, ::signed) { edit(p.copy(hS = set(p.hS, it))) }
    RecSlider(R.string.rec_hue_lum, p.hL[band], -1f..1f, ::signed) { edit(p.copy(hL = set(p.hL, it))) }
}

@Composable
private fun Section(title: Int) {
    Text(stringResource(title), Modifier.padding(start = 2.dp, top = 10.dp, bottom = 1.dp).semantics { heading() }, style = CapsLabel.copy(fontSize = 11.sp, letterSpacing = 0.06.sp),
        color = Color.White.copy(alpha = 0.55f))
}

@Composable
private fun RecSlider(label: Int, value: Float, range: ClosedFloatingPointRange<Float>, format: (Float) -> String, onChange: (Float) -> Unit) {
    val name = stringResource(label)
    // Comme un sous-réglage du menu : cellule voilée, « Nom · valeur », trait fin et bouton ambre (réglage continu)
    Column(Modifier.fillMaxWidth().padding(top = 3.dp).clip(PanelShape).background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text("$name · ${format(value)}", maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = CapsLabel.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp), color = Color.White.copy(alpha = 0.85f))
        ThinSlider(value.coerceIn(range.start, range.endInclusive), onChange, Modifier.fillMaxWidth().height(26.dp).semantics { contentDescription = name },
            valueRange = range)
    }
}

@Composable
private fun ToneRow(current: Rgb, onPick: (Rgb) -> Unit) {
    Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tones.ALL.forEach { t ->
            val on = t == current
            val c = Color(t.r, t.g, t.b)
            val label = stringResource(R.string.rec_tone_pick, "#%02X%02X%02X".format((t.r * 255).toInt(), (t.g * 255).toInt(), (t.b * 255).toInt()))
            Box(Modifier.size(28.dp).clip(CircleShape).background(c).border(if (on) 2.dp else 1.dp, if (on) Amber else Color.White.copy(alpha = 0.3f), CircleShape)
                .clickable { onPick(t) }.semantics { role = Role.Button; contentDescription = label; selected = on })
        }
    }
}

/** Les dix fuites de lumière (vignettes sur la visée), miroirs, variante tirée au sort. */
@Composable
private fun LeakPicker(source: ImageBitmap?, p: LookParams, onChange: (LookParams) -> Unit) {
    val thumbs = rememberLookThumbs(source,
        Looks.LEAKS.indices.map { i -> Triple("$i", p.copy(leakType = i, leak = maxOf(.7f, p.leak), grain = 0f), 1f) }, width = 96)
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Looks.LEAKS.indices.chunked(5).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEach { i ->
                    val name = Looks.LEAKS[i].toString()
                    val on = p.leakType == i
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(3.dp)).clickable { onChange(p.copy(leakType = i)) }
                        .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = name; selected = on },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(3.dp)).background(Graphite.high)
                            .border(if (on) 2.dp else 0.dp, if (on) Amber else Color.Transparent, RoundedCornerShape(3.dp))) {
                            thumbs["$i"]?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(1.5f), contentScale = ContentScale.Crop) }
                        }
                        Text(name, color = if (on) Amber else Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton(stringResource(R.string.rec_flip_h), p.leakFlipX, Modifier.weight(1f)) { onChange(p.copy(leakFlipX = !p.leakFlipX)) }
            PanelButton(stringResource(R.string.rec_flip_v), p.leakFlipY, Modifier.weight(1f)) { onChange(p.copy(leakFlipY = !p.leakFlipY)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton(if (p.leakSeed > 0) stringResource(R.string.rec_random_n, p.leakSeed) else stringResource(R.string.rec_random), p.leakSeed > 0, Modifier.weight(1f)) {
                onChange(p.copy(leakSeed = 1 + kotlin.random.Random.nextInt(9_998)))
            }
            if (p.leakSeed > 0) PanelButton(stringResource(R.string.rec_origin), false, Modifier.weight(1f)) { onChange(p.copy(leakSeed = 0)) }
        }
    }
}

/** Relecture : rangée de looks pour changer après coup, et l'enregistrement de la version choisie. */
@Composable
internal fun ReviewLooks(st: LookState, source: ImageBitmap?, picked: String, onPick: (String) -> Unit, onSave: () -> Unit, modifier: Modifier = Modifier,
                         edits: LookEdits = remember { LookEdits() }, onSaveNew: (LookParams) -> Unit = {}) {
    val thumbs = rememberLookThumbs(source, st.all.map { Triple(it.id, edits.params(st, it.id), 1f) })
    var adjust by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().clip(PanelShape).background(Color.Black.copy(alpha = 0.55f)).padding(8.dp).testTag("review_looks"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.look_review_hint), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(st.all, key = { it.id }) { l -> LookCard(l.name.toString(), thumbs[l.id], l.id == picked) { onPick(l.id) } }
        }
        if (adjust && picked != Looks.NATURAL) LookAdjust(st, picked, edits, source, onSaveNew)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton(stringResource(if (adjust) R.string.look_adjust_hide else R.string.look_adjust), adjust, Modifier.weight(1f),
                enabled = picked != Looks.NATURAL) { adjust = !adjust }
            PanelButton(stringResource(R.string.look_review_save), true, Modifier.weight(1f), enabled = picked != Looks.NATURAL, onClick = onSave)
        }
    }
}
