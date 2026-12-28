package red.elevated.sundial.style

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import red.elevated.sundial.R
import red.elevated.sundial.engine.Presets
import red.elevated.sundial.engine.Style

/** What can be tapped below the preview. */
enum class ColourPage(@param:StringRes val title: Int, @param:DrawableRes val symbol: Int) {
    GROUND(R.string.page_ground, R.drawable.ic_symbol_format_color_fill),
    LOGO(R.string.page_logo, R.drawable.ic_symbol_interests),
    SHADOW(R.string.page_shadow, R.drawable.ic_symbol_light_mode),
    APPS(R.string.page_app_colours, R.drawable.ic_symbol_tune),
    SHAPE(R.string.page_shape, R.drawable.ic_symbol_rounded_corner),
    PACK(R.string.page_pack, R.drawable.ic_symbol_apps),
}

/** The look of all icons, with a preview that shows every change at once, and the own pack made from it. */
@Composable
fun ColoursScreen(model: PagesModel, bottom: Dp) {
    val sundial = LocalContext.current.sundial
    val page by model.page.collectAsStateWithLifecycle()
    val style by sundial.choices.style.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // Counts how often the page came back into view. The own pack may have been removed meanwhile
    var visits by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        visits++
        scope.launch { sundial.phone.drawMissing() }
        onPauseOrDispose { }
    }
    BackHandler(page != null) { model.page.value = null }

    // The keyboard makes the page lower, but that must not turn everything around
    val wide = LocalWindowInfo.current.containerDpSize.let { it.width >= 480.dp && it.width > it.height }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // In a small window, or beside the keyboard, the settings come first, then the button, then the preview
        val room = maxHeight - bottom
        val button = room > 140.dp
        val width = (maxWidth * 0.45f).coerceAtMost(320.dp)
        val height = (room * 0.4f).coerceIn(120.dp, 232.dp)
        if (wide) Row(Modifier.fillMaxSize()) {
            Preview(style, Modifier.width(width).fillMaxHeight().padding(16.dp, 12.dp, 0.dp, bottom + 12.dp))
            Column(Modifier.weight(1f)) { Below(model, page, style, visits, button, bottom, Modifier.weight(1f)) }
        } else Column(Modifier.fillMaxSize()) {
            if (room > 300.dp) Preview(style, Modifier.fillMaxWidth().height(height).padding(16.dp, 12.dp, 16.dp, 4.dp))
            Below(model, page, style, visits, button, bottom, Modifier.weight(1f))
        }
    }
}

/** The settings, and the button that stays in view. */
@Composable
private fun Below(
    model: PagesModel,
    page: ColourPage?,
    style: Style,
    visits: Int,
    button: Boolean,
    bottom: Dp,
    modifier: Modifier,
) {
    // Each page begins at its top, and the overview comes back where it was
    val overview = rememberScrollState()
    key(page) {
        val scroll = if (page == null) overview else rememberScrollState()
        Column(modifier.fillMaxWidth().verticalScroll(scroll)) {
            if (page == null) Overview(style, visits) { model.page.value = it }
            else {
                PageTitle(page) { model.page.value = null }
                SettingsOf(page, style, visits)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (button) MakePack(visits, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 8.dp))
    else Spacer(Modifier.height(bottom))
}

/** Some apps of this phone as they look on a home screen. */
@Composable
private fun Preview(style: Style, modifier: Modifier) {
    val sundial = LocalContext.current.sundial
    val phone by sundial.phone.apps.collectAsStateWithLifecycle()
    val picks by sundial.choices.picks.collectAsStateWithLifecycle()
    val drawn by sundial.choices.drawn.collectAsStateWithLifecycle()
    val chosenDark by sundial.choices.darkPreview.collectAsStateWithLifecycle()
    val dark = chosenDark ?: LocalConfiguration.current.isDark
    val apps by produceState(emptyList<Pair<String, String>>(), phone, picks, drawn) {
        val mine = phone?.mapNotNull { app -> app.iconWith(picks, drawn)?.let { app.label to it } } ?: return@produceState
        // No app of this phone is in the pack: better others than nothing
        value = mine.ifEmpty { sundial.icons.all().take(48).map { it.title to it.name } }.distinctBy { it.second }
    }
    val wallpaper = if (dark) listOf(Color(0xFF10131A), Color(0xFF2B3040)) else listOf(Color(0xFFF4F6FA), Color(0xFFD5DCE8))
    val ink = if (dark) Color.White else Color(0xFF1C1F26)
    val letters = MaterialTheme.typography.labelSmall
    BoxWithConstraints(modifier.clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(wallpaper))) {
        val bar = 36.dp
        val line = with(LocalDensity.current) { letters.lineHeight.toDp() }
        val columns = (maxWidth / 72.dp).toInt().coerceIn(3, 6)
        val rows = ((maxHeight - bar - 8.dp) / (54.dp + line)).toInt().coerceAtLeast(1)
        val pages = remember(apps, columns, rows) { apps.chunked(columns * rows).take(8) }
        val pager = rememberPagerState { pages.size }
        Column(Modifier.fillMaxSize()) {
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { number ->
                Column(Modifier.fillMaxSize().padding(8.dp, 8.dp, 8.dp, 0.dp), Arrangement.SpaceEvenly) {
                    for (row in pages.getOrElse(number) { emptyList() }.chunked(columns)) Row(Modifier.fillMaxWidth()) {
                        for ((label, icon) in row) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            IconPicture(icon, style, dark, 52.dp)
                            Text(
                                label,
                                Modifier.padding(horizontal = 2.dp),
                                color = ink,
                                style = if (dark) letters.copy(shadow = Shadow(Color.Black, blurRadius = 4f)) else letters,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(bar)) {
                if (pages.size > 1) Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(6.dp)) {
                    repeat(pages.size) {
                        Box(Modifier.size(6.dp).background(ink.copy(alpha = if (it == pager.currentPage) 0.9f else 0.3f), CircleShape))
                    }
                }
                IconButton({ sundial.choices.darkPreview.value = !dark }, Modifier.align(Alignment.CenterEnd)) {
                    Icon(
                        painterResource(if (dark) R.drawable.ic_symbol_light_mode else R.drawable.ic_symbol_dark_mode),
                        stringResource(if (dark) R.string.preview_light else R.string.preview_dark),
                        tint = ink,
                    )
                }
            }
        }
    }
}

@Composable
private fun Overview(style: Style, visits: Int, open: (ColourPage) -> Unit) {
    NewApps(visits)
    Heading(stringResource(R.string.looks))
    Looks(style)
    Heading(stringResource(R.string.settings_heading))
    for (page in ColourPage.entries) ListItem(
        headlineContent = { Text(stringResource(page.title)) },
        modifier = Modifier.clickable { open(page) },
        supportingContent = { Text(summary(page, style)) },
        leadingContent = { Icon(painterResource(page.symbol), null) },
        trailingContent = { Icon(painterResource(R.drawable.ic_symbol_chevron_right), null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun PageTitle(page: ColourPage, back: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(4.dp, 4.dp, 16.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(painterResource(R.drawable.ic_symbol_arrow_back), stringResource(R.string.go_back)) }
        Text(
            stringResource(page.title),
            Modifier.padding(start = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
    }
}

/** Two icons with several colors, to show what a look does. */
@Composable
fun rememberSamples(): List<String> {
    val sundial = LocalContext.current.sundial
    val phone by sundial.phone.apps.collectAsStateWithLifecycle()
    val samples by produceState(emptyList<String>(), phone) {
        val apps = phone ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val names = apps.mapNotNull { it.icon }.ifEmpty { sundial.icons.all().map { it.name } }
            names.distinct().take(80).mapNotNull { sundial.painter.source(it) }
                .sortedByDescending { it.appColours.size }.take(2).map { it.name }
        }
    }
    return samples
}

/** The ready-made looks are about colors. Only "Standard" also sets back shape, size and shadow. */
private fun Style.withFormOf(other: Style) = copy(
    shape = other.shape, corner = other.corner, size = other.size, logoSize = other.logoSize, shadow = other.shadow,
    ring = other.ring, ringColour = other.ringColour, ringOwn = other.ringOwn,
)

/** Ready-made looks and those that the user has saved. */
@Composable
private fun Looks(style: Style) {
    val sundial = LocalContext.current.sundial
    val saved by sundial.choices.looks.collectAsStateWithLifecycle()
    val samples = rememberSamples()
    val dark = sundial.choices.darkPreview.collectAsStateWithLifecycle().value ?: LocalConfiguration.current.isDark
    var naming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    // Room for two lines, however large the user's letters are
    val lines = with(LocalDensity.current) { (MaterialTheme.typography.labelMedium.lineHeight * 2).toDp() }
    val card = Modifier.size(104.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f), 96.dp + lines)
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Presets.all.filter { it.id != "system" || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }, { it.id }) { preset ->
            val look = if (preset.id == "standard") preset.style else preset.style.withFormOf(style)
            LookCard(stringResource(presetName(preset.id)), look, samples, dark, look == style, card, null) {
                sundial.choices.style.value = look
            }
        }
        items(saved, { "saved ${it.name}" }) { look ->
            LookCard(look.name, look.style, samples, dark, look.style == style, card, { removing = look.name }) {
                sundial.choices.style.value = look.style
            }
        }
        item("save") {
            Card({ naming = true }, card) {
                Column(Modifier.fillMaxSize().padding(8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Icon(painterResource(R.drawable.ic_symbol_bookmark_add), null)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.look_save), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                }
            }
        }
    }
    if (naming) NameDialog({ naming = false }) {
        sundial.choices.save(it)
        naming = false
    }
    saved.find { it.name == removing }?.let { look ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.look_remove, look.name)) },
            confirmButton = {
                TextButton({
                    sundial.choices.remove(look)
                    removing = null
                }) { Text(stringResource(R.string.look_remove_yes)) }
            },
            dismissButton = { TextButton({ removing = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@Composable
private fun LookCard(
    name: String,
    look: Style,
    samples: List<String>,
    dark: Boolean,
    chosen: Boolean,
    modifier: Modifier,
    remove: (() -> Unit)?,
    choose: () -> Unit,
) {
    val colours = MaterialTheme.colorScheme
    Card(
        choose,
        modifier,
        colors = CardDefaults.cardColors(if (chosen) colours.secondaryContainer else colours.surfaceContainerHigh),
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(6.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
                Row(Modifier.padding(top = 14.dp)) { for (icon in samples) IconPicture(icon, look, dark, 44.dp) }
                Text(
                    name,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (remove != null) Box(
                Modifier.align(Alignment.TopEnd).size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClick = remove),
                Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_symbol_close), stringResource(R.string.look_remove, name), Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun NameDialog(dismiss: () -> Unit, save: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.look_save)) },
        text = {
            OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.look_name)) }, singleLine = true)
        },
        confirmButton = {
            TextButton({ save(name.trim()) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.look_save_yes)) }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** A hint when there are apps on the phone that came after the own pack. */
@Composable
private fun NewApps(visits: Int) {
    val sundial = LocalContext.current.sundial
    val phone by sundial.phone.apps.collectAsStateWithLifecycle()
    val made by sundial.choices.made.collectAsStateWithLifecycle()
    val state by sundial.pack.state.collectAsStateWithLifecycle()
    val exists = remember(visits, state) { sundial.pack.exists }
    val last = made ?: return
    // The large pack also has the icons for apps that came later, but not those that this phone draws
    val new = phone.orEmpty().filter { app ->
        app.component.inFilter() !in last.apps && !(last.all && app.icon?.let(Drawings::isDrawing) == false)
    }
    if (!exists || new.isEmpty() || state is PackState.Working) return
    Card(Modifier.fillMaxWidth().padding(16.dp, 8.dp), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp, 12.dp)) {
            Text(pluralStringResource(R.plurals.new_apps, new.size, new.size))
            Text(
                new.take(6).joinToString { it.label } + if (new.size > 6) " …" else "",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton({ sundial.pack.start() }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.pack_again)) }
        }
    }
}

/** The button for the own pack, how far it is, and what to do next. */
@Composable
private fun MakePack(visits: Int, modifier: Modifier) {
    val context = LocalContext.current
    val sundial = context.sundial
    val state by sundial.pack.state.collectAsStateWithLifecycle()
    val all by sundial.choices.all.collectAsStateWithLifecycle()
    val exists = remember(visits, state) { sundial.pack.exists }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { sundial.pack.start() }
    val make = {
        // Only the large pack takes long enough to leave the app meanwhile
        val message = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && all &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (message) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else sundial.pack.start()
    }
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        // The user may have removed the pack again
        when (val now = if (state == PackState.Installed && !exists) PackState.Idle else state) {
            is PackState.Working -> {
                val text = if (now.count == 0) stringResource(R.string.pack_working)
                else stringResource(R.string.pack_progress, now.done, now.count)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text, Modifier.weight(1f))
                    TextButton({ sundial.pack.cancel() }) { Text(stringResource(android.R.string.cancel)) }
                }
                if (now.count == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator({ now.done / now.count.toFloat() }, Modifier.fillMaxWidth())
            }
            PackState.Installing -> {
                Message(stringResource(R.string.pack_installing))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is PackState.Question -> {
                Message(stringResource(R.string.pack_ready_hint))
                Button({ context.open(now.question) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pack_install)) }
            }
            PackState.Installed -> {
                val label by sundial.choices.label.collectAsStateWithLifecycle()
                val launcher = remember(visits) { context.knownLauncher() }
                Message(stringResource(R.string.pack_installed, label))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ sundial.pack.clear() }, Modifier.weight(1f)) { Text(stringResource(R.string.pack_done)) }
                    if (launcher != null) Button({ context.useOwnPack(launcher) }, Modifier.weight(1f)) {
                        Text(stringResource(R.string.pack_use, launcher.appName), textAlign = TextAlign.Center)
                    } else Button({ context.openLauncherSettings() }, Modifier.weight(1f)) {
                        Text(stringResource(R.string.launcher_settings), textAlign = TextAlign.Center)
                    }
                }
            }
            is PackState.Failed -> {
                Message(now.text, MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ sundial.pack.clear() }, Modifier.weight(1f)) { Text(stringResource(R.string.pack_done)) }
                    // Once the old pack is gone, a new one can be made
                    if (now.otherKey && exists) Button({ context.removeOwnPack() }, Modifier.weight(1f)) {
                        Text(stringResource(R.string.pack_remove), textAlign = TextAlign.Center)
                    } else Button(make, Modifier.weight(1f)) { Text(stringResource(R.string.pack_try_again)) }
                }
            }
            PackState.Idle -> Button(make, Modifier.fillMaxWidth()) {
                Icon(painterResource(R.drawable.ic_symbol_download), null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (exists) R.string.pack_renew else R.string.pack_make))
            }
        }
    }
}

/** Some are long, and the buttons below have to stay in view. */
@Composable
private fun Message(text: String, colour: Color = Color.Unspecified) =
    Text(text, Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()), color = colour)

@StringRes
private fun presetName(id: String): Int = when (id) {
    "standard" -> R.string.look_standard
    "one_colour" -> R.string.look_one_colour
    "two_colours" -> R.string.look_two_colours
    "three_colours" -> R.string.look_three_colours
    "dark" -> R.string.look_dark
    "light" -> R.string.look_light
    "day_night" -> R.string.look_day_night
    "system" -> R.string.system_colours
    "black_white" -> R.string.look_black_white
    "deep" -> R.string.look_deep
    "pastel" -> R.string.look_pastel
    "tone_on_tone" -> R.string.look_tone_on_tone
    else -> R.string.look_other
}
