package red.elevated.sundial

import android.content.Context
import coil3.ImageLoader
import coil3.asImage
import coil3.serviceLoaderEnabled
import dev.jahir.frames.extensions.context.drawable
import dev.jahir.frames.ui.FramesApplication
import red.elevated.sundial.style.AppLog
import red.elevated.sundial.style.Sundial

class MyApplication : FramesApplication() {

    /** For the pages "Icons" and "Colors". */
    val sundial by lazy { Sundial(this, log) }

    private val log by lazy { AppLog(this) }

    override fun onCreate() {
        super.onCreate()
        // A crash goes into the log, which the user can send. Then Android does what it always does
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                log.add("The app has crashed", error)
            } finally {
                next?.uncaughtException(thread, error)
            }
        }
    }

    /**
     * Loads no pictures from the web: the app has no internet permission, and a request without it
     * would crash the app. The service loader would bring the network part back.
     * The photos on the about page are the only ones asked for. They show a symbol instead.
     */
    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .serviceLoaderEnabled(false)
            .error { context.drawable(R.drawable.ic_credits)?.asImage() }
            .build()
}
