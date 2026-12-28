package red.elevated.sundial.style

import android.content.Context
import android.util.AttributeSet
import androidx.preference.Preference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** "Share the log" in the settings, for when the page "Colors", where it stands too, does not work. */
class ShareLogPreference(context: Context, attributes: AttributeSet) : Preference(context, attributes) {

    override fun onClick() {
        context.sundial.scope.launch(Dispatchers.Main) { context.shareLog() }
    }
}
