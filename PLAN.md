# Implementation Plan

Engineering plan for the features in [TRRRST-Watch-Improvements.md](TRRRST-Watch-Improvements.md).
That file covers *what* to build and why. This file covers *how*, based on the code as it stands at v0.4 (`versionCode 4`).

Status legend: `[ ]` not started · `[~]` in progress · `[x]` done (tested on the real watch)

**Scope:** personal fork. No upstream pull requests. F-Droid compatibility is nice to have, not required. **Fully offline (no INTERNET permission) is still a hard rule.**

## Decisions made

| Topic | Decision |
| --- | --- |
| Upstream | Personal use only. No PRs to `taxmeifyoucan/trrrst-watch`. |
| CSV import conflict | When a day exists in both, **keep the higher step count** (and its distance). |
| Background sync default | **Off** until proven on the Mi 8. User turns it on in Settings. |
| Widget tech | **Android's built-in widgets** (user, 2026-12-13). Jetpack Glance was the first choice, but it brings WorkManager and with it `ACCESS_NETWORK_STATE`. |
| Health Connect | **Dropped.** No other fitness app needs the steps. CSV export/import only. |
| Bonding / pairing | **Don't rely on it.** Remember the watch by address + name. Revisit only once connecting works. |
| Official-app captures | **Not possible** (the Casio app isn't compatible with the Mi 8). Auto-sync behaviour is worked out by experiment. |

---

## Where the code stands now (and what that means for the plan)

| Finding in the code | Consequence |
| --- | --- |
| **Reported:** the GitHub v0.4 APK crashes as soon as **Connect** is pressed. It has never worked on the Mi 8. The watch then shows a plain `Err` (no code) but otherwise works normally. The watch has never been connected to any phone or app. | **Nothing else can be tested until this is fixed.** Phase 0 below. |
| The manifest declares only `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` (Android 12+) and `ACCESS_FINE_LOCATION`. It is **missing `BLUETOOTH` and `BLUETOOTH_ADMIN` (with `maxSdkVersion="30"`)**, which Android 11 and lower require for `startScan()`, `getName()` and `connectGatt()`. | **Confirmed cause of the crash** (2026-11-17, see the crash record in Phase 0). The watch's `Err` is just its connection attempt timing out. Upstream was likely only tested on Android 12+. |
| `BleManager` and `StepStore` are created **inside `WatchViewModel`** (`WatchViewModel.kt:23-24`) | Both die with the Activity, so background sync, the widget and the time-zone receiver can't reach them. They need to move to app scope (Phase 1). |
| `BleManager.scan()` accepts **any** device named `CASIO F-B100W` (`BleManager.kt:50-80`) | "Remember your watch" switches this to the saved address. `connect()` already takes a `BluetoothDevice`, so the change is small. |
| Watch auto-sync time is already decoded (`Protocol.BleSettings.autoSyncHour/Minute/Enabled`) | Background sync can wake just before that time instead of listening all day. |
| No Bluetooth captures of the official app are available | The auto-sync reconnect sequence has to be worked out by experiment (or by capturing one, see Open questions). |
| Errors reach the UI as raw text (`"watch error 0xFF for 0x09"`, `"$label failed: ${e.message}"`) | "Clearer feedback" needs typed errors + a plain-English mapping. |
| `StepStore` merges by date in `filesDir/steps.json` | CSV import reuses merge-by-date with a "max steps" rule. Stats can be pure functions over `history()`. |
| Cities (`assets/cities_*.json`) have no IANA zone IDs | Automatic time zone needs a hand-made zone → city map. |
| Only `ProtocolTest` exists | New logic goes in plain Kotlin classes with JVM unit tests. |

### Android 10 constraint (target phone: Mi 8)

`CompanionDeviceService` presence events are **Android 12+ only**. The Mi 8 runs Android 10 (API 29), so background sync uses:
an exact `AlarmManager` alarm just before the watch's auto-sync time → short **foreground service** → connect to the saved watch → sync → stop.
The alarm is rescheduled after the phone restarts. A one-time MIUI guide covers Autostart and "No restrictions" battery saver.
Android 10 also requires **Location to be switched on** (not just the permission) for Bluetooth scans to find anything.

---

## Phase 0: Make connecting work on the Mi 8 (blocker)

Setup:
- [x] USB debugging on. `adb devices` lists the phone (`MI_8`, `dipper`) as authorised.
- [ ] **Install via USB** may also be needed (MIUI blocks `adb install` without it).

### Crash record (2026-11-17)

| | |
| --- | --- |
| App | GitHub release v0.4 (`versionCode 4`), signed release APK |
| Phone | Xiaomi Mi 8 (`dipper`), Android 10, MIUI Global V12.0.3.0.QEAMIXM |
| What the user did | Held **C** on the watch, pressed **Connect** in the app |
| What happened | App closed instantly. Watch showed `Err` (no code) shortly after. Watch otherwise unaffected. |
| Reproducible | Yes: every attempt. Crash reports at 13:45:53, 13:46:23 and 14:22:20. |
| Watch history | Never connected to any phone or app (including the official Casio app) |

Stack trace (top frames):

```
java.lang.SecurityException: Need BLUETOOTH permission: Neither user 10677 nor current process has android.permission.BLUETOOTH.
    at android.bluetooth.IBluetooth$Stub$Proxy.getState(IBluetooth.java:1878)
    at android.bluetooth.BluetoothAdapter.getLeState(BluetoothAdapter.java:1046)
    at android.bluetooth.BluetoothAdapter.getLeAccess(BluetoothAdapter.java:1061)
    at android.bluetooth.BluetoothAdapter.getBluetoothLeScanner(BluetoothAdapter.java:820)
    at dev.trrrst.watch.ble.BleManager.scan(BleManager.kt:51)
    at dev.trrrst.watch.WatchViewModel.scanConnect(WatchViewModel.kt:128)
    at dev.trrrst.watch.ui.WatchHomeKt$WatchHome...(WatchHome.kt:61)   ← Connect button
```

Permissions on the installed app (`dumpsys package`): `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT` (ignored on Android 10), `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION` (granted). **No `BLUETOOTH` or `BLUETOOTH_ADMIN`.**

**Root cause:** the manifest only declares the Android 12+ Bluetooth permissions. On Android 11 and lower, `BLUETOOTH` (and `BLUETOOTH_ADMIN` for scanning/connecting) are required. The first Bluetooth call throws, nothing catches it, and the app dies **before any Bluetooth traffic**. The app never talked to the watch.

How to get the trace: MIUI kept it out of logcat. Use `adb shell dumpsys dropbox --print data_app_crash` (read-only).

Steps:
- [x] **Confirm the cause** (2026-11-17). Crash report (`adb shell dumpsys dropbox --print data_app_crash`; MIUI kept the trace out of logcat): `SecurityException: Need BLUETOOTH permission` at `BluetoothAdapter.getBluetoothLeScanner()` ← `BleManager.scan(BleManager.kt:51)` ← Connect button. The app crashes **before any Bluetooth traffic**, so it never talked to the watch. The watch's `Err` is just its own connection attempt timing out.
- [x] **Fix:** added `BLUETOOTH` + `BLUETOOTH_ADMIN` with `maxSdkVersion="30"` to `AndroidManifest.xml` (branch `fix/android10-bluetooth-permissions`, merged to `master` in PR #1). Debug build passes 7/7 tests. `aapt dump permissions` shows both, and no INTERNET.
- [x] **Uninstalled the GitHub v0.4 release** from the Mi 8 (2026-11-17) and installed the debug build instead.
- [x] **First connection worked** (2026-11-17, 15:23). All reads and the user's writes (time, settings, BLE settings, timer, profile, home city, alarms) succeeded.
- [x] **Bug: second connect fails.** Fixed and confirmed by the user (reconnect after the watch ends the session works).
  - **Symptom:** after the watch ends a session (`onClientConnectionState status=19`, peer terminated), the next Connect fails with `read-req write failed` / `drsp start failed` / `watch write failed: 09…`. The watch keeps flashing CNCT.
  - **Cause:** `BleManager` never called `gatt.close()` when the *watch* disconnected. Android revived the old client (`clientIf=14`) alongside the new one (`clientIf=13`), both ran MTU/discovery/notify setup on the same link, and they clobbered each other's operations. Each retry added another ghost client.
  - **Fix** (`BleManager.kt`): close the client on `STATE_DISCONNECTED`, call `closeGatt()` + drain queues at the start of every `connect()`, ignore callbacks from stale clients, and fail the in-flight write at once on disconnect.
  - **Re-test:** connect → let the watch disconnect → connect again, **without** resetting the watch.
- [x] **Bug: Auto time sync switch flips back off.** Fixed and confirmed by the user: the switch stays on and survives reconnects.
  - **Cause:** a fresh watch stores no auto-sync time (`FF FF`). Turning the switch on sent hour 127 / minute 255 (`…7fff03`). The watch rejected it and read back as disabled.
  - **Fix:** default to 08:00 when the watch has no valid time. `BleSettings.withAutoSync` refuses invalid times. Picking a new time while the switch is on now saves it. Test `freshWatchHasNoAutoSyncTime` added.
- [x] **Date order and Language have no effect on the F-B100W** (confirmed by the user). The app wrote `0x13` bytes 4/5 correctly, but the display never changes. Both rows were removed from Settings. `Basic.encode()` still preserves their bytes.
- **Auto time sync only sets the watch's side.** At the set time the watch tries to connect, but nothing on the phone answers yet. That's Phase 3 (background sync).
- **Address observation:** the watch kept `E5:33:8D:36:F8:03` across reconnects, but had `D5:33:BC:22:F8:03` after the user reset it. So it's stable between connections but changes on a watch reset. This feeds into Phase 2.
- [x] **Safety net:** catch failures in scan/connect (`SecurityException`, Bluetooth off, adapter missing) so they show a message and disconnect instead of crashing. Confirmed by the user (2026-11-17): Bluetooth-off and Location-off messages show, no crash.
  - `BleManager.scan()` checks first (`ScanCheck`, unit-tested in `ScanCheckTest`), and catches `SecurityException`/`IllegalStateException` around `bluetoothLeScanner`, `startScan` and `stopScan`. Failures set `ConnState.ERROR` with a plain-English status line.
  - `BleManager.connect()` catches a failing `connectGatt`. `closeGatt()` no longer throws if Bluetooth was just switched off.
  - `WatchViewModel` wraps the automatic connect (which runs outside `op()`): on failure it logs, resets and shows "Couldn't connect to the watch…".
  - **Test:** press Connect with Bluetooth off, then with Location off. The app should stay open and say what to do. Then a normal connect should still work.
- [x] **Android 10 switch check:** before scanning, check that Bluetooth and Location are actually switched on (Location only on Android ≤ 11), with a clear message if not. Confirmed together with the safety net.
- [x] **First real connection:** all reads decode sensibly (2026-11-17).
- [x] Writes tried one at a time: Sync time, settings, BLE settings, timer, profile, home city, alarms all confirmed by the user.
- [x] **Step download (commit):** the home screen's **Download** button (`fetchSteps(peek=false)`) consumes the hourly data on the watch. Confirmed by the user (2026-11-17): downloads as expected, no errors in the log.

**Phase 0 done (2026-11-17).** Done when: Connect works repeatedly on the Mi 8 with no crash, the watch never shows `Err`, and Sync time + step download work.

## Phase 1: Groundwork (no visible features)

Brief, pitfalls and test steps were in `HANDOFF-phase1.md` (removed 2026-12-16; in git history). Suggested order: 1.3 → 1.1 → 1.2 → 1.4.

**Phase 1 done (2026-11-17).** All four items confirmed on the Mi 8.

- [x] **1.1 App-scoped core.** `TrrrstApp : Application` owns one `BleManager` and one `StepStore`. A thin `WatchRepository` holds the shared sync logic.
  - Branch `feat/app-scoped-core`. `WatchRepository` is the only collector of `ble.found` (so a new ViewModel can't auto-reconnect) and owns the operation mutex + `busy` (shared with background sync later). `WatchViewModel` calls `refreshAll()` whenever it sees `ConnState` become `READY`, including a new ViewModel on an open connection. `BleManager` unchanged.
  - Confirmed on the Mi 8 (2026-11-17): connect → watch ended the session (status=19) → reconnect worked with one GATT client each time. Time sync, alarms and settings writes worked, and rotating the phone didn't reconnect or lose data. No errors or crashes in the log.
- [x] **1.2 Shared sync routine.** "connect → sync time → download steps → save → record result", used by both the UI and background sync.
  - **Decision (user, 2026-11-17):** on every fresh connection, sync the time and download steps automatically (commit, not peek).
  - Branch `feat/sync-routine`. `WatchRepository.sync(trigger)`: needs an open connection → time write → step download (commit) → `StepStore.ingest` → `SyncResult` (never throws; plain-English errors from `SyncMessages`, tested in `SyncMessagesTest`). Called after each successful `connect()`; a screen reopening on an open connection only re-reads. `StepStore.changes` lets the screen reload steps saved elsewhere. The 1.4 record is still to do.
  - Also fixed: since 1.1, a watch timeout inside `op()` was treated as cancellation and silently dropped; it's logged and shown again now.
  - **Watch finding (2026-11-17, read logging):** the watch **forgets its home and world city on every disconnect** (`1D` reads back `fefffe…`, both `1E` slots `feff000000`), and **ignores a bare time write (`09`)** while no home city is set. Writing `1D` + both `1E`, then `09` (the Save-home-city sequence) does set the time, and reads back correctly until disconnect.
  - **Fix:** every sync sends home city + summer time, then the time (`WatchRepository.writeHomeCityAndTime`, shared with Save home city). The city is remembered on the phone (prefs `watch`): the one last saved in the World tab, else the city whose `iana` matches the phone's zone (`HomeCity.choose`, tested). In auto mode the summer-time flag follows the phone. No city known → steps still download, and the user is told to pick a city. The World tab shows the remembered city when the watch reports none.
  - **Second finding (2026-11-17):** the watch hands out the two `1E` slots in turn. A third `1E` read with no write in between returns error `ff811e`. That broke the first version of the fix, because the connect refresh had already read both slots. Both successful saves had a time write between the reads, so `writeHomeCityAndTime` now starts with a (harmless) time write. If the time part still fails, the steps are downloaded anyway. The **Sync time** button uses the same sequence.
  - **Confirmed on the Mi 8 (2026-11-17, 21:34):** on connect the watch had no city; the sync sent time → London/auto → time, and the watch read back London and took the time. Steps were downloaded with no errors. Sync time (21:34:59, 21:35:07) worked the same way. The user confirmed the watch time was corrected.
  - `BleManager.read()` now also logs each watch answer (`TrrrstBLE`, `read xx -> …`). That's the log only, never the UI. Keep it for debugging.
  - Open: whether the watch switches to summer time by itself in March (it forgets the city, so probably not; the daily sync corrects it). The world city isn't remembered yet.
- [x] **1.3 No-INTERNET guard.** A build check that fails if `INTERNET` / `ACCESS_NETWORK_STATE` shows up in the merged manifest (catches libraries adding it).
  - Task `check<Variant>NoNetworkPermissions` in `app/build.gradle.kts` reads `SingleArtifact.MERGED_MANIFEST` and runs before `assemble<Variant>` and `check`, so CI's `assembleDebug` runs it too. Branch `build/no-internet-guard`.
  - Verified 2026-11-17: adding INTERNET to the manifest fails the build, and removing it passes again. Build-only, so no on-device test needed.
- [x] **1.4 Sync log.** `SyncRecord(time, trigger, ok, steps?, error?)`, last 10 kept. Used by background sync, the widget and the sync history list.
  - Branch `feat/sync-log`. `data/SyncLog.kt`: pure `SyncLog` (newest first, trim to 10, JSON round-trip, never throws on bad data; `SyncLogTest`, 6 tests) + `SyncLogStore` (SharedPreferences `watch`/`syncLog`, `records` StateFlow). `WatchRepository.sync()` records every attempt. Errors are the `SyncMessages` texts. Not shown in the UI yet.
  - Test-only dependency `org.json:json` (Android's org.json is a stub in JVM tests). Not in the app's runtime classpath.
  - Confirmed on the Mi 8 (2026-11-17, 21:49): `shared_prefs/watch.xml` holds `[{"time":1794952161090,"trigger":"MANUAL","ok":true,"steps":1058}]` after one connect.
  - **Watch observation, same session:** this time the watch still had London when it reconnected (`1D` read `…e776…`). In every earlier test where it had forgotten, the time had been **changed by hand on the watch** in between. So a manual time change probably clears the city, not the disconnect itself. Not proven. Either way, re-sending the city on every sync is harmless and stays.

## Phase 2: Remember your watch

Brief, pitfalls and test steps were in `HANDOFF-phase2.md` (removed 2026-12-16; in git history). Known: the BLE address equals the MAC the watch reports in `OP_BLE_FEATURES`. It stays the same across reconnects but changes after a watch reset.

Branch `feat/remember-watch`, merged in PR #9 (2026-11-17). 37/37 tests, no INTERNET.

**Tested on the Mi 8 (2026-11-17, 22:18–22:25, log + prefs):** first connect saved `D5:33:BC:22:F8:03` and synced. Reconnect → `SYNC` without asking. Forget → saved again by name. The user then **reset the watch**: its address became `E5:33:5A:41:F8:03`. The scan waited 5 s for the saved one, then connected → `ASK` with **no writes** before the answer → *Use this watch* → synced (London + time, 0 steps after reset), and prefs now hold the new address. One GATT client throughout, no crash. In all 4 connects the reported MAC equalled the BLE address. Connecting after the 5 s wait took ~12 s (normally ~1.5 s), likely because the wait used part of the advertising window. **Still untested: Cancel in the dialog, and Connect with Bluetooth off.**

**Decision (user, 2026-11-17):** when a *different* F-B100W connects, **ask** ("This isn't your saved watch… Use this watch / Cancel"). Nothing is written to it until the user picks Use this watch.

- [x] After the first successful connect, save the watch's address and name. Prefs `watch`: `savedAddress`, `savedName`, `savedMac` (`WatchRepository.isOurWatch`).
- [x] **Find out if the address is stable:** stable across reconnects, changes on reset, and always equal to the MAC in `OP_BLE_FEATURES` (2026-11-17). The log line stays: every connect logs `Trrrst: connected to <address>, watch reports <mac>, saved <address> -> <verdict>`. Check this in the logs over a few days.
  - Implemented: **one scan by name** that prefers the saved address. The saved watch is taken at once. Another F-B100W is only used if the saved one hasn't shown up 5 s later (`WatchMatcher.PREFER_SAVED_MS`). Not two scans in a row, because the watch only advertises briefly after C. No `getRemoteDevice` direct connect: the watch has to be advertising anyway.
  - **Before the sync** (which writes), `isOurWatch` reads `OP_BLE_FEATURES` (read only) inside `exclusive {}` and decides. Different address → `pendingWatch` → dialog. Use this watch → save, then sync if still connected (else "Saved… hold C and press Connect"). Cancel / back → disconnect with "Not connected: this isn't your saved watch…".
- [x] **No bonding** (`createBond`). `BleManager.pair()` is still unused.
- [x] Settings: show the remembered watch + **Forget this watch** (with a confirmation). Visible without a connection.
- [x] Unit-test the "is this my watch?" decision (`WatchMatcher`, `WatchMatcherTest`, 8 tests). Build-only, no device needed.

## Phase 3: Automatic background sync

Brief, pitfalls and test steps were in `HANDOFF-phase3.md` (removed 2026-12-16; in git history). Background sync must only sync the **saved** watch and never ask (no user to answer).

- [ ] `SyncService` foreground service (type `connectedDevice`) with a quiet notification channel.
- [ ] Permissions: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM`. **No INTERNET.**
- [ ] `SyncScheduler`: exact alarm 1 min before the watch's auto-sync time. Rescheduled after each run, after reboot, and when auto-sync settings change.
- [ ] Service: connect to the saved watch → shared sync routine → notification "Watch synced at 08:00 · 6,412 steps" → stop. Hard timeout.
- [x] **No captures possible, so experiment:** first a logging-only version that records what the watch does when it reconnects at its auto-sync time. Only then add time + step syncing.
  - Built on branch `feat/background-sync-experiment` (2026-11-18), approved by the user incl. **one read-only test connection** per window. 53/53 tests, no INTERNET. **Not yet tested on the Mi 8.**
  - **Casio's manual** ([Linking with a Phone](https://support.casio.com/global/en/wat/manual/3589_en/UQIDSYrbwikdka.html), read 2026-11-18): the watch auto-corrects its time **4× a day at around 00:30, 06:30, 12:30, 18:30**, connecting by itself and hanging up when done. It only states an on/off switch (the aircraft/medical procedure), no settable time, so the meaning of the `0x11` "auto-sync time" bytes is unconfirmed. Auto correction **pauses for 24 h** after a manual time change on the watch (or a home/world swap). It needs "its paired phone" with the Casio app running (we don't pair, so the watch may never call us). **D** in Timekeeping Mode triggers an immediate correction (`TIME` flashes, then `OK` or `ERR`).
  - Settings → *Background test* switch (off by default). Listens from **10 min before to 20 min after** each of the manual's four times, plus the watch's own auto-sync time if it's on (prefs `watch`: `autoSyncOn`, `autoSyncHour`, `autoSyncMinute`; learned whenever the app reads `0x11`). Overlapping windows merge (`listen/ListenSchedule`, tested). Exact alarm (`setExactAndAllowWhileIdle`) → `ListenService` (foreground, type `connectedDevice`, quiet notification, wake lock for the window only) → *filtered* scan (name `CASIO F-B100W` or the saved address; `BleManager.listen`, which never touches `found`/`state`). **Listen now for 5 minutes** button for testing with **D**.
  - Logs (`AdvertTracker`, tested): first advert per address with name/RSSI/connectable/raw advert bytes, changes, burst lengths, a heartbeat every minute, phone state (screen, doze, battery saver, Bluetooth, Location, process age, alarm lateness).
  - First time the **saved** watch is heard (and the app isn't using the watch): connect inside `exclusive {}`, log anything the watch sends by itself for 15 s, read `0x10` only, disconnect (GATT always closed). Nothing written.
  - Log file: `filesDir/listen.log` (cap 200 KB), read with `run-as dev.trrrst.watch cat files/listen.log`; also logcat tag `TrrrstListen`. User said private/public doesn't matter for the test; **a real feature must keep logs private**.
  - **Results 2026-11-18 (02:20–02:42, unpaired watch):** holding **C** with only the listener running: the listener heard the watch (name + saved address, advert `02010603030418020a00 1109 "CASIO F-B100W"`, service UUID 0x1804) and connected in ~1.2 s. The watch sends **nothing by itself** after connecting. After the test hung up without syncing, the watch advertised ~20 s more, then showed `ERR`. **D does nothing at all** (no `TIME`, no advert), with Auto time sync off or on, so the time-sync request seems to need a paired phone (manual: "can connect with a phone that is paired with it"). The `0x10` answer's last bytes differed (`…26000000`/`…1e000000` when the app read at once, `…4c000400`/`…4e000400` when the test read after 15 s idle); cause unknown, so the test now reads at once and after the wait.
  - **Step 1b, pairing test (user approved 2026-11-18):** Settings → *Pair with this watch (test)* (`listen/PairTest`): while connected to the saved watch, reads `0x22`/`0x23` (log only), `createBond()`, logs bond-state changes, reads them again. Then test D with *Listen now*. If D still does nothing, the watch probably also needs Casio's own app registration (no captures), and background sync would stay "hold C". If the watch then calls but the scan hears nothing, it may use directed advertising: try a background `connectGatt(autoConnect = true)`.
  - **18–20 Nov:** every scheduled window was missed. The alarms arrived 1–16 h late, mostly only when the user opened the app (MIUI: no Autostart, battery optimisation on). So there's no data yet on whether the watch calls at its times. D still did nothing after bonding. App info `0x22` read `22ffffffffffffffffffff00` before and after bonding.
  - **Research (2026-11-21):** [izivkov/gshock_api](https://github.com/izivkov/gshock_api) (lists the F-B100W) treats app info `22 FF×10 00` as "watch reset / no app". Its Kotlin twin says this is "needed to re-enable button D… matching the official app". It answers with `22 34 88 F4 E5 D5 AF C8 29 E0 6D 02` (`app_info_io.py`; the Kotlin version uses a different value, `22 95 00…`). Connection reason = byte 8 of the `0x10` answer: 0 reset, 1 C, 2 find phone, 3 auto, 4 D (gshock_api `button_pressed_io.py`, Gadgetbridge `CasioConstants`). Neither gshock_api, GShockTimeServer nor Gadgetbridge bonds.
  - [x] **Part 1, register the app** (branch `feat/app-info`, user-approved 2026-11-21): `Protocol.appInfoNeedsRegister` / `APP_INFO_REGISTER` / `connectReason` (tested in `ProtocolTest`). `WatchRepository.registerAppIfNeeded()` runs first in `sync()`: read `0x22`, write only on the exact unregistered value, read back, log to `listen.log`. The reason is logged on every connect. 57/57 tests.
    - **Confirmed on the watch (2026-11-21 18:27):** the first connect read `22ffff…ff00` (reason byte 0 = reset), wrote `223488f4…6d02`, and it read back the same. The next connect (18:28) gave **reason 1 = C button** (byte 8 `00`→`01`), and "already set, nothing written". **D now flashes `TIME`** (seen by the user), so the app info was the missing piece. The D connection itself isn't in the log yet (the test's one connection per window was used up while the app was connecting). Fixed: the test connection retries later, and a window that ends early (e.g. Bluetooth off, which looped every 5 s at 18:26) no longer restarts itself.
    - **D confirmed (2026-11-21 18:36):** D → the watch advertised → the test connected in 0.9 s → `0x10` = `…7f04…`, **reason 4 = D button**. The watch sent nothing and **hung up by itself after ~7 s** (status 19); `TIME` then just disappears, no `OK`/`ERR`. So **the time must be sent within a few seconds** of a watch-initiated connection (the normal sync writes it ~1 s after ready). Still connected via a bonded phone, so "pairing not needed" is unproven.
  - [x] **Part 2, reliable wake-ups** (approved; branch `feat/reliable-wakeup`, built and **confirmed on the Mi 8 2026-11-21**). 66/66 tests, no INTERNET.
    - `ListenScheduler.setAlarm`: `setAlarmClock(AlarmClockInfo(at, open MainActivity))`; on API 31+ without `canScheduleExactAlarms()` (or a `SecurityException`) it falls back to `setAndAllowWhileIdle` and logs it. Shows a small alarm icon (user accepted).
      - **Changed 2026-12-16 (`WakeAlarm`, tested):** the alarm-clock alarm is now used only on Xiaomi phones. Elsewhere it showed as the phone's next alarm in quick settings and on the lock screen, hid the user's real alarm and opened this app when tapped (Pixel 9a). Other phones get `setExactAndAllowWhileIdle`, same timing, no alarm icon. Needs an on-device check that the windows still start on time there.
    - `BootReceiver` (exported, `BOOT_COMPLETED` + `MY_PACKAGE_REPLACED`, new permission `RECEIVE_BOOT_COMPLETED`, user-approved): `schedule()` and logs "re-armed after phone restart/app update: next listening …". On MIUI it needs Autostart.
    - Settings → Background test → *Phone setup* box: battery optimisation status (`isIgnoringBatteryOptimizations`), exact-alarm status, numbered advice (`PhoneSetup`, pure, tested), buttons *Autostart* (MIUI `AutoStartManagementActivity`, falls back to app info), *App info*, *Battery optimisation* (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`; no `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`). Re-checked on resume. Autostart can't be read by the app.
    - *Test the wake-up*: `scheduleWakeTest`, own `PendingIntent` request code 1 (daily = 0), starts in 3 min, listens 5 min (`ListenSchedule.wakeTest`, tested), fast scan. Works with the test switch on or off.
    - Scan mode: `BleManager.listen(fast)`. Scheduled windows use `SCAN_MODE_BALANCED`, *Listen now* and the wake-up test `LOW_LATENCY` (intent extra `fastScan`). Logged with "listening for name …".
    - **Confirmed on the Mi 8 (2026-11-21):** after the setup box (Autostart on, No restrictions, battery optimisation off, locked in Recents), the wake-up test with the app swiped away and the screen off fired at 19:05:53, **0.7 s late** (process started 0 s before), vs 1–16 h late on 18–20 Nov. After a phone restart (≈19:15:55), `BootReceiver` logged "re-armed after phone restart: next listening 00:20 to 00:50" at 19:17:17 (MIUI delays boot broadcasts ~80 s), and `dumpsys alarm` showed the 00:20 alarm with a `showIntent` (alarm-clock). Not seen: the "re-armed after app update" line after the 18:59 install, probably because Autostart was still off then; harmless, since opening the app re-arms too.
  - [x] **Part 3:** overnight check of on-time wake-ups, watch calls with reason "automatic", and battery use. Done: see "Results 27 Nov – 13 Dec" under Phase 3 proper.
    - **Night 1 (21–22 Nov), balanced scan:** all five windows (00:20, 06:20, 07:50, 12:20, 18:20) started 0.2–1.3 s late with the screen mostly off; a restart at ~15:05 re-armed (15:06:37). **The watch was never heard** (0 adverts in every window). No manual time change on the watch for days. Battery: ~5 mAh for the 18:20 window (~0.5% of that discharge). Same evening, *Listen now* + D with the **phone locked** heard and connected in 0.9 s (reason 4), so a locked screen isn't the problem.
    - **Lead (2026-11-22):** gshock_api `time_adjustment_io.py` treats `0x11` byte 12 as a whole flag (`00` = time adjustment **on**, `80` = off) and byte 13 as "minutes after hour". Our `BleSettings` (inherited from upstream, never confirmed by a capture) reads byte 12 as hour + bit 7 = off. The watch stores `08 00` (app: "on at 08:00"), which gshock_api would read as **off**. Casio's times all end in :30, and our upstream fixture `…001e03` stores `00 1E`. Setting *Auto time sync* to **00:30** in the app writes exactly `00 1E` (an existing write, no code change).
    - **Night 2 (22–23 Nov), planned:** daily windows temporarily use the **fast** scan (`ListenScheduler.DAILY_FAST_SCAN = true`, set back afterwards), and the user sets *Auto time sync* to 00:30. If the watch calls, fix the meaning of the auto-sync setting in `Protocol`/UI (with a test); if not, both the scan and this setting are ruled out.
    - **Night 2 result (23 Nov 00:30): the 00:30 setting works.** The user saw `TIME` at ~00:30:30, then `Err` (nobody connected). logcat (`bt_stack`) shows the phone's chip **received** the watch's adverts at 00:30:30.69, but the app's scan (started at 00:20 with the screen off, fast mode) got **none**. A D press at 00:36 (phone locked, same scan) gave ~200 adverts in 7 s at the chip, 0 in the app; the watch showed `TIME` ~10 s, then `Err`. Earlier the same evening a scan **started with the screen on** heard D at once. So a long scan started while the screen is off doesn't deliver on this phone (cause not pinned down).
    - **Smart Sync (izivkov/GShockAPI, read 2026-11-23):** on Android < 12 it scans in a loop, 5 s on / 3 s off, `LOW_LATENCY` + `MATCH_MODE_AGGRESSIVE`; on 12+ CompanionDevice presence + a PendingIntent scan. On "device appeared" it connects with `autoConnect = true` (20 s timeout, 2 tries), reads app info and the button/reason (3 s each), then sets the time for an auto-time connection. Its comments: the watch calls "around 00:30, 06:30, 12:30 and 18:30" and disconnects after ~20 s. Gadgetbridge always connects from the phone with `autoConnect = false` ("connectGatt with true doesn't really work").
  - [ ] **Part 2b, two ways of waiting** (user-approved 2026-11-23, branch `feat/reliable-wakeup`, **built, waiting for the device test**). `ListenRun`: (1) scan in bursts (`ScanBursts`, 5 s on / 3 s off, ≤ 4 starts per 30 s, tested; `MATCH_MODE_AGGRESSIVE`); (2) a **standing connection request** `BleManager.connect(dev, autoConnect = true)` while the app is idle (state stays `DISCONNECTED` while it waits, so the screen and the app's Connect aren't affected; any newer `connect()` resumes it with false; `connectGeneration` + `disconnectIfStill()` so a late cleanup never closes someone else's connection). If the scan hears the watch while the request waits, it gives it 2 s, then connects from the scan. The log says which way connected. Still read-only (log only).
    - **Device test 2026-11-23 00:59 (wake-up test, window started with the screen off):** D pressed at 00:59:27 → the standing request, set at 00:59:30.15, **connected at 00:59:30.39 (0.24 s)**, reason 4 = D; the watch hung up after 6.4 s (no time sent). A second D at 01:00:02–10: the chip received ~170 adverts, **the burst scan 0** (one connection per window, so nothing connected → `Err`). So on the Mi 8 with the screen off, **only the standing request works**; the scan (bursts or not) gets nothing. Next: confirm with the watch's 06:30 auto call (reason 3), then drop the scan (or keep it only as a log) and decide "Phase 3 proper".
    - **Confirmed 2026-11-23:** the standing request caught the watch's automatic calls at **12:30:30** and **18:30:31** (reason 3 = automatic sync, connected < 1 s, the watch hung up after 7.0 / 6.4 s with no time sent). The 06:20 window missed because the phone's Bluetooth was off (the request was set anyway and sat idle). The scan heard 0 adverts in every window, even with the screen on. Battery: ~10 mAh in 19 h (0.26% of the phone's use), ~3 mAh per window.
  - [x] **Cleanup** (user-approved 2026-11-23, branch `feat/listen-cleanup`, **confirmed on the Mi 8 2026-11-25**, merged in PR #15):
    - Scan removed (`BleManager.listen`, `ScanBursts`, `AdvertTracker` + tests, `fastScan` extra, `DAILY_FAST_SCAN`). Each window only sets the standing request and ends after its one connection. No saved watch → "nothing to wait for".
    - Bluetooth off at a window: `StandingRequest.next()` (pure, tested) waits, re-checking every 10 s, and sets the request once Bluetooth is back. Phone setup box shows Bluetooth on/off.
    - *Auto time sync* is a plain switch. `0x11` byte 12 is a whole-byte flag (`00` on, `80` off, per gshock_api); on writes `00 1E`, off `80 1E` (only bytes 12/13 change; tests use the real values from the user's watch). The old `08 00` now reads as **off**. Listening windows are only the four :30 times; prefs `autoSyncHour/Minute` are removed. Settings warns when the test is on but the watch's auto time sync is off.
    - **Device test so far (23–25 Nov):** switch confirmed (`off` then `on` logged 23 Nov 22:57; the watch kept calling). Bluetooth-off waiting confirmed (23 Nov 23:01, 24 Nov 12:20, 25 Nov 06:20). Standing request caught 00:30, 06:30 (24 Nov), 00:30 and 12:30 (25 Nov); each time the watch hung up after about 7 s, sending nothing. **Bluetooth back on, then D: confirmed 25 Nov** (wake-up test 22:40, Bluetooth off → waiting; Bluetooth on → request set 22:42:43; D at 22:43:02 → connected, reason D button; watch hung up after 6.5 s).
    - **Bug found 25 Nov, fixed:** opening the app at 12:42 restarted the 12:30 window (already ended by the 12:30 call) until 12:50, so the wake-up test at 12:46 was ignored as "already listening". Fix: the end of each finished window is saved (prefs `listenDoneUntil`) and `ListenSchedule.planFrom()` (pure, tested) never plans inside it; a saved end more than a day ahead is ignored (clock set back). Installed 25 Nov 22:36; prefs show `listenDoneUntil` = 22:45:13 (test end) and the next window 00:20.
    - The watch didn't call at 18:30 on 24 or 25 Nov (request set, Bluetooth on); it did on 23 Nov. Watch this before acting on it.
    - Missing "re-armed after app update" line explained (25 Nov logcat): Android Studio ▶ Run force-stops the app right after installing (`Force stopping dev.trrrst.watch … from process`), and a force-stopped app gets no broadcasts, so `MY_PACKAGE_REPLACED` never reaches `BootReceiver`. Harmless: Studio then opens the app, which re-arms. A normal update (no force-stop) should still log it; not verified.
  - [x] **Phase 3 proper: set the time when the watch calls** (approved 2026-11-25 with **Choice 1 = B** (time + non-clearing step read) and **Choice 2 = A** (log only); branch `feat/background-time-sync`, **confirmed on the watch 2026-12-13, merged in PR #17**). 76/76 tests, no INTERNET.
    - Built: `listen/BackgroundSync` (pure, tested): sync only the saved watch (address re-checked at connect), any reason except *find phone*; formats "time written after X s (about Y s before the watch usually gives up)". `ListenRun.afterConnect`: read `0x10` (own `exclusive`), then `repo.sync(BACKGROUND)` with per-step timing (`SyncStep` APP_INFO/TIME/STEPS, logged), then waits up to 10 s for the watch to hang up (logged), then closes the GATT. `sync()`: BACKGROUND reads steps with `commit = false` and ingests them; if the watch hangs up during the step read after the time was set, the result is ok with `SyncMessages.STEPS_NOT_READ`. Sync log records it as *background*. Settings text and the service notification updated.
    - **Device test 1 (2026-11-25 23:31, wake-up test + D):** connected in < 1 s (reason 4), read `0x10` (0.2 s) and `0x22` (0.4 s, already registered), then `sync()`'s **leading bare time write** (`09ea070b19171f27030301`) at 0.44 s → **the watch hung up 0.27 s later** (status 19). The city/DST/real time were never sent. The watch showed `TIME`, then it just went away (no `OK`/`Err`, same as when nothing is sent). So on a watch-started call that bare time write ends the call. The app then waited 10 s for the next read's timeout (harmless, only delays the log).
    - **Fix (2026-11-25):** `writeHomeCityAndTime(leadingTimeWrite = false)` for BACKGROUND: read `1D`, `1E`, `1E` → write `1D`, `1E` ×2 → time. Safe: on a fresh background connection no `1E` has been read, so the third-read error can't happen. Manual connects unchanged. TIME timing is now logged right after the final time write.
    - **Device test 2 (2026-11-25 23:44, wake-up test + D): the watch showed OK.** Connected 23:44:13.42 (reason 4); read `10`, `22`, `1D`, `1E`, `1E`; wrote `1D`, `1E` ×2, then time `09ea070b19172c0f032301` (23:44:15 + 0x23/256 s) at 23:44:15.15 = **2.8 s after connect (~4 s to spare)**; the watch **hung up by itself 1.16 s later** and showed `OK`. The app then logged a failure: the read-back of `1D` after the time waited 10 s for an answer that never came. So the watch ends a call it started as soon as it has the time, which also means **steps can't be read after the time** on these calls (Choice 1 B is logged as "steps not read", nothing lost).
    - **Fix 2:** `watchStarted = true` also skips the `1D` read-back after the time.
    - **Split by call (user decision 2026-11-25):** the user doesn't need the time set 4× a day. A manual step read took ~2 s (23:36:48.4 → 50.5), well inside the ~6.5 s the watch waits without a time. So each watch-started call does **one job** (`SyncJob`, `BackgroundSync.decide(…, hour)`, tested): automatic calls at **00:30 and 12:30 set the time**, at **06:30 and 18:30 read the steps** (peek, user kept "don't clear"; the watch then shows `TIME` and gives up, as on every call 21–25 Nov). **D and C always set the time.** Time-only calls no longer try a step read (it can't fit after the time). "Both on one call, steps first" (time at ~4.3 s) was offered and not chosen.
    - **Device test 3 (2026-11-25 23:56, wake-up test now 1 min ahead): passed.** Alarm 0.6 s late (process started 0 s before); D → connected 23:56:13.9 (reason 4); time write `09ea070b1917380f03c501` sent at 15.78 (logged as "time written after 2.3 s", ~4.7 s to spare); the watch hung up 0.5 s later and showed **OK**. Log and sync log ("background", ok) now correct. Wake-up test lead changed 3 → 1 min (user request).
    - **Night 26 Nov: time calls confirmed.** 00:30 (alarm 0.1 s late, screen off, app process 24 min old): the watch called at 00:30:34 (reason 3), time written after 2.6 s, the watch hung up 0.1 s later. 12:30: called 12:30:31, time after 2.2 s, hung up at 2.4 s. Both recorded in the sync log as *background*, ok. **06:30: the watch didn't call** (request set, Bluetooth on; the chip's advert log for that time had already expired from logcat). Skipped calls so far: 18:30 on 24 and 25 Nov, 06:30 on 26 Nov; the watch was less than 1 m from the phone at 06:30 (user), so not range; cause unknown (the watch's own rule?). The user will watch the watch at 18:30 on 26 Nov. **The step call is still untested**; next chance 18:30.
    - **Results 27 Nov – 13 Dec (`listen.log`, read 2026-12-13): confirmed, including the step calls.** 67 windows, 27 Nov 00:30 to 13 Dec 12:30: **40 worked** (22 time, 18 steps), 16 had the phone's Bluetooth off, 9 the watch didn't call (request set, Bluetooth on), 1 failed, 1 the phone was off or restarting (4 Dec 12:30). With the phone and Bluetooth on: 40 of 50 (80%).
      - Time written 1.9–3.0 s after connecting. On step calls the watch hung up by itself after about 8–9 s.
      - Alarms: 52 of 68 were about 1 s late or less; the worst was 366 s (27 Nov 06:20), still before the watch's call. Re-armed after both phone restarts (26 Nov, 4 Dec).
      - Battery: about 5 mAh of 3,224 in 16 h (~0.2%).
      - **Skipped calls (cause unknown):** 30 Nov 12:30; 1 Dec 18:30; 2 Dec 00:30, 12:30; 4 Dec 06:30, 18:30; 6 Dec 12:30, 18:30; 9 Dec 18:30. They still happen when the watch gets its time. The 18:30 check on 26 Nov says nothing: Bluetooth was off.
      - **The one failure (28 Nov 00:30, reason 3):** `0x10` was read, then the `0x22` read timed out (10 s) and setting the time failed too, with the link still open 28 s after connecting. The next call that got through (12:30) set the time.
      - **Message fixed (2026-12-13):** that failure was logged as "Steps downloaded, but…" although a time-only call never reads steps. `SyncMessages.timeNotSet(job)` (tested) now mentions steps only when they're part of the job. Needs a new install; it only shows on a failure, so it can't easily be checked on the watch.
    - When the standing request connects to the saved watch (any reason: 3 automatic, 4 D, 1 C), read `0x10` for the log, then run `WatchRepository.sync(SyncTrigger.BACKGROUND)`: app-info check, home city + summer time + time (`writeHomeCityAndTime`). **No new kinds of writes**: the same ones every C connect has done since Phase 1. Never asks; no home city → nothing written, logged.
    - Deadline: the watch hangs up ~7 s after connecting. Estimated time written ~2–3 s after connect; log ms per step to see the real margin.
    - Keep `testOwnsConnection` set while it runs, so the screen's `refreshAll()` can't add `1E` reads (third-read error). One connection per window, as now. Result goes into the sync log as *background*.
    - **Choice 1, steps in the background:** A time only; **B time + non-clearing download (`commit = false`), timed, recommended**; C time + the normal clearing download (risk: the watch hangs up between clearing and our save, losing that data).
    - **Choice 2, telling the user:** **A log only for now, recommended** (notification comes with "make it the real feature"); B a quiet notification per call ("Watch time set at 06:30" / failure with a next step).
    - Unit tests for the new decision logic (which connections sync, what's logged).
    - Device test: D with the phone locked (wake-up test) → the watch shows `TIME` then **OK**, log shows "time written after X s"; overnight 00:30/06:30/12:30 calls set the time; compare the watch's seconds with the phone.
    - Later, separate branches: (1) clearing step download in the background if B shows it fits; (2) the real feature: Settings text, private log, notification, test UI tidied away; (3) pairing test without the bond (remove `PairTest` if the watch still calls); (4) watch whether the 18:30 skips continue once the watch actually gets its time.
  - [x] **The real feature: "Automatic sync" setting** (user-approved 2026-12-13, branch `feat/background-sync-setting`, **confirmed on the watch, merged 2026-12-15 in PR #18**). 91/91 tests, no INTERNET. Nothing new is sent to the watch, no new permissions.
    - Settings: *Background test* is now **Automatic sync** (same pref `listenTest`, so it stays on for the user; off by default). Shows the last automatic sync, the next one, and warnings (Bluetooth off, live; no saved watch; the watch's Auto time sync off). *Phone setup* folds away once an automatic sync has worked, unless battery optimisation is on. *Test the wake-up*, *Listen now* and *Pair* are under a closed **Troubleshooting** card. The detailed `listen.log` stays, for the skipped calls.
    - **Notification only when it needs attention** (user choice): after a planned window without a sync, if nothing has synced for 24 h. Once per gap, with the likely reason (`MissReason`: the most common miss since the last sync) and a next step. Any sync that works clears it. `listen/SyncAlert` (pure, tested) decides, `listen/SyncAlerts` shows it. Limit: if the phone never wakes the app, there's no notification, but Settings shows the same text.
    - `SyncRecord.job` / `SyncResult.job` added, so the screen says only what a sync did (a steps-only sync used to say "time synced").
    - Checked on an emulator (2026-12-13, simulated data): the notification and its reason, the live Bluetooth warning, the layout. **Still to check on the Mi 8:** the switch is still on after the update, the next automatic sync shows in Settings, and the notification after a day without syncs (e.g. Bluetooth off for a day).
  - New permissions: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` (14+), `POST_NOTIFICATIONS` (13+), `WAKE_LOCK`, and from Part 2 `RECEIVE_BOOT_COMPLETED` (re-arm after restart/update). No background-location permission yet: add only if the log shows the locked-screen scan finds nothing.
- [x] Settings toggle (**off by default**) + one-time MIUI guide. (Built: see "The real feature" above.)
- [x] Check on the Mi 8: app swiped away, phone restarted, battery use overnight. (Swiped away 21 Nov; restarts and battery 26 Nov – 13 Dec.)

## Phase 4: Keep step history safe

**Built 2026-12-13 on `feat/step-csv`; confirmed on the Mi 8, merged 2026-12-15 in PR #19.** 108/108 tests, no INTERNET, no new permissions, nothing sent to the watch.

- [x] **CSV export/import** via the system file picker (no storage permission). Columns `date,steps,distance_m`. Settings → *Step history*.
- [x] Pure `StepCsv` with tests: round-trip, bad rows skipped and counted, spreadsheet quirks (line endings, BOM, quotes, `;`/tab). Only `yyyy-MM-dd` dates: a spreadsheet's 13/12/2026 could be read two ways, so it's skipped and counted.
- [x] Import merges by date, **keeping the higher step count**. Summary: "Imported 120 days: 100 new, 8 updated, 12 already up to date. Skipped 2 rows that couldn't be read."
- [x] "Last export: 3 weeks ago" in Settings, with "Time for a new one" after 30 days. No notification.
- [x] **Storage fixes** (user-approved): `steps.json` is replaced in one step (`SafeFile`: temporary file, then move), so a killed app can't leave half a file; an unreadable file is kept as `steps-damaged-<ms>.json` and Settings says so, instead of the next sync writing over it; a sync can no longer lower a saved day (e.g. the watch reports 0 after a reset).
- Checked on an emulator: export through the file picker, then import into a wiped app with a damaged history file. **Still to check on the Mi 8:** the existing history is complete after the update, one export, and the file opens.

**Bug fixed 2026-12-13 (same branch): step reads would have failed from 1 January 2027.** `Protocol.decodeStepRecord` required the first byte to be `0x26`, but that byte is the year (BCD). It now accepts any real date from 2026 on (tested with the captured record dated 2027, 2030 and 2079) and still refuses damaged data. Reading only, nothing sent to the watch changed. Not changed: a sync from the app still tells the watch the steps were received (`commit`) before decoding, so a record the app can't decode could be lost.

## Phase 5: Clearer feedback

**Built 2026-12-13 on `feat/clear-messages`; confirmed on the Mi 8, merged 2026-12-15 in PR #20.** 115/115 tests, no INTERNET, no new permissions, nothing new sent to the watch.

- [x] Failures of a watch action: `WatchErrors` (pure, tested) turns the action (`WatchAction`) and cause (Bluetooth off, connection lost, no answer, refused, unknown) into what happened + what to do next. Search and connection texts are in `ScanCheck`. The technical text only goes to logcat. Saves say "may not have been saved", because the answer can get lost after the watch has saved.
- [x] Tests: every message is plain English with a next step, no hex, no exception text.
- [x] "Last synced: today 12:30" on the home screen; folded *Sync history* (last 10) in Settings (`SyncHistory`, pure, tested). The *Sync time* and *Download* buttons are now recorded too. The log keeps 30 (was 10), so syncs from the app don't push out the last automatic one.
- [x] Results also show at the bottom of the other tabs (snackbar). Before, they only showed on the Watch tab, so a failed save on the Alarms tab went unseen.
- [x] Fixed on the way: the status still said "connected" after pressing Disconnect; if switching on the watch's notifications failed while connecting, the app stayed in "connecting" with Connect disabled and the GATT client open (now closed, with an error); on a disconnect the state changes before the running action fails, so the error says "connection lost".
- Checked on an emulator: home screen, history list, searching, and a forced error on the Alarms tab. **Still to check on the Mi 8:** connect, save an alarm ("Alarms saved."), Disconnect, and a real failure (walk out of range, then save).

## Phase 6: Better step stats

**Built 2026-12-13 on `feat/step-stats`; confirmed on the Mi 8, merged 2026-12-15 in PR #21.** 129/129 tests, no new permissions, nothing new sent to the watch.

- [x] Pure `StepStats`: weekly/monthly totals, averages, current & best streak, best day, best week (Mon–Sun weeks). Past days are compared with the current goal, since older goals aren't recorded (user-approved).
- [x] The newest day in the history is unfinished, even if it was yesterday: just after midnight it still has the count from its last sync. It counts towards totals and bests and can extend a streak, but can't break one, and is left out of averages. If it isn't today, the card says when the steps were last read.
- [x] Tests: gaps break streaks, an unfinished day doesn't, month and year boundaries, no goal, no data, texts.
- [x] UI: goal ring around the steps on the Watch tab + *Step stats* card. The goal is cached in prefs `watch`/`stepGoal` (`WatchRepository.rememberStepGoal`, saved watch only) when the app loads or saves the profile, for offline and widget use. Background syncs don't read it, so a goal changed on the watch shows after the next connect from the app.
- Checked on an emulator with made-up data, with and without a goal. **Still to check on the Mi 8:** connect once, the ring shows the watch's goal and still does after Disconnect; change the goal in Settings and the ring and streak follow; the totals match the history list.

**Fix built 2026-12-13 on `fix/save-before-confirm`; confirmed on the Mi 8, merged 2026-12-15 in PR #22:** a sync from the app told the watch "received" (`commit`) before the steps were decoded and saved, so unreadable data or a failed save could lose them. `BleManager.receive` now takes the saving code and answers afterwards (`SaveThenAnswer`, pure, tested): saved → "received"; failed → "cancel", so the watch keeps them. Same messages, only later. Automatic syncs always cancel, as before. 134/134 tests. **Still to check on the Mi 8:** one sync by connecting, one *Download*, one automatic step sync.

**Bug fixed 2026-12-13 (same branch): an export could be an empty file, with no message.** Turning the phone while the file picker was open recreated the screen on the Watch tab, so the picked file never reached the app. The export and import launchers are now in `AppScaffold` (always on screen), and the open tab is remembered. Reproduced on an emulator before the fix (0 bytes); export and import now work with and without turning. **Still to check on the Mi 8:** Export, turn the phone, Save, "Exported … days."

## Phase 7: Home-screen widget

**Built 2026-12-13 on `feat/widget`, changed to finished days on 2026-12-15 after the first look; seen on the Mi 8, merged 2026-12-16 in PR #24.** 172/172 tests, no new permissions or dependencies. Not seen yet: the widget after a phone restart.

**Approved change: Android's built-in widgets (`AppWidgetProvider` + `RemoteViews`) instead of Jetpack Glance.** Checked 2026-12-13 in the published libraries: Glance 1.1.1 and 1.2.0 both need WorkManager 2.7.1, whose manifest asks for `ACCESS_NETWORK_STATE`, which our hard rule forbids and our build check rejects. It could be stripped, but Glance also brings WorkManager's database (Room), DataStore and about a dozen background services and receivers. This widget is one picture and a few lines of text, so the built-in way needs no new dependency and no new permission.

What it shows (2 x 2 cells, can be resized):
- [x] First version (today's count, "of 10,000", the day and when the steps were read) seen on the Mi 8 on 2026-12-15. **Changed the same day (user):** today's count isn't useful when it's only read at about 06:30 and 18:30. Now only **finished days**: a read on one day brings in the final totals of the days before it, so these stay right until the next read without any alarm.
- [x] **7-day average** inside the ring in the app's accent colour, "daily average" under it (added after the first look: "a day" didn't say it was an average): steps a day over the last 7 finished days that have steps saved (missing days are left out, not counted as 0). The ring is that average against the goal. The ring is a picture, the texts are real text (readable by TalkBack). No goal known: no ring.
- [x] **Which days**: "8–14 Dec", or "28 Nov–4 Dec" over two months (user's choice after "7 days to Mon 14 Dec" was confusing). Always the 7 days, even when some have no steps saved. Dates, never "today" or "yesterday": nothing redraws the widget at midnight.
- [x] **Goal streak** of finished days: "3 day streak". A missing day breaks it. Without a streak or a goal: the last finished day's count, "Mon 14 Dec: 152".
- [x] Only today so far: "–" and "Needs one full day". Lines are one line of at most 20 letters (dates in `Locale.US`, since `Locale.UK` writes "Sept").
- [x] Nothing saved yet: "Open the app and connect your watch".
- [x] Tap opens the app. No sync button: the phone can't call the watch, the user has to hold C first.

When it refreshes:
- [x] After every saved step read, a step import, and a new goal or accent colour. After a phone restart or app update Android asks for it by itself.
- [x] No timer (`updatePeriodMillis = 0`), so no extra battery use.

How:
- [x] `widget/WidgetContent` (pure, tested): step history, last read time and goal in, texts and ring progress out. Reuses `StepStatsText`.
- [x] `widget/StepWidget` (the `AppWidgetProvider`), which only reads `StepStore` and the remembered goal. It never touches Bluetooth.
- [x] One app-scoped place that follows `steps.changes` and `stepGoal`, so background syncs refresh it with the screen closed.
- [x] Tests: no data, only today so far, today and older days left out, missing days, streaks (and a missing day breaking one), no streak, no goal, over the goal, month and year boundaries, imported history (no read time), September, line length, never "today".
- [x] Merged manifest: no new permissions. Emulator: add, resize, made-up data, restart.
- Checked on an emulator with made-up data: empty, normal, over the goal, another accent colour, large font, wider, after an app update and a restart, tap opens the app. **Not seen:** a refresh after a real sync, which needs the watch.
- The sizes come from `WidgetSize` (pure, tested): the ring fits the space the launcher reports, the count always fits inside the ring.

Device test: add it on the Mi 8 (MIUI launcher), check the number against the app; sync from the app and see it change; leave the app closed and check it after the 06:30 and 18:30 reads and the next morning; restart the phone.

Risk: MIUI may hold back widget updates. They're sent while the app is already awake for a sync, so this should be fine, but only the phone can show it.

## Phase 8: Automatic time zone

**Built 2026-12-13 on `feat/auto-time-zone` (154/154 tests, no new permissions); confirmed on the watch on 2026-12-15 (Paris and Azores, see HANDOFF test C), merged 2026-12-15 in PR #23.** Not seen yet: a real summer-time change (next: 28 March 2027).

What the code already does: every sync writes the phone's local time, so the watch's *time* is right after the next sync anywhere. The *home city* stays the saved one, so world time (an offset from home) is wrong after travelling.

Part 1, automatic sync survives a clock change (always on, also matters without travelling):
- [x] **Problem found 2026-12-13 (from the code, not seen on the watch yet):** the watch calls at 00:30/06:30/12:30/18:30 on *its own* clock, but the phone plans its 30-minute windows on the *phone's* clock. After a time-zone change the two differ and the phone waits at the wrong times (unless they differ by a multiple of 6 hours), so automatic sync stops until the user syncs from the app. The same probably happens when summer time starts on 28 March 2027, if the watch doesn't change by itself (open question in 1.2).
- [x] Remember the UTC offset the phone had when it last set the watch's time. Plan windows for both clocks. Both, because the watch may have switched to summer time by itself.
  - Prefs `watch`/`watchUtcOffset` (minutes), saved by `WatchRepository.writeTime()` right after the time write; forgotten when another watch is saved. Not known until the first time sync after the update; until then only the phone's clock is planned, as before.
  - Both clocks are **always** planned, not only while they differ (change from the plan): when summer time ends, the window planned at 00:50 that night has to cover the morning after, and at 00:50 the clocks still agree. While they agree it's the same four windows.
  - When the watch's clock changes, the alarm is set again at once and the last "done" window no longer blocks. Clocks whose difference is within 30 minutes of a multiple of 6 hours (e.g. London/India) give one merged window; if the watch gets the new time in it, the run continues for the second call (`ListenSchedule.doneUntil`).
  - Changing a setting like 24-hour display also writes the time. It's only remembered if the watch reports a home city, because without one it ignores the time (1.2).
- [x] While they differ, every automatic call sets the time (normally 06:30/18:30 read steps). Once the time is set, it's back to normal. Settings says so while they differ.

Part 2, the home city follows the phone:
- [x] Settings toggle, **off by default**. Nothing changes while it's off. *Automatic time zone* in Settings, prefs `homeFollowsPhone`.
- [x] When on, each sync sends the city for the phone's time zone, with summer time on auto, through the existing home-city write. No new message types.
- [x] No time-zone receiver: the zone is read at every sync, which also works if MIUI holds back broadcasts.
- [x] No hand-made map either: the home-city table has an `iana` zone per city and covers all 599 zone IDs checked (JDK 17 list, 2026-12-13). Unknown zone → keep the saved city.
- [x] The saved city is kept and used again back home, also when it's another city with the same time zone and summer-time rule.
- [x] The World tab says which city is sent while the toggle is on. It then shows the user's own saved city, not the watch's travel one, so pressing *Save home city* abroad doesn't replace it; the watch still gets the city for the phone's zone.
- [x] Tests: travel and return, same-zone cities, unknown zone, toggle off, summer time start/end, both-clocks windows, which job a call does.
- Known limit: 15 zones have a different base offset in the watch's table than in the JDK list (e.g. Casablanca, Vancouver, Edmonton). Home time is still right (it's the phone's), but world time could be an hour off there.
- The city only goes along with the time, so after moving between zones with the same clock (e.g. London to Accra in winter) it can take until the next 00:30/12:30 call.
- Checked on an emulator with made-up data: switch, city line and planned windows follow a changed zone. The World tab needs a connection, so it wasn't seen.

Device test (no travel needed, steps in HANDOFF): switch the phone to another time zone by hand, sync, check the watch's home city, time and world time; then leave it on another zone and check that the next automatic call still gets through; switch back.

---

## Per-feature checklist

1. One feature per branch.
2. `./gradlew testDebugUnitTest assembleDebug` is green.
3. Merged manifest still has no INTERNET.
4. Install on the Mi 8 and test on the **real watch**. Tick the "Done when" boxes in the improvements doc.
5. Bump `versionCode`/`versionName` and add a fastlane changelog when making a release build.

## Open questions

1. ~~**Crash cause**~~: confirmed (missing `BLUETOOTH`/`BLUETOOTH_ADMIN`). See Phase 0 crash record.
2. ~~**Does the protocol work on this watch at all?**~~ Yes: reads and writes confirmed (2026-11-17). Step download confirmed too.
3. ~~**Address stability**~~: stable across reconnects, changes after a watch reset, and always equal to the reported MAC. Phase 2 handles the change (asks the user).
4. **Auto-sync reconnect sequence:** no captures possible. Phase 3 measures it.
