package dev.trrrst.watch.listen

/** Which kind of alarm wakes the phone before a listening window. Pure, unit-tested.
 *
 *  An alarm-clock alarm (`setAlarmClock`) is what MIUI holds back least, but Android
 *  treats it as the user's next alarm: the quick settings panel and the lock screen
 *  show it, and tapping it opens this app instead of the clock app. Since the app sets
 *  one every six hours, it hides the real alarm almost all the time (seen on a Pixel 9a,
 *  2026-12-16). So it's only used on Xiaomi phones, where it was confirmed to be needed
 *  (PLAN Phase 3, Part 2). Everywhere else an exact alarm (`setExactAndAllowWhileIdle`)
 *  wakes the phone just as precisely without showing up as an alarm. */
object WakeAlarm {
    enum class Kind {
        /** `setAlarmClock`: shows as the phone's next alarm (alarm icon). */
        ALARM_CLOCK,
        /** `setExactAndAllowWhileIdle`: on time, invisible. */
        EXACT,
        /** `setAndAllowWhileIdle`: Android may start it late. */
        INEXACT,
    }

    fun kind(exactAllowed: Boolean, isXiaomi: Boolean): Kind = when {
        !exactAllowed -> Kind.INEXACT
        isXiaomi -> Kind.ALARM_CLOCK
        else -> Kind.EXACT
    }

    /** For listen.log. */
    fun describe(kind: Kind): String = when (kind) {
        Kind.ALARM_CLOCK -> "alarm-clock alarm"
        Kind.EXACT -> "exact alarm"
        Kind.INEXACT -> "inexact alarm: exact ones aren't allowed on this phone"
    }
}
