package dev.zremote.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import dev.zremote.app.R
import dev.zremote.camera.TransferItem
import dev.zremote.camera.TransferState
import dev.zremote.ptp.ObjectFormat
import dev.zremote.ptp.ObjectInfo
import java.util.Locale

/**
 * Galerie en deux onglets : la carte du boîtier (vignettes chargées à la demande, filtres JPEG / RAW / vidéo, copie vers le
 * téléphone, pastille sur ce qui y est déjà) et le téléphone (ce que l'application y a rangé : copies, versions au look,
 * créations) ; transferts et leur progression.
 */
@Composable
fun GalleryScreen(ui: GalleryUi, actions: GalleryActions, snackbar: SnackbarHostState = remember { SnackbarHostState() }) {
    var tab by rememberSaveable { mutableIntStateOf(TAB_CARD) }
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    // Vignettes par rangée : pincer pour en changer ; informations et zone AF de la visionneuse, gardées
    var columns by rememberSaveable { mutableIntStateOf(3) }
    var viewerInfo by rememberSaveable { mutableIntStateOf(1) }
    var viewerAf by rememberSaveable { mutableStateOf(true) }
    // Look montré dans la visionneuse quand une photo en a une version (null : l'original)
    var viewerLook by rememberSaveable { mutableStateOf<String?>(null) }
    var dropVersion by remember { mutableStateOf<LookVersion?>(null) }
    // Création du téléphone dont la photo d'origine n'est pas dans la galerie : montrée seule
    var creation by remember { mutableStateOf<LookVersion?>(null) }
    // Filtres par type, un par onglet (null : tout)
    var cardFilter by rememberSaveable { mutableStateOf<FileKind?>(null) }
    var phoneFilter by rememberSaveable { mutableStateOf<FileKind?>(null) }
    // « Voir » à la fin d'un calcul : la création ouverte dès que la galerie est là
    LaunchedEffect(ui.focus, ui.handles != null) {
        val c = ui.focus ?: return@LaunchedEffect
        if (ui.handles == null) return@LaunchedEffect
        if (c.lead != null && c.lead in ui.handles) { viewerLook = c.version.look; selected = c.lead } else creation = c.version
        actions.focusShown()
    }
    val haptic = LocalHapticFeedback.current
    fun resize(delta: Int) {
        val n = (columns + delta).coerceIn(1, MAX_COLUMNS)
        if (n != columns) { columns = n; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
    }
    // Sélection multiple (appui long) ; les fichiers disparus de la carte en sortent d'eux-mêmes
    var selection by rememberSaveable { mutableStateOf(listOf<Int>()) }
    val present = ui.handles.orEmpty().toSet()
    val chosen = selection.filter { it in present }
    var confirm by rememberSaveable { mutableStateOf<List<Int>?>(null) }
    // Onglet Téléphone : sélection et effacement des fichiers du téléphone
    var phoneSelection by rememberSaveable { mutableStateOf(listOf<Long>()) }
    val phoneChosen = ui.phone.filter { it.id in phoneSelection }
    var phoneConfirm by remember { mutableStateOf<List<PhoneFile>?>(null) }
    var phoneOpen by rememberSaveable { mutableStateOf<Long?>(null) }
    val selecting = if (tab == TAB_CARD) chosen.isNotEmpty() else phoneChosen.isNotEmpty()
    BackHandler {
        when {
            tab == TAB_CARD && chosen.isNotEmpty() -> selection = emptyList()
            tab == TAB_PHONE && phoneChosen.isNotEmpty() -> phoneSelection = emptyList()
            else -> actions.back()
        }
    }
    val bigger = stringResource(R.string.gallery_bigger)
    val smaller = stringResource(R.string.gallery_smaller)
    fun toggle(h: Int) { selection = if (h in chosen) chosen - h else chosen + h }
    fun togglePhone(f: PhoneFile) { phoneSelection = if (f.id in phoneSelection) phoneSelection - f.id else phoneSelection + f.id }
    // Carte : fichiers du filtre choisi (type inconnu tant que le fichier n'est pas lu : écarté du filtre)
    val cardShown = ui.handles?.let { l -> cardFilter?.let { k -> l.filter { ui.types[it] == k } } ?: l }
    val phoneGrid = ui.phone.filter { !it.creation }
    val phoneShown = phoneFilter?.let { k -> phoneGrid.filter { it.kind == k } } ?: phoneGrid
    Box(Modifier.fillMaxSize()) {
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!selecting) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = actions::back) { Icon(ZIcons.Back, stringResource(R.string.gallery_back)) }
                    Text(stringResource(R.string.gallery_title), Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = actions::refresh) { Icon(ZIcons.Refresh, stringResource(R.string.refresh), Modifier.size(22.dp)) }
                }
            } else if (tab == TAB_CARD) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).background(Amber.copy(alpha = 0.14f)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { selection = emptyList() }) { Icon(ZIcons.Close, stringResource(R.string.cancel_action), tint = Color.White) }
                    Text(pluralStringResource(R.plurals.gallery_selected, chosen.size, chosen.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val all = cardShown.orEmpty()
                    ZButton(stringResource(if (chosen.containsAll(all)) R.string.gallery_select_none else R.string.gallery_select_all),
                        { selection = if (chosen.containsAll(all)) emptyList() else (chosen + all).distinct() }, quiet = true)
                    ZButton(stringResource(R.string.gallery_copy), { actions.download(chosen); selection = emptyList() }, Modifier.padding(start = 4.dp), primary = true)
                    IconButton(onClick = { confirm = chosen }) { Icon(ZIcons.Delete, stringResource(R.string.gallery_delete), tint = ErrorRed) }
                }
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).background(Amber.copy(alpha = 0.14f)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { phoneSelection = emptyList() }) { Icon(ZIcons.Close, stringResource(R.string.cancel_action), tint = Color.White) }
                    Text(pluralStringResource(R.plurals.gallery_selected, phoneChosen.size, phoneChosen.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    val all = phoneShown.map { it.id }
                    ZButton(stringResource(if (phoneSelection.containsAll(all)) R.string.gallery_select_none else R.string.gallery_select_all),
                        { phoneSelection = if (phoneSelection.containsAll(all)) emptyList() else (phoneSelection + all).distinct() }, quiet = true)
                    IconButton(onClick = { phoneConfirm = phoneChosen }) { Icon(ZIcons.Delete, stringResource(R.string.gallery_delete), tint = ErrorRed) }
                }
            }
            GalleryTabs(tab, ui.handles?.size, ui.phone.size, ui.processing != null) { t -> tab = t; selection = emptyList(); phoneSelection = emptyList() }
            // Calcul en cours sur le téléphone : pastille animée sous les onglets
            ui.processing?.let { ProcessingChip(it, Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp)) }
            if (tab == TAB_PHONE) {
                PhoneTab(ui, phoneShown, phoneFilter, { phoneFilter = it }, columns, actions, phoneSelection,
                    onOpen = { f -> if (phoneChosen.isNotEmpty()) togglePhone(f) else phoneOpen = f.id }, onLong = ::togglePhone,
                    onCreation = { c -> if (c.lead != null && c.lead in present) { viewerLook = c.version.look; selected = c.lead } else creation = c.version },
                    modifier = Modifier.pinchColumns(::resize))
                return@Column
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(stringResource(R.string.auto_transfer), Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                AutoTransferSelector(ui.autoTransfer, actions::setAutoTransfer)
                ui.studioOpen?.let { StudioTakesOver(it) }
            }
            if (ui.transfers.isNotEmpty()) TransferList(ui.transfers, actions::clearFinished)
            if (ui.pickingDexp) PickBanner(actions::cancelPick)
            if (ui.phoneDeleted.isNotEmpty()) PhoneDeletedBanner(ui.phoneDeleted.size, { confirm = ui.phoneDeleted }) { actions.keepOnCamera(ui.phoneDeleted) }
            // Filtres : seulement les types présents sur la carte
            val counts = ui.handles.orEmpty().mapNotNull { ui.types[it] }.groupingBy { it }.eachCount()
            if (counts.size > 1 || cardFilter != null) FilterPills(
                listOf(null to (ui.handles?.size ?: 0)) + CARD_KINDS.mapNotNull { k -> counts[k]?.let { k to it } }, cardFilter, { cardFilter = it },
                Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            when {
                ui.error != null -> Text(stringResource(R.string.gallery_unavailable, ui.error), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                ui.handles == null || cardShown == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                ui.handles.isEmpty() -> Text(stringResource(R.string.gallery_empty), Modifier.padding(16.dp))
                else -> LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().padding(horizontal = 12.dp).testTag("gallery_grid")
                    .pinchColumns(::resize)
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(bigger) { resize(-1); true },
                            CustomAccessibilityAction(smaller) { resize(+1); true },
                        )
                    },
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "count") {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(pluralStringResource(R.plurals.gallery_count, cardShown.size, cardShown.size), Modifier.padding(top = 8.dp, bottom = 4.dp, end = 8.dp), style = MaterialTheme.typography.titleSmall)
                                if (chosen.isEmpty()) Text(stringResource(R.string.gallery_select_hint), Modifier.padding(top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            // Dates des fichiers en cours de lecture : l'ordre de prise se met en place
                            ui.reading?.let { (done, total) ->
                                Text(stringResource(R.string.gallery_reading, done, total), Modifier.padding(bottom = 4.dp).testTag("gallery-reading"),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                LinearProgressIndicator(progress = { done / total.coerceAtLeast(1).toFloat() }, Modifier.fillMaxWidth().padding(bottom = 6.dp))
                            }
                        }
                    }
                    fun tile(h: Int) = item(key = h) {
                        Thumb(h, actions, h in chosen, tag = columns <= 5, versions = ui.versions, stack = ui.stacks[h]?.size ?: 0, onPhone = h in ui.onPhone, flash = h in ui.flashes,
                            modifier = Modifier.animateItem(), onLongClick = { toggle(h) }) {
                            when {
                                ui.pickingDexp -> actions.doubleExposure(h)
                                chosen.isEmpty() -> selected = h
                                else -> toggle(h)
                            }
                        }
                    }
                    // Par jour de prise, le plus récent en tête (filtre : les jours gardent leurs seuls fichiers du type)
                    if (ui.days.sumOf { it.count } == ui.handles.size) {
                        var start = 0
                        val keep = cardShown.toHashSet()
                        ui.days.forEach { d ->
                            val block = ui.handles.subList(start, start + d.count).filter { it in keep }
                            start += d.count
                            if (block.isEmpty()) return@forEach
                            item(span = { GridItemSpan(maxLineSpan) }, key = "day-${block.first()}") { DayHeader(d.copy(count = block.size)) }
                            block.forEach { tile(it) }
                        }
                    } else cardShown.forEach { tile(it) }
                }
            }
        }
    }
    selected?.takeIf { ui.handles.orEmpty().isNotEmpty() }?.let { h ->
        PhotoViewer(cardShown?.takeIf { h in it } ?: ui.handles.orEmpty(), h, actions, viewerInfo, { viewerInfo = it }, viewerAf, { viewerAf = it },
            onDelete = { confirm = listOf(it) }, onClose = { selected = null },
            versions = ui.versions, looks = ui.looks, rendering = ui.rendering, preferred = viewerLook, onPreferred = { viewerLook = it },
            onDeleteVersion = { dropVersion = it }, stacks = ui.stacks, stackKinds = ui.stackKinds,
            onFavorite = { lead, h -> actions.seriesFavorite(lead, h); selected = null })
    }
    }
    phoneOpen?.let { id ->
        val list = phoneShown.takeIf { l -> l.any { it.id == id } } ?: ui.phone
        if (list.none { it.id == id }) phoneOpen = null
        else PhoneViewer(list, id, actions, onDelete = { phoneConfirm = listOf(it) }) { phoneOpen = null }
    }
    creation?.let { v -> CreationView(v, actions) { creation = null } }
    dropVersion?.let { v ->
        ZConfirm(stringResource(R.string.version_delete_title, v.name), stringResource(R.string.gallery_delete),
            { actions.deleteVersion(v); dropVersion = null }, { dropVersion = null }, stringResource(R.string.cancel_action), danger = true) {
            ZNote(stringResource(R.string.version_delete_text))
        }
    }
    phoneConfirm?.let { files ->
        ZConfirm(pluralStringResource(R.plurals.phone_delete_title, files.size, files.size), stringResource(R.string.gallery_delete),
            { actions.deletePhone(files); phoneSelection = emptyList(); phoneConfirm = null }, { phoneConfirm = null }, stringResource(R.string.cancel_action), danger = true) {
            ZNote(stringResource(R.string.phone_delete_text))
        }
    }
    confirm?.let { targets ->
        // Un empilement s'efface avec toutes ses vues : le compte les inclut
        val count = targets.sumOf { ui.stacks[it]?.size ?: 1 }
        // Série à « meilleure photo » : toute la série, ou seulement la préférée gardée
        val series = targets.any { ui.stackKinds[it] == dev.zremote.app.BEST && (ui.stacks[it]?.size ?: 0) > 1 }
        ZConfirm(pluralStringResource(R.plurals.delete_confirm_title, count, count),
            stringResource(if (series) R.string.delete_whole_series else R.string.gallery_delete),
            { actions.delete(targets); selection = emptyList(); confirm = null }, { confirm = null }, stringResource(R.string.cancel_action), danger = true) {
            ZNote(stringResource(R.string.delete_confirm_text))
            if (series) {
                ZNote(stringResource(R.string.delete_series_text))
                ZButton(stringResource(R.string.delete_keep_favorite), { actions.deleteKeepingFavorites(targets); selection = emptyList(); confirm = null },
                    Modifier.fillMaxWidth(), quiet = true)
            }
        }
    }
}

/** Séparation de la galerie : le jour de prise (aujourd'hui, hier, ou la date), ou les fichiers pas encore lus. */
@Composable
internal fun DayHeader(d: GalleryDay, unknown: Int = R.string.gallery_unread) {
    val locale = LocalConfiguration.current.locales[0]
    val label = when (d.date) {
        "" -> stringResource(unknown)
        java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) -> stringResource(R.string.gallery_today)
        java.time.LocalDate.now().minusDays(1).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) -> stringResource(R.string.gallery_yesterday)
        else -> runCatching {
            java.time.LocalDate.parse(d.date, java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL).withLocale(locale))
                .replaceFirstChar { it.titlecase(locale) }
        }.getOrDefault(d.date)
    }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp).testTag("gallery-day"), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(pluralStringResource(R.plurals.gallery_count, d.count, d.count), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Bandeau des images calculées gardées sur le téléphone, la plus récente à gauche ; un toucher l'ouvre. */
@Composable
internal fun Creations(items: List<GalleryCreation>, processing: ProcessingUi?, actions: GalleryActions, onOpen: (GalleryCreation) -> Unit) {
    Column(Modifier.padding(top = 10.dp)) {
        Text(stringResource(R.string.gallery_creations), Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("gallery-creations")) {
            // Celle qui se calcule : en premier, anneau animé et avancement
            processing?.let { p ->
                item(key = "processing") {
                    Box(Modifier.width(132.dp).height(88.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.dp, Amber.copy(alpha = 0.5f), MaterialTheme.shapes.small).testTag("creation-processing"), contentAlignment = Alignment.Center) {
                        ProcessingRing(34.dp, Modifier.padding(bottom = 16.dp))
                        Text(processingLabel(p), Modifier.align(Alignment.BottomCenter).padding(horizontal = 6.dp, vertical = 5.dp),
                            color = Amber, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            items(items.size, key = { items[it].version.id }) { i ->
                val c = items[i]
                val img by produceState<ImageBitmap?>(null, c.version.id) { value = actions.versionImage(c.version, MERGED_THUMB_PX) }
                Box(Modifier.width(132.dp).height(88.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onOpen(c) }.semantics { contentDescription = c.version.name }) {
                    img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    Text(c.version.name, Modifier.align(Alignment.BottomStart).padding(5.dp).background(Graphite.base.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                        .border(1.dp, Amber.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                        color = Amber, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

/** Une création du téléphone montrée en grand, seule (sa photo d'origine n'est pas sur la carte en ce moment). */
@Composable
private fun CreationView(v: LookVersion, actions: GalleryActions, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val img by produceState<ImageBitmap?>(null, v.id) { value = actions.versionImage(v, 2048) }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("creation-view")) {
        img?.let { Image(it, v.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(ZIcons.Close, stringResource(R.string.cancel_action), tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(v.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.gallery_creation_where), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun Thumb(
    handle: Int, actions: GalleryActions, checked: Boolean, tag: Boolean, versions: Map<String, List<LookVersion>>,
    modifier: Modifier = Modifier, stack: Int = 0, onPhone: Boolean = false, flash: Boolean = false, onLongClick: () -> Unit, onClick: () -> Unit,
) {
    val info by produceState<ObjectInfo?>(null, handle) { value = actions.info(handle) }
    // Une image calculée de cette vue (fusion, HDR, ND, double exposition) la montre à sa place
    val merged = info?.let { versions[versionKey(it.filename)]?.firstOrNull { v -> v.look in dev.zremote.app.MERGED } }
    // Vignette illisible (fichier sans aperçu, ou disparu de la carte) : son nom et son type, pas une case grise muette
    var missing by remember(handle, merged) { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, handle, merged) {
        value = merged?.let { actions.versionImage(it, MERGED_THUMB_PX) } ?: actions.thumbnail(handle)
        missing = value == null
    }
    val looked = info?.let { versions[versionKey(it.filename)]?.size } ?: 0
    val copied = stringResource(R.string.gallery_on_phone)
    val photoDescription = stringResource(R.string.photo_description, handle) + (if (onPhone) ", $copied" else "") +
        (if (looked > 0) ", " + pluralStringResource(R.plurals.gallery_versions, looked, looked) else "") +
        (if (stack > 0) ", " + stringResource(R.string.viewer_stack_shots) + " : " + pluralStringResource(R.plurals.gallery_stack, stack, stack) else "") +
        (if (flash) ", " + stringResource(R.string.gallery_flash) else "")
    Box(
        modifier.aspectRatio(1.5f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (checked) Modifier.border(2.5.dp, Amber, MaterialTheme.shapes.small) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = photoDescription; selected = checked },
    ) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (checked) 0.7f else 1f) }
        if (missing) Column(Modifier.align(Alignment.Center).padding(6.dp).testTag("thumb-missing"), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(info?.filename?.substringAfterLast('.', "")?.uppercase() ?: "?", color = Amber, style = MaterialTheme.typography.labelLarge)
            Text(info?.filename ?: stringResource(R.string.thumb_unreadable), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (checked) Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp).background(Amber, CircleShape), contentAlignment = Alignment.Center) {
            Icon(ZIcons.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        // Copie sur le téléphone : pastille en haut à gauche (la coche de sélection prend sa place)
        if (onPhone && !checked) Box(Modifier.align(Alignment.TopStart).padding(5.dp).size(20.dp).background(Graphite.base.copy(alpha = 0.75f), CircleShape)
            .testTag("on-phone"), contentAlignment = Alignment.Center) {
            Icon(ZIcons.Download, null, Modifier.size(13.dp), tint = PhoneInk)
        }
        // Versions au look gardées sur le téléphone : pastille ambrée, le nombre si la place le permet
        if (looked > 0) Row(Modifier.align(Alignment.TopEnd).padding(5.dp).background(Graphite.base.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ZIcons.Look, null, Modifier.size(11.dp), tint = Amber)
            if (tag) Text("$looked", Modifier.padding(start = 3.dp), color = Amber, style = MaterialTheme.typography.labelSmall)
        }
        // Éclair de nuit (bloc 7.6) : la vue contient un éclair
        if (flash) Box(Modifier.align(Alignment.TopCenter).padding(5.dp).size(20.dp).background(Graphite.base.copy(alpha = 0.75f), CircleShape)
            .testTag("flash-badge"), contentAlignment = Alignment.Center) { GlyphIcon(BoltGlyph, null, Amber, 14.dp) }
        // Empilement de mises au point : une seule photo (la fusion), ses vues dans la visionneuse
        if (stack > 0) Text(pluralStringResource(R.plurals.gallery_stack, stack, stack),
            Modifier.align(Alignment.BottomStart).padding(5.dp).background(Graphite.base.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                .border(1.dp, Amber.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp).testTag("stack-badge"),
            color = Amber, style = MaterialTheme.typography.labelSmall)
        if (tag) info?.let { i ->
            val tag = i.filename.substringAfterLast('.', "").uppercase()
            Text(tag, Modifier.align(Alignment.BottomEnd).padding(5.dp).background(Graphite.base.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                color = if (i.format == ObjectFormat.JPEG) Color.White else Amber, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun TransferList(items: List<TransferItem>, onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val active = items.count { it.state == TransferState.QUEUED || it.state == TransferState.RUNNING }
            Text(if (active > 0) stringResource(R.string.transfers_active, active) else stringResource(R.string.transfers), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            ZButton(stringResource(R.string.clear_finished), onClear)
        }
        items.take(4).forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                Text(
                    when (t.state) {
                        TransferState.QUEUED -> stringResource(R.string.transfer_queued)
                        TransferState.RUNNING -> "${(t.fraction * 100).toInt()} %"
                        TransferState.DONE -> "✓ ${sizeText(t.size)}"
                        TransferState.FAILED -> stringResource(R.string.transfer_failed)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (t.state == TransferState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (t.state == TransferState.RUNNING) LinearProgressIndicator(progress = { t.fraction }, Modifier.fillMaxWidth())
        }
    }
}

/** Taille lisible dans la langue de l'interface (Mo/Ko/o ou MB/KB/B). */
@Composable
fun sizeText(bytes: Long): String = when {
    bytes >= 1 shl 20 -> stringResource(R.string.size_mb, String.format(Locale.ROOT, "%.1f", bytes / 1048576.0))
    bytes >= 1 shl 10 -> stringResource(R.string.size_kb, (bytes / 1024).toInt())
    else -> stringResource(R.string.size_b, bytes.toInt())
}

/** Date PTP « AAAAMMJJThhmmss » au format court de la langue (01/12/2026 10:15:30, 12/1/26 10:15:30 AM…). */
fun formatDate(ptp: String, locale: Locale): String {
    val d = runCatching { java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT).parse(ptp.take(15)) }.getOrNull() ?: return ptp
    return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.MEDIUM, locale).format(d)
}

/** Vignettes par rangée, au plus. */
internal const val MAX_COLUMNS = 8
internal const val TAB_CARD = 0
internal const val TAB_PHONE = 1
/** Filtres de l'onglet Carte, dans cet ordre. */
private val CARD_KINDS = listOf(FileKind.JPEG, FileKind.RAW, FileKind.HEIF, FileKind.VIDEO)
/** Ce qui est sur le téléphone : bleu clair, distinct de l'ambre des réglages. */
internal val PhoneInk = Color(0xFF7FC8FF)
/** Vignette d'une image calculée (grand côté). */
internal const val MERGED_THUMB_PX = 360

/**
 * Pincer la grille : écarter les doigts agrandit les vignettes (une colonne de moins), les rapprocher les réduit.
 * Vu avant la grille (passe initiale) : deux doigts ne font ni défiler ni ouvrir une photo ; un doigt reste à elle.
 */
internal fun Modifier.pinchColumns(onStep: (Int) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var scale = 1f
        do {
            val ev = awaitPointerEvent(PointerEventPass.Initial)
            if (ev.changes.count { it.pressed } >= 2) {
                scale *= ev.calculateZoom()
                when {
                    scale > 1.25f -> { onStep(-1); scale = 1f }
                    scale < 0.8f -> { onStep(+1); scale = 1f }
                }
                ev.changes.forEach { it.consume() }
            }
        } while (ev.changes.any { it.pressed })
    }
}

/** Photos effacées de la galerie du téléphone mais encore sur la carte : les effacer du boîtier aussi, ou les garder. */
@Composable
private fun PickBanner(onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).background(Amber.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = 8.dp).testTag("dexp-pick"), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.dexp_pick_banner), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        ZButton(stringResource(R.string.cancel_action), onCancel, quiet = true)
    }
}

@Composable
private fun PhoneDeletedBanner(count: Int, onErase: () -> Unit, onKeep: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).background(ErrorRed.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
        .padding(12.dp).testTag("phone-deleted")) {
        Text(pluralStringResource(R.plurals.phone_deleted, count, count), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ZButton(stringResource(R.string.phone_deleted_keep), onKeep, Modifier.weight(1f), quiet = true)
            ZButton(stringResource(R.string.phone_deleted_erase), onErase, Modifier.weight(1.4f), danger = true)
        }
    }
}
