package com.amresalehin.emregallery.rclone

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcloneEngineTest {

    @After
    fun tearDown() {
        RcloneNativeBridge.testTransportOverride = null
        RcloneNativeBridge.testAuthUrlProvider = null
        RcloneServeManager.resetForTests()
    }

    @Test
    fun remoteNameValidation_enforcesSafeNames() {
        assertTrue(RcloneEngine.isValidRemoteName("gdrive"))
        assertTrue(RcloneEngine.isValidRemoteName("b2_backup-01.eu"))
        assertFalse(RcloneEngine.isValidRemoteName(""))
        assertFalse(RcloneEngine.isValidRemoteName("   "))
        assertFalse(RcloneEngine.isValidRemoteName("-leadingdash"))
        assertFalse(RcloneEngine.isValidRemoteName("bad:name"))
        assertFalse(RcloneEngine.isValidRemoteName("bad/name"))
        assertFalse(RcloneEngine.isValidRemoteName("has space"))
    }

    @Test
    fun getVersion_parsesCoreVersionResponse() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, _ ->
            assertEquals("core/version", method)
            RcloneRpcResult(
                status = 200,
                output = """{"version":"v1.76.1","goVersion":"go1.27.5","os":"android","arch":"arm64"}"""
            )
        }

        val info = RcloneEngine.getVersion(ctx)
        assertNotNull(info)
        assertEquals("v1.76.1", info!!.version)
        assertEquals("go1.27.5", info.goVersion)
        assertEquals("android", info.os)
        assertEquals("arm64", info.arch)
    }

    @Test
    fun listRemotes_combinesListRemotesAndConfigDump() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, _ ->
            when (method) {
                "config/listremotes" -> RcloneRpcResult(
                    status = 200,
                    output = """{"remotes":["zeta","alpha"]}"""
                )
                "config/dump" -> RcloneRpcResult(
                    status = 200,
                    output = """{"alpha":{"type":"s3"},"zeta":{"type":"sftp"}}"""
                )
                else -> RcloneRpcResult(404, """{"error":"unknown method"}""")
            }
        }

        val remotes = RcloneEngine.listRemotes(ctx).getOrThrow()
        assertEquals(2, remotes.size)
        assertEquals("alpha", remotes[0].name)
        assertEquals("s3", remotes[0].type)
        assertEquals("zeta", remotes[1].name)
        assertEquals("sftp", remotes[1].type)
    }

    @Test
    fun createRemote_sendsObscureOptionAndTrimsFields() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var capturedMethod = ""
        var capturedPayload = ""
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            capturedMethod = method
            capturedPayload = input
            RcloneRpcResult(200, "{}")
        }

        val res = RcloneEngine.createRemote(
            context = ctx,
            name = "nas_sftp",
            type = "sftp",
            parameters = mapOf("host" to " 192.168.1.50 ", "user" to "amre", "empty" to "   ")
        )
        assertTrue(res.isSuccess)
        assertEquals("config/create", capturedMethod)

        val json = JSONObject(capturedPayload)
        assertEquals("nas_sftp", json.getString("name"))
        assertEquals("sftp", json.getString("type"))
        assertTrue(json.getJSONObject("opt").getBoolean("obscure"))
        val params = json.getJSONObject("parameters")
        assertEquals("192.168.1.50", params.getString("host"))
        assertEquals("amre", params.getString("user"))
        assertFalse(params.has("empty"))
    }

    @Test
    fun interactiveOAuthFlow_capturesBrowserUrlAndCompletes() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var statusPollCount = 0
        var authUrlDelivered = false
        var openedUrl: String? = null

        RcloneNativeBridge.testAuthUrlProvider = {
            if (!authUrlDelivered && statusPollCount >= 0) {
                authUrlDelivered = true
                "http://127.0.0.1:53682/auth?state=test-token-123"
            } else null
        }

        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            val req = JSONObject(input)
            when (method) {
                "config/create" -> {
                    assertTrue(req.getJSONObject("opt").getBoolean("nonInteractive"))
                    RcloneRpcResult(
                        200,
                        """{"State":"*oauth-islocal,teamdrive,,","Option":{"Name":"config_is_local","Type":"bool","Default":true}}"""
                    )
                }
                "config/update" -> {
                    assertTrue(req.getBoolean("_async"))
                    assertEquals("true", req.getJSONObject("opt").getString("result"))
                    RcloneRpcResult(200, """{"jobid":77}""")
                }
                "job/status" -> {
                    statusPollCount++
                    RcloneRpcResult(
                        200,
                        """{"id":77,"finished":true,"success":true,"output":{"State":""}}"""
                    )
                }
                else -> RcloneRpcResult(404, """{"error":"unexpected"}""")
            }
        }

        val step1 = RcloneEngine.startInteractiveCreate(ctx, "my_gdrive", "drive").getOrThrow()
        assertTrue(step1.isOAuthLocalPrompt)

        // Drain happens first, so reset delivery flag after startInteractiveCreate
        authUrlDelivered = false
        var drainCount = 0
        RcloneNativeBridge.testAuthUrlProvider = {
            drainCount++
            if (drainCount == 2) "http://127.0.0.1:53682/auth?state=test-token-123" else null
        }

        val finalStep = RcloneEngine.authorizeOAuthInBrowser(
            context = ctx,
            name = "my_gdrive",
            state = step1.state,
            onOpenAuthUrl = { openedUrl = it },
            pollIntervalMs = 10L
        ).getOrThrow()

        assertEquals("http://127.0.0.1:53682/auth?state=test-token-123", openedUrl)
        assertTrue(finalStep.isComplete)
    }

    @Test
    fun listEntries_sortsFoldersFirstAndDetectsStreamableMedia() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            assertEquals("operations/list", method)
            val req = JSONObject(input)
            assertEquals("cloud:", req.getString("fs"))
            assertEquals("Photos/2026", req.getString("remote"))
            RcloneRpcResult(
                status = 200,
                output = """
                {
                  "list": [
                    {"Path":"Photos/2026/clip.mp4","Name":"clip.mp4","Size":2048,"MimeType":"video/mp4","ModTime":"2026-12-01T10:00:00Z","IsDir":false},
                    {"Path":"Photos/2026/Trips","Name":"Trips","Size":-1,"MimeType":"inode/directory","ModTime":"2026-12-01T10:00:00Z","IsDir":true},
                    {"Path":"Photos/2026/a.jpg","Name":"a.jpg","Size":1024,"MimeType":"image/jpeg","ModTime":"2026-12-01T10:00:00Z","IsDir":false}
                  ]
                }
                """.trimIndent()
            )
        }

        val entries = RcloneEngine.listEntries(ctx, "cloud:", "/Photos/2026/").getOrThrow()
        assertEquals(3, entries.size)
        assertTrue(entries[0].isDir)
        assertFalse(entries[0].isStreamableMedia)
        assertTrue(entries[1].isImage)
        assertTrue(entries[1].isStreamableMedia)
        assertTrue(entries[2].isVideo)
        assertTrue(entries[2].isStreamableMedia)
    }

    @Test
    fun serveManager_startsReusesEncodesAndStopsHttpServer() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var startCalls = 0
        var stopCalls = 0
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            val req = JSONObject(input)
            when (method) {
                "serve/start" -> {
                    startCalls++
                    assertEquals("http", req.getString("type"))
                    assertEquals("gdrive:", req.getString("fs"))
                    assertEquals("127.0.0.1:0", req.getString("addr"))
                    RcloneRpcResult(200, """{"id":"http-abc","addr":"127.0.0.1:45123"}""")
                }
                "serve/stop" -> {
                    stopCalls++
                    assertEquals("http-abc", req.getString("id"))
                    RcloneRpcResult(200, "{}")
                }
                else -> RcloneRpcResult(404, """{"error":"unexpected"}""")
            }
        }

        val s1 = RcloneServeManager.ensureHttpServer(ctx, "gdrive").getOrThrow()
        val s2 = RcloneServeManager.ensureHttpServer(ctx, "gdrive:").getOrThrow()
        assertEquals(1, startCalls)
        assertEquals(s1.id, s2.id)

        val entry = RcloneEntry(
            path = "My Trips/Kolkata 2026/clip 1.mp4",
            name = "clip 1.mp4",
            size = 9_000_000L,
            mimeType = "video/mp4",
            modTime = "2026-12-10T12:00:00Z",
            isDir = false
        )
        val mediaItem = RcloneServeManager.toStreamMediaItem(s1, entry)
        assertEquals("http://127.0.0.1:45123/My%20Trips/Kolkata%202026/clip%201.mp4", mediaItem.uri)
        assertTrue(mediaItem.isVideo)

        RcloneServeManager.stopRemoteServer(ctx, "gdrive").getOrThrow()
        assertEquals(1, stopCalls)
        assertTrue(RcloneServeManager.servers.value.isEmpty())
    }

    @Test
    fun bisyncAndJobStatus_parseAsyncJobIdAndProgress() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            val req = JSONObject(input)
            when (method) {
                "sync/bisync" -> {
                    assertEquals("/storage/emulated/0/DCIM", req.getString("path1"))
                    assertEquals("cloud:Backup", req.getString("path2"))
                    assertTrue(req.getBoolean("resync"))
                    assertTrue(req.getBoolean("_async"))
                    assertEquals("grp-1", req.getString("_group"))
                    RcloneRpcResult(200, """{"jobid":42}""")
                }
                "job/status" -> {
                    assertEquals(42L, req.getLong("jobid"))
                    RcloneRpcResult(200, """{"id":42,"finished":true,"success":true,"duration":3.5}""")
                }
                "core/stats" -> RcloneRpcResult(
                    200,
                    """{"bytes":5120,"totalBytes":10240,"speed":1024.0,"transfers":1,"totalTransfers":2,"errors":0,"eta":5}"""
                )
                else -> RcloneRpcResult(404, """{"error":"unexpected"}""")
            }
        }

        val jobId = RcloneEngine.bisync(
            context = ctx,
            path1 = "/storage/emulated/0/DCIM",
            path2 = "cloud:Backup",
            resync = true,
            async = true,
            group = "grp-1"
        ).getOrThrow()
        assertEquals(42L, jobId)

        val status = RcloneEngine.getJobStatus(ctx, 42L).getOrThrow()
        assertTrue(status.finished)
        assertTrue(status.success)
        assertNull(status.error)
        assertEquals(3.5, status.durationSec, 0.001)

        val stats = RcloneEngine.getStats(ctx, "grp-1").getOrThrow()
        assertEquals(5120L, stats.bytes)
        assertEquals(10240L, stats.totalBytes)
        assertEquals(5L, stats.etaSec)
    }

    @Test
    fun errorResponse_propagatesRcloneErrorMessage() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { _, _ ->
            RcloneRpcResult(500, """{"error":"didn't find section in config file"}""")
        }

        val res = RcloneEngine.listEntries(ctx, "missing")
        assertTrue(res.isFailure)
        assertEquals("didn't find section in config file", res.exceptionOrNull()?.message)
    }

    @Test
    fun configTextReadWrite_roundTripsInAppFilesDir() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val sample = "[demo]\ntype = local\n"
        val saved = RcloneEngine.writeConfigText(ctx, sample).getOrThrow()
        assertTrue(saved.isFile)
        assertEquals(sample, RcloneEngine.readConfigText(ctx))
    }
}
