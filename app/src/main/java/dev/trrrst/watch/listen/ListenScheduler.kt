package dev.trrrst.watch.listen

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.ContextCompat
import dev.trrrst.watch.MainActivity
import dev.trrrst.watch.ble.Protocol
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.TimeZone

/** Switches automatic sync on and off and sets its alarms (PLAN Phase 3).
 *  It listens around the watch's four daily sync times. Whether the watch's auto time
 *  sync is on is kept on the phone (prefs `watch`) whenever the app reads the watch's
 *  BLE settings, so Settings can warn when it's off. */
object ListenScheduler {
    private const val PREFS = "watch"
    /** The *Automatic sync* switch. Named after the listening test it grew out of; the
     *  name is kept so the setting survives updates. */
    private const val KEY_ENABLED = "listenTest"
    private const val KEY_AUTO_ON = "autoSyncOn"
    /** No longer used (the auto-sync "time" was a misreading); removed when next seen. */
    private val OLD_KEYS = listOf("autoSyncHour", "autoSyncMinute")
    private const val KEY_NEXT = "listenNextStart"
    /** End (ms) of the last listening window that finished: never restart it. */
    private const val KEY_DONE_UNTIL = "listenDoneUntil"
    /** UTC offset (minutes) the phone had when it last set the watch's time. */
    private const val KEY_WATCH_OFFSET = "watchUtcOffset"

    const val EXTRA_START = "start"
    const val EXTRA_SYNC_AT = "syncAt"
    const val EXTRA_END = "end"
    const val EXTRA_LABEL = "label"
    /** True for the watch's own sync times, false for "Listen now" and the wake-up test. */
    const val EXTRA_SCHEDULED = "scheduled"

    /** PendingIntent request codes: the daily window and the wake-up test don't replace each other. */
    private const val REQ_DAILY = 0
    private const val REQ_WAKE_TEST = 1

    /** "Listen now": how long, for pressing D on the watch by hand. */
    const val LISTEN_NOW_MS = 5 * 60_000L

    /** [autoSyncOn] is null while the app hasn't read the watch's setting yet.
     *  [clocksDiffer]: the phone changed time zone or summer time since it last set the
     *  watch, so the watch may call at the old times (PLAN Phase 8). */
    data class Status(
        val enabled: Boolean,
        val autoSyncOn: Boolean?,
        val next: ListenSchedule.Window?,
        val clocksDiffer: Boolean,
    )

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** [notBefore] (ms): plan from then instead of now, so a window that just ended
     *  (or ended early) isn't picked again. The end of the last finished window is also
     *  saved ([KEY_DONE_UNTIL]), so later calls (e.g. opening the app) don't restart it. */
    fun status(ctx: Context, notBefore: Long = 0L): Status {
        val p = prefs(ctx)
        val enabled = p.getBoolean(KEY_ENABLED, false)
        val autoOn = if (p.contains(KEY_AUTO_ON)) p.getBoolean(KEY_AUTO_ON, false) else null
        val from = ListenSchedule.planFrom(System.currentTimeMillis(), notBefore, p.getLong(KEY_DONE_UNTIL, 0L))
        val fromTime = Instant.ofEpochMilli(from).atZone(ZoneId.systemDefault())
        val next = if (enabled) ListenSchedule.next(fromTime, ListenSchedule.MANUAL_TIMES, watchOffset(p)) else null
        return Status(enabled, autoOn, next, clocksDiffer(ctx))
    }

    private fun watchOffset(p: SharedPreferences): Int? =
        if (p.contains(KEY_WATCH_OFFSET)) p.getInt(KEY_WATCH_OFFSET, 0) else null

    fun clocksDiffer(ctx: Context): Boolean = ListenSchedule.clocksDiffer(
        watchOffset(prefs(ctx)), TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000)

    /** The watch's time was just set with this UTC offset. If that moved the watch to
     *  another clock, its calls move too. [replan]: set the alarm again now (a listening
     *  run does that itself when it ends). */
    fun rememberWatchClock(ctx: Context, offsetMin: Int, replan: Boolean) {
        val p = prefs(ctx)
        val old = watchOffset(p)
        if (old == offsetMin) return
        val e = p.edit().putInt(KEY_WATCH_OFFSET, offsetMin)
        // The last finished window was on the old clock: it must not hide one on the new.
        if (old != null) e.remove(KEY_DONE_UNTIL)
        e.apply()
        ListenLog(ctx).add("the watch's clock is now ${utc(offsetMin)} (was ${old?.let { utc(it) } ?: "not known"})")
        if (replan) schedule(ctx)
    }

    /** Another watch (or none) is saved now: its clock isn't known until the next sync. */
    fun forgetWatchClock(ctx: Context) = prefs(ctx).edit().remove(KEY_WATCH_OFFSET).apply()

    private fun utc(offsetMin: Int): String =
        if (offsetMin == 0) "UTC" else "UTC${ZoneOffset.ofTotalSeconds(offsetMin * 60).id}"

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, on).apply()
        ListenLog(ctx).add("automatic sync switched ${if (on) "on" else "off"}")
        SyncAlerts.switched(ctx, on)
        schedule(ctx)
    }

    /** Keep the watch's auto-sync setting (just read from the watch) on the phone. */
    fun rememberAutoSync(ctx: Context, bs: Protocol.BleSettings) {
        val on = bs.autoSyncEnabled
        val p = prefs(ctx)
        if (OLD_KEYS.any { p.contains(it) }) {
            val e = p.edit()
            OLD_KEYS.forEach { e.remove(it) }
            e.apply()
        }
        if (status(ctx).autoSyncOn == on) return
        p.edit().putBoolean(KEY_AUTO_ON, on).apply()
        ListenLog(ctx).add("watch auto time sync: ${if (on) "on (calls at about :30 past 00, 06, 12, 18)" else "off"}")
    }

    /** Set (or cancel) the alarm for the next listening window. Safe to call often. */
    fun schedule(ctx: Context, notBefore: Long = 0L): ListenSchedule.Window? {
        val app = ctx.applicationContext
        val am = app.getSystemService(AlarmManager::class.java)
        val p = prefs(app)
        if (notBefore > p.getLong(KEY_DONE_UNTIL, 0L)) p.edit().putLong(KEY_DONE_UNTIL, notBefore).apply()
        val st = status(app, notBefore)
        val w = st.next
        if (w == null) {
            am.cancel(alarmIntent(app, null, REQ_DAILY))
            if (p.contains(KEY_NEXT)) {
                p.edit().remove(KEY_NEXT).apply()
                ListenLog(app).add("no listening planned (automatic sync is off)")
            }
            return null
        }
        val at = w.start.toInstant().toEpochMilli()
        // No label: the service names the call time in the phone's clock when it starts, which
        // may differ from now if the phone's time zone changes in between (seen 2026-12-15).
        val kind = setAlarm(app, at, alarmIntent(app, w, REQ_DAILY))
        if (p.getLong(KEY_NEXT, 0L) != at) {
            p.edit().putLong(KEY_NEXT, at).apply()
            ListenLog(app).add(
                "next listening: ${fmt(w.start)} to ${fmt(w.end)} (around the watch's sync at ${w.label})" +
                    if (kind == WakeAlarm.Kind.INEXACT) " - inexact alarm, this Android version needs extra permission for exact ones"
                    else " (${WakeAlarm.describe(kind)})"
            )
        }
        return w
    }

    /** "Test the wake-up": a separate alarm (its own request code, so the daily one stays)
     *  a few minutes ahead, with a short window and the fast scan. Returns the window. */
    fun scheduleWakeTest(ctx: Context): ListenSchedule.Window {
        val app = ctx.applicationContext
        val w = ListenSchedule.wakeTest(ZonedDateTime.now())
        val at = w.start.toInstant().toEpochMilli()
        val kind = setAlarm(app, at, alarmIntent(app, w, REQ_WAKE_TEST, ListenSchedule.WAKE_TEST_LABEL))
        ListenLog(app).add(
            "wake-up test set: listening ${fmt(w.start)} to ${fmt(w.end)}" +
                " (${WakeAlarm.describe(kind)})"
        )
        return w
    }

    /** True if exact alarms are allowed (API 31+ asks for a permission we don't hold). */
    fun exactAlarmsAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** Sets the wake-up alarm of the kind [WakeAlarm] picks: an alarm-clock alarm on Xiaomi
     *  phones (MIUI holds it back least; it shows as the phone's next alarm), an exact alarm
     *  elsewhere (on time, but doesn't take over the next-alarm display), and an inexact one
     *  where exact ones aren't allowed. Returns the kind that was set. */
    private fun setAlarm(app: Context, at: Long, pi: PendingIntent): WakeAlarm.Kind {
        val am = app.getSystemService(AlarmManager::class.java)
        val kind = WakeAlarm.kind(exactAlarmsAllowed(app), PhoneSetup.isXiaomi(Build.MANUFACTURER, Build.BRAND))
        try {
            when (kind) {
                WakeAlarm.Kind.ALARM_CLOCK -> {
                    val show = PendingIntent.getActivity(
                        app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                    )
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
                    return kind
                }
                WakeAlarm.Kind.EXACT -> {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                    return kind
                }
                WakeAlarm.Kind.INEXACT -> Unit
            }
        } catch (e: SecurityException) {
            ListenLog(app).add("Android refused the ${WakeAlarm.describe(kind)}, using an inexact one: $e")
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        return WakeAlarm.Kind.INEXACT
    }

    private fun alarmIntent(
        ctx: Context, w: ListenSchedule.Window?, requestCode: Int, label: String = "",
    ): PendingIntent {
        val i = Intent(ctx, ListenAlarmReceiver::class.java).setAction("dev.trrrst.watch.LISTEN")
        if (w != null) {
            i.putExtra(EXTRA_START, w.start.toInstant().toEpochMilli())
            i.putExtra(EXTRA_SYNC_AT, w.syncAt.toInstant().toEpochMilli())
            i.putExtra(EXTRA_END, w.end.toInstant().toEpochMilli())
            i.putExtra(EXTRA_LABEL, label)
            i.putExtra(EXTRA_SCHEDULED, requestCode == REQ_DAILY)
        }
        return PendingIntent.getBroadcast(
            ctx, requestCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Listen right away for [LISTEN_NOW_MS] (the user presses D on the watch). Started
     *  from the open app, so Android allows the foreground service. */
    fun listenNow(ctx: Context) {
        val now = System.currentTimeMillis()
        val i = Intent(ctx, ListenService::class.java)
            .putExtra(EXTRA_START, now)
            .putExtra(EXTRA_SYNC_AT, now)
            .putExtra(EXTRA_END, now + LISTEN_NOW_MS)
            .putExtra(EXTRA_LABEL, "Listen now (press D on the watch)")
        try {
            ContextCompat.startForegroundService(ctx, i)
        } catch (e: Exception) {
            ListenLog(ctx).add("couldn't start listening now: $e")
        }
    }

    private val FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private fun fmt(t: ZonedDateTime) = t.format(FMT)
    fun fmt(ms: Long): String = fmt(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    /** Only the time ("13:30"), in the phone's clock. */
    fun fmtTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(TIME)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
}

/** The daily alarm: starts the listening service. */
class ListenAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val svc = Intent(ctx, ListenService::class.java).putExtras(intent)
        try {
            ContextCompat.startForegroundService(ctx, svc)
        } catch (e: Exception) {
            ListenLog(ctx).add("alarm fired, but Android wouldn't start the listening service: $e")
            ListenScheduler.schedule(ctx)
        }
    }
}

/** Alarms are lost when the phone restarts (and may be when the app is updated), so set
 *  the next listening window again. On MIUI this only runs with Autostart on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val why = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> "phone restart"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "app update"
            else -> return
        }
        val log = ListenLog(ctx)
        try {
            val w = ListenScheduler.schedule(ctx)
            log.add(
                "re-armed after $why: " + (w?.let {
                    "next listening ${ListenScheduler.fmt(it.start.toInstant().toEpochMilli())} to " +
                        "${ListenScheduler.fmt(it.end.toInstant().toEpochMilli())} (the watch's sync at ${it.label})"
                } ?: "nothing planned (automatic sync is off)")
            )
        } catch (e: Exception) {
            log.add("couldn't re-arm after $why: $e")
        }
    }
}
