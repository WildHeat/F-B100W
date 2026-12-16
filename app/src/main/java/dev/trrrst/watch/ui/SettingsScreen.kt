package dev.trrrst.watch.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.trrrst.watch.HomeCity
import dev.trrrst.watch.SyncHistory
import dev.trrrst.watch.SyncMessages
import dev.trrrst.watch.WatchViewModel
import dev.trrrst.watch.ble.BleManager
import dev.trrrst.watch.data.StepBackup
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.trrrst.watch.listen.ListenSchedule
import dev.trrrst.watch.listen.PhoneSettings
import dev.trrrst.watch.listen.PhoneSetup
import dev.trrrst.watch.listen.SyncAlert
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private val PERIODS = listOf(3, 5, 10, 60, 90, 120)

@Composable
fun SettingsScreen(vm: WatchViewModel, onExport: () -> Unit, onImport: () -> Unit) {
    val ctx = LocalContext.current
    val b = vm.basic
    val bs = vm.bleSettings
    val prof = vm.profile
    val timer = vm.timerRaw
    if (b == null || bs == null || prof == null || timer == null) {
        // The remembered watch can be seen and forgotten without a connection.
        Column(
            // Scrolls: the Automatic sync and Phone setup cards don't fit on one screen.
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            YourWatchSection(vm)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            AutomaticSyncSection(vm)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            AutomaticTimeZoneSection(vm)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            StepHistorySection(vm, onExport, onImport)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Connect to the watch to change its settings.")
        }
        return
    }


    var period by remember(bs) { mutableIntStateOf(bs.connectingPeriod) }
    var autoOn by remember(bs) { mutableStateOf(bs.autoSyncEnabled) }
    var goal by remember(prof) { mutableStateOf(prof.stepGoal.toString()) }
    var height by remember(prof) { mutableStateOf(prof.height.toString()) }
    var weight by remember(prof) { mutableStateOf(prof.weight.toString()) }
    // Text, not numbers: a field must be able to be empty while typing,
    // otherwise deleting "3" shows "0" and typing "2" gives "20". Empty = 0 on save.
    var th by remember(timer) { mutableStateOf(timer[1].toString()) }
    var tm by remember(timer) { mutableStateOf(timer[2].toString()) }
    var ts by remember(timer) { mutableStateOf(timer[3].toString()) }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(vertical = 10.dp)
    ) {
        item { YourWatchSection(vm) }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { AutomaticSyncSection(vm) }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { AutomaticTimeZoneSection(vm) }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { StepHistorySection(vm, onExport, onImport) }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { Text("Connected watch info", style = MaterialTheme.typography.titleSmall) }
        item {
            Card {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("CASIO F-B100W", style = MaterialTheme.typography.bodyLarge)
                    Text("MAC ${vm.mac}", style = MaterialTheme.typography.bodySmall)
                    Text(vm.version, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { Text("Watch", style = MaterialTheme.typography.titleSmall) }
        item { SettingSwitch("24-hour display", b.h24) { vm.saveBasic { c -> c.copy(h24 = it) } } }
        item { SettingSwitch("Key sounds", b.buttonTone) { vm.saveBasic { c -> c.copy(buttonTone = it) } } }
        item { SettingSwitch("Power saving", b.powerSaving) { vm.saveBasic { c -> c.copy(powerSaving = it) } } }
        item { SettingSwitch("Long light (3 s)", b.lightLong) { vm.saveBasic { c -> c.copy(lightLong = it) } } }
        // Date order and Language were removed (2026-11-17): the F-B100W accepts the 0x13
        // bytes but its display doesn't change. Basic.encode() still preserves them.
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { Text("Find phone", style = MaterialTheme.typography.titleSmall) }
        item {
            SettingSwitch("Play sound on this phone", vm.finderSoundEnabled) { vm.finderSoundEnabled = it }
            ChoiceRow(
                "Sound", listOf("Alarm", "Notification", "Ringtone"),
                when (vm.finderSoundType) {
                    android.media.RingtoneManager.TYPE_NOTIFICATION -> 1
                    android.media.RingtoneManager.TYPE_RINGTONE -> 2
                    else -> 0
                }
            ) {
                vm.setFinderSound(
                    when (it) {
                        1 -> android.media.RingtoneManager.TYPE_NOTIFICATION
                        2 -> android.media.RingtoneManager.TYPE_RINGTONE
                        else -> android.media.RingtoneManager.TYPE_ALARM
                    }
                )
            }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { Text("Connection", style = MaterialTheme.typography.titleSmall) }
        item {
            ChoiceRow("Connection time", PERIODS.map { "$it min" }, PERIODS.indexOf(period).coerceAtLeast(0)) {
                period = PERIODS[it]
                vm.saveConnPeriod(period)
            }
        }
        item {
            SettingSwitch("Auto time sync", autoOn) { autoOn = it; vm.saveAutoSync(it) }
            Text(
                "The watch asks this phone for the time at about 00:30, 06:30, 12:30 and 18:30.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { Text("Profile & goal", style = MaterialTheme.typography.titleSmall) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Goal", goal, Modifier.weight(1f)) { goal = it }
                NumField("Height", height, Modifier.weight(1f)) { height = it }
                NumField("Weight", weight, Modifier.weight(1f)) { weight = it }
            }
            Button(onClick = {
                vm.saveProfile(
                    goal.toIntOrNull() ?: 10000,
                    height.toIntOrNull() ?: 0,
                    weight.toIntOrNull() ?: 0
                )
            }, enabled = !vm.busy) { Text("Save profile") }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { Text("Timer", style = MaterialTheme.typography.titleSmall) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("H", th, Modifier.weight(1f), maxLen = 2) { th = it }
                NumField("M", tm, Modifier.weight(1f), maxLen = 2) { tm = it }
                NumField("S", ts, Modifier.weight(1f), maxLen = 2) { ts = it }
            }
            Button(onClick = {
                vm.saveTimer(
                    th.toIntOrNull() ?: 0,
                    (tm.toIntOrNull() ?: 0).coerceAtMost(59),
                    (ts.toIntOrNull() ?: 0).coerceAtMost(59)
                )
            }, enabled = !vm.busy) { Text("Save timer") }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { Text("Appearance", style = MaterialTheme.typography.titleSmall) }
        item { AccentColorPicker(vm) }
    }
}

/** The remembered watch (PLAN Phase 2) and the Forget button. */
@Composable
private fun YourWatchSection(vm: WatchViewModel) {
    val saved = vm.savedWatch
    var confirm by remember { mutableStateOf(false) }
    Text("Your watch", style = MaterialTheme.typography.titleSmall)
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (saved == null) {
                Text("No watch saved yet. Connect once to save it.")
            } else {
                Text(saved.name, style = MaterialTheme.typography.bodyLarge)
                Text("Address ${saved.address}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "The app only syncs with this watch. If you reset the watch or switch to " +
                        "another one, forget it here (or confirm the new watch when asked).",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = { confirm = true }) { Text("Forget this watch") }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Forget this watch?") },
            text = { Text("The app will connect to the next F-B100W it finds and remember that one instead.") },
            confirmButton = {
                TextButton(onClick = { confirm = false; vm.forgetWatch() }) { Text("Forget") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

/** Step history backup (PLAN Phase 4): export to and import from a CSV file. */
@Composable
private fun StepHistorySection(vm: WatchViewModel, onExport: () -> Unit, onImport: () -> Unit) {
    val days = vm.stepHistory.size
    Text("Step history", style = MaterialTheme.typography.titleSmall)
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (days == 1) "1 day saved on this phone." else "$days days saved on this phone.")
            if (vm.historyDamaged) Warning(StepBackup.DAMAGED)
            if (days > 0) Text(
                StepBackup.lastExportLine(vm.exportedAt, System.currentTimeMillis(), ZoneId.systemDefault()),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExport, enabled = days > 0) { Text("Export") }
                OutlinedButton(onClick = onImport) { Text("Import") }
            }
            Text(
                "Export saves a CSV file you can open in a spreadsheet. Keep a copy somewhere other than " +
                    "this phone. Import adds the days back, keeping the higher step count for each day.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (vm.backupMessage.isNotEmpty()) Text(vm.backupMessage, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Automatic sync (PLAN Phase 3): the switch, how the last one went, and what to fix. */
@Composable
private fun AutomaticSyncSection(vm: WatchViewModel) {
    val ctx = LocalContext.current
    // The user changes phone settings elsewhere and comes back: check again then.
    LifecycleResumeEffect(Unit) {
        vm.refreshPhoneSetup()
        onPauseOrDispose { }
    }
    // Bluetooth can also change from the quick-settings panel, without leaving the app.
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = vm.refreshPhoneSetup()
        }
        ContextCompat.registerReceiver(
            ctx, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { ctx.unregisterReceiver(receiver) }
    }
    // Android 13+ asks before an app may show notifications. Sync works either way.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val st = vm.listenStatus
    Text("Automatic sync", style = MaterialTheme.typography.titleSmall)
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sync when the watch calls", Modifier.weight(1f))
                Switch(checked = st.enabled, onCheckedChange = {
                    vm.setAutomaticSync(it)
                    if (it && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                })
            }
            Text(
                "The watch calls the phone about four times a day. At 00:30 and 12:30 the app sets its " +
                    "time; at 06:30 and 18:30 it reads your steps. You only get a notification if " +
                    "nothing has synced for a day.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (st.enabled) {
                Text(SyncAlert.lastSyncLine(vm.syncRecords, rememberNow()), style = MaterialTheme.typography.bodyMedium)
                st.next?.let { Text(nextSyncText(it), style = MaterialTheme.typography.bodyMedium) }
                if (st.clocksDiffer) Text(SyncAlert.CLOCKS_DIFFER, style = MaterialTheme.typography.bodyMedium)
                if (vm.phoneSetup.bluetoothOn == false) Warning(
                    "Bluetooth is off, so the watch can't reach the phone. Switch it on to sync."
                )
                if (vm.savedWatch == null) Warning("No watch saved yet. Connect once so the app knows your watch.")
                // syncAttention would say the same when the watch's own switch is off, so show one.
                if (st.autoSyncOn == false) Warning(
                    "Auto time sync is off on the watch, so it won't call. Connect, then switch it on below."
                ) else vm.syncAttention?.let { Warning(it) }
            }
        }
    }
    if (st.enabled) {
        Spacer(Modifier.height(8.dp))
        Foldable("Phone setup", SyncAlert.showSetup(vm.syncRecords, vm.phoneSetup)) { PhoneSetupContent(vm) }
    }
    if (vm.syncRecords.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Foldable("Sync history", false) { SyncHistoryContent(vm) }
    }
    Spacer(Modifier.height(8.dp))
    Foldable("Troubleshooting", false) { TroubleshootingContent(vm) }
}

/** Automatic time zone (PLAN Phase 8). Here and not in the World tab, which needs a connection. */
@Composable
private fun AutomaticTimeZoneSection(vm: WatchViewModel) {
    rememberNow()   // the phone's zone can change elsewhere: look again on coming back
    val line = if (vm.followPhoneZone) HomeCity.settingsLine(vm.homeToSend()) else null
    Text("Automatic time zone", style = MaterialTheme.typography.titleSmall)
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Home city follows the phone", Modifier.weight(1f))
                Switch(checked = vm.followPhoneZone, onCheckedChange = { vm.setAutomaticTimeZone(it) })
            }
            Text(
                "The watch's time follows your phone either way. Switch this on to change the watch's home " +
                    "city too when you travel, so world time stays right. The home city saved in the World " +
                    "tab is kept for when you're back.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The last syncs, newest first (PLAN Phase 5). */
@Composable
private fun SyncHistoryContent(vm: WatchViewModel) {
    val now = rememberNow()
    vm.syncRecords.take(SyncHistory.SHOWN).forEach { r ->
        Text(SyncHistory.row(r, now), style = MaterialTheme.typography.bodyMedium)
        if (!r.ok) Text(
            r.error ?: SyncMessages.DIDNT_FINISH,
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** The current time, read again whenever the app comes back to the front, so "today"
 *  stays right if it was left open overnight. */
@Composable
internal fun rememberNow(): ZonedDateTime {
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LifecycleResumeEffect(Unit) {
        now = ZonedDateTime.now()
        onPauseOrDispose { }
    }
    return now
}

@Composable
private fun Warning(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

/** A card that opens and closes when its title is tapped. */
@Composable
private fun Foldable(title: String, startOpen: Boolean, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    Card {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(if (open) "Hide" else "Show", style = MaterialTheme.typography.bodyMedium)
        }
        if (open) Column(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp), content = content,
        )
    }
}

/** Phone setup (PLAN Phase 3, Part 2): what stops the sync alarms on this phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhoneSetupContent(vm: WatchViewModel) {
    val ctx = LocalContext.current
    val s = vm.phoneSetup
    Text(
        "Phones save battery by holding back apps in the background, so the app can wake up hours " +
            "late and miss the watch. To keep it on time:",
        style = MaterialTheme.typography.bodySmall,
    )
    PhoneSetup.steps(s).forEachIndexed { i, step ->
        Text("${i + 1}. $step", style = MaterialTheme.typography.bodySmall)
    }
    Text(PhoneSetup.bluetoothLine(s), style = MaterialTheme.typography.bodyMedium)
    Text(PhoneSetup.batteryLine(s), style = MaterialTheme.typography.bodyMedium)
    Text(PhoneSetup.alarmLine(s), style = MaterialTheme.typography.bodyMedium)
    if (s.isXiaomi) Text("Autostart: the app can't check this, please look yourself.",
        style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (s.isXiaomi) OutlinedButton(onClick = { PhoneSettings.openAutostart(ctx) }) { Text("Autostart") }
        OutlinedButton(onClick = { PhoneSettings.openAppInfo(ctx) }) { Text("App info") }
        OutlinedButton(onClick = { PhoneSettings.openBatteryOptimisation(ctx) }) { Text("Battery optimisation") }
    }
}

/** Troubleshooting tools for automatic sync: wake-up test, Listen now and the pairing test. */
@Composable
private fun TroubleshootingContent(vm: WatchViewModel) {
    OutlinedButton(onClick = { vm.testWakeUp() }) { Text("Test the wake-up") }
    Text(
        "Wakes the app 1 minute from now and waits 5 minutes for the watch. Swipe the app away, lock " +
            "the phone, then press D on the watch: it should show OK. Works with the switch above on or off.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (vm.wakeTestMessage.isNotEmpty()) Text(vm.wakeTestMessage, style = MaterialTheme.typography.bodyMedium)
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    OutlinedButton(onClick = { vm.listenNow() }) { Text("Listen now for 5 minutes") }
    Text(
        "Then press D on the watch (in normal time mode, phone within 1 m) to set its time now.",
        style = MaterialTheme.typography.bodySmall,
    )
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    Text("Paired with this phone: ${vm.pairedText()}", style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(
        onClick = { vm.pairTest() },
        enabled = vm.connState == BleManager.ConnState.READY && !vm.busy,
    ) { Text("Pair with this watch (test)") }
    Text(
        "Casio's manual says the watch only asks a paired phone for the time. Connect first, " +
            "then pair; if Android asks, tap Pair. To undo: unpair the watch in the phone's " +
            "Bluetooth settings, and on the watch hold C 1 s, hold A 2 s, press C twice, then " +
            "hold B 2 s until CLR stops flashing.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (vm.pairMessage.isNotEmpty()) Text(vm.pairMessage, style = MaterialTheme.typography.bodyMedium)
}

/** "Next: today at about 18:30." */
private fun nextSyncText(w: ListenSchedule.Window): String {
    val day = when (val d = w.syncAt.toLocalDate()) {
        LocalDate.now() -> "today"
        LocalDate.now().plusDays(1) -> "tomorrow"
        else -> d.toString()
    }
    return "Next: $day at about ${w.syncAt.format(DateTimeFormatter.ofPattern("HH:mm"))}."
}

@Composable
private fun AccentColorPicker(vm: WatchViewModel) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Accent color")
        Spacer(Modifier.weight(1f))
        AccentColors.forEachIndexed { index, color ->
            val selected = vm.accentIndex == index
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        width = if (selected) 2.dp else 0.dp,
                        color = if (selected) Color.White else Color.Transparent,
                        shape = CircleShape
                    )
                    .clickable { vm.selectAccent(index) }
            )
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label)
        Spacer(Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChoiceRow(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label)
        Spacer(Modifier.weight(1f))
        var open by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { open = true }) {
                Text(options.getOrElse(selected) { "?" })
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEachIndexed { i, o ->
                    DropdownMenuItem(text = { Text(o) }, onClick = { onSelect(i); open = false })
                }
            }
        }
    }
}

@Composable
private fun NumField(
    label: String, value: String, modifier: Modifier = Modifier, maxLen: Int = 6,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.filter(Char::isDigit).take(maxLen)) },
        label = { Text(label) }, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true
    )
}
