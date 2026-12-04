package com.lagradost.desktop.player

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MpvAndProxyTest {
    @Test
    fun `libmpv native dll loads initializes and terminates cleanly`() {
        val mpv = MpvLibrary.load()
        val apiVer = mpv.mpv_client_api_version()
        println("libmpv client API version: 0x${apiVer.toString(16)}")
        assertTrue(apiVer > 0L, "Expected positive libmpv API version")

        val controller = MpvController(hardwareDecode = true)
        controller.initialize(videoSurface = null, headlessNullVo = true)
        assertTrue(controller.state.value.isInitialized)
        controller.setVolume(80)
        assertEquals(80, controller.state.value.volume)
        controller.dispose()
        // Idempotent second dispose must never segfault
        controller.dispose()
    }

    @Test
    fun `local stream proxy injects referer headers and rewrites hls playlists`() {
        val observedReferers = mutableListOf<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val srvPort = server.address.port
        server.createContext("/video/master.m3u8") { ex ->
            observedReferers += ex.requestHeaders.getFirst("Referer")
            val body = "#EXTM3U\n#EXTINF:5.0,\nseg1.ts\n".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/video/seg1.ts") { ex ->
            observedReferers += ex.requestHeaders.getFirst("Referer")
            val body = byteArrayOf(0x47, 0x40, 0x00, 0x10)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val proxy = LocalStreamProxy()
        proxy.start()
        try {
            val proxiedUrl = proxy.register(
                ProxiedStreamSpec(
                    url = "http://127.0.0.1:$srvPort/video/master.m3u8",
                    referer = "https://stream-origin.example/",
                )
            )
            val http = OkHttpClient()
            val m3u8Text = http.newCall(Request.Builder().url(proxiedUrl).build()).execute().use { r ->
                assertEquals(200, r.code)
                r.body?.string().orEmpty()
            }
            assertTrue(m3u8Text.contains("http://127.0.0.1:${proxy.port}/stream/"), "Segment URL should be rewritten to proxy")
            val segProxyUrl = m3u8Text.lines().first { it.startsWith("http://") }.trim()
            val segBytes = http.newCall(Request.Builder().url(segProxyUrl).build()).execute().use { r ->
                assertEquals(200, r.code)
                r.body?.bytes() ?: ByteArray(0)
            }
            assertEquals(4, segBytes.size)
            assertEquals(listOf("https://stream-origin.example/", "https://stream-origin.example/"), observedReferers.filterNotNull())
        } finally {
            proxy.stop()
            server.stop(0)
        }
    }

    @Test
    fun `headless MpvController plays synthetic wav resumes seeks pauses and updates audio state`(@TempDir tmp: File) {
        val wavFile = File(tmp, "synthetic-15s.wav")
        writeSyntheticWav(wavFile, durationSeconds = 15, sampleRate = 8000)
        assertTrue(wavFile.length() > 240_000L)

        val controller = MpvController(hardwareDecode = false)
        try {
            controller.initialize(videoSurface = null, headlessNullVo = true)
            assertTrue(controller.state.value.isInitialized)

            controller.loadUrl(wavFile.absolutePath, startPositionMs = 8_000L)
            assertTrue(controller.state.value.isBuffering)
            assertEquals(8_000L, controller.state.value.positionMs)
            assertNull(controller.state.value.errorMessage)

            awaitCondition(timeoutMs = 6_000L, description = "synthetic WAV load & resume near 8s") {
                val s = controller.state.value
                s.durationMs >= 14_000L && !s.isBuffering && s.positionMs >= 7_000L
            }
            val loadedState = controller.state.value
            assertTrue(loadedState.durationMs >= 14_000L, "Expected durationMs >= 14000, got ${loadedState.durationMs}")
            assertTrue(loadedState.positionMs >= 7_000L, "Expected resumed positionMs >= 7000, got ${loadedState.positionMs}")
            assertTrue(loadedState.isPlaying)
            assertFalse(loadedState.isPaused)

            // Toggle pause on -> off, verifying optimistic update and event-loop sync
            controller.togglePlayPause()
            assertTrue(controller.state.value.isPaused, "Expected optimistic isPaused=true")
            Thread.sleep(350L)
            assertTrue(controller.state.value.isPaused, "Expected synced isPaused=true")

            controller.togglePlayPause()
            assertFalse(controller.state.value.isPaused, "Expected optimistic isPaused=false")
            awaitCondition(timeoutMs = 3_000L, description = "resume playback after unpause") {
                val s = controller.state.value
                !s.isPaused && s.isPlaying
            }

            // Pause cleanly before exact relative/absolute seek checks
            controller.setPaused(true)
            Thread.sleep(350L)
            val beforeRelSeek = controller.state.value.positionMs
            assertTrue(beforeRelSeek >= 7_000L, "Expected position >= 7000 before seekRelative(-3), got $beforeRelSeek")

            controller.seekRelative(-3)
            assertTrue(controller.state.value.positionMs < beforeRelSeek, "Expected optimistic position drop")
            awaitCondition(timeoutMs = 4_000L, description = "seekRelative(-3) settles near 5s") {
                controller.state.value.positionMs in 3_500L..6_500L
            }
            Thread.sleep(350L)
            assertTrue(
                controller.state.value.positionMs in 3_500L..6_500L,
                "Expected synced position in 3500..6500ms, got ${controller.state.value.positionMs}"
            )

            controller.seekTo(3_000L)
            assertEquals(3_000L, controller.state.value.positionMs)
            awaitCondition(timeoutMs = 4_000L, description = "seekTo(3000) settles near 3s") {
                controller.state.value.positionMs in 2_200L..3_800L
            }
            Thread.sleep(350L)
            assertTrue(
                controller.state.value.positionMs in 2_200L..3_800L,
                "Expected synced position in 2200..3800ms, got ${controller.state.value.positionMs}"
            )

            controller.setVolume(45)
            controller.toggleMute()
            controller.setSpeed(1.5)
            assertEquals(45, controller.state.value.volume)
            assertTrue(controller.state.value.isMuted)
            assertEquals(1.5, controller.state.value.speed)

            Thread.sleep(350L)
            assertEquals(45, controller.state.value.volume)
            assertTrue(controller.state.value.isMuted)
            assertEquals(1.5, controller.state.value.speed)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun `local stream proxy handles 302 redirect text_plain BOM verbatim plus tokens and plays HLS in MpvController`() {
        val observedRequests = mutableListOf<Pair<String, String?>>()
        val tsBytes = buildSyntheticMpegTs(durationMs = 2000)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val srvPort = server.address.port

        server.createContext("/entry/stream") { ex ->
            observedRequests += "${ex.requestURI}" to ex.requestHeaders.getFirst("Referer")
            ex.responseHeaders.add("Location", "/cdn/v2/variant_entry?t=a+b/c=&node=X+Y/Z=")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/cdn/v2/variant_entry") { ex ->
            observedRequests += "${ex.requestURI}" to ex.requestHeaders.getFirst("Referer")
            if (ex.requestMethod.equals("HEAD", ignoreCase = true)) {
                ex.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
                ex.sendResponseHeaders(200, -1)
                ex.close()
                return@createContext
            }
            val body = ("\uFEFF#EXTM3U\n" +
                "#EXT-X-VERSION:3\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=128000\n" +
                "sub/playlist_plain?sig=P+Q/R=\n").toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/cdn/v2/sub/playlist_plain") { ex ->
            observedRequests += "${ex.requestURI}" to ex.requestHeaders.getFirst("Referer")
            val body = ("#EXTM3U\n" +
                "#EXT-X-VERSION:3\n" +
                "#EXT-X-TARGETDURATION:3\n" +
                "#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXTINF:2.0,\n" +
                "../seg/chunk.bin?node=owJCo2JIfhK+pCG/ybkyG9l2lOXy6iqC2mJAncqKWSQ=\n" +
                "#EXT-X-ENDLIST\n").toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/plain")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/cdn/v2/seg/chunk.bin") { ex ->
            observedRequests += "${ex.requestURI}" to ex.requestHeaders.getFirst("Referer")
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, tsBytes.size.toLong())
            ex.responseBody.use { it.write(tsBytes) }
        }
        server.start()

        val proxy = LocalStreamProxy()
        proxy.start()
        val controller = MpvController(hardwareDecode = false)
        try {
            val proxiedUrl = proxy.register(
                ProxiedStreamSpec(
                    url = "http://127.0.0.1:$srvPort/entry/stream?token=a+b/c=",
                    referer = "https://voe-origin.example/",
                    isM3u8Hint = false, // intentionally false to test text/plain + #EXTM3U sniffing
                )
            )
            val http = OkHttpClient()

            // Verify HEAD works cleanly
            http.newCall(Request.Builder().url(proxiedUrl).head().build()).execute().use { r ->
                assertEquals(200, r.code)
            }

            // Verify master playlist rewrite + no-store + application/vnd.apple.mpegurl
            val masterText = http.newCall(Request.Builder().url(proxiedUrl).build()).execute().use { r ->
                assertEquals(200, r.code)
                assertEquals("no-store", r.header("Cache-Control"))
                assertTrue(r.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true))
                r.body.string()
            }
            val subPlaylistProxyUrl = masterText.lines().first { it.startsWith("http://") }.trim()
            assertTrue(subPlaylistProxyUrl.contains("/playlist.m3u8?u="), "Expected playlist.m3u8 hint with ?u=: $subPlaylistProxyUrl")

            // Verify subplaylist resolves relative to POST-redirect base /cdn/v2/variant_entry
            val subText = http.newCall(Request.Builder().url(subPlaylistProxyUrl).build()).execute().use { r ->
                assertEquals(200, r.code)
                assertTrue(r.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true))
                r.body.string()
            }
            val segProxyUrl = subText.lines().first { it.startsWith("http://") }.trim()
            assertTrue(segProxyUrl.contains("/segment.ts?u="), "Expected segment.ts hint with ?u=: $segProxyUrl")

            // Verify segment request arrives upstream with exact verbatim +, /, = and Referer
            val fetchedSeg = http.newCall(Request.Builder().url(segProxyUrl).build()).execute().use { r ->
                assertEquals(200, r.code)
                r.body.bytes()
            }
            assertEquals(tsBytes.size, fetchedSeg.size)
            assertTrue(
                observedRequests.any { (uri, ref) ->
                    uri == "/cdn/v2/seg/chunk.bin?node=owJCo2JIfhK+pCG/ybkyG9l2lOXy6iqC2mJAncqKWSQ=" &&
                        ref == "https://voe-origin.example/"
                },
                "Expected verbatim +, /, = query token and Referer at upstream, got: $observedRequests",
            )

            // Verify MpvController plays the redirected, sniffed, token-rewritten HLS stream end-to-end
            val logs = mutableListOf<String>()
            controller.onLogMessage = { lvl, pfx, txt -> synchronized(logs) { logs += "$lvl/$pfx: $txt" } }
            controller.initialize(videoSurface = null, headlessNullVo = true)
            controller.loadUrl(proxiedUrl)

            awaitCondition(timeoutMs = 8_000L, description = "headless MpvController loads proxied HLS stream") {
                val s = controller.state.value
                s.errorMessage != null || (s.durationMs > 0L && !s.isBuffering)
            }
            val finalState = controller.state.value
            assertNull(finalState.errorMessage, "Expected zero playback error, got ${finalState.errorMessage}, logs=$logs")
            assertTrue(finalState.durationMs >= 1_000L, "Expected positive HLS duration, got ${finalState.durationMs}")
        } finally {
            controller.dispose()
            proxy.stop()
            server.stop(0)
        }
    }

    @Test
    fun `local stream proxy returns 502 BadGateway when upstream is unreachable`() {
        val deadPort = ServerSocket(0).use { it.localPort }

        val proxy = LocalStreamProxy()
        proxy.start()
        try {
            val proxiedUrl = proxy.register(
                ProxiedStreamSpec(url = "http://127.0.0.1:$deadPort/dead.mp4")
            )
            val http = OkHttpClient.Builder()
                .readTimeout(25, TimeUnit.SECONDS)
                .build()
            http.newCall(Request.Builder().url(proxiedUrl).build()).execute().use { r ->
                assertEquals(502, r.code)
            }
        } finally {
            proxy.stop()
        }
    }

    @Test
    fun `local stream proxy handles Range requests on gzipped HLS playlists cleanly with MpvController`() {
        val tsBytes = buildSyntheticMpegTs(durationMs = 2000)
        fun gzipBytes(text: String): ByteArray {
            val baos = java.io.ByteArrayOutputStream()
            java.util.zip.GZIPOutputStream(baos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
            return baos.toByteArray()
        }

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val srvPort = server.address.port
        val observedRanges = mutableListOf<String?>()

        server.createContext("/gzip/master.m3u8") { ex ->
            observedRanges += ex.requestHeaders.getFirst("Range")
            val body = gzipBytes(
                """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=1280x720
                /gzip/media.m3u8
                """.trimIndent()
            )
            ex.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
            ex.responseHeaders.add("Content-Encoding", "gzip")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/gzip/media.m3u8") { ex ->
            observedRanges += ex.requestHeaders.getFirst("Range")
            val body = gzipBytes(
                """
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-TARGETDURATION:3
                #EXTINF:2.0,
                /gzip/seg.ts
                #EXT-X-ENDLIST
                """.trimIndent()
            )
            // Force raw gzip even if Range was requested
            ex.responseHeaders.add("Content-Type", "text/plain")
            ex.responseHeaders.add("Content-Encoding", "gzip")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/gzip/seg.ts") { ex ->
            ex.responseHeaders.add("Content-Type", "video/mp2t")
            ex.sendResponseHeaders(200, tsBytes.size.toLong())
            ex.responseBody.use { it.write(tsBytes) }
        }
        server.start()

        val proxy = LocalStreamProxy()
        proxy.start()
        val controller = MpvController(hardwareDecode = false)
        try {
            val proxiedUrl = proxy.register(
                ProxiedStreamSpec(
                    url = "http://127.0.0.1:$srvPort/gzip/master.m3u8",
                    referer = "https://sololatino.net/",
                    isM3u8Hint = true,
                )
            )
            // Explicitly simulate libmpv's initial Range: bytes=0- request!
            val http = OkHttpClient()
            val masterText = http.newCall(
                Request.Builder().url(proxiedUrl).header("Range", "bytes=0-").build()
            ).execute().use { r ->
                assertEquals(200, r.code)
                assertTrue(r.header("Content-Type").orEmpty().contains("mpegurl", ignoreCase = true))
                assertNull(r.header("Content-Encoding"), "Rewritten playlist must be plain uncompressed m3u8")
                r.body.string()
            }
            assertTrue(masterText.contains("#EXTM3U"), "Expected decompressed #EXTM3U, got: $masterText")
            assertTrue(observedRanges.all { it == null }, "Playlist requests must omit upstream Range, got: $observedRanges")

            controller.initialize(videoSurface = null, headlessNullVo = true)
            controller.loadUrl(proxiedUrl)
            awaitCondition(timeoutMs = 8_000L, description = "headless MpvController loads gzipped HLS with Range probe") {
                val s = controller.state.value
                s.errorMessage != null || (s.durationMs > 0L && !s.isBuffering)
            }
            val finalState = controller.state.value
            assertNull(finalState.errorMessage, "Expected zero error on gzipped HLS, got: ${finalState.errorMessage}")
            assertTrue(finalState.durationMs >= 1_000L, "Expected duration >= 1000ms, got: ${finalState.durationMs}")
        } finally {
            controller.dispose()
            proxy.stop()
            server.stop(0)
        }
    }

    @Test
    fun `MpvEventEndFile reports playback error callback on missing file`(@TempDir tmp: File) {
        val errorLatch = CountDownLatch(1)
        var capturedError: String? = null
        val logMessages = mutableListOf<String>()
        val controller = MpvController(hardwareDecode = false)
        controller.onPlaybackError = { msg ->
            capturedError = msg
            errorLatch.countDown()
        }
        controller.onLogMessage = { lvl, pfx, txt ->
            synchronized(logMessages) { logMessages += "$lvl/$pfx: $txt" }
        }
        try {
            controller.initialize(videoSurface = null, headlessNullVo = true)
            controller.loadUrl(File(tmp, "nonexistent-media.mp4").absolutePath)
            assertTrue(errorLatch.await(5, TimeUnit.SECONDS), "Expected onPlaybackError callback for missing file")
            assertNotNull(capturedError)
            assertNotNull(controller.state.value.errorMessage)
            assertFalse(controller.state.value.isBuffering)
            assertTrue(controller.state.value.errorId >= 1L)
            assertTrue(synchronized(logMessages) { logMessages.isNotEmpty() }, "Expected libmpv log messages for missing file")
        } finally {
            controller.dispose()
        }
    }

    private fun buildSyntheticMpegTs(durationMs: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun mpegCrc32(data: ByteArray, offset: Int, len: Int): Int {
            var crc = -1
            for (i in offset until (offset + len)) {
                val b = data[i].toInt() and 0xFF
                crc = crc xor (b shl 24)
                for (bit in 0 until 8) {
                    crc = if ((crc and Int.MIN_VALUE) != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1
                }
            }
            return crc
        }

        // PAT packet (PID 0x0000) -> program 1 on PMT PID 0x1000
        val pat = ByteArray(188) { 0xFF.toByte() }
        pat[0] = 0x47
        pat[1] = 0x40
        pat[2] = 0x00
        pat[3] = 0x10
        pat[4] = 0x00 // pointer
        pat[5] = 0x00 // table_id PAT
        pat[6] = 0xB0.toByte()
        pat[7] = 13 // section_length
        pat[8] = 0x00
        pat[9] = 0x01 // ts_id
        pat[10] = 0xC1.toByte()
        pat[11] = 0x00
        pat[12] = 0x00
        pat[13] = 0x00
        pat[14] = 0x01 // program 1
        pat[15] = 0xF0.toByte()
        pat[16] = 0x00 // PMT PID 0x1000
        val patCrc = mpegCrc32(pat, 5, 12)
        pat[17] = (patCrc ushr 24).toByte()
        pat[18] = (patCrc ushr 16).toByte()
        pat[19] = (patCrc ushr 8).toByte()
        pat[20] = patCrc.toByte()
        out.write(pat)

        // PMT packet (PID 0x1000) -> stream_type 0x03 (MPEG-1 Audio) on PID 0x0101
        val pmt = ByteArray(188) { 0xFF.toByte() }
        pmt[0] = 0x47
        pmt[1] = 0x50
        pmt[2] = 0x00
        pmt[3] = 0x10
        pmt[4] = 0x00 // pointer
        pmt[5] = 0x02 // table_id PMT
        pmt[6] = 0xB0.toByte()
        pmt[7] = 18 // section_length
        pmt[8] = 0x00
        pmt[9] = 0x01 // program 1
        pmt[10] = 0xC1.toByte()
        pmt[11] = 0x00
        pmt[12] = 0x00
        pmt[13] = 0xE1.toByte()
        pmt[14] = 0x01 // PCR PID 0x0101
        pmt[15] = 0xF0.toByte()
        pmt[16] = 0x00 // program_info_length 0
        pmt[17] = 0x03 // MPEG-1 Audio
        pmt[18] = 0xE1.toByte()
        pmt[19] = 0x01 // elementary PID 0x0101
        pmt[20] = 0xF0.toByte()
        pmt[21] = 0x00 // ES_info_length 0
        val pmtCrc = mpegCrc32(pmt, 5, 17)
        pmt[22] = (pmtCrc ushr 24).toByte()
        pmt[23] = (pmtCrc ushr 16).toByte()
        pmt[24] = (pmtCrc ushr 8).toByte()
        pmt[25] = pmtCrc.toByte()
        out.write(pmt)

        // MP2 48kHz stereo 128kbps frames: 384 bytes per 24ms
        val frameSize = 384
        val frameCount = (durationMs / 24).coerceAtLeast(10)
        var cc = 0
        for (f in 0 until frameCount) {
            val pts90k = f * 2160L // 24ms * 90kHz = 2160 ticks
            val pesPayloadLen = 3 + 5 + frameSize
            val pes = ByteArray(6 + pesPayloadLen)
            pes[0] = 0x00
            pes[1] = 0x00
            pes[2] = 0x01
            pes[3] = 0xC0.toByte()
            pes[4] = (pesPayloadLen ushr 8).toByte()
            pes[5] = (pesPayloadLen and 0xFF).toByte()
            pes[6] = 0x80.toByte()
            pes[7] = 0x80.toByte() // PTS only
            pes[8] = 5 // header_data_length
            pes[9] = (0x21 or (((pts90k ushr 30) and 0x07).toInt() shl 1)).toByte()
            pes[10] = ((pts90k ushr 22) and 0xFF).toByte()
            pes[11] = (0x01 or (((pts90k ushr 15) and 0x7F).toInt() shl 1)).toByte()
            pes[12] = ((pts90k ushr 7) and 0xFF).toByte()
            pes[13] = (0x01 or (((pts90k and 0x7F).toInt()) shl 1)).toByte()
            // Valid MP2 frame header: sync=0xFFF, MPEG-1(11), Layer II(10), noCRC(1) => 0xFF 0xFD
            // bitrate index 8 (128kbps) = 1000, freq index 1 (48kHz) = 01, pad=0, priv=0 => 0x84
            // mode=00 (stereo) => 0x00
            pes[14] = 0xFF.toByte()
            pes[15] = 0xFD.toByte()
            pes[16] = 0x84.toByte()
            pes[17] = 0x00

            var offset = 0
            var first = true
            while (offset < pes.size) {
                val pkt = ByteArray(188) { 0xFF.toByte() }
                val remaining = pes.size - offset
                pkt[0] = 0x47
                pkt[1] = (if (first) 0x41 else 0x01).toByte()
                pkt[2] = 0x01
                if (remaining >= 184) {
                    pkt[3] = (0x10 or (cc and 0x0F)).toByte()
                    System.arraycopy(pes, offset, pkt, 4, 184)
                    offset += 184
                } else {
                    val padLen = 184 - remaining
                    pkt[3] = (0x30 or (cc and 0x0F)).toByte()
                    pkt[4] = (padLen - 1).toByte()
                    if (padLen > 1) {
                        pkt[5] = 0x00
                    }
                    System.arraycopy(pes, offset, pkt, 4 + padLen, remaining)
                    offset += remaining
                }
                cc = (cc + 1) and 0x0F
                first = false
                out.write(pkt)
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `MpvController defaults to FILL full-screen scaling and cycles modes cleanly`() {
        val controller = MpvController(hardwareDecode = true)
        assertEquals(VideoScaleMode.FILL, controller.state.value.scaleMode)
        controller.initialize(videoSurface = null, headlessNullVo = true)
        try {
            assertTrue(controller.state.value.isInitialized)
            assertEquals(VideoScaleMode.FILL, controller.state.value.scaleMode)

            val next1 = controller.cycleVideoScaleMode()
            assertEquals(VideoScaleMode.ZOOM, next1)
            assertEquals(VideoScaleMode.ZOOM, controller.state.value.scaleMode)

            val next2 = controller.cycleVideoScaleMode()
            assertEquals(VideoScaleMode.FIT, next2)
            assertEquals(VideoScaleMode.FIT, controller.state.value.scaleMode)

            val next3 = controller.cycleVideoScaleMode()
            assertEquals(VideoScaleMode.FILL, next3)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun `LocalStreamProxy LRU eviction caps registeredSpecCount at maxSpecs and evicts oldest unaccessed entries`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val srvPort = server.address.port
        server.createContext("/ok") { ex ->
            val body = "ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        val proxy = LocalStreamProxy(maxSpecs = 3)
        proxy.start()
        try {
            val http = OkHttpClient()
            val url1 = proxy.register(ProxiedStreamSpec(url = "http://127.0.0.1:$srvPort/ok?id=1"))
            val url2 = proxy.register(ProxiedStreamSpec(url = "http://127.0.0.1:$srvPort/ok?id=2"))
            val url3 = proxy.register(ProxiedStreamSpec(url = "http://127.0.0.1:$srvPort/ok?id=3"))
            assertEquals(3, proxy.registeredSpecCount())

            // Access url1 so it becomes the most recently used entry; url2 becomes the oldest unaccessed.
            http.newCall(Request.Builder().url(url1).build()).execute().use { r ->
                assertEquals(200, r.code)
            }

            val url4 = proxy.register(ProxiedStreamSpec(url = "http://127.0.0.1:$srvPort/ok?id=4"))
            val url5 = proxy.register(ProxiedStreamSpec(url = "http://127.0.0.1:$srvPort/ok?id=5"))
            assertEquals(3, proxy.registeredSpecCount())

            // Oldest unaccessed entries (url2, url3) were evicted.
            http.newCall(Request.Builder().url(url2).build()).execute().use { r ->
                assertEquals(404, r.code)
            }
            http.newCall(Request.Builder().url(url3).build()).execute().use { r ->
                assertEquals(404, r.code)
            }

            // Accessed url1 and newer url4, url5 remain registered.
            listOf(url1, url4, url5).forEach { activeUrl ->
                http.newCall(Request.Builder().url(activeUrl).build()).execute().use { r ->
                    assertEquals(200, r.code)
                }
            }
        } finally {
            proxy.stop()
            server.stop(0)
        }
    }

    @Test
    fun `MpvController initializes volume speed and subScale with proper clamping and updates subtitle controls`() {
        val clampedHigh = MpvController(
            hardwareDecode = false,
            initialVolume = 260,
            initialSpeed = 5.0,
            initialSubScale = 0.1,
        )
        assertEquals(200, clampedHigh.state.value.volume)
        assertEquals(3.0, clampedHigh.state.value.speed)
        assertEquals(0.4, clampedHigh.state.value.subScale)

        val clampedLow = MpvController(
            hardwareDecode = false,
            initialVolume = -25,
            initialSpeed = 0.05,
            initialSubScale = 4.5,
        )
        assertEquals(0, clampedLow.state.value.volume)
        assertEquals(0.25, clampedLow.state.value.speed)
        assertEquals(2.5, clampedLow.state.value.subScale)

        try {
            clampedHigh.initialize(videoSurface = null, headlessNullVo = true)
            assertEquals(200, clampedHigh.state.value.volume)
            assertEquals(3.0, clampedHigh.state.value.speed)
            assertEquals(0.4, clampedHigh.state.value.subScale)

            clampedHigh.setVolume(250)
            assertEquals(200, clampedHigh.state.value.volume)
            clampedHigh.setVolume(-10)
            assertEquals(0, clampedHigh.state.value.volume)

            clampedHigh.setSubScale(1.75)
            assertEquals(1.75, clampedHigh.state.value.subScale)
            clampedHigh.setSubScale(10.0)
            assertEquals(2.5, clampedHigh.state.value.subScale)

            clampedHigh.setSubDelay(1.5)
            assertEquals(1.5, clampedHigh.state.value.subDelaySec)
            clampedHigh.adjustSubDelay(-2.0)
            assertEquals(-0.5, clampedHigh.state.value.subDelaySec)
            clampedHigh.setSubDelay(-25.0)
            assertEquals(-10.0, clampedHigh.state.value.subDelaySec)
        } finally {
            clampedHigh.dispose()
        }
    }

    @Test
    fun `AudioProfileEngine builds expected lavfi chains for surround isolation and boost limiter`() {
        assertEquals(
            "",
            AudioProfileEngine.buildMpvAudioFilterChain(
                surround = AudioSurroundMode.OFF,
                isolation = AudioIsolationMode.OFF,
                volumePercent = 100,
            ),
        )
        assertEquals(
            "lavfi=[alimiter=limit=0.95:attack=5:release=50]",
            AudioProfileEngine.buildMpvAudioFilterChain(
                surround = AudioSurroundMode.OFF,
                isolation = AudioIsolationMode.OFF,
                volumePercent = 101,
            ),
        )
        assertEquals(
            "lavfi=[extrastereo=m=1.45,equalizer=f=65:t=q:w=1.2:g=2.5,equalizer=f=8500:t=q:w=1.4:g=2.0]",
            AudioProfileEngine.buildMpvAudioFilterChain(
                surround = AudioSurroundMode.HEADPHONE_SURROUND,
                isolation = AudioIsolationMode.OFF,
                volumePercent = 100,
            ),
        )
        assertEquals(
            "lavfi=[extrastereo=m=1.75,aecho=0.85:0.88:22|35:0.18|0.10,equalizer=f=60:t=q:w=1.1:g=3.5,equalizer=f=3200:t=q:w=1.2:g=1.5]",
            AudioProfileEngine.buildMpvAudioFilterChain(
                surround = AudioSurroundMode.CINEMA_3D,
                isolation = AudioIsolationMode.OFF,
                volumePercent = 90,
            ),
        )
        assertEquals(
            "lavfi=[highpass=f=75,equalizer=f=2400:t=q:w=1.2:g=3.5,dynaudnorm=f=150:g=11:p=0.92:m=6,alimiter=limit=0.95:attack=5:release=50]",
            AudioProfileEngine.buildMpvAudioFilterChain(
                surround = AudioSurroundMode.OFF,
                isolation = AudioIsolationMode.VOICE_FOCUS,
                volumePercent = 100,
            ),
        )
        assertEquals(
            "lavfi=[highpass=f=90,equalizer=f=2500:t=q:w=1.1:g=4.5,dynaudnorm=f=120:g=9:p=0.95:m=8,alimiter=limit=0.95:attack=5:release=50]",
            AudioProfileEngine.buildMpvAudioFilterChain(
                surround = AudioSurroundMode.OFF,
                isolation = AudioIsolationMode.MAX_ISOLATION,
                volumePercent = 150,
            ),
        )
        assertEquals(
            "lavfi=[extrastereo=m=1.45,equalizer=f=65:t=q:w=1.2:g=2.5,equalizer=f=8500:t=q:w=1.4:g=2.0,highpass=f=75,equalizer=f=2400:t=q:w=1.2:g=3.5,dynaudnorm=f=150:g=11:p=0.92:m=6,alimiter=limit=0.95:attack=5:release=50]",
            AudioProfileEngine.buildMpvAudioFilterChain(
                surround = AudioSurroundMode.HEADPHONE_SURROUND,
                isolation = AudioIsolationMode.VOICE_FOCUS,
                volumePercent = 165,
            ),
        )
    }

    @Test
    fun `MpvController applies volume boost up to 200 and live lavfi surround and isolation filters cleanly`(@TempDir tmp: File) {
        val wavFile = File(tmp, "audio-filter-test.wav")
        writeSyntheticWav(wavFile, durationSeconds = 5, sampleRate = 48000)

        val logs = mutableListOf<String>()
        val controller = MpvController(hardwareDecode = false)
        controller.onLogMessage = { lvl, pfx, txt ->
            synchronized(logs) { logs += "$lvl/$pfx: $txt" }
        }
        try {
            controller.initialize(videoSurface = null, headlessNullVo = true)
            assertTrue(controller.state.value.isInitialized)
            assertEquals(AudioSurroundMode.OFF, controller.state.value.surroundMode)
            assertEquals(AudioIsolationMode.OFF, controller.state.value.isolationMode)
            assertEquals("", controller.state.value.audioFilterChain)

            controller.setVolume(165)
            assertEquals(165, controller.state.value.volume)
            assertTrue(controller.state.value.audioFilterChain.contains("alimiter=limit=0.95:attack=5:release=50"))

            controller.setSurroundMode(AudioSurroundMode.HEADPHONE_SURROUND)
            controller.setIsolationMode(AudioIsolationMode.VOICE_FOCUS)
            val expectedChain = AudioProfileEngine.buildMpvAudioFilterChain(
                AudioSurroundMode.HEADPHONE_SURROUND,
                AudioIsolationMode.VOICE_FOCUS,
                165,
            )
            assertEquals(AudioSurroundMode.HEADPHONE_SURROUND, controller.state.value.surroundMode)
            assertEquals(AudioIsolationMode.VOICE_FOCUS, controller.state.value.isolationMode)
            assertEquals(expectedChain, controller.state.value.audioFilterChain)

            controller.loadUrl(wavFile.absolutePath)
            awaitCondition(timeoutMs = 6_000L, description = "headless MpvController plays wav with lavfi audio chain") {
                val s = controller.state.value
                s.errorMessage != null || (s.durationMs >= 4_000L && !s.isBuffering)
            }
            Thread.sleep(350L)

            val activeState = controller.state.value
            assertNull(activeState.errorMessage, "Expected no playback error with lavfi filters, logs=$logs")
            assertEquals(165, activeState.volume)
            assertEquals(expectedChain, activeState.audioFilterChain)

            // Switching to CINEMA_3D + MAX_ISOLATION and then resetting everything to OFF + 90% must succeed cleanly
            controller.setSurroundMode(AudioSurroundMode.CINEMA_3D)
            controller.setIsolationMode(AudioIsolationMode.MAX_ISOLATION)
            assertTrue(controller.state.value.audioFilterChain.contains("aecho="))
            Thread.sleep(200L)

            controller.setSurroundMode(AudioSurroundMode.OFF)
            controller.setIsolationMode(AudioIsolationMode.OFF)
            controller.setVolume(90)
            assertEquals(90, controller.state.value.volume)
            assertEquals("", controller.state.value.audioFilterChain)
            Thread.sleep(250L)
            assertNull(controller.state.value.errorMessage, "Expected no error after clearing lavfi chain, logs=$logs")
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun `WindowsAudioBridge detectActiveHeadphones and CoreAudio isolation roundtrip run safely`() {
        val detected = WindowsAudioBridge.detectActiveHeadphones()
        println("WindowsAudioBridge detected headphones: $detected")
        if (detected != null) {
            assertTrue(detected.name.isNotBlank())
            assertFalse(detected.name.startsWith("Port "))
            assertTrue(detected.isHeadphoneOrBluetooth)
        }
        // Safe idempotent no-op when no sessions were isolated
        WindowsAudioBridge.restoreAllApps()

        val isWin = System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)
        if (isWin) {
            try {
                // duckPercent = 100 preserves every session's current volume while verifying COM + JSON round-trip
                assertTrue(WindowsAudioBridge.setOtherAppsIsolated(isolate = true, duckPercent = 100))
                assertTrue(WindowsAudioBridge.setOtherAppsIsolated(isolate = false))
            } finally {
                WindowsAudioBridge.restoreAllApps()
            }
        } else {
            assertFalse(WindowsAudioBridge.setOtherAppsIsolated(isolate = true, duckPercent = 8))
        }
    }

    private fun awaitCondition(timeoutMs: Long, description: String, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(35L)
        }
        assertTrue(predicate(), "Timed out after ${timeoutMs}ms waiting for: $description")
    }

    private fun writeSyntheticWav(target: File, durationSeconds: Int, sampleRate: Int) {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val dataSize = durationSeconds * byteRate
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1.toShort()) // PCM
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        // Remaining data bytes are 0 (valid 16-bit PCM silence)
        target.writeBytes(buf.array())
    }
}
