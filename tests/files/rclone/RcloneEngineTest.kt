package com.amresalehin.emregallery.files.rclone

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
        RcloneEngine.clearDirectoryCacheForTests(RuntimeEnvironment.getApplication())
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
    fun providerPresets_coverAllBundledServicesAndGoogleClientCredentials() {
        val types = RcloneProviderPresets.ALL.map { it.type }.toSet()
        val expectedCore = setOf(
            "drive", "onedrive", "dropbox", "googlephotos", "box", "pcloud", "yandex",
            "mega", "koofr", "s3", "b2", "webdav", "sftp", "ftp", "smb", "http",
            "crypt", "alias", "union", "combine", "chunker", "compress", "local", "memory"
        )
        assertEquals(expectedCore, types)

        val drive = RcloneProviderPresets.ALL.first { it.type == "drive" }
        assertTrue(drive.requiresOAuth)
        val driveFieldKeys = drive.fields.map { it.key }.toSet()
        assertTrue("client_id" in driveFieldKeys)
        assertTrue("client_secret" in driveFieldKeys)
        assertTrue("scope" in driveFieldKeys)

        val gphotos = RcloneProviderPresets.ALL.first { it.type == "googlephotos" }
        assertTrue(gphotos.requiresOAuth)
        assertTrue("client_id" in gphotos.fields.map { it.key })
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
            if (method == "config/create") {
                capturedMethod = method
                capturedPayload = input
            }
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
    fun interactiveOAuthFlow_stopsStaleServerAndReadsUrlFromOAuthStatus() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var oauthStopCalls = 0
        var openedUrl: String? = null

        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            val req = JSONObject(input)
            when (method) {
                "config/create" -> {
                    assertTrue(req.getJSONObject("opt").getBoolean("nonInteractive"))
                    RcloneRpcResult(
                        200,
                        """{"State":"*oauth-islocal,choose_type,,","Option":{"Name":"config_is_local","Type":"bool","Default":true}}"""
                    )
                }
                "config/oauthstop" -> {
                    oauthStopCalls++
                    RcloneRpcResult(200, "{}")
                }
                "config/update" -> {
                    if (req.optBoolean("_async", false)) {
                        assertEquals("true", req.getJSONObject("opt").getString("result"))
                        RcloneRpcResult(200, """{"jobid":77}""")
                    } else {
                        assertEquals("choose_type", req.getJSONObject("opt").getString("state"))
                        assertEquals("onedrive", req.getJSONObject("opt").getString("result"))
                        RcloneRpcResult(200, """{"State":""}""")
                    }
                }
                "config/oauthstatus" -> RcloneRpcResult(
                    200,
                    """{"status":"running","authUrl":"http://127.0.0.1:53682/auth?state=onedrive-xyz"}"""
                )
                "job/status" -> RcloneRpcResult(
                    200,
                    """
                    {
                      "id": 77,
                      "finished": true,
                      "success": true,
                      "output": {
                        "State": "choose_type",
                        "Option": {
                          "Name": "config_type",
                          "Help": "Type of connection",
                          "Type": "string",
                          "Exclusive": true,
                          "Examples": [
                            {"Value": "onedrive", "Help": "OneDrive Personal or Business"},
                            {"Value": "sharepoint", "Help": "Root Sharepoint site"}
                          ]
                        }
                      }
                    }
                    """.trimIndent()
                )
                else -> RcloneRpcResult(404, """{"error":"unexpected: $method"}""")
            }
        }

        val step1 = RcloneEngine.startInteractiveCreate(ctx, "my_onedrive", "onedrive").getOrThrow()
        assertTrue(step1.isOAuthLocalPrompt)

        val step2 = RcloneEngine.authorizeOAuthInBrowser(
            context = ctx,
            name = "my_onedrive",
            state = step1.state,
            onOpenAuthUrl = { openedUrl = it },
            pollIntervalMs = 10L
        ).getOrThrow()

        assertEquals(1, oauthStopCalls)
        assertEquals("http://127.0.0.1:53682/auth?state=onedrive-xyz", openedUrl)
        assertEquals("choose_type", step2.state)
        assertTrue(step2.exclusive)
        assertEquals(2, step2.examples.size)

        val finalStep = RcloneEngine.continueInteractiveConfig(
            context = ctx,
            name = "my_onedrive",
            state = step2.state,
            resultValue = "onedrive"
        ).getOrThrow()
        assertTrue(finalStep.isComplete)
    }

    @Test
    fun interactiveOAuthFlow_fallsBackToStdioCapturedUrlWhenOAuthStatusUnavailable() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var openedUrl: String? = null
        var drainCount = 0

        RcloneNativeBridge.testAuthUrlProvider = {
            drainCount++
            if (drainCount == 2) "http://localhost:53682/auth?state=dropbox-fallback" else null
        }

        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, _ ->
            when (method) {
                "config/oauthstop" -> RcloneRpcResult(200, "{}")
                "config/update" -> RcloneRpcResult(200, """{"jobid":88}""")
                "config/oauthstatus" -> RcloneRpcResult(200, """{"status":"stopped"}""")
                "job/status" -> RcloneRpcResult(
                    200,
                    """{"id":88,"finished":true,"success":true,"output":{"State":""}}"""
                )
                else -> RcloneRpcResult(404, """{"error":"unexpected"}""")
            }
        }

        val finalStep = RcloneEngine.authorizeOAuthInBrowser(
            context = ctx,
            name = "my_dropbox",
            state = "*oauth-islocal,,",
            onOpenAuthUrl = { openedUrl = it },
            pollIntervalMs = 10L
        ).getOrThrow()

        assertEquals("http://localhost:53682/auth?state=dropbox-fallback", openedUrl)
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

    @Test
    fun editMoveAndPublicLink_callExpectedRcMethods() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            val req = JSONObject(input)
            when (method) {
                "config/get" -> {
                    assertEquals("gdrive", req.getString("name"))
                    RcloneRpcResult(200, """{"type":"drive","scope":"drive","client_id":"abc","token":"secret"}""")
                }
                "config/update" -> {
                    assertEquals("gdrive", req.getString("name"))
                    assertEquals("drive.readonly", req.getJSONObject("parameters").getString("scope"))
                    RcloneRpcResult(200, "{}")
                }
                "operations/movefile" -> {
                    assertEquals("gdrive:", req.getString("srcFs"))
                    assertEquals("old.jpg", req.getString("srcRemote"))
                    assertEquals("new.jpg", req.getString("dstRemote"))
                    RcloneRpcResult(200, "{}")
                }
                "operations/publiclink" -> {
                    assertEquals("gdrive:", req.getString("fs"))
                    assertEquals("new.jpg", req.getString("remote"))
                    RcloneRpcResult(200, """{"url":"https://drive.google.com/file/d/123"}""")
                }
                else -> RcloneRpcResult(404, """{"error":"unexpected: $method"}""")
            }
        }

        val cfg = RcloneEngine.getRemoteConfig(ctx, "gdrive").getOrThrow()
        assertEquals("drive", cfg["scope"])
        assertEquals("abc", cfg["client_id"])
        assertFalse(cfg.containsKey("token"))

        assertTrue(RcloneEngine.updateRemote(ctx, "gdrive", mapOf("scope" to "drive.readonly")).isSuccess)
        assertTrue(RcloneEngine.moveFile(ctx, "gdrive:", "old.jpg", "gdrive:", "new.jpg").isSuccess)
        val link = RcloneEngine.publicLink(ctx, "gdrive", "new.jpg").getOrThrow()
        assertEquals("https://drive.google.com/file/d/123", link)
    }

    @Test
    fun savedTasks_roundTripSerialization() {
        val tasks = listOf(
            RcloneSavedTask(
                id = "t1",
                title = "DCIM Backup",
                remoteName = "onedrive",
                remotePath = "Camera",
                localPath = "/storage/emulated/0/DCIM",
                mode = RcloneTransferMode.SYNC,
                direction = RcloneTaskDirection.UPLOAD,
                bisyncResync = false
            )
        )
        val json = RcloneEngine.serializeSavedTasks(tasks)
        val parsed = RcloneEngine.parseSavedTasks(json)
        assertEquals(tasks, parsed)
    }

    @Test
    fun mergeRcloneConfigs_updatesMatchingAndPreservesOthers() {
        val existing = """
            [gdrive]
            type = drive
            token = old_token

            [nas]
            type = sftp
            host = 192.168.1.10
        """.trimIndent()
        val incoming = """
            [gdrive]
            type = drive
            token = new_token

            [onedrive]
            type = onedrive
            drive_type = personal
        """.trimIndent()

        val merged = RcloneEngine.mergeRcloneConfigs(existing, incoming)
        val sections = RcloneEngine.parseConfigSectionNames(merged)
        assertEquals(listOf("gdrive", "nas", "onedrive"), sections)
        assertTrue(merged.contains("token = new_token"))
        assertFalse(merged.contains("token = old_token"))
        assertTrue(merged.contains("host = 192.168.1.10"))
    }

    @Test
    fun backupZip_roundTripsConfigAndTasks() {
        val conf = "[gdrive]\ntype = drive\n"
        val tasks = listOf(
            RcloneSavedTask(
                id = "t-zip-1",
                title = "Camera Sync",
                remoteName = "gdrive",
                remotePath = "Camera",
                localPath = "/storage/emulated/0/DCIM",
                mode = RcloneTransferMode.SYNC,
                direction = RcloneTaskDirection.UPLOAD
            )
        )
        val zipBytes = RcloneEngine.buildBackupZipBytes(conf, tasks)
        val parsed = RcloneEngine.parseImportedBytes(zipBytes).getOrThrow()
        assertTrue(parsed.isZipBackup)
        assertEquals(conf, parsed.configText)
        assertEquals(tasks, parsed.savedTasks)
    }

    @Test
    fun isOAuthLoopbackCallbackUrl_distinguishesAuthStartFromCallback() {
        val authUrl = "http://127.0.0.1:53682/auth?state=abc123"
        assertFalse(RcloneEngine.isOAuthLoopbackCallbackUrl(authUrl, authUrl))
        assertFalse(RcloneEngine.isOAuthLoopbackCallbackUrl("https://accounts.google.com/o/oauth2/auth?code=123", authUrl))
        assertFalse(RcloneEngine.isOAuthLoopbackCallbackUrl("http://127.0.0.1:53682/", authUrl))
        assertTrue(RcloneEngine.isOAuthLoopbackCallbackUrl("http://127.0.0.1:53682/?code=4/0Af&state=abc123", authUrl))
        assertTrue(RcloneEngine.isOAuthLoopbackCallbackUrl("http://localhost:53682/?state=abc123&code=xyz", authUrl))
        assertTrue(RcloneEngine.isOAuthLoopbackCallbackUrl("http://127.0.0.1:53682/?error=access_denied&state=abc123", authUrl))
        assertFalse(RcloneEngine.isOAuthLoopbackCallbackUrl("http://127.0.0.1:9999/?code=4/0Af&state=abc123", authUrl))
    }

    @Test
    fun authorizeOAuthInBrowser_recoversWhenJobExpiresAfterTokenSaved() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var openedUrl: String? = null
        var statusPolls = 0

        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, _ ->
            when (method) {
                "config/oauthstop" -> RcloneRpcResult(200, "{}")
                "config/update" -> RcloneRpcResult(200, """{"jobid":91}""")
                "config/oauthstatus" -> RcloneRpcResult(
                    200,
                    """{"status":"running","authUrl":"http://127.0.0.1:53682/auth?state=gdrive-1"}"""
                )
                "job/status" -> {
                    statusPolls++
                    if (statusPolls == 1) {
                        RcloneRpcResult(200, """{"id":91,"finished":false,"success":false}""")
                    } else {
                        RcloneRpcResult(404, """{"error":"job not found"}""")
                    }
                }
                "config/get" -> RcloneRpcResult(
                    200,
                    """{"type":"drive","token":"{\"access_token\":\"ya29.valid\"}"}"""
                )
                else -> RcloneRpcResult(404, """{"error":"unexpected: $method"}""")
            }
        }

        val step = RcloneEngine.authorizeOAuthInBrowser(
            context = ctx,
            name = "my_drive",
            state = "*oauth-islocal,,",
            onOpenAuthUrl = { openedUrl = it },
            pollIntervalMs = 10L,
            postCallbackGraceMs = 20L
        ).getOrThrow()

        assertEquals("http://127.0.0.1:53682/auth?state=gdrive-1", openedUrl)
        assertTrue(step.isComplete)
    }

    @Test
    fun authorizeOAuthInBrowser_completesWhenOAuthServerStopsAndTokenExists() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var oauthStatusCalls = 0
        var callbackHit = false

        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, _ ->
            when (method) {
                "config/oauthstop" -> RcloneRpcResult(200, "{}")
                "config/update" -> RcloneRpcResult(200, """{"jobid":92}""")
                "config/oauthstatus" -> {
                    oauthStatusCalls++
                    if (oauthStatusCalls == 1) {
                        RcloneRpcResult(
                            200,
                            """{"status":"running","authUrl":"http://127.0.0.1:53682/auth?state=box-1"}"""
                        )
                    } else {
                        callbackHit = true
                        RcloneRpcResult(200, """{"status":"stopped"}""")
                    }
                }
                "job/status" -> RcloneRpcResult(200, """{"id":92,"finished":false,"success":false}""")
                "config/get" -> RcloneRpcResult(
                    200,
                    """{"type":"box","token":"{\"access_token\":\"box-token-123\"}"}"""
                )
                else -> RcloneRpcResult(404, """{"error":"unexpected: $method"}""")
            }
        }

        val step = RcloneEngine.authorizeOAuthInBrowser(
            context = ctx,
            name = "my_box",
            state = "*oauth-islocal,,",
            onOpenAuthUrl = { },
            hasCallbackCompleted = { callbackHit },
            pollIntervalMs = 10L,
            postCallbackGraceMs = 20L
        ).getOrThrow()

        assertTrue(callbackHit)
        assertTrue(step.isComplete)
    }

    @Test
    fun oauthClientCredentials_saveLoadAndClearPerProvider() {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneEngine.clearOAuthClientCredentials(ctx, "drive")
        assertEquals("" to "", RcloneEngine.loadOAuthClientCredentials(ctx, "drive"))

        RcloneEngine.saveOAuthClientCredentials(ctx, "drive", " my-client-id ", " my-secret ")
        assertEquals("my-client-id" to "my-secret", RcloneEngine.loadOAuthClientCredentials(ctx, "drive"))
        assertEquals("" to "", RcloneEngine.loadOAuthClientCredentials(ctx, "onedrive"))

        RcloneEngine.clearOAuthClientCredentials(ctx, "drive")
        assertEquals("" to "", RcloneEngine.loadOAuthClientCredentials(ctx, "drive"))
    }

    @Test
    fun updateRemote_skipsBlankObscuredPasswordsAndStartInteractiveUpdateRequestsReauth() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var lastParams: JSONObject? = null
        var lastOpt: JSONObject? = null

        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            if (method == "config/setpath" || method == "fscache/clear") {
                return@RpcTransport RcloneRpcResult(200, "{}")
            }
            assertEquals("config/update", method)
            val req = JSONObject(input)
            lastParams = req.getJSONObject("parameters")
            lastOpt = req.getJSONObject("opt")
            RcloneRpcResult(200, """{"State":"*oauth-islocal,,","Option":{"Name":"config_is_local","Type":"bool"}}""")
        }

        assertTrue(
            RcloneEngine.updateRemote(
                ctx,
                "my_sftp",
                mapOf("host" to "10.0.0.5", "pass" to "   ", "password" to "")
            ).isSuccess
        )
        assertEquals("10.0.0.5", lastParams?.optString("host"))
        assertFalse(lastParams?.has("pass") == true)
        assertFalse(lastParams?.has("password") == true)

        val step = RcloneEngine.startInteractiveUpdate(
            ctx,
            "my_drive",
            mapOf("client_id" to "cid-1", "client_secret" to "sec-1")
        ).getOrThrow()
        assertTrue(lastOpt?.optBoolean("all", false) == true)
        assertTrue(lastOpt?.optBoolean("nonInteractive", false) == true)
        assertTrue(step.isOAuthLocalPrompt)
    }

    @Test
    fun listRemotes_reloadsConfigFromDiskWhenInitialRpcReturnsEmpty() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.configFile(ctx).apply {
            parentFile?.mkdirs()
            writeText("[gdrive]\ntype = drive\n", Charsets.UTF_8)
        }
        var setPathCalled = false
        var listCalls = 0
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            when (method) {
                "config/listremotes" -> {
                    listCalls++
                    if (setPathCalled) {
                        RcloneRpcResult(200, """{"remotes":["gdrive"]}""")
                    } else {
                        RcloneRpcResult(200, """{"remotes":[]}""")
                    }
                }
                "config/dump" -> {
                    if (setPathCalled) {
                        RcloneRpcResult(200, """{"gdrive":{"type":"drive"}}""")
                    } else {
                        RcloneRpcResult(200, "{}")
                    }
                }
                "config/setpath" -> {
                    assertTrue(JSONObject(input).getString("path").endsWith("rclone.conf"))
                    setPathCalled = true
                    RcloneRpcResult(200, "{}")
                }
                "fscache/clear" -> RcloneRpcResult(200, "{}")
                else -> RcloneRpcResult(404, """{"error":"unexpected: $method"}""")
            }
        }

        val remotes = RcloneEngine.listRemotes(ctx).getOrThrow()
        assertTrue(setPathCalled)
        assertEquals(2, listCalls)
        assertEquals(1, remotes.size)
        assertEquals("gdrive", remotes[0].name)
        assertEquals("drive", remotes[0].type)
    }

    @Test
    fun listEntries_cachesDirectoryListingsAndInvalidatesOnMutation() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        var listCalls = 0
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, _ ->
            when (method) {
                "operations/list" -> {
                    listCalls++
                    RcloneRpcResult(
                        200,
                        """{"list":[{"Path":"a.jpg","Name":"a.jpg","Size":512,"MimeType":"image/jpeg","ModTime":"2026-12-01T10:00:00Z","IsDir":false}]}"""
                    )
                }
                "operations/mkdir" -> RcloneRpcResult(200, "{}")
                else -> RcloneRpcResult(404, """{"error":"unexpected: $method"}""")
            }
        }

        val first = RcloneEngine.listEntries(ctx, "cloud", "").getOrThrow()
        val second = RcloneEngine.listEntries(ctx, "cloud", "").getOrThrow()
        assertEquals(1, listCalls)
        assertEquals(first, second)
        assertNotNull(RcloneEngine.getCachedEntries("cloud", ""))

        // Force refresh bypasses cache
        RcloneEngine.listEntries(ctx, "cloud", "", forceRefresh = true).getOrThrow()
        assertEquals(2, listCalls)

        // Mutation invalidates parent directory cache
        RcloneEngine.mkdir(ctx, "cloud", "NewFolder").getOrThrow()
        assertNull(RcloneEngine.getCachedEntries("cloud", ""))
        RcloneEngine.listEntries(ctx, "cloud", "").getOrThrow()
        assertEquals(3, listCalls)
    }

    @Test
    fun parseEntries_handlesFourByteEmojiAndLargeListings() {
        val sb = StringBuilder()
        sb.append("{\"list\":[")
        for (i in 0 until 1500) {
            if (i > 0) sb.append(',')
            sb.append("{\"Path\":\"Trips/📷_photo_")
            sb.append(i)
            sb.append(".jpg\",\"Name\":\"📷_photo_")
            sb.append(i)
            sb.append(".jpg\",\"Size\":1024,\"MimeType\":\"image/jpeg\",\"ModTime\":\"2026-12-01T10:00:00Z\",\"IsDir\":false}")
        }
        sb.append("]}")
        val parsed = RcloneEngine.parseEntries(sb.toString().toByteArray(Charsets.UTF_8))
        assertEquals(1500, parsed.size)
        assertTrue(parsed.first().name.startsWith("📷_photo_"))
    }

    @Test
    fun directoryCache_persistsToDiskAcrossFreshLaunchAndInvalidates() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, _ ->
            when (method) {
                "operations/list" -> RcloneRpcResult(
                    200,
                    """{"list":[{"Path":"Docs/report.pdf","Name":"report.pdf","Size":4096,"MimeType":"application/pdf","ModTime":"2026-12-10T10:00:00Z","IsDir":false}]}"""
                )
                else -> RcloneRpcResult(404, """{"error":"unexpected: $method"}""")
            }
        }

        val fetched = RcloneEngine.listEntries(ctx, "gdrive", "Docs").getOrThrow()
        assertEquals(1, fetched.size)

        // Simulate fresh launch by clearing only in-memory cache (context = null)
        RcloneEngine.clearDirectoryCacheForTests(context = null)
        assertNull(RcloneEngine.getCachedEntries("gdrive", "Docs", context = null))

        // Hydrate from disk cache on fresh launch
        val hydrated = RcloneEngine.getCachedEntries("gdrive", "Docs", context = ctx)
        assertNotNull(hydrated)
        assertEquals(1, hydrated!!.entries.size)
        assertEquals("report.pdf", hydrated.entries[0].name)

        // Disk invalidation removes persisted cache too
        RcloneEngine.invalidateDirectoryCache("gdrive", "Docs", context = ctx)
        RcloneEngine.clearDirectoryCacheForTests(context = null)
        assertNull(RcloneEngine.getCachedEntries("gdrive", "Docs", context = ctx))
    }

    @Test
    fun listEntries_sendsFastListOptAndPrefetchesSubdirectories() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val seenCalls = mutableListOf<Pair<String, JSONObject>>()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            val obj = JSONObject(input)
            seenCalls.add(method to obj)
            when (method) {
                "operations/list" -> {
                    val remote = obj.optString("remote")
                    when (remote) {
                        "" -> RcloneRpcResult(
                            200,
                            """{"list":[{"Path":"Photos","Name":"Photos","Size":-1,"IsDir":true},{"Path":"Docs","Name":"Docs","Size":-1,"IsDir":true},{"Path":"readme.txt","Name":"readme.txt","Size":12,"IsDir":false}]}"""
                        )
                        "Photos" -> RcloneRpcResult(
                            200,
                            """{"list":[{"Path":"Photos/a.jpg","Name":"a.jpg","Size":100,"ModTime":"2026-12-10T10:00:00Z","IsDir":false}]}"""
                        )
                        "Docs" -> RcloneRpcResult(
                            200,
                            """{"list":[{"Path":"Docs/b.pdf","Name":"b.pdf","Size":200,"IsDir":false}]}"""
                        )
                        else -> RcloneRpcResult(200, """{"list":[]}""")
                    }
                }
                else -> RcloneRpcResult(404, """{"error":"unexpected: $method"}""")
            }
        }

        // Default fast listing passes recurse=false, noMimeType=true, noModTime=true
        val rootEntries = RcloneEngine.listEntries(ctx, "gdrive", "").getOrThrow()
        assertEquals(3, rootEntries.size)
        val firstOpt = seenCalls.first().second.getJSONObject("opt")
        assertFalse(firstOpt.getBoolean("recurse"))
        assertTrue(firstOpt.getBoolean("noMimeType"))
        assertTrue(firstOpt.getBoolean("noModTime"))

        // Prefetch warms child folders into cache
        RcloneEngine.prefetchSubdirectories(ctx, "gdrive", rootEntries)
        assertNotNull(RcloneEngine.getCachedEntries("gdrive", "Photos"))
        assertNotNull(RcloneEngine.getCachedEntries("gdrive", "Docs"))

        // Requesting modTime sets noModTime=false
        RcloneEngine.listEntries(ctx, "gdrive", "Photos", forceRefresh = true, includeModTime = true).getOrThrow()
        val lastOpt = seenCalls.last().second.getJSONObject("opt")
        assertFalse(lastOpt.getBoolean("noModTime"))
        assertTrue(lastOpt.getBoolean("noMimeType"))
    }

    @Test
    fun jsonNullFields_doNotBecomeLiteralNullStrings() {
        val step = RcloneEngine.parseConfigStep(
            """{"State":null,"Error":null,"Option":{"Name":"opt1","Help":null,"Type":null,"DefaultStr":null,"Default":null}}"""
        )
        assertTrue(step.isComplete)
        assertEquals("", step.error)
        assertEquals("", step.defaultValue)
        assertEquals("string", step.optionType)

        val job = RcloneEngine.parseJobStatus(
            55L,
            """{"id":55,"finished":true,"success":true,"error":null}"""
        )
        assertNull(job.error)

        val oauth = RcloneEngine.parseOAuthStatus("""{"status":"stopped","authUrl":null}""")
        assertNotNull(oauth)
        assertFalse(oauth!!.running)
        assertNull(oauth.authUrl)
    }

    @Test
    fun extractOAuthCallbackError_detectsDeniedCallbackOnly() {
        val authUrl = "http://127.0.0.1:53682/auth?state=abc123"
        assertNull(RcloneEngine.extractOAuthCallbackError("http://127.0.0.1:53682/?code=xyz&state=abc123", authUrl))
        assertEquals(
            "access_denied",
            RcloneEngine.extractOAuthCallbackError("http://127.0.0.1:53682/?error=access_denied&state=abc123", authUrl)
        )
        assertEquals(
            "access_denied: User declined",
            RcloneEngine.extractOAuthCallbackError(
                "http://127.0.0.1:53682/?error=access_denied&error_description=User%20declined",
                authUrl
            )
        )
    }

    @Test
    fun deleteRemote_clearsFsCacheAfterDelete() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val methods = mutableListOf<String>()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, _ ->
            methods.add(method)
            RcloneRpcResult(200, "{}")
        }

        assertTrue(RcloneEngine.deleteRemote(ctx, "old_remote").isSuccess)
        assertTrue("config/delete" in methods)
        assertTrue("fscache/clear" in methods)
    }
}
