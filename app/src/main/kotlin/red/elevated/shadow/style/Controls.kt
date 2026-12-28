package red.elevated.shadow.style

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import red.elevated.shadow.R
import red.elevated.shadow.engine.Form
import red.elevated.shadow.engine.Limits

/** Heading of a part of a settings page. */
@Composable
fun Heading(text: String) = Text(
    text,
    Modifier.padding(24.dp, 20.dp, 24.dp, 4.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.primary,
    style = MaterialTheme.typography.titleSmall,
)

/** Some lines of which one is chosen. [more] stands below the chosen one. */
@Composable
fun <T> OneOf(
    options: List<Pair<T, String>>,
    chosen: T,
    choose: (T) -> Unit,
    more: @Composable ColumnScope.(T) -> Unit = {},
) {
    Column(Modifier.selectableGroup()) {
        for ((option, name) in options) {
            Row(
                Modifier.fillMaxWidth()
                    .selectable(option == chosen, role = Role.RadioButton) { choose(option) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(option == chosen, null)
                Spacer(Modifier.width(16.dp))
                Text(name, style = MaterialTheme.typography.bodyLarge)
            }
            if (option == chosen) more(option)
        }
    }
}

/** A few short choices beside each other. Chips go to the next line if the letters are large. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choice(options: List<Pair<T, String>>, chosen: T, choose: (T) -> Unit) {
    FlowRow(
        Modifier.padding(horizontal = 24.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((option, name) in options) FilterChip(option == chosen, { choose(option) }, { Text(name) })
    }
}

/**
 * A number with a slider. A tap on the number sets it back to [standard].
 *
 * @param step the slider stops at multiples of it, and at both ends
 */
@Composable
fun NumberSlider(
    name: String,
    value: Int,
    range: IntRange,
    standard: Int,
    step: Int = 1,
    unit: String = " %",
    change: (Int) -> Unit,
) {
    val text = "$value$unit"
    Column(Modifier.padding(horizontal = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            val reset = stringResource(R.string.set_back)
            Text(
                text,
                Modifier.clip(CircleShape)
                    .clickable(value != standard, onClickLabel = reset) { change(standard) }
                    .padding(12.dp, 8.dp),
                color = if (value == standard) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = {
                val stop = (it / step).roundToInt() * step
                val next = (if (it <= range.first) range.first else if (it >= range.last) range.last else stop).coerceIn(range)
                if (next != value) change(next)
            },
            modifier = Modifier.semantics {
                contentDescription = name
                stateDescription = text
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
}

@Composable
fun SwitchRow(name: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(on, role = Role.Switch, onValueChange = change)
            .heightIn(min = 56.dp)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(on, null)
    }
}

/** A round field that shows a colour. */
@Composable
fun Swatch(colour: Int, name: String, click: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click)
            .semantics { contentDescription = name }
            .padding(4.dp).clip(CircleShape).background(Color(colour))
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
    )
}

/** One colour that the user can change with the colour wheel. */
@Composable
fun ColourRow(name: String, colour: Int, change: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(24.dp, 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(hex(colour), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(Color(colour))
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
        )
    }
    if (open) ColourWheelDialog(name, colour, { open = false }) {
        change(it)
        open = false
    }
}

/** One to four colours. More than one make a gradient. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColourList(colours: List<Int>, change: (List<Int>) -> Unit) {
    // The number of the colour that the wheel is open for, or -1
    var open by rememberSaveable { mutableIntStateOf(-1) }
    FlowRow(
        Modifier.padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        colours.forEachIndexed { i, colour ->
            Swatch(colour, stringResource(R.string.colour_n, i + 1, hex(colour))) { open = i }
        }
        if (colours.size < Limits.COUNT.last) RoundButton(R.drawable.ic_symbol_add, stringResource(R.string.colour_add)) {
            change(colours + colours.last())
            open = colours.size
        }
        if (colours.size > 1) RoundButton(R.drawable.ic_symbol_delete, stringResource(R.string.colour_remove)) {
            change(colours.dropLast(1))
        }
    }
    val colour = colours.getOrNull(open)
    if (colour != null) ColourWheelDialog(stringResource(R.string.colour_title, open + 1), colour, { open = -1 }) { new ->
        change(colours.toMutableList().also { it[open] = new })
        open = -1
    }
}

@Composable
private fun RoundButton(symbol: Int, name: String, click: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click),
        Alignment.Center,
    ) {
        Icon(painterResource(symbol), name)
    }
}

/** Form, direction and order of a gradient. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GradientSettings(
    form: Form,
    angle: Int,
    swapped: Boolean,
    changeForm: (Form) -> Unit,
    changeAngle: (Int) -> Unit,
    swap: (Boolean) -> Unit,
) {
    Heading(stringResource(R.string.gradient))
    Choice(
        listOf(
            Form.LINE to stringResource(R.string.form_line),
            Form.CIRCLE to stringResource(R.string.form_circle),
            Form.SWEEP to stringResource(R.string.form_sweep),
        ),
        form, changeForm,
    )
    if (form != Form.CIRCLE) {
        NumberSlider(stringResource(R.string.direction), angle, 0..355, 45, 5, "°", changeAngle)
        FlowRow(Modifier.padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (step in 0 until 360 step 45) {
                FilterChip(step == angle, { changeAngle(step) }, { Text("${ARROWS[step / 45]}$AS_TEXT") }, Modifier.semantics {
                    contentDescription = "$step°"
                })
            }
        }
    }
    SwitchRow(stringResource(R.string.gradient_swap), swapped, swap)
}

/** From the right, clockwise. */
private const val ARROWS = "→↘↓↙←↖↑↗"

/** Some phones would show the arrows as coloured pictures. */
private const val AS_TEXT = '\uFE0E'
