package red.elevated.sundial.style

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.os.Build
import androidx.core.content.IntentCompat
import red.elevated.sundial.R
import java.io.IOException
import java.io.OutputStream

/** Gives an APK to Android's installer while it is being written. The answer comes to [InstallReceiver]. */
class PackInstall(private val context: Context, id: String) : AutoCloseable {

    private val installer = context.packageManager.packageInstaller
    private val session: PackageInstaller.Session
    private var committed = false

    /** The installer names it in its answer. */
    val number: Int

    init {
        // What an interrupted attempt has left behind takes up space
        for (old in installer.mySessions) abandon(old.sessionId)
        val params = SessionParams(SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(id)
        // With this a new version of the pack may go through without another question
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        number = installer.createSession(params)
        session = installer.openSession(number)
    }

    /** [write] gets the stream for the APK. */
    suspend fun write(write: suspend (OutputStream) -> Unit) {
        session.openWrite("base.apk", 0, -1).use {
            write(it)
            session.fsync(it)
        }
    }

    fun commit() {
        session.commit(answer(context, number))
        committed = true
    }

    /** Without [commit] everything written is thrown away. */
    override fun close() {
        session.close()
        if (!committed) abandon(number)
    }

    private fun abandon(id: Int) {
        try {
            installer.abandonSession(id)
        } catch (_: SecurityException) {
            // It is over already
        } catch (_: IOException) {
        }
    }

    companion object {
        /**
         * Lets the installer ask once more for a pack that waits for the user. Gives back whether there
         * is one. Before Android 10 nobody can tell.
         */
        fun again(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            val installer = context.packageManager.packageInstaller
            val waiting = installer.mySessions.find { it.isCommitted } ?: return false
            installer.openSession(waiting.sessionId).use { it.commit(answer(context, waiting.sessionId)) }
            return true
        }

        private fun answer(context: Context, number: Int): IntentSender {
            val intent = Intent(context, InstallReceiver::class.java)
            // Android puts its answer into the intent. It names this app's own class, so no other app gets it
            val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            return PendingIntent.getBroadcast(context, number, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender
        }
    }
}

/** Android's answer to [PackInstall]. */
class InstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val sundial = context.sundial
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val number = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        sundial.log.add("Installer: status $status, $message, session $number")
        // A pack that was thrown away for a newer one gets its answer too
        if (!sundial.pack.isNewest(number)) return
        if (status == PackageInstaller.STATUS_SUCCESS) sundial.choices.installed()
        val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && question != null) {
            sundial.pack.set(PackState.Question(question))
            BuildService.askToOpen(context)
            return
        }
        fun text(id: Int, detail: String = message ?: status.toString()) = context.getString(id, detail)
        sundial.pack.set(
            when {
                status == PackageInstaller.STATUS_SUCCESS -> PackState.Installed
                intent.hasExtra(UNVERIFIED) -> PackState.Failed(text(R.string.pack_unverified))
                // The pack on the phone was signed with a key that is gone
                status == PackageInstaller.STATUS_FAILURE_CONFLICT ->
                    PackState.Failed(text(R.string.pack_other_key), otherKey = true)
                status == PackageInstaller.STATUS_FAILURE_ABORTED -> PackState.Failed(text(R.string.pack_not_installed))
                status == PackageInstaller.STATUS_FAILURE_BLOCKED ->
                    PackState.Failed(text(R.string.pack_blocked, message.orEmpty()))
                status == PackageInstaller.STATUS_FAILURE_STORAGE -> PackState.Failed(text(R.string.pack_no_storage))
                else -> PackState.Failed(text(R.string.pack_refused))
            }
        )
    }

    private companion object {
        /** PackageInstaller.EXTRA_DEVELOPER_VERIFICATION_FAILURE_REASON, which Android 16 brought in an update. */
        const val UNVERIFIED = "android.content.pm.extra.DEVELOPER_VERIFICATION_FAILURE_REASON"
    }
}
