package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Plain-words crash summary (§27.3), exercised against the four
 * real records archived from the owner's device (record text only,
 * annotations stripped): Moments unbounded height (2.0.1),
 * requestCode overflow (2.0.1), Meizu camera SecurityException
 * (2.0.2) and the realtime resubscribe false positive (2.1.1).
 */
class CrashExplainTest {

    private val momentsRecord = """
        time: 2026-12-01T22:10:38.537+08:00
        app: 2.0.1
        thread: main
        java.lang.IllegalStateException: Vertically scrollable component was measured with an infinity maximum height constraints, which is disallowed. One of the common reasons is nesting layouts like LazyColumn and Column(Modifier.verticalScroll()). If you want to add a header before the list of items please add a header as a separate item() before the main items() inside the LazyColumn scope.
    """.trimIndent()

    private val requestCodeRecord = """
        time: 2026-12-01T22:13:52.962+08:00
        app: 2.0.1
        thread: main
        java.lang.IllegalArgumentException: Can only use lower 16 bits for requestCode
          at com.tuxunchat.android.MainActivity.startActivityForResult(...)
    """.trimIndent()

    private val videoCaptureRecord = """
        time: 2026-12-01T22:30:21.187+08:00
        app: 2.0.2
        thread: main
        java.lang.SecurityException: Permission Denial: starting Intent { act=android.media.action.VIDEO_CAPTURE flg=0x3 xflg=0x4 cmp=com.meizu.media.camera/com.meizu.media.VideoCamera clip={text/uri-list hasLabel(0) {U(content)}} (has extras) } from ProcessRecord{90b272d 13452:com.tuxunchat.android/u0a365} (pid=13452, uid=10365) with revoked permission android.permission.CAMERA
        Caused by: android.os.RemoteException: Remote stack trace:
        	at com.android.server.wm.ActivityTaskSupervisor.checkStartAnyActivityPermission(ActivityTaskSupervisor.java:1339)
        	at com.android.server.wm.ActivityStarter.executeRequest(ActivityStarter.java:1511)
    """.trimIndent()

    private val realtimeRecord = """
        time: 2026-12-02T00:56:02.718+08:00
        app: 2.1.1
        thread: DefaultDispatcher-worker-7
        java.lang.IllegalStateException: You cannot call postgresChangeFlow after joining the channel
          at pk.q(r8-map-id-cee08a1fa596efe20a3a56394816bcaf74b8d13d6d2e38143830f27b2089ec77:3)
          at fe4.g(r8-map-id-cee08a1fa596efe20a3a56394816bcaf74b8d13d6d2e38143830f27b2089ec77:145)
    """.trimIndent()

    @Test
    fun momentsUnboundedHeight() {
        val result = CrashExplain.explain(momentsRecord)
        assertEquals(CrashExplain.Kind.UNBOUNDED_HEIGHT, result.kind)
        assertEquals("2026-12-01 22:10:38", result.timeText)
        assertEquals("2.0.1", result.versionText)
        assertEquals("main", result.threadName)
        assertEquals("java.lang.IllegalStateException", result.exceptionClass)
        assertEquals(CrashExplain.Screen.NONE, result.screen)
    }

    @Test
    fun requestCodeOverflowPointsAtMain() {
        val result = CrashExplain.explain(requestCodeRecord)
        assertEquals(CrashExplain.Kind.REQUEST_CODE_LIMIT, result.kind)
        assertEquals(CrashExplain.Screen.MAIN, result.screen)
        assertEquals("java.lang.IllegalArgumentException", result.exceptionClass)
    }

    @Test
    fun videoCapturePermissionDenied() {
        val result = CrashExplain.explain(videoCaptureRecord)
        assertEquals(CrashExplain.Kind.PERMISSION_DENIED, result.kind)
        assertEquals("java.lang.SecurityException", result.exceptionClass)
        // Frames are all system-side: no own screen can be named.
        assertEquals(CrashExplain.Screen.NONE, result.screen)
    }

    @Test
    fun realtimeResubscribe() {
        val result = CrashExplain.explain(realtimeRecord)
        assertEquals(CrashExplain.Kind.REALTIME_RESUBSCRIBE, result.kind)
        assertEquals("2026-12-02 00:56:02", result.timeText)
        assertEquals("DefaultDispatcher-worker-7", result.threadName)
        assertEquals("2.1.1", result.versionText)
    }

    @Test
    fun nullPointerIsNamed() {
        val record = """
            time: 2026-12-01T10:00:00.000+08:00
            app: 2.1.2
            thread: main
            java.lang.NullPointerException: Parameter specified as non-null is null
              at com.tuxunchat.android.ui.chat.ChatScreenKt.ChatScreen(ChatScreen.kt:120)
        """.trimIndent()
        val result = CrashExplain.explain(record)
        assertEquals(CrashExplain.Kind.NULL_POINTER, result.kind)
        assertEquals(CrashExplain.Screen.CHAT, result.screen)
    }

    @Test
    fun unknownExceptionStaysHonest() {
        val record = """
            time: 2026-12-01T10:00:00.000+08:00
            app: 2.1.2
            thread: main
            com.example.weird.MysteryException: no idea
        """.trimIndent()
        val result = CrashExplain.explain(record)
        assertEquals(CrashExplain.Kind.UNKNOWN, result.kind)
        assertEquals("com.example.weird.MysteryException", result.exceptionClass)
    }

    @Test
    fun garbageHasNoTimeAndNoKind() {
        val result = CrashExplain.explain("not a crash record at all")
        assertNull(result.timeText)
        assertNull(result.versionText)
        assertEquals(CrashExplain.Kind.UNKNOWN, result.kind)
        assertEquals(CrashExplain.Screen.NONE, result.screen)
    }
}
