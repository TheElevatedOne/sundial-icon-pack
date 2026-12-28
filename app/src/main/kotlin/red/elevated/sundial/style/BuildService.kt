package red.elevated.sundial.style

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import red.elevated.sundial.MainActivity
import red.elevated.sundial.R

/** Keeps the app alive while [OwnPack] writes the pack, and shows how far it is. */
class BuildService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            job?.cancel() ?: stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, PROGRESS, progress(0, 0), type)
        if (job?.isActive != true) job = scope.launch { build() }
        return START_NOT_STICKY
    }

    /** Android gives such work six hours a day. It never takes that long, but an app that goes on is stopped. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @OptIn(FlowPreview::class)
    private suspend fun build() {
        // With the screen off the phone would fall asleep in the middle of it
        val awake = getSystemService<PowerManager>()?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sundial:own_pack")
        awake?.acquire(30 * 60_000L)
        val bar = scope.launch {
            sundial.pack.state.filterIsInstance<PackState.Working>().sample(1000).collect {
                post(this@BuildService, PROGRESS, progress(it.done, it.count))
            }
        }
        try {
            sundial.pack.build()
        } finally {
            bar.cancel()
            if (awake?.isHeld == true) awake.release()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun progress(done: Int, count: Int): Notification {
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, BuildService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE
        )
        return notification(this)
            .setContentTitle(getString(R.string.pack_working))
            .setProgress(count, done, count == 0)
            .setOngoing(true)
            .addAction(0, getString(android.R.string.cancel), cancel)
            .build()
    }

    companion object {
        const val CANCEL = "cancel"
        private const val CHANNEL = "own_pack"
        private const val PROGRESS = 1
        private const val READY = 2

        /** Android does not let an app open a window from the background, so a message has to do. */
        fun askToOpen(context: Context) {
            if (MainActivity.visible) return
            val text = notification(context)
                .setContentTitle(context.getString(R.string.pack_ready))
                .setContentText(context.getString(R.string.pack_ready_text))
                .setAutoCancel(true)
                .build()
            post(context, READY, text)
        }

        fun hideQuestion(context: Context) = NotificationManagerCompat.from(context).cancel(READY)

        private fun notification(context: Context): NotificationCompat.Builder {
            NotificationManagerCompat.from(context).createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(context.getString(R.string.own_pack))
                    .build()
            )
            val open = Intent(context, MainActivity::class.java)
                .setAction(MainActivity.OPEN_COLOURS)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_symbol_palette)
                .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
        }

        private fun post(context: Context, id: Int, notification: Notification) {
            val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (allowed) NotificationManagerCompat.from(context).notify(id, notification)
        }
    }
}
