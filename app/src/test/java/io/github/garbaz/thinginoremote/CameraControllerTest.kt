package io.github.garbaz.thinginoremote

import android.os.Looper
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.time.Duration
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The controller against cameras that lack parts or answer nonsense: it must report that and carry on. */
@RunWith(RobolectricTestRunner::class)
class CameraControllerTest {
    /** What Thingino's web server answers for a page it does not have. */
    private val missing = "<!doctype html><html><head><title>Redirecting...</title></head></html>"

    private val answers = mapOf(
        "/device" to """{"name":"cam","hostname":"cam","model":"m","software":{"firmware_version":"1"}}""",
        "/state" to """{"streams":[{"id":0,"enabled":true,"width":1920,"height":1080,"rtsp_url":"rtsp://u:p@h/ch0"}]}""",
        "/runtime/recording" to """{"active":false}""",
        "/config" to """{"image":{"brightness":128},"storage":{"channel":0}}""",
        "json-motor-params" to """{"steps_pan":100,"steps_tilt":50}""",
        "d=j" to """{"code":200,"message":{"x":1,"y":2,"busy":false,"continuous":false}}""",
        "d=pg" to """{"code":200,"message":{"presets":[{"id":1,"description":"door","x":1,"y":2}]}}""",
    )

    private val servers = mutableListOf<ServerSocket>()

    /** A camera answering with [answer] of the request's path; returns its address. */
    private fun camera(answer: (String) -> String): String {
        val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        servers += server
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use {
                    val input = it.getInputStream()
                    val request = URLDecoder.decode(Http.readLine(input).orEmpty(), "UTF-8")
                    // All of it, or closing the connection resets it.
                    val headers = generateSequence { Http.readLine(input)?.ifEmpty { null } }.toList()
                    val length = headers.firstOrNull { h -> h.startsWith("Content-Length: ") }?.substringAfter(": ")?.toInt()
                    input.readNBytes(length ?: 0)
                    val ignored = runCatching { it.getOutputStream().write("HTTP/1.0 200 OK\r\n\r\n${answer(request)}".toByteArray()) }
                }
            }
        }
        return "127.0.0.1:${server.localPort}"
    }

    private fun normal(request: String) = answers.entries.firstOrNull { it.key in request }?.value ?: missing

    private val controller = CameraController(RuntimeEnvironment.getApplication())

    @After
    fun close() = servers.forEach { it.close() }

    private fun until(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("Timed out: $what", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5))
            Thread.sleep(5)
        }
    }

    private fun connected() = controller.connection is Connection.Connected

    @Test
    fun camerasWithMotorsHavePositions() {
        controller.saveCamera(null, camera(::normal), "key")
        until("position") { controller.position != null }
        assertEquals("door", controller.presets.single().name)
    }

    @Test
    fun camerasWithoutMotorsWork() {
        controller.saveCamera(null, camera { if ("motor" in it) missing else normal(it) }, "key")
        until("preview") { controller.previewUri != null }
        controller.setUiVisible(true)
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)); Thread.sleep(20) }
        assertTrue(connected())
        assertNull(controller.motors)
        assertNull(controller.message)
        // The substream is missing as well: the main stream takes its place.
        assertEquals(0, controller.previewStream?.id)
    }

    @Test
    fun oddAnswersAreReported() {
        val odd = listOf("", "{}", "[]", "\"x\"", "null", "nonsense", """{"message":"x"}""", """{"message":{"busy":"x"}}""",
            """{"streams":{},"image":[],"storage":"x","message":[]}""", missing)
        for (answer in odd) for (part in answers.keys - "/device") {
            controller.message = null
            controller.saveCamera(null, camera { if (part in it) answer else normal(it) }, "key")
            until("$part answering $answer") { connected() && controller.state != null || controller.message != null }
            controller.setUiVisible(true)
            controller.goToPreset(Preset(1, "p", 0, 0))
            controller.toggleRecording()
            controller.change(CameraController.PRIVACY, true, false)
            controller.applyChanges()
            until("commands") { !controller.busy && !controller.recordPending && !controller.applying }
            controller.setUiVisible(false)
            // The last resort, for what the code did not foresee.
            assertFalse("$part answering $answer:\n${AppLog.lines}", AppLog.lines.any { "Unexpected error" in it })
            assertTrue("$part answering $answer: ${controller.connection}", connected())
        }
    }

    @Test
    fun recordingIsWhatTheCameraSays() {
        var asked = 0
        var active = false
        var starting = -1
        controller.saveCamera(null, camera {
            when {
                it.startsWith("POST") && "record" in it -> "{\"status\":\"accepted\"}".also { starting = 0 }
                "/runtime/recording" in it -> {
                    asked++
                    // Accepted at once, but it takes the camera a while.
                    if (starting >= 0 && ++starting == 4) active = !active
                    """{"active":$active}"""
                }
                else -> normal(it)
            }
        }, "key")
        until("connected", ::connected)
        assertNull(controller.recording)
        controller.toggleRecording()
        assertFalse("nothing to toggle while it is not known", controller.recordPending)
        controller.setUiVisible(true)
        until("known") { controller.recording != null }
        assertEquals(false, controller.recording)
        controller.toggleRecording()
        until("started") { assertTrue(controller.recordPending == (controller.recording == false)); controller.recording == true }
        // Stopped by someone else.
        active = false
        until("stopped") { controller.recording == false }
        controller.setUiVisible(false)
        assertNull(controller.recording)
        assertTrue(asked > 5)
    }

    @Test
    fun aSettingTheCameraTakesButDoesNotUseIsReported() {
        controller.saveCamera(null, camera {
            when {
                "/config" in it -> """{"streams":[{"id":0,"fps":25,"height":1440}]}"""
                it.startsWith("PATCH") -> "{}"
                else -> normal(it)
            }
        }, "key")
        until("config") { controller.config != null }
        controller.change("streams/0/fps", 30, 25)
        controller.change("streams/0/height", 1440, 1080)
        controller.applyChanges()
        until("applied") { !controller.applying }
        assertEquals("Frame rate: The camera uses 25 instead of 30", controller.message)
    }

    @Test
    fun switchingCamerasForgetsTheFirst() {
        val first = camera(::normal)
        val second = camera { if ("motor" in it) missing else normal(it).replace("\"cam\"", "\"other\"") }
        controller.saveCamera(null, first, "key")
        until("first") { controller.motors != null }
        controller.saveCamera(null, second, "key2")
        until("second") { controller.previewUri != null }
        assertEquals(second, controller.camera?.host)
        assertEquals("other", controller.camera?.name)
        assertNull(controller.motors)
        assertTrue(controller.presets.isEmpty())

        val reloaded = Settings(RuntimeEnvironment.getApplication()).cameras
        assertEquals(listOf("cam", "other"), reloaded.all.map { it.name })
        assertEquals(second, reloaded.selected?.host)

        controller.deleteCamera(controller.camera!!.id)
        assertEquals(first, controller.camera?.host)
        assertEquals(Connection.Disconnected, controller.connection)
        controller.switchTo(controller.camera!!.id)
        until("first again") { controller.motors != null }
        controller.deleteCamera(controller.camera!!.id)
        assertEquals(Connection.NotConfigured, controller.connection)
    }

    @Test
    fun disconnectingLastsUntilTheCameraAnswered() {
        val answer = CountDownLatch(1)
        val asked = CountDownLatch(1)
        controller.saveCamera(null, camera {
            if ("tool-record" in it) {
                asked.countDown()
                answer.await()
            }
            normal(it)
        }, "key")
        until("the request") { asked.count == 0L }
        controller.disconnect()
        assertEquals(Connection.Disconnected, controller.connection)
        assertEquals(controller.camera?.id, controller.disconnecting)
        answer.countDown()
        until("disconnected") { controller.disconnecting == null }
        assertNull(controller.state)
    }

    @Test
    fun aimingMovesInWidthsOfThePicture() {
        val moves = java.util.Collections.synchronizedList(mutableListOf<String>())
        controller.saveCamera(null, camera {
            Regex("d=g&x=(-?\\d+)&y=(-?\\d+)").find(it)?.let { move -> moves += move.value }
            if ("json-motor-params" in it) """{"steps_pan":4000,"steps_tilt":1000}""" else normal(it)
        }, "key")
        until("motors") { controller.motors != null }
        controller.aim(0.5f, -0.25f)
        controller.aim(-0.5f, 0f)
        until("both moves") { moves.size == 2 }
        assertEquals(listOf("d=g&x=528&y=-264", "d=g&x=-528&y=0"), moves)
    }

    @Test
    fun withoutContinuousMovesTheJoystickGivesWayToAiming() {
        controller.saveCamera(null, camera { if ("d=j" in it) """{"message":{"xpos":"1","ypos":"2","status":"0"}}""" else normal(it) }, "key")
        until("motors") { controller.motors != null }
        controller.changePanControl(PanControl.Joystick)
        assertEquals(PanControl.Aim, controller.panControlNow)
        controller.changePanControl(PanControl.Arrows)
        assertEquals(PanControl.Arrows, controller.panControlNow)
    }

    @Test
    fun changesWaitUntilTheyAreApplied() {
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        controller.saveCamera(null, camera {
            if (it.startsWith("PATCH") || it.startsWith("POST")) sent += it.substringAfter("/api/v1/").substringBefore('&')
            when {
                it.startsWith("PATCH") && "motion/sensitivity" in it -> """{"restart_required":["streaming"]}"""
                it.startsWith("PATCH") && "image/contrast" in it -> "nonsense"
                "restart" in it || it.startsWith("PATCH") -> "{}"
                "motion/sensitivity" in it -> """{"sensitivity":5}"""
                "/config" in it -> """{"motion":{"enabled":true},"image":{"brightness":128,"contrast":128}}"""
                else -> normal(it)
            }
        }, "key")
        until("sensitivity") { controller.motionSensitivity == 5 }
        assertNull(controller.micEnabled)
        controller.change("motion/sensitivity", 7, 5)
        controller.change("image/brightness", 100, 128)
        controller.change("image/contrast", 100, 128)
        controller.change("image/saturation", 100, 128)
        controller.change("image/saturation", 128, 128)
        assertEquals(7, controller.chosen("motion/sensitivity", 5))
        assertTrue(sent.isEmpty())

        controller.applyChanges()
        until("applied") { !controller.applying }
        assertEquals(
            listOf("settings/motion/sensitivity", "settings/image/brightness", "settings/image/contrast", "actions/services/streaming/restart"),
            sent,
        )
        // What the camera did not take stays a change; else the screen shows what the camera reports.
        assertEquals(setOf("image/contrast"), controller.changes.keys)
        assertTrue(controller.message.orEmpty().startsWith("Contrast: "))
        controller.disconnect()
        assertTrue(controller.changes.isEmpty())
    }

    @Test
    fun prudyntIsRestartedAndItsPreviewAddressPutTogether() {
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        controller.saveCamera(null, camera {
            if (it.startsWith("PATCH") || it.startsWith("POST")) sent += it.substringAfter("/api/v1/").substringBefore('&')
            when {
                "/state" in it -> """{"streams":[{"id":1,"rtsp_url":"rtsp://127.0.0.1:554/ch1"}]}"""
                "/config" in it -> """{"backend":{"name":"prudynt","raw":{"rtsp":{"username":"u","password":"p@"}}}}"""
                it.startsWith("PATCH") -> """{"restart_required":[]}"""
                else -> normal(it)
            }
        }, "key")
        until("preview") { controller.previewUri != null }
        assertEquals("rtsp://u:p%40@127.0.0.1:554/ch1", controller.previewUri.toString())
        controller.change("streams/0/fps", 20, 25)
        controller.applyChanges()
        until("applied") { !controller.applying }
        assertEquals(listOf("settings/streams/0/fps", "actions/services/streaming/restart"), sent)
    }

    @Test
    fun recordingOnMotionSavesWithTheOtherRecordings() {
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        controller.saveCamera(null, camera {
            if (it.startsWith("PATCH") || it.startsWith("POST")) sent += it.substringAfter("/x/").substringAfter("/api/v1/").substringBefore('&').substringBefore('?')
            when {
                "motion/" in it -> """{"enabled":false,"send_video":false}"""
                "json-config-send2" in it -> """{"config":{"storage":{"mount":""}}}"""
                "/config" in it -> """{"motion":{"enabled":false},"storage":{"device_path":"/mnt/mmcblk0p1/raptor"}}"""
                "restart" in it -> "{}"
                else -> normal(it)
            }
        }, "key")
        until("motion") { controller.recordOnMotion == false }
        controller.change(CameraController.RECORD_ON_MOTION, true, false)
        controller.applyChanges()
        until("applied") { !controller.applying }
        assertEquals(
            listOf("json-config-send2.cgi", "settings/motion/outputs/send2/storage", "settings/motion/enabled", "actions/services/streaming/restart"),
            sent,
        )
    }

    @Test
    fun anAnswerThatIsNoPictureIsReported() {
        controller.saveCamera(null, camera { if ("/x/ch0.jpg" in it) "no picture" else normal(it) }, "key")
        until("connected", ::connected)
        controller.takeSnapshot()
        until("reported") { controller.message.orEmpty().startsWith("Snapshot: No data") }
        assertNull(controller.snapshot)
        assertFalse(controller.takingSnapshot)
    }

    @Test
    fun listsTheFilesWithTheirTimesOrAtLeastTheFiles() {
        val path = "/mnt/card/2026/12/30/10-00-00.mp4"
        var page = "<b># find</b>\n2026-12-30 10:01:00.000000000 +0100|12|$path\n<b># </b>\n"
        controller.saveCamera(null, camera {
            when {
                "run.cgi" in it -> page
                "/runtime/recording" in it -> """{"active":false,"record_root":"/mnt/card"}"""
                "cd=/mnt/card&" in it -> """{"entries":[{"name":"2026","path":"/mnt/card/2026","size":"-","is_dir":true}]}"""
                "cd=/mnt/card/2026&" in it -> """{"entries":[{"name":"x","path":"$path","size":"12","is_dir":false}]}"""
                else -> normal(it)
            }
        }, "key")
        until("connected", ::connected)
        fun clips() = kotlinx.coroutines.runBlocking { runCatching { controller.clips() } }
        assertEquals(listOf(Clip(path, 12, java.time.LocalDateTime.of(2026, 12, 30, 10, 1))), clips().getOrThrow())
        // Cut off: better an error than half of the recordings.
        page = page.substringBeforeLast("<b>")
        assertTrue(clips().isFailure)
        page = "<b># find</b>\nfind: /mnt/card: No such file or directory\n\nEXIT CODE: 0\n"
        assertEquals(emptyList<Clip>(), clips().getOrThrow())
        page = missing
        assertEquals(listOf(Clip(path, 12, null)), clips().getOrThrow())
    }

    @Test
    fun deletesExactlyTheChosenAndStopsAtAFailure() {
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        controller.saveCamera(null, camera {
            Regex("^POST .*[?]rm=([^&]*)").find(it)?.let { rm -> sent += rm.groupValues[1] }
            normal(it)
        }, "key")
        until("connected", ::connected)
        val clips = listOf("/r/a b&c.mp4", "/r/d.mp4", "/r/e.mp4").map { Clip(it, 1, null) }
        val gone = mutableListOf<Clip>()
        kotlinx.coroutines.runBlocking { controller.delete(clips.take(2)) { gone += it } }
        assertEquals(clips.take(2), gone)
        // The fake camera's regex ends at the "&" within the first name.
        assertEquals(listOf("/r/a b", "/r/d.mp4"), sent)
        servers.forEach { it.close() }
        assertTrue(kotlinx.coroutines.runBlocking { runCatching { controller.delete(clips.drop(2)) { gone += it } } }.isFailure)
        assertEquals(2, gone.size)
    }

    @Test
    fun anEmptyAnswerSaysNothing() {
        controller.saveCamera(null, camera { if ("/state" in it) "" else normal(it) }, "key")
        until("settings") { controller.config != null }
        assertNull(controller.state)
        assertTrue(controller.message.orEmpty().startsWith("State"))
    }

    @Test
    fun prudyntTakesMicrophoneSettingsFromItsOwnPage() {
        var gain = 25
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        controller.saveCamera(null, camera {
            when {
                it.startsWith("POST") && "json-prudynt-proxy" in it -> { sent += it; gain = 9; "{}" }
                "/config" in it -> """{"backend":{"name":"prudynt","raw":{"audio":{"mic_gain":$gain}}}}"""
                else -> normal(it)
            }
        }, "key")
        until("gain") { controller.micGain == 25 }
        controller.change(CameraController.MIC_GAIN, 9, 25)
        controller.applyChanges()
        until("applied") { controller.changes.isEmpty() && !controller.applying }
        assertEquals(1, sent.size)
        assertEquals(9, controller.micGain)
        assertNull(controller.noiseSuppression)
        assertNull(controller.message)
    }

    @Test
    fun sizesFitTheSensor() {
        controller.saveCamera(null, camera {
            when {
                "sensor0/width" in it -> "2560\n"
                "sensor0/height" in it -> "1440\n"
                "sensor0/fps" in it -> "30\n"
                else -> normal(it)
            }
        }, "key")
        until("sensor") { controller.sensor != null }
        assertEquals(listOf(2560 to 1440, 1920 to 1080, 1280 to 720), controller.sensor?.sizes)
        assertEquals(listOf(2304 to 1296, 1920 to 1080, 1280 to 720), Sensor(2304, 1296, 25).sizes)
    }

    @Test
    fun theSingleCameraOfOlderVersionsIsKept() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("settings", 0).edit().clear().putString("host", "h").putString("apiKey", "k").commit()
        assertEquals(SavedCamera(1, "h", "k"), Settings(app).cameras.selected)
    }

    @Test
    fun theLogKeepsSecretsOut() {
        AppLog.secrets = setOf("s3cret", "my-camera")
        AppLog.warn("GET http://my-camera/x?token=abc&y=1 s3cret rtsp://me:pw@10.0.0.1/ch0", RuntimeException("at 10.0.0.2"))
        val text = AppLog.lines.joinToString("\n")
        for (secret in listOf("s3cret", "my-camera", "abc", "pw", "10.0.0")) assertFalse(text, secret in text)
        val lines = AppLog.lines.size
        repeat(5) { AppLog.warn("same") }
        assertEquals(lines + 1, AppLog.lines.size)
        assertTrue(AppLog.lines.last().endsWith("(5x) same"))
    }

    @Test
    fun theIssueLinkStaysShort() {
        val log = List(1000) { "line $it with ümläuts & \"quotes\"" }
        val url = issueUrl("It broke", "1.0", null, log)
        assertTrue("${url.length}", url.length in 5_000..6_000)
        val body = URLDecoder.decode(url.substringAfter("body="), "UTF-8")
        assertTrue(body.startsWith("It broke"))
        assertTrue("line 999 " in body && "line 0 " !in body)
        assertNotNull(android.net.Uri.parse(url).getQueryParameter("body"))
    }
}
