package red.elevated.sundial.style

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import red.elevated.sundial.R
import red.elevated.sundial.engine.Style

/** The chips above the icons. */
enum class Filter(@param:StringRes val title: Int, val category: String? = null) {
    ALL(R.string.filter_all),
    PHONE(R.string.filter_phone),
    APPS(R.string.category_apps, IconEntry.APPS),
    ALTERNATIVES(R.string.category_alternatives, IconEntry.ALTERNATIVES),
    FOLDERS(R.string.category_folders, IconEntry.FOLDERS),
    CALENDAR(R.string.category_calendar, IconEntry.CALENDAR),
    SYMBOLS(R.string.category_symbols, IconEntry.SYMBOLS),
    LETTERS(R.string.category_letters, IconEntry.LETTERS),
    DRAWER(R.string.category_drawer, IconEntry.DRAWER),
}

/** Heading for a category of assets/icons.tsv. */
@StringRes
fun categoryName(id: String): Int = Filter.entries.find { it.category == id }?.title ?: R.string.category_other

/**
 * All icons of the pack in the look that is set on the page "Colours".
 *
 * @param giveBack for a launcher that has opened the app to get an icon from it
 */
@Composable
fun IconsScreen(model: PagesModel, bottom: Dp, giveBack: ((IconEntry) -> Unit)? = null) {
    val sundial = LocalContext.current.sundial
    val query = model.query
    val filter by model.filter.collectAsStateWithLifecycle()
    val style by sundial.choices.style.collectAsStateWithLifecycle()
    val phone by sundial.phone.apps.collectAsStateWithLifecycle()
    val picks by sundial.choices.picks.collectAsStateWithLifecycle()
    val drawn by sundial.choices.drawn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val dark = LocalConfiguration.current.isDark
    // The icons that this phone has drawn are not in the list of the pack
    val all by produceState<List<IconEntry>?>(null, phone) {
        value = sundial.icons.all() + phone.orEmpty().mapNotNull { app ->
            app.icon?.takeIf(Drawings::isDrawing)?.let { IconEntry(it, app.label, IconEntry.APPS, it, listOf(app.id)) }
        }
    }
    val found by produceState<Found?>(null, all, phone, picks, drawn, filter, query) {
        val entries = all ?: return@produceState
        val apps = phone
        if (filter == Filter.PHONE && apps == null) return@produceState
        value = withContext(Dispatchers.Default) {
            // The ones that the apps of this phone have now, in the order of the apps
            val list = if (filter == Filter.PHONE) entries.only(apps.orEmpty().mapNotNull { it.iconWith(picks, drawn) })
            else if (filter == Filter.ALL) entries
            else entries.filter { it.category == filter.category }
            val names = apps.orEmpty().mapNotNull { app -> app.icon?.let { it to plain(app.label) } }.toMap()
            Found(search(list, query, names), query, filter)
        }
    }
    LifecycleResumeEffect(Unit) {
        scope.launch { sundial.phone.drawMissing() }
        onPauseOrDispose { }
    }

    val type: (String) -> Unit = {
        // Who types a name wants to find it, on this phone or not
        if (query.isEmpty() && it.isNotEmpty() && filter == Filter.PHONE) model.filter.value = Filter.ALL
        model.search(it)
    }
    Column(Modifier.fillMaxSize()) {
        // A phone on its side has little room, and the keyboard takes most of that
        if (LocalWindowInfo.current.containerDpSize.height < 480.dp) Row(verticalAlignment = Alignment.CenterVertically) {
            SearchField(query, Modifier.weight(1f), type)
            Chips(filter, Modifier.weight(1f)) { model.filter.value = it }
        } else {
            SearchField(query, Modifier.fillMaxWidth(), type)
            Chips(filter, Modifier.fillMaxWidth()) { model.filter.value = it }
        }
        val now = found
        when {
            now == null -> Loading()
            now.icons.isEmpty() -> NothingFound(now.query, now.filter, bottom) { model.filter.value = Filter.ALL }
            else -> Grid(model, now, style, dark, bottom) {
                if (giveBack != null) giveBack(it) else model.shown.value = it.name
            }
        }
    }

    val shown by model.shown.collectAsStateWithLifecycle()
    all?.let { entries ->
        val entry = remember(shown, entries) { shown?.let { name -> entries.find { it.name == name } } }
        if (entry != null) IconSheet(entry, entries, phone.orEmpty(), style, dark, { model.shown.value = it?.name })
    }
}

/** The answer to a search. */
private class Found(val icons: List<IconEntry>, val query: String, val filter: Filter)

@Composable
private fun Grid(model: PagesModel, found: Found, style: Style, dark: Boolean, bottom: Dp, click: (IconEntry) -> Unit) {
    val grid = rememberLazyGridState(model.first)
    LaunchedEffect(grid) { snapshotFlow { grid.firstVisibleItemIndex }.collect { model.first = it } }
    SideEffect {
        // Another search begins at the top. The grid would follow the icon that was the first one before
        val now = found.query to found.filter
        if (model.listed != null && model.listed != now) grid.requestScrollToItem(0)
        model.listed = now
    }
    Box {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(76.dp),
            state = grid,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = bottom + 16.dp),
        ) {
            items(found.icons, key = { it.name }) { entry -> IconCell(entry, style, dark) { click(entry) } }
        }
        if (found.icons.size > 300) {
            Handle(grid, found.icons.size, Modifier.align(Alignment.TopEnd).padding(top = 8.dp, bottom = bottom + 8.dp))
        }
    }
}

/** At the edge, to get through thousands of icons with one finger. */
@Composable
private fun Handle(grid: LazyGridState, count: Int, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxHeight().width(28.dp)) {
        val height = 56.dp
        val way = with(LocalDensity.current) { (maxHeight - height).toPx() }.coerceAtLeast(1f)
        // 0 is the top and 1 the end. While a finger holds the handle, that counts and not the grid
        var held by remember { mutableStateOf<Float?>(null) }
        val place by remember(grid, count) {
            derivedStateOf { held ?: (grid.firstVisibleItemIndex / (count - 1f)).coerceIn(0f, 1f) }
        }
        val drag = rememberDraggableState { pixels ->
            val next = (place + pixels / way).coerceIn(0f, 1f)
            held = next
            scope.launch { grid.scrollToItem((next * (count - 1)).roundToInt()) }
        }
        Box(
            Modifier
                .offset { IntOffset(0, (place * way).roundToInt()) }
                .size(28.dp, height)
                .draggable(drag, Orientation.Vertical, onDragStopped = { held = null })
                .padding(start = 18.dp, end = 4.dp)
                .background(MaterialTheme.colorScheme.outline, CircleShape)
        )
    }
}

/** The icons with these names, in the same order. */
private fun List<IconEntry>.only(names: List<String>): List<IconEntry> {
    val wanted = names.toHashSet()
    val icons = filter { it.name in wanted }.associateBy { it.name }
    return names.distinct().mapNotNull(icons::get)
}

@Composable
private fun Chips(filter: Filter, modifier: Modifier, choose: (Filter) -> Unit) {
    LazyRow(
        modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(Filter.entries, key = { it.name }) {
            FilterChip(it == filter, { choose(it) }, { Text(stringResource(it.title)) })
        }
    }
}

@Composable
private fun SearchField(query: String, modifier: Modifier, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = change,
        modifier = modifier.padding(16.dp, 12.dp, 16.dp, 8.dp),
        placeholder = { Text(stringResource(R.string.search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_symbol_search), null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton({ change("") }) {
                Icon(painterResource(R.drawable.ic_symbol_close), stringResource(R.string.search_clear))
            }
        },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun NothingFound(query: String, filter: Filter, bottom: Dp, searchAll: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, bottom = bottom),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Text(
            if (query.isBlank()) stringResource(R.string.nothing_here) else stringResource(R.string.no_icon_found, query.trim()),
            textAlign = TextAlign.Center,
        )
        if (query.isNotBlank() && filter != Filter.ALL) {
            TextButton(searchAll) { Text(stringResource(R.string.search_all)) }
        }
    }
}

@Composable
private fun IconCell(entry: IconEntry, style: Style, dark: Boolean, click: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = click).padding(4.dp, 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconPicture(entry.name, style, dark, 60.dp)
        Spacer(Modifier.height(4.dp))
        Text(
            entry.title,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One icon large, with its alternatives and what can be done with it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IconSheet(
    entry: IconEntry,
    all: List<IconEntry>,
    phone: List<PhoneApp>,
    style: Style,
    dark: Boolean,
    show: (IconEntry?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val family = remember(entry.main, all) { all.filter { it.main == entry.main } }
    ModalBottomSheet({ show(null) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconPicture(entry.name, style, dark, 176.dp)
            Text(
                entry.title,
                Modifier.padding(24.dp, 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            if (entry.apps.isNotEmpty()) Text(
                entry.apps.take(5).joinToString("\n"),
                Modifier.padding(horizontal = 24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
            if (Drawings.isDrawing(entry.name)) Text(
                stringResource(R.string.drawn_here),
                Modifier.padding(24.dp, 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            ForApps(entry, family, phone)
            OutlinedButton({ scope.launch { context.shareIcon(entry, style, dark) } }) {
                Icon(painterResource(R.drawable.ic_symbol_share), null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.share_icon))
            }
            if (family.size > 1) {
                Text(
                    pluralStringResource(R.plurals.alternatives, family.size - 1, family.size - 1),
                    Modifier.fillMaxWidth().padding(24.dp, 16.dp, 24.dp, 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                )
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp)) {
                    items(family, key = { it.name }) { other ->
                        val chosen = if (other.name == entry.name) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
                        Box(
                            Modifier.clip(RoundedCornerShape(16.dp)).clickable { show(other) }
                                .padding(2.dp).clip(RoundedCornerShape(14.dp)),
                        ) {
                            Surface(color = chosen) {
                                IconPicture(other.name, style, dark, 72.dp, Modifier.padding(4.dp), other.title)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** For which apps of this phone the icon is used in the own pack, and the buttons to change it. */
@Composable
private fun ForApps(entry: IconEntry, family: List<IconEntry>, phone: List<PhoneApp>) {
    val choices = LocalContext.current.sundial.choices
    val picks by choices.picks.collectAsStateWithLifecycle()
    val drawn by choices.drawn.collectAsStateWithLifecycle()
    val names = remember(family) { family.mapTo(HashSet()) { it.name } }
    val ids = remember(family) { family.flatMapTo(HashSet()) { it.apps } }
    val apps = phone.filter { it.id in ids || it.icon in names || picks[it.id] == entry.name }.distinctBy { it.id }
    var choosing by rememberSaveable { mutableStateOf(false) }
    for (app in apps) {
        if (app.iconWith(picks, drawn) != entry.name) {
            Button({ choices.pick(app.id, entry.name.takeIf { it != app.iconWith(emptyMap(), drawn) }) }) {
                Text(stringResource(R.string.use_icon, app.label), textAlign = TextAlign.Center)
            }
        } else {
            Text(
                stringResource(R.string.icon_used, app.label),
                Modifier.padding(horizontal = 24.dp),
                textAlign = TextAlign.Center,
            )
            if (app.id in picks) FilledTonalButton({ choices.pick(app.id, null) }) {
                Text(stringResource(R.string.use_standard))
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    if (phone.isNotEmpty()) TextButton({ choosing = true }) {
        Text(stringResource(if (apps.isEmpty()) R.string.use_for_app else R.string.use_for_other))
    }
    Text(
        stringResource(R.string.use_icon_hint),
        Modifier.padding(24.dp, 0.dp, 24.dp, 16.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
    if (choosing) ChooseApp(phone, { choosing = false }) {
        choices.pick(it.id, entry.name.takeIf { name -> name != it.iconWith(emptyMap(), drawn) })
        choosing = false
    }
}

/** All apps of this phone with the icon that each of them has now. */
@Composable
private fun ChooseApp(phone: List<PhoneApp>, dismiss: () -> Unit, choose: (PhoneApp) -> Unit) {
    val choices = LocalContext.current.sundial.choices
    val style by choices.style.collectAsStateWithLifecycle()
    val picks by choices.picks.collectAsStateWithLifecycle()
    val drawn by choices.drawn.collectAsStateWithLifecycle()
    val dark = LocalConfiguration.current.isDark
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.use_for_which)) },
        text = {
            LazyColumn {
                items(phone, key = { it.component.flattenToString() }) { app ->
                    Row(
                        Modifier.fillMaxWidth().clickable { choose(app) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val icon = app.iconWith(picks, drawn)
                        if (icon == null) Spacer(Modifier.size(44.dp)) else IconPicture(icon, style, dark, 44.dp)
                        Text(app.label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
