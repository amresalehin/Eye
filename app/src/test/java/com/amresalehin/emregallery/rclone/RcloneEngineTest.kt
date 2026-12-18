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
    fun listEntries_sortsFoldersFirstThenAlphabetically() = runBlocking {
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
                    {"Path":"Photos/2026/b.jpg","Name":"b.jpg","Size":2048,"MimeType":"image/jpeg","ModTime":"2026-12-01T10:00:00Z","IsDir":false},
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
        assertEquals("Trips", entries[0].name)
        assertEquals("a.jpg", entries[1].name)
        assertEquals(1024L, entries[1].size)
        assertEquals("b.jpg", entries[2].name)
    }

    @Test
    fun syncAndJobStatus_parseAsyncJobIdAndProgress() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        RcloneNativeBridge.testTransportOverride = RcloneNativeBridge.RpcTransport { method, input ->
            val req = JSONObject(input)
            when (method) {
                "sync/copy" -> {
                    assertEquals("/storage/emulated/0/DCIM", req.getString("srcFs"))
                    assertEquals("cloud:Backup", req.getString("dstFs"))
                    assertTrue(req.getBoolean("_async"))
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

        val jobId = RcloneEngine.copy(ctx, "/storage/emulated/0/DCIM", "cloud:Backup", async = true).getOrThrow()
        assertEquals(42L, jobId)

        val status = RcloneEngine.getJobStatus(ctx, 42L).getOrThrow()
        assertTrue(status.finished)
        assertTrue(status.success)
        assertNull(status.error)
        assertEquals(3.5, status.durationSec, 0.001)

        val stats = RcloneEngine.getStats(ctx).getOrThrow()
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
