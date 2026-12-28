package red.elevated.sundial

import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.github.javiersantos.piracychecker.PiracyChecker
import dev.jahir.blueprint.data.viewmodels.IconsCategoriesViewModel
import dev.jahir.blueprint.data.viewmodels.RequestsViewModel
import dev.jahir.blueprint.ui.activities.BottomNavigationBlueprintActivity
import dev.jahir.blueprint.ui.fragments.RequestFragment
import dev.jahir.frames.extensions.utils.lazyViewModel
import dev.jahir.frames.ui.fragments.WallpapersFragment
import kotlinx.coroutines.launch
import red.elevated.sundial.style.BuildService
import red.elevated.sundial.style.ColoursPage
import red.elevated.sundial.style.IconsPage
import red.elevated.sundial.style.PackState
import red.elevated.sundial.style.open
import red.elevated.sundial.style.sundial

/**
 * You can choose between:
 * - DrawerBlueprintActivity
 * - BottomNavigationBlueprintActivity
 */
class MainActivity : BottomNavigationBlueprintActivity() {

    override val isDebug: Boolean = BuildConfig.DEBUG

    // No donations. With a fixed answer R8 leaves the whole billing library out of the APK
    override val billingEnabled: Boolean
        get() = false

    // This pack has no wallpapers and no icon requests. Without the requests view model the app
    // never reads res/xml/appfilter.xml itself, which would take long with this many entries
    override val wallpapersFragment: WallpapersFragment? = null
    override val requestFragment: RequestFragment? = null
    override val requestsViewModel: RequestsViewModel? = null

    // Blueprint's own page with icons is not used, so this only ever has an empty list
    private val categories: IconsCategoriesViewModel by lazyViewModel()

    // The APK does not come from the Play Store, so there is no license key and no license check
    override fun getLicKey(): String? = null

    override fun getLicenseChecker(): PiracyChecker? {
        destroyChecker() // Important
        return null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Blueprint counts the icons of its own page for the home page. This comes right after it
        categories.observe(this) {
            lifecycleScope.launch { homeViewModel?.postIconsCount(sundial.icons.count()) }
        }
        lifecycleScope.launch { sundial.prepare() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { sundial.pack.state.collect(::askToInstall) }
        }
        if (savedInstanceState == null) openColours(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openColours(intent)
    }

    override fun onResume() {
        super.onResume()
        visible = true
        BuildService.hideQuestion(this)
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    /** For the message that the own icon pack is ready. */
    private fun openColours(intent: Intent?) {
        if (intent?.action != OPEN_COLOURS) return
        bottomNavigation?.selectedItemId = R.id.colours
        sundial.pack.askAgain()
    }

    /** Blueprint opens launchers with this too, and the log says what came of it. */
    override fun startActivity(intent: Intent, options: Bundle?) {
        // Blueprint 2.6.0 only knows the name that Lawnchair had up to version 2
        if (intent.action == OLD_LAWNCHAIR) {
            val now = Intent(intent).setAction(LAWNCHAIR)
            if (now.resolveActivity(packageManager) != null) return startActivity(now, options)
        }
        try {
            super.startActivity(intent, options)
            sundial.log.add("Opened $intent")
        } catch (e: RuntimeException) {
            sundial.log.add("Cannot open $intent", e)
            throw e
        }
    }

    /** Android wants to ask before it installs the own icon pack. Only an open app may show that. */
    private fun askToInstall(state: PackState) {
        if (state is PackState.Question && !state.shown) {
            state.shown = true
            open(state.question)
        }
    }

    override fun getNextFragment(itemId: Int): Pair<Pair<String?, Fragment?>?, Boolean>? =
        when (itemId) {
            R.id.icons -> Pair(Pair(IconsPage.TAG, IconsPage()), true)
            R.id.colours -> Pair(Pair(ColoursPage.TAG, ColoursPage()), true)
            else -> super.getNextFragment(itemId)
        }

    override fun getToolbarTitleForItem(itemId: Int): String? =
        if (itemId == R.id.colours) getString(R.string.colours) else super.getToolbarTitleForItem(itemId)

    // The page "Icons" has a search field of its own
    override fun canShowSearch(itemId: Int): Boolean =
        itemId != R.id.icons && itemId != R.id.colours && super.canShowSearch(itemId)

    override fun defaultTheme(): Int = R.style.MyApp_Default
    override fun amoledTheme(): Int = R.style.MyApp_Default_Amoled

    override fun defaultMaterialYouTheme(): Int = R.style.MyApp_Default_MaterialYou
    override fun amoledMaterialYouTheme(): Int = R.style.MyApp_Default_Amoled_MaterialYou

    companion object {
        private const val OLD_LAWNCHAIR = "ch.deletescape.lawnchair.APPLY_ICONS"
        private const val LAWNCHAIR = "app.lawnchair.APPLY_ICONS"
        const val OPEN_COLOURS = "red.elevated.sundial.OPEN_COLOURS"

        /** Whether the user is looking at this page. */
        var visible = false
            private set
    }
}
