package red.elevated.sundial.style

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.max
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jahir.blueprint.ui.activities.BlueprintActivity
import kotlinx.coroutines.launch
import dev.jahir.frames.R as FramesR

/** What the two pages remember when the user turns the screen or looks at another page. */
class PagesModel(private val state: SavedStateHandle) : ViewModel() {

    // Icons
    /** What stands in the search field. A field needs its text at once, so this is no flow. */
    var query by mutableStateOf(state.get<String>("query").orEmpty())
        private set

    fun search(text: String) {
        query = text
        state["query"] = text
    }

    val filter = state.getMutableStateFlow("filter", Filter.PHONE)

    /** The icon that is open in the sheet. */
    val shown = state.getMutableStateFlow<String?>("shown", null)

    /** The first icon in view, and the search that it belongs to. */
    var first: Int
        get() = state["first"] ?: 0
        set(value) {
            state["first"] = value
        }
    var listed: Pair<String, Filter>? = null

    // Colors
    val page = state.getMutableStateFlow<ColourPage?>("page", null)
}

/** A page of the bottom bar that is made with Compose. */
abstract class ComposePage : Fragment() {

    protected val model: PagesModel by activityViewModels()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                ShadowTheme {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                        Box(Modifier.windowInsetsPadding(sides)) { Content(bottomSpace()) }
                    }
                }
            }
        }

    /** @param bottom how much of the page lies below the bottom bar or the keyboard */
    @Composable
    protected abstract fun Content(bottom: Dp)

    @Composable
    private fun bottomSpace(): Dp {
        val bar = remember { requireActivity().findViewById<View>(FramesR.id.bottom_navigation) }
        var height by remember { mutableIntStateOf(bar?.height ?: 0) }
        DisposableEffect(bar) {
            val listener = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ -> height = view.height }
            bar?.addOnLayoutChangeListener(listener)
            onDispose { bar?.removeOnLayoutChangeListener(listener) }
        }
        val density = LocalDensity.current
        return with(density) { max(height.toDp(), WindowInsets.ime.getBottom(density).toDp()) }
    }
}

class IconsPage : ComposePage() {

    @Composable
    override fun Content(bottom: Dp) {
        val activity = activity as? BlueprintActivity
        val style by requireContext().sundial.choices.style.collectAsStateWithLifecycle()
        val dark = LocalConfiguration.current.isDark
        val scope = rememberCoroutineScope()
        IconsScreen(
            model, bottom,
            giveBack = if (activity?.isIconsPicker == true) {
                { scope.launch { activity.giveBack(it, style, dark) } }
            } else null,
        )
    }

    companion object {
        const val TAG = "icons_page"
    }
}

class ColoursPage : ComposePage() {

    @Composable
    override fun Content(bottom: Dp) = ColoursScreen(model, bottom)

    companion object {
        const val TAG = "colours_page"
    }
}
