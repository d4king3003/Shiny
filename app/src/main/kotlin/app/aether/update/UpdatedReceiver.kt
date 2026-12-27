package app.aether.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.aether.MainActivity
import app.aether.ui.PhoneNews

/**
 * Right after Shiny is updated (Android's own MY_PACKAGE_REPLACED, sent only to this app): a notification
 * that says what's new in this phone's version, from [PhoneNews]. Tapping it opens Shiny, where the
 * window of what's new waits. Nothing when the version has no news, or notifications aren't allowed.
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        notifyNews(context)
    }

    companion object {
        private const val CHANNEL = "shiny_news"
        private const val ID = 2_500

        /**
         * Once per version. Some phones (HONOR's power manager among them) leave an updated app stopped,
         * and a stopped app hears nothing of its update: then Shiny's first start since says it instead.
         */
        fun notifyNews(context: Context) {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: return
        val items = PhoneNews.byVersion[version] ?: return
        val prefs = context.getSharedPreferences("whats_new", Context.MODE_PRIVATE)
        val mark = "$version:${items.size}"
        if (prefs.getString("notified", null) == mark) return
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Novedades de Shiny", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Lo nuevo, cuando Shiny se actualiza."
                setShowBadge(true)
            })
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val lines = NotificationCompat.InboxStyle().setBigContentTitle("Shiny $version · Esto es lo nuevo")
        items.forEach { lines.addLine("✦ " + it.title) }
        lines.setSummaryText("Toca para ver todo")
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(app.aether.player.R.drawable.aether_mark)
            .setContentTitle("Shiny se actualizó a la $version")
            .setContentText("Esto es lo nuevo: " + items.take(3).joinToString(", ") { it.title } + "…")
            .setStyle(lines)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID, notification) }
            .onSuccess { prefs.edit().putString("notified", mark).apply() }
        }
    }
}
