package dev.trrrst.watch.listen

import dev.trrrst.watch.listen.WakeAlarm.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeAlarmTest {
    @Test fun xiaomiKeepsTheAlarmClockAlarm() {
        assertEquals(Kind.ALARM_CLOCK, WakeAlarm.kind(exactAllowed = true, isXiaomi = true))
    }

    @Test fun otherPhonesGetAnExactAlarmThatDoesNotShowAsTheNextAlarm() {
        assertEquals(Kind.EXACT, WakeAlarm.kind(exactAllowed = true, isXiaomi = false))
    }

    @Test fun withoutExactAlarmsItStaysInexact() {
        assertEquals(Kind.INEXACT, WakeAlarm.kind(exactAllowed = false, isXiaomi = true))
        assertEquals(Kind.INEXACT, WakeAlarm.kind(exactAllowed = false, isXiaomi = false))
    }
}
