package cn.shibaba.diary

import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in only, on a disposable Android emulator. This invokes the actual handler
 * with simulated bytes in the live application. Instrumentation holds the process
 * alive. This cannot test Bluetooth, Mi Fitness delivery or process resurrection.
 */
class WearableEmulatorScenario {
    private val runner get() = InstrumentationRegistry.getInstrumentation()

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(runner.uiAutomation.executeShellCommand(command)).use {
            it.readBytes()
        }
    }

    private suspend fun await(condition: () -> Boolean) {
        withTimeout(15_000) { while (!condition()) delay(150) }
    }

    @Test fun deliverSimulatedMessages() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("ritualTemporaryAvd")
        assumeTrue("Only via verify-wearable-emulator.sh", phase == "record" || phase == "replay")
        val app = runner.targetContext.applicationContext as DiaryApp
        check(app.packageName == "cn.shibaba.diary.debug" &&
            app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")
        val keyguard = app.getSystemService(KeyguardManager::class.java)
        val power = app.getSystemService(PowerManager::class.java)
        check(!keyguard.isKeyguardSecure)
        val stamp = requireNotNull(args.getString("ritualEventMillis")).toLong()
        check(System.currentTimeMillis() - stamp in 0L..3_600_000L)
        val store = app.store
        val handler = WearableMessageHandler(store)
        val kinds = listOf(Kind.URINE, Kind.STOOL, Kind.SHOWER)
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(stamp)).totalSeconds
        fun uid(kind: Kind) = "band_${stamp}_avd${kind.ordinal}"
        suspend fun send(kind: Kind) {
            val bytes = JSONObject().put("version", 1).put("type", "CREATE_RECORD").put("eventId", uid(kind))
                .put("timestamp", stamp).put("offsetSeconds", offset).put("kind", kind.name)
                .put("source", "MI_BAND_9_PRO").toString().toByteArray()
            val reply = checkNotNull(handler.receive(bytes))
            val ack = JSONObject(reply.bytes.decodeToString())
            assertEquals("RECORD_ACK", ack.getString("type"))
            assertEquals(uid(kind), ack.getString("eventId"))
            assertTrue(ack.getBoolean("success"))
            assertEquals(phase == "record", reply.receipt.inserted)
            val row = store.snapshot().entries.single { it.uid == uid(kind) }
            assertEquals(kind, row.kind)
            assertEquals(stamp, row.millis)
            assertEquals(offset, row.offsetSeconds)
        }

        if (phase == "record") {
            val before = store.snapshot()
            check(before.entries.isEmpty() && before.zero.isEmpty()) { "An empty debug database is required" }
            val activity = runner.startActivitySync(
                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as MainActivity
            fun state(): Lifecycle.State {
                lateinit var value: Lifecycle.State
                runner.runOnMainSync { value = activity.lifecycle.currentState }
                return value
            }
            await { state() == Lifecycle.State.RESUMED && power.isInteractive && !keyguard.isKeyguardLocked }
            send(Kind.URINE)
            shell("input keyevent KEYCODE_HOME")
            await { !state().isAtLeast(Lifecycle.State.STARTED) && power.isInteractive }
            send(Kind.STOOL)
            try {
                shell("input keyevent KEYCODE_SLEEP")
                await { !power.isInteractive && keyguard.isKeyguardLocked }
                send(Kind.SHOWER)
                assertTrue(keyguard.isKeyguardLocked)
                assertFalse(power.isInteractive)
            } finally {
                shell("input keyevent KEYCODE_WAKEUP")
                shell("wm dismiss-keyguard")
            }
        } else {
            kinds.forEach { send(it) }
        }
        assertEquals(kinds.map(::uid).sorted(), store.snapshot().entries.map { it.uid }.sorted())
    }
}
