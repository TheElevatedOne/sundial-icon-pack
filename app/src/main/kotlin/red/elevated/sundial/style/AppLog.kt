package red.elevated.sundial.style

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.content.getSystemService
import red.elevated.sundial.BuildConfig
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the app tried and what the phone answered, in a file that the user can share. */
class AppLog(private val context: Context) {

    // Asks each time, because "Clear data" in the settings deletes the folder too
    private val file get() = File(context.noBackupFilesDir, "log.txt")

    /** Where the last error came from. */
    private var place: Array<StackTraceElement>? = null

    @Synchronized
    fun add(text: String, error: Throwable? = null) {
        Log.println(if (error == null) Log.INFO else Log.ERROR, "Sundial", text)
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
        try {
            if (file.length() > MOST) file.writeText(file.readText().takeLast(MOST / 2))
            file.appendText("$time $text${error?.let(::describe).orEmpty()}\n")
        } catch (e: IOException) {
            Log.e("Sundial", "The log cannot be written", e)
        }
    }

    /** The same error may come for thousands of icons, and what came before it has to stay in the log. */
    private fun describe(error: Throwable): String {
        val again = place.contentEquals(error.stackTrace)
        place = error.stackTrace
        return "\n" + if (again) "$error, at the same place" else Log.getStackTraceString(error).trimEnd()
    }

    @Synchronized
    fun text(): String = buildString {
        appendLine("${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Launcher: ${context.homeId()}")
        appendLine("Memory: ${Runtime.getRuntime().maxMemory() / MB} MB, free storage: ${context.freeSpace() / MB} MB")
        // Only Android knows of a frozen app, of too little memory, and of crashes outside of Kotlin
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ends = context.getSystemService<ActivityManager>()?.getHistoricalProcessExitReasons(null, 0, 8)
            for (end in ends.orEmpty()) appendLine("Ended: $end")
        }
        appendLine()
        append(if (file.exists()) file.readText() else "Nothing yet.")
    }

    private companion object {
        const val MB = 1_000_000

        /** Bytes. */
        const val MOST = 200_000
    }
}
