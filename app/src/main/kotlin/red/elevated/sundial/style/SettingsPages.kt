package red.elevated.sundial.style

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import red.elevated.sundial.R
import red.elevated.sundial.engine.Ground
import red.elevated.sundial.engine.Limits
import red.elevated.sundial.engine.Logo
import red.elevated.sundial.engine.NEUTRAL_GREY
import red.elevated.sundial.engine.Ring
import red.elevated.sundial.engine.RingColour
import red.elevated.sundial.engine.Shape
import red.elevated.sundial.engine.Style
import red.elevated.sundial.engine.SystemLook

/** What the settings had before anybody changed them. */
private val STANDARD = Style()

@Composable
fun SettingsOf(page: ColourPage, style: Style, visits: Int) {
    val choices = LocalContext.current.sundial.choices
    val change: (Style.() -> Style) -> Unit = choices::change
    when (page) {
        ColourPage.GROUND -> GroundSettings(style, change)
        ColourPage.LOGO -> LogoSettings(style, change)
        ColourPage.SHADOW -> ShadowSettings(style, change)
        ColourPage.APPS -> AppColourSettings(style, change)
        ColourPage.SHAPE -> ShapeSettings(style, change)
        ColourPage.PACK -> PackSettings(choices, visits)
    }
}

/** One line that says how a page is set now. */
@Composable
fun summary(page: ColourPage, style: Style): String = when (page) {
    ColourPage.GROUND -> stringResource(style.ground.title)
    ColourPage.LOGO -> stringResource(style.logo.title) + if (style.logoSize == 100) "" else ", ${style.logoSize}%"
    ColourPage.SHADOW -> "${style.shadow}%"
    ColourPage.APPS -> {
        val same = style.strength == 100 && style.brightness == 0 && style.hue == 0 && style.neutral == NEUTRAL_GREY
        stringResource(if (same) R.string.unchanged else R.string.changed)
    }
    ColourPage.SHAPE -> stringResource(style.shape.title) + if (style.size == 100) "" else ", ${style.size}%"
    ColourPage.PACK -> {
        val all by LocalContext.current.sundial.choices.all.collectAsStateWithLifecycle()
        stringResource(if (all) R.string.pack_all else R.string.pack_mine)
    }
}

// Background

private val Ground.title: Int
    @StringRes get() = when (this) {
        Ground.ICON -> R.string.ground_icon
        Ground.APP -> R.string.ground_app
        Ground.OWN -> R.string.own_colours
        Ground.DARK -> R.string.ground_dark
        Ground.LIGHT -> R.string.ground_light
        Ground.DAY_NIGHT -> R.string.ground_day_night
        Ground.SYSTEM -> R.string.system_colours
    }

@Composable
private fun GroundSettings(style: Style, change: (Style.() -> Style) -> Unit) {
    val options = Ground.entries.filter { it != Ground.SYSTEM || hasSystemColours(style.ground == it) }
    OneOf(options.map { it to stringResource(it.title) }, style.ground, { change { copy(ground = it) } }) { ground ->
        when (ground) {
            Ground.ICON -> Hint(R.string.ground_icon_hint)
            Ground.APP -> CountOfColours(style.groundCount, Limits.COUNT) { change { copy(groundCount = it) } }
            Ground.OWN -> ColourList(style.groundColours) { change { copy(groundColours = it) } }
            Ground.DARK -> {
                ColourRow(stringResource(R.string.shade), style.darkShade) { change { copy(darkShade = it) } }
                Tint(style, change)
            }
            Ground.LIGHT -> {
                ColourRow(stringResource(R.string.shade), style.lightShade) { change { copy(lightShade = it) } }
                Tint(style, change)
            }
            Ground.DAY_NIGHT -> {
                ColourRow(stringResource(R.string.shade_day), style.lightShade) { change { copy(lightShade = it) } }
                ColourRow(stringResource(R.string.shade_night), style.darkShade) { change { copy(darkShade = it) } }
                Tint(style, change)
            }
            Ground.SYSTEM -> {
                CountOfColours(style.groundCount.coerceAtMost(Limits.SYSTEM_COUNT.last), Limits.SYSTEM_COUNT) {
                    change { copy(groundCount = it) }
                }
                SystemLooks(style, change)
            }
        }
    }
    val colours = when (style.ground) {
        Ground.APP, Ground.SYSTEM -> style.groundCount
        Ground.OWN -> style.groundColours.size
        else -> 1
    }
    if (colours > 1) GradientSettings(
        style.groundForm, style.groundAngle, style.groundSwapped,
        { change { copy(groundForm = it) } },
        { change { copy(groundAngle = it) } },
        { change { copy(groundSwapped = it) } },
    )
}

@Composable
private fun Tint(style: Style, change: (Style.() -> Style) -> Unit) {
    NumberSlider(stringResource(R.string.tint), style.tint, Limits.TINT, STANDARD.tint) { change { copy(tint = it) } }
}

@Composable
private fun CountOfColours(count: Int, range: IntRange, change: (Int) -> Unit) {
    Hint(R.string.number_of_colours)
    Choice(range.map { it to it.toString() }, count, change)
}

@Composable
private fun SystemLooks(style: Style, change: (Style.() -> Style) -> Unit) {
    Choice(
        listOf(
            SystemLook.STRONG to stringResource(R.string.system_strong),
            SystemLook.SOFT to stringResource(R.string.system_soft),
        ),
        style.systemLook,
    ) { change { copy(systemLook = it) } }
}

/** Before Android 12 there are none. A saved look of another phone may ask for them all the same. */
private fun hasSystemColours(chosen: Boolean) = chosen || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

// Logo

private val Logo.title: Int
    @StringRes get() = when (this) {
        Logo.WHITE -> R.string.logo_white
        Logo.DARK -> R.string.logo_dark
        Logo.AUTO -> R.string.logo_auto
        Logo.APP -> R.string.ground_app
        Logo.ICON -> R.string.ground_icon
        Logo.OWN -> R.string.own_colours
        Logo.SYSTEM -> R.string.system_colours
    }

@Composable
private fun LogoSettings(style: Style, change: (Style.() -> Style) -> Unit) {
    NumberSlider(stringResource(R.string.size), style.logoSize, Limits.LOGO_SIZE, STANDARD.logoSize) {
        change { copy(logoSize = it) }
    }
    Heading(stringResource(R.string.colour))
    val options = Logo.entries.filter { it != Logo.SYSTEM || hasSystemColours(style.logo == it) }
    OneOf(options.map { it to stringResource(it.title) }, style.logo, { change { copy(logo = it) } }) { logo ->
        when (logo) {
            Logo.WHITE, Logo.DARK -> Unit
            Logo.AUTO -> Hint(R.string.logo_auto_hint)
            Logo.APP -> {
                CountOfColours(style.logoCount, Limits.COUNT) { change { copy(logoCount = it) } }
                Hint(R.string.logo_app_hint)
            }
            Logo.ICON -> Hint(R.string.logo_app_hint)
            Logo.OWN -> ColourList(style.logoColours) { change { copy(logoColours = it) } }
            Logo.SYSTEM -> {
                CountOfColours(style.logoCount.coerceAtMost(Limits.SYSTEM_COUNT.last), Limits.SYSTEM_COUNT) {
                    change { copy(logoCount = it) }
                }
                SystemLooks(style, change)
            }
        }
    }
    val colours = when (style.logo) {
        Logo.APP, Logo.SYSTEM -> style.logoCount
        Logo.OWN -> style.logoColours.size
        else -> 1
    }
    if (colours > 1) GradientSettings(
        style.logoForm, style.logoAngle, style.logoSwapped,
        { change { copy(logoForm = it) } },
        { change { copy(logoAngle = it) } },
        { change { copy(logoSwapped = it) } },
    )
}

// Shadow

@Composable
private fun ShadowSettings(style: Style, change: (Style.() -> Style) -> Unit) {
    NumberSlider(stringResource(R.string.shadow_strength), style.shadow, Limits.SHADOW, STANDARD.shadow, step = 5) {
        change { copy(shadow = it) }
    }
    Hint(R.string.shadow_hint)
}

// Colors of the apps

@Composable
private fun AppColourSettings(style: Style, change: (Style.() -> Style) -> Unit) {
    Hint(R.string.app_colours_hint)
    NumberSlider(stringResource(R.string.strength), style.strength, Limits.STRENGTH, STANDARD.strength) {
        change { copy(strength = it) }
    }
    NumberSlider(stringResource(R.string.brightness), style.brightness, Limits.BRIGHTNESS, STANDARD.brightness) {
        change { copy(brightness = it) }
    }
    NumberSlider(stringResource(R.string.hue), style.hue, Limits.HUE, STANDARD.hue, unit = "°") {
        change { copy(hue = it) }
    }
    ColourRow(stringResource(R.string.neutral), style.neutral) { change { copy(neutral = it) } }
    Hint(R.string.neutral_hint)
}

// Shape and size

private val Shape.title: Int
    @StringRes get() = when (this) {
        Shape.CIRCLE -> R.string.shape_circle
        Shape.SQUIRCLE -> R.string.shape_squircle
        Shape.ROUNDED -> R.string.shape_rounded
        Shape.SQUARE -> R.string.shape_square
        Shape.CUT_CORNERS -> R.string.shape_cut_corners
        Shape.HEXAGON -> R.string.shape_hexagon
        Shape.OCTAGON -> R.string.shape_octagon
        Shape.DIAMOND -> R.string.shape_diamond
        Shape.DROP -> R.string.shape_drop
        Shape.LEAF -> R.string.shape_leaf
        Shape.FLOWER -> R.string.shape_flower
        Shape.COOKIE -> R.string.shape_cookie
        Shape.LAUNCHER -> R.string.shape_launcher
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShapeSettings(style: Style, change: (Style.() -> Style) -> Unit) {
    val dark = LocalContext.current.sundial.choices.darkPreview.collectAsStateWithLifecycle().value
        ?: LocalConfiguration.current.isDark
    val sample = rememberSamples().firstOrNull()
    // Adaptive icons came with Android 8
    val shapes = Shape.entries.filter {
        it != Shape.LAUNCHER || style.shape == it || Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(16.dp, 8.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (shape in shapes) ShapeField(shape, sample, style, dark) { change { copy(shape = shape) } }
    }
    if (style.shape == Shape.LAUNCHER) Hint(R.string.shape_launcher_hint)
    if (style.shape == Shape.ROUNDED || style.shape == Shape.CUT_CORNERS) {
        NumberSlider(stringResource(R.string.corners), style.corner, Limits.CORNER, STANDARD.corner) {
            change { copy(corner = it) }
        }
    }
    NumberSlider(stringResource(R.string.size), style.size, Limits.SIZE, STANDARD.size) { change { copy(size = it) } }

    Heading(stringResource(R.string.ring))
    Choice(
        listOf(
            Ring.NONE to stringResource(R.string.ring_none),
            Ring.THIN to stringResource(R.string.ring_thin),
            Ring.THICK to stringResource(R.string.ring_thick),
        ),
        style.ring,
    ) { change { copy(ring = it) } }
    if (style.ring != Ring.NONE) {
        OneOf(
            listOf(
                RingColour.WHITE to stringResource(R.string.logo_white),
                RingColour.DARK to stringResource(R.string.logo_dark),
                RingColour.APP to stringResource(R.string.ring_app),
                RingColour.OWN to stringResource(R.string.own_colour),
            ),
            style.ringColour,
            { change { copy(ringColour = it) } },
        ) {
            if (it == RingColour.OWN) ColourRow(stringResource(R.string.colour), style.ringOwn) { colour ->
                change { copy(ringOwn = colour) }
            }
        }
    }
}

@Composable
private fun ShapeField(shape: Shape, sample: String?, style: Style, dark: Boolean, choose: () -> Unit) {
    val chosen = shape == style.shape
    Surface(
        Modifier.clip(RoundedCornerShape(12.dp)).selectable(chosen, role = Role.RadioButton, onClick = choose),
        color = if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    ) {
        Column(Modifier.width(76.dp).padding(4.dp, 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (sample != null) IconPicture(sample, style.copy(shape = shape), dark, 52.dp)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(shape.title),
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// Which icons, and what else belongs to the own pack

@Composable
private fun PackSettings(choices: Choices, visits: Int) {
    val context = LocalContext.current
    val sundial = context.sundial
    val scope = rememberCoroutineScope()
    val all by choices.all.collectAsStateWithLifecycle()
    val picks by choices.picks.collectAsStateWithLifecycle()
    val phone by sundial.phone.apps.collectAsStateWithLifecycle()
    val state by sundial.pack.state.collectAsStateWithLifecycle()
    val exists = remember(visits, state) { sundial.pack.exists }
    OneOf(
        listOf(false to stringResource(R.string.pack_mine), true to stringResource(R.string.pack_all)),
        all,
        { choices.all.value = it },
    ) { Hint(if (it) R.string.pack_all_hint else R.string.pack_mine_hint) }
    val drawn by choices.drawn.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.pack_drawn), drawn) { choices.drawn.value = it }
    Hint(R.string.pack_drawn_hint)

    Heading(stringResource(R.string.pack_label))
    var label by rememberSaveable { mutableStateOf(choices.label.value) }
    OutlinedTextField(
        label,
        {
            label = it.take(40)
            choices.label.value = label
        },
        Modifier.fillMaxWidth().padding(24.dp, 4.dp),
        supportingText = { Text(stringResource(R.string.pack_label_hint)) },
        singleLine = true,
    )

    val names = remember(phone) { phone.orEmpty().associate { it.id to it.label } }
    if (picks.isNotEmpty()) {
        Heading(stringResource(R.string.picks))
        val dark = LocalConfiguration.current.isDark
        val style by choices.style.collectAsStateWithLifecycle()
        for ((id, icon) in picks) Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconPicture(icon, style, dark, 44.dp)
            Text(names[id] ?: id, Modifier.weight(1f).padding(horizontal = 16.dp))
            IconButton({ choices.pick(id, null) }) {
                Icon(painterResource(R.drawable.ic_symbol_close), stringResource(R.string.use_standard))
            }
        }
    }

    Heading(stringResource(R.string.more))
    Action(R.string.launcher_settings) { context.openLauncherSettings() }
    if (exists) Action(R.string.pack_remove) { context.removeOwnPack() }
    Action(R.string.share_log) { scope.launch { context.shareLog() } }
    Hint(R.string.share_log_hint)
}

@Composable
private fun Action(@StringRes name: Int, click: () -> Unit) = Text(
    stringResource(name),
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = click).padding(24.dp, 14.dp),
    style = MaterialTheme.typography.bodyLarge,
)

@Composable
private fun Hint(@StringRes text: Int) = Text(
    stringResource(text),
    Modifier.padding(24.dp, 4.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodyMedium,
)
