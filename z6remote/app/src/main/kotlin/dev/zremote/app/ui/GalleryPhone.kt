package dev.zremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.zremote.app.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Onglets de la galerie : la carte du boîtier, le téléphone. Chacun avec son nombre de fichiers ; un anneau animé sur
 * Téléphone pendant un calcul (l'image calculée y arrivera).
 */
@Composable
internal fun GalleryTabs(tab: Int, card: Int?, phone: Int, processing: Boolean, onTab: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(ZShape).background(ZVeil).padding(3.dp).testTag("gallery-tabs"),
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        TabCell(tab == TAB_CARD, stringResource(R.string.gallery_tab_card), card, Amber, false) { onTab(TAB_CARD) }
        TabCell(tab == TAB_PHONE, stringResource(R.string.gallery_tab_phone), phone, PhoneInk, processing) { onTab(TAB_PHONE) }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabCell(on: Boolean, label: String, count: Int?, ink: Color, ring: Boolean, onClick: () -> Unit) {
    Row(Modifier.weight(1f).heightIn(min = 42.dp).clip(ZShape).background(if (on) ink.copy(alpha = 0.18f) else Color.Transparent)
        .border(if (on) 1.dp else 0.dp, if (on) ink.copy(alpha = 0.7f) else Color.Transparent, ZShape)
        .clickable(role = Role.Tab, onClick = onClick).semantics { selected = on }.padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (ring) ProcessingRing(16.dp, Modifier.padding(end = 6.dp))
        Text(label, color = if (on) ink else Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.titleSmall, maxLines = 1)
        count?.let { Text(" · $it", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
    }
}

/** Filtres par type : « Tout » puis chaque type présent, avec son nombre de fichiers. */
@Composable
internal fun FilterPills(options: List<Pair<FileKind?, Int>>, chosen: FileKind?, onChoose: (FileKind?) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("gallery-filters"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (k, n) ->
            val on = k == chosen
            Text(stringResource(R.string.filter_count, kindLabel(k), n),
                Modifier.clip(RoundedCornerShape(50)).background(if (on) Amber else ZVeil).clickable(role = Role.RadioButton) { onChoose(k) }
                    .semantics { selected = on }.padding(horizontal = 12.dp, vertical = 6.dp),
                color = if (on) Color.Black else Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun kindLabel(k: FileKind?) = when (k) {
    null -> stringResource(R.string.filter_all)
    FileKind.JPEG -> "JPEG"
    FileKind.RAW -> stringResource(R.string.filter_raw)
    FileKind.HEIF -> "HEIF"
    FileKind.VIDEO -> stringResource(R.string.filter_video)
    FileKind.OTHER -> stringResource(R.string.filter_other)
}

/** Jour (AAAAMMJJ, fuseau du téléphone) d'un fichier du téléphone ; "" si sa date est inconnue. */
private fun PhoneFile.day(): String =
    if (dateMs <= 0) "" else Instant.ofEpochMilli(dateMs).atZone(ZoneId.systemDefault()).toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE)

/**
 * Onglet Téléphone : les créations en bandeau (et celle qui se calcule), puis les copies de la carte et les versions au
 * look, par jour ; une pastille « SD » sur ce qui est aussi sur la carte (sans elle : le fichier n'existe que sur le téléphone).
 */
@Composable
internal fun PhoneTab(
    ui: GalleryUi, shown: List<PhoneFile>, filter: FileKind?, onFilter: (FileKind?) -> Unit, columns: Int, actions: GalleryActions,
    selection: List<Long>, onOpen: (PhoneFile) -> Unit, onLong: (PhoneFile) -> Unit, onCreation: (GalleryCreation) -> Unit, modifier: Modifier = Modifier,
) {
    val grid = ui.phone.filter { !it.creation }
    val counts = grid.groupingBy { it.kind }.eachCount()
    LazyVerticalGrid(GridCells.Fixed(columns), modifier.fillMaxSize().padding(horizontal = 12.dp).testTag("phone_grid"),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "where") {
            val only = ui.phone.count { !it.onCard }
            Text(stringResource(R.string.phone_where) + " · " + pluralStringResource(R.plurals.phone_only_count, only, only),
                Modifier.padding(top = 8.dp, bottom = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ui.creations.isNotEmpty() || ui.processing != null) item(span = { GridItemSpan(maxLineSpan) }, key = "creations") {
            Creations(ui.creations, ui.processing, actions, onCreation)
        }
        if (ui.studioSessions.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "studio") { StudioSessions(ui.studioSessions) }
        item(span = { GridItemSpan(maxLineSpan) }, key = "copies") {
            Column(Modifier.padding(top = 10.dp)) {
                Text(stringResource(R.string.phone_copies), Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.titleSmall)
                if (counts.size > 1 || filter != null) FilterPills(listOf(null to grid.size) + CARD_ORDER.mapNotNull { k -> counts[k]?.let { k to it } }, filter, onFilter)
            }
        }
        if (grid.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
            Text(stringResource(R.string.phone_empty), Modifier.padding(vertical = 12.dp).testTag("phone-empty"), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        var day: String? = null
        var run = ArrayList<PhoneFile>()
        fun flush() {
            if (run.isEmpty()) return
            val block = run; val d = day.orEmpty()
            item(span = { GridItemSpan(maxLineSpan) }, key = "pday-${block.first().id}") { DayHeader(GalleryDay(d, block.size), unknown = R.string.phone_undated) }
            block.forEach { f ->
                item(key = "p${f.id}") { PhoneThumb(f, actions, f.id in selection, tag = columns <= 5, onClick = { onOpen(f) }, onLongClick = { onLong(f) }) }
            }
            run = ArrayList()
        }
        for (f in shown) {
            val d = f.day()
            if (d != day) { flush(); day = d }
            run += f
        }
        flush()
    }
}

/** Séances Studio (bloc 11.2) : dossier de Téléchargements/ZRemote et nombre de vues ; l'ouverte en tête, marquée. */
@Composable
private fun StudioSessions(sessions: List<StudioFolderUi>) = Column(Modifier.padding(top = 10.dp).testTag("studio-sessions")) {
    Text(stringResource(R.string.studio_sessions), Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.titleSmall)
    sessions.forEach { s ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (s.open) Text(stringResource(R.string.studio_open_badge), Modifier.padding(end = 8.dp), color = Amber, style = MaterialTheme.typography.labelSmall)
            Text(pluralStringResource(R.plurals.studio_folder_files, s.files, s.files), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val CARD_ORDER = listOf(FileKind.JPEG, FileKind.RAW, FileKind.HEIF, FileKind.VIDEO, FileKind.OTHER)

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun PhoneThumb(f: PhoneFile, actions: GalleryActions, checked: Boolean, tag: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val image by produceState<ImageBitmap?>(null, f.id) { value = actions.phoneImage(f, MERGED_THUMB_PX) }
    val where = stringResource(if (f.onCard) R.string.phone_also_card else R.string.phone_only)
    Box(
        Modifier.aspectRatio(1.5f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (checked) Modifier.border(2.5.dp, Amber, MaterialTheme.shapes.small) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = f.name + ", " + where; selected = checked }.testTag("phone-file"),
    ) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (checked) 0.7f else 1f) }
        if (checked) Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp).background(Amber, CircleShape), contentAlignment = Alignment.Center) {
            Icon(ZIcons.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        // Aussi sur la carte : « SD » ; version au look : son nom, en ambre
        if (f.onCard) Text("SD", Modifier.align(Alignment.TopEnd).padding(5.dp).background(Graphite.base.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp), color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
        f.label?.takeIf { tag }?.let { l ->
            Text(l, Modifier.align(Alignment.BottomStart).padding(5.dp).background(Graphite.base.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp), color = Amber, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (tag && f.look == null) Text(f.name.substringAfterLast('.', "").uppercase(),
            Modifier.align(Alignment.BottomEnd).padding(5.dp).background(Graphite.base.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
            color = if (f.kind == FileKind.JPEG) Color.White else Amber, style = MaterialTheme.typography.labelSmall)
    }
}

/** Fichier du téléphone en grand : balayer pour passer au suivant ; nom, type, taille, date, où il se trouve ; effacer. */
@Composable
internal fun PhoneViewer(files: List<PhoneFile>, start: Long, actions: GalleryActions, onDelete: (PhoneFile) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val pager = rememberPagerState(initialPage = files.indexOfFirst { it.id == start }.coerceAtLeast(0)) { files.size }
    val locale = LocalConfiguration.current.locales[0]
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("phone-viewer")) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { files[it].id }) { i ->
            val f = files[i]
            val img by produceState<ImageBitmap?>(null, f.id) { value = actions.phoneImage(f, 2048) }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                img?.let { Image(it, f.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
        }
        val f = files.getOrNull(pager.currentPage) ?: return@Box
        Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(ZIcons.Close, stringResource(R.string.cancel_action), tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(f.name, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val parts = listOfNotNull(f.label ?: kindLabel(f.kind), f.size.takeIf { it > 0 }?.let { sizeText(it) },
                    f.dateMs.takeIf { it > 0 }?.let { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT, locale).format(java.util.Date(it)) })
                Text(parts.joinToString(" · "), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                Text(stringResource(if (f.onCard) R.string.phone_also_card else R.string.phone_only), color = if (f.onCard) Color.White.copy(alpha = 0.7f) else PhoneInk,
                    style = MaterialTheme.typography.labelSmall, modifier = Modifier.testTag("phone-where"))
            }
            IconButton(onClick = { onDelete(f) }) { Icon(ZIcons.Delete, stringResource(R.string.gallery_delete), tint = ErrorRed) }
        }
        Text("${pager.currentPage + 1} / ${files.size}", Modifier.align(Alignment.BottomCenter).padding(16.dp).height(20.dp),
            color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
    }
}
