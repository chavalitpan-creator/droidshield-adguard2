package th.droidshield.adguard

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

object Notifier {
    private const val CH_WATCH = "watch"
    private const val CH_ALERT = "alert"
    private const val ID_WATCH = 1
    const val ACTION_SEE = "th.droidshield.adguard.SEE_AD"
    const val ACTION_TRUST = "th.droidshield.adguard.TRUST"
    const val EXTRA_PKG = "pkg"

    private val lastAlert = HashMap<String, Long>()

    private fun nm(ctx: Context): NotificationManager = ctx.getSystemService(NotificationManager::class.java)

    fun ensureChannels(ctx: Context) {
        val m = nm(ctx)
        m.createNotificationChannel(NotificationChannel(CH_WATCH, "กำลังเฝ้าดูโฆษณา", NotificationManager.IMPORTANCE_LOW))
        m.createNotificationChannel(NotificationChannel(CH_ALERT, "พบแอปเด้งโฆษณา", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun action(ctx: Context, title: String, pi: PendingIntent): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_shield), title, pi).build()

    fun deleteIntent(pkg: String): Intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg))

    fun showWatching(ctx: Context) {
        ensureChannels(ctx)
        val see = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, ActionReceiver::class.java).setAction(ACTION_SEE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(ctx, CH_WATCH)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("DroidShield กำลังเฝ้าดูโฆษณาป๊อปอัป")
            .setContentText("เห็นโฆษณาเด้ง? กด \"ฉันเห็นโฆษณา\" ทันที")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(action(ctx, "ฉันเห็นโฆษณา", see))
            .build()
        nm(ctx).notify(ID_WATCH, n)
    }

    fun clearWatching(ctx: Context) {
        nm(ctx).cancel(ID_WATCH)
    }

    fun alertHigh(ctx: Context, s: Suspect) {
        val now = System.currentTimeMillis()
        if (now - (lastAlert[s.pkg] ?: 0L) < 30L * 60L * 1000L) return
        lastAlert[s.pkg] = now
        ensureChannels(ctx)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val code = s.pkg.hashCode()
        val open = PendingIntent.getActivity(
            ctx, code, Intent(ctx, MainActivity::class.java).putExtra(EXTRA_PKG, s.pkg).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags
        )
        val del = PendingIntent.getActivity(ctx, code + 1, deleteIntent(s.pkg), flags)
        val trust = PendingIntent.getBroadcast(
            ctx, code + 2, Intent(ctx, ActionReceiver::class.java).setAction(ACTION_TRUST).putExtra(EXTRA_PKG, s.pkg), flags
        )
        val text = s.label + " น่าจะเป็นต้นเหตุโฆษณาป๊อปอัป - " + s.reasons.take(2).joinToString("; ")
        val n = Notification.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("พบแอปเด้งโฆษณา: " + s.label)
            .setContentText("แตะเพื่อดูรายละเอียดและที่ติดตั้ง")
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(action(ctx, "ถอนการติดตั้ง", del))
            .addAction(action(ctx, "เชื่อถือแอปนี้", trust))
            .build()
        nm(ctx).notify(code, n)

        if (Store.auto) {
            // Auto mode: open Android's uninstall screen right away. Android always asks the user to press OK;
            // when the system blocks starting it from the background, the notification above is the fallback.
            try {
                ctx.startActivity(deleteIntent(s.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                // ignored on purpose
            }
        }
    }

    fun cancelAlert(ctx: Context, pkg: String) {
        nm(ctx).cancel(pkg.hashCode())
    }
}

/** Watches which app opens windows. Reads only package + class name, never screen content. */
class AdWatchService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        Store.init(this)
        Notifier.showWatching(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = e.packageName?.toString() ?: return
                Detector.onWindow(this, pkg, e.className?.toString() ?: "")
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> Detector.onUserAction()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        Notifier.clearWatching(this)
        super.onDestroy()
    }
}

/** Reads notification title/text only to spot scare/promo messages ("your phone is infected"). */
class AdNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val s = sbn ?: return
        val n = s.notification ?: return
        Store.init(this)
        val ex = n.extras
        val title = ex?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex?.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        Detector.onNotification(this, s.packageName, n.channelId ?: "", title, text)
    }
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Store.init(ctx)
        when (intent.action) {
            Notifier.ACTION_SEE -> {
                val n = Detector.userFlag(ctx)
                Toast.makeText(
                    ctx, if (n > 0) "บันทึกแล้ว: $n แอปที่เพิ่งเปิดหน้าต่าง" else "ยังไม่พบแอปที่เพิ่งเด้งขึ้นมา",
                    Toast.LENGTH_LONG
                ).show()
            }
            Notifier.ACTION_TRUST -> {
                intent.getStringExtra(Notifier.EXTRA_PKG)?.let {
                    Store.trust(it)
                    Notifier.cancelAlert(ctx, it)
                }
            }
        }
    }
}
