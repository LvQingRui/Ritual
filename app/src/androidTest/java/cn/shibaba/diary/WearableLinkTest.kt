package cn.shibaba.diary

import android.content.Context
import android.os.Bundle
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** The transport below is deliberately confined to androidTest. Real Room, parser and manager. */
class WearableLinkTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val stamp = System.currentTimeMillis()
    private val record = """{"version":1,"type":"CREATE_RECORD","eventId":"band_${stamp}_a8f2","kind":"URINE","timestamp":$stamp,"offsetSeconds":28800,"source":"MI_BAND_9_PRO"}"""

    private class Link : BandLink {
        val sent = mutableListOf<JSONObject>()
        var service: ((Boolean) -> Unit)? = null
        var change: ((String, Boolean) -> Unit)? = null
        var incoming: ((String, ByteArray) -> Unit)? = null
        var authorized = false
        var prompted = 0
        var registrations = 0
        var discoveries = 0
        var discoveryFailures = 0
        var subscriptionFailures = 0
        var subscriptions = 0
        var serviceMissing = false
        var installGate: CompletableDeferred<Unit>? = null
        var subscribeGate: CompletableDeferred<Unit>? = null
        var listenGate: CompletableDeferred<Unit>? = null
        var online = true

        override fun watchService(change: ((Boolean) -> Unit)?) {
            if (serviceMissing && change != null) throw MissingWearableService()
            service = change
        }
        override suspend fun discover(): List<BandNode> {
            discoveries++
            if (discoveryFailures > 0) {
                discoveryFailures--
                throw java.io.IOException()
            }
            return if (online) listOf(BandNode("local","Test")) else emptyList()
        }
        override suspend fun authorize(id: String, prompt: Boolean): Boolean {
            if (prompt) prompted++
            return authorized
        }
        override suspend fun installed(id: String): Boolean {
            installGate?.await()
            return true
        }
        override suspend fun subscribe(id: String, change: (String, Boolean) -> Unit) {
            subscriptions++
            subscribeGate?.await()
            if (subscriptionFailures > 0) {
                subscriptionFailures--
                throw java.io.IOException()
            }
            this.change = change
        }
        override suspend fun listen(id: String, receive: (String, ByteArray) -> Unit) {
            check(incoming == null)
            registrations++
            incoming = receive
            listenGate?.await()
        }
        override suspend fun unsubscribe(id: String) { change = null }
        override suspend fun removeListener(id: String) { incoming = null }
        override suspend fun send(id: String, bytes: ByteArray) { sent.add(JSONObject(bytes.decodeToString())) }
        fun message(text: String, id: String = "local") = incoming!!(id,text.toByteArray())
    }

    private suspend fun waitUntil(test: () -> Boolean) = withTimeout(5000) { while (!test()) delay(5) }

    private suspend fun simulate(block: suspend (Link,WearableManager) -> Unit) {
        val name = UUID.randomUUID().toString()
        val db = openDiary(context,name)
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val link = Link().apply { authorized = true }
        val manager = WearableManager(context.getSharedPreferences(name,Context.MODE_PRIVATE),link,
            WearableMessageHandler(DiaryStore(context,db) {}),scope,listOf(40L,80L))
        try {
            withContext(Dispatchers.Main) { block(link,manager) }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            db.close()
            context.deleteDatabase(name)
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun coldStartRecoversFromEmptyDiscoveryThenTransientFailureWithoutPrompt() = runBlocking {
        simulate { link, manager ->
            link.online = false
            manager.enable(true)
            waitUntil { manager.state.value.retrying }
            assertFalse(manager.state.value.needsUserAction)
            link.online = true
            link.discoveryFailures = 1
            link.subscriptionFailures = 1
            waitUntil { link.change != null && link.sent.isNotEmpty() }
            assertTrue(manager.state.value.listening)
            assertFalse(manager.state.value.retrying)
            assertEquals(3,link.discoveries)
            assertEquals(2,link.subscriptions)
            assertEquals(0,link.prompted)
            assertEquals(1,link.registrations)
            assertEquals("SYNC_REQUEST",link.sent.single().getString("type"))
        }
    }

    @Test fun retriesStopAndManualSyncCanReconnectAnOfflinePhone() = runBlocking {
        simulate { link, manager ->
            link.online = false
            manager.enable(true)
            waitUntil { link.discoveries >= 3 && !manager.state.value.checking }
            delay(160)
            assertFalse(manager.state.value.retrying)
            assertEquals(3,link.discoveries)
            link.online = true
            manager.sync()
            waitUntil { link.sent.isNotEmpty() }
            assertEquals("SYNC_REQUEST",link.sent.single().getString("type"))
            link.online = false
            link.change!!("local",false)
            waitUntil { manager.state.value.retrying }
            manager.enable(false)
            val calls = link.discoveries
            delay(160)
            assertEquals(calls,link.discoveries)
            assertNull(link.incoming)
        }
    }

    @Test fun missingServiceAndDeniedAccessAreNotPolled() = runBlocking {
        simulate { link, manager ->
            link.serviceMissing = true
            manager.enable(true)
            waitUntil { !manager.state.value.checking }
            assertFalse(manager.state.value.retrying)
            assertTrue(manager.state.value.detail.contains("未找到"))
            assertTrue(manager.state.value.needsUserAction)
            link.serviceMissing = false
            link.authorized = false
            manager.checkConnection(prompt = true)
            waitUntil { !manager.state.value.checking }
            delay(160)
            assertEquals("待授权",manager.state.value.status)
            assertTrue(manager.state.value.needsUserAction)
            assertFalse(manager.state.value.retrying)
            assertEquals(1,link.discoveries)
            assertEquals(1,link.prompted)
            assertNull(link.incoming)
            link.authorized = true
            manager.checkConnection(prompt = true)
            waitUntil { manager.state.value.listening }
            assertFalse(manager.state.value.needsUserAction)
        }
    }

    @Test fun slowOptionalQueriesDoNotBlockFirstSyncOrDatabaseAck() = runBlocking {
        simulate { link, manager ->
            link.installGate = CompletableDeferred()
            link.subscribeGate = CompletableDeferred()
            manager.enable(true)
            waitUntil { link.sent.isNotEmpty() && !manager.state.value.checking }
            assertEquals("SYNC_REQUEST",link.sent.single().getString("type"))
            assertNull(manager.state.value.installed)
            link.message(record)
            waitUntil { link.sent.last().getString("type") == "RECORD_ACK" }
            assertTrue(link.sent.last().getBoolean("success"))
            assertNull(link.change)
            link.installGate!!.complete(Unit)
            link.subscribeGate!!.complete(Unit)
            waitUntil { manager.state.value.installed == true && link.change != null }
        }
    }

    @Test fun cancelledListenerRegistrationIsRebuiltAndStaleCallbacksIgnored() = runBlocking {
        simulate { link, manager ->
            link.listenGate = CompletableDeferred()
            manager.enable(true)
            waitUntil { link.incoming != null }
            val obsolete = link.incoming!!
            link.service!!(false)
            waitUntil { manager.state.value.retrying }
            link.listenGate = null
            link.service!!(true)
            waitUntil { manager.state.value.listening && link.sent.isNotEmpty() && link.change != null }
            assertEquals(2,link.registrations)
            val previous = link.change!!
            link.service!!(false)
            link.service!!(true)
            waitUntil { link.registrations == 3 && link.sent.size == 2 }
            previous("local",false)
            obsolete("local",record.toByteArray())
            delay(100)
            assertTrue(manager.state.value.listening)
            assertEquals(2,link.sent.size)
            link.message(record)
            waitUntil { link.sent.last().getString("type") == "RECORD_ACK" }
            assertTrue(link.sent.last().getBoolean("success"))
        }
    }

    @Test fun messageAfterRecoveryWindowTriggersReauthorizationBeforeResend() = runBlocking {
        simulate { link, manager ->
            manager.enable(true)
            waitUntil { link.sent.isNotEmpty() && link.change != null }
            link.online = false
            link.change!!("local",false)
            waitUntil { link.discoveries == 3 && !manager.state.value.checking }
            assertFalse(manager.state.value.retrying)
            link.online = true
            link.message(record)
            waitUntil { link.sent.size == 2 }
            assertEquals("SYNC_REQUEST",link.sent.last().getString("type"))
            assertEquals(1,link.prompted)
            assertEquals(1,link.registrations)
            link.message(record)
            waitUntil { link.sent.last().getString("type") == "RECORD_ACK" }
            assertTrue(link.sent.last().getBoolean("success"))
        }
    }

    // Optional payload comes only from the instrumentation runner on a test APK.
    @Test fun roundTrip() = runBlocking {
        val supplied = InstrumentationRegistry.getArguments().getString("bandMessage")
        val bytes = supplied?.let { Base64.decode(it, Base64.NO_WRAP) } ?: record.toByteArray()
        val source = JSONObject(bytes.decodeToString())
        val name = UUID.randomUUID().toString()
        val db = openDiary(context,name)
        val handler = WearableMessageHandler(DiaryStore(context,db) {})
        try {
            val first = handler.receive(bytes)!!
            assertTrue(first.receipt.inserted)
            repeat(9) { assertFalse(handler.receive(bytes)!!.receipt.inserted) }
            val row = db.entries().all().single()
            assertEquals(source.getString("eventId"),row.uid)
            assertEquals(source.getLong("timestamp"),row.millis)
            assertEquals(source.getString("kind"),row.kind.name)
            assertEquals(source.getInt("offsetSeconds"),row.offsetSeconds)
            if (supplied != null) InstrumentationRegistry.getInstrumentation().sendStatus(2,Bundle().apply {
                putString("bandAck",Base64.encodeToString(first.bytes,Base64.NO_WRAP))
            })
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun strictlyDecodesUtf8ProtocolAndNeverConfirmsInvalidWrites() = runBlocking {
        val name = UUID.randomUUID().toString()
        val db = openDiary(context,name)
        val handler = WearableMessageHandler(DiaryStore(context,db) {})
        try {
            val invalid = listOf(record + "{}", record.replace("28800","28800.5"),
                record.replace("28800","\"28800\""),record.replace("28800","true"),
                record.replace("\"kind\"", "\"kind\":\"STOOL\",\"kind\""),
                record.replace("MI_BAND_9_PRO","UNKNOWN"), record.replace("URINE","BOTH"),
                record.replace("CREATE_RECORD","RECORD_ACK"),record.replace("28800","[28800]"))
            invalid.forEach { assertNotEquals(true,handler.receive(it.toByteArray())?.receipt?.success) }
            assertNull(handler.receive(ByteArray(1025)))
            assertNull(handler.receive(byteArrayOf(0xc3.toByte(),0x28)))
            assertTrue(db.entries().all().isEmpty())
            db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_ledger BEFORE INSERT ON wearable_ledger BEGIN SELECT RAISE(ABORT,'test rollback'); END")
            val failed = handler.receive(record.toByteArray())!!
            assertEquals("STORAGE",failed.receipt.error)
            assertFalse(JSONObject(failed.bytes.decodeToString()).getBoolean("success"))
            assertTrue(db.entries().all().isEmpty())
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_ledger")
            repeat(10) { assertTrue(handler.receive(record.toByteArray())!!.receipt.success) }
            assertEquals(1,db.entries().all().size)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun authorizationPingNodeFilterReconnectAckAndDisable() = runBlocking {
        val name = UUID.randomUUID().toString()
        val prefs = context.getSharedPreferences(name,Context.MODE_PRIVATE)
        val db = openDiary(context,name)
        val store = DiaryStore(context,db) {}
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val link = Link()
        val manager = WearableManager(prefs,link,WearableMessageHandler(store),scope)
        try {
            withContext(Dispatchers.Main) {
                suspend fun await(test: () -> Boolean) = withTimeout(5000) { while (!test()) delay(10) }
                manager.checkConnection()
                assertNull(link.service)
                manager.enable(true)
                await { !manager.state.value.checking }
                assertFalse(manager.state.value.listening)
                assertEquals(1,link.prompted)
                link.authorized = true
                manager.checkConnection()
                await { link.sent.isNotEmpty() }
                assertEquals("SYNC_REQUEST",link.sent.last().getString("type"))
                assertTrue(manager.state.value.listening)
                manager.ping()
                await { link.sent.last().getString("type") == "PING" }
                val nonce = link.sent.last().getString("nonce")
                link.message("""{"version":1,"type":"PONG","nonce":"other"}""")
                yield()
                assertTrue(manager.state.value.testing)
                link.message("""{"version":1,"type":"PONG","nonce":"$nonce"}""")
                await { !manager.state.value.testing }
                assertTrue(manager.state.value.detail.contains("已回复"))
                link.message(record,"another device")
                yield()
                assertTrue(store.snapshot().entries.isEmpty())
                link.message(record)
                await { link.sent.last().getString("type") == "RECORD_ACK" }
                val reply = link.sent.last()
                assertTrue(reply.getBoolean("success"))
                assertEquals(1,reply.getInt("todayCount"))
                assertEquals(reply.getString("eventId"),store.snapshot().entries.single().uid)
                link.online = false
                link.change!!("local",false)
                await { !manager.state.value.listening }
                link.online = true
                link.change!!("local",true)
                await { manager.state.value.listening }
                assertEquals(1,link.registrations)
                link.service!!(false)
                await { !manager.state.value.listening }
                link.service!!(true)
                await { manager.state.value.listening }
                assertEquals(2,link.registrations)
                assertEquals(1,link.prompted)
                val late = link.incoming!!
                manager.enable(false)
                await { link.incoming == null && link.change == null }
                late("local",record.replace("a8f2","ffff").toByteArray())
                yield()
                assertEquals(1,store.snapshot().entries.size)
                assertFalse(prefs.getBoolean("enabled",true))
                assertNull(link.service)
            }
        } finally {
            scope.cancel()
            db.close()
            context.deleteDatabase(name)
            context.deleteSharedPreferences(name)
        }
    }
}
