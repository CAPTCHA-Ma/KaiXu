package com.kaixu.desktop

import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.sync.DesktopApi
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class DesktopRegistrationTest {
    @Test fun duplicateRegistrationThenVerifiedLoginAndOfflineRestart() = runBlocking<Unit> {
        val root = Files.createTempDirectory("kaixu-registration").toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val user = """{"id":"$ACCOUNT_A"}"""
        val tokens = """{"user":$user,"accessToken":"access","refreshToken":"refresh"}"""
        var rotation = 0
        server.createContext("/") { exchange ->
            val (status, data) = when (exchange.requestURI.path) {
                "/auth/register" -> {
                    val input = exchange.requestBody.bufferedReader().readText()
                    if ("used@example.org" in input) 409 to """{"code":"EMAIL_ALREADY_REGISTERED"}"""
                    else if ("displayName" in input && "deviceId" in input) 201 to tokens
                    else 400 to "{}"
                }
                "/auth/login" -> 200 to tokens
                "/auth/refresh" -> {
                    val body = exchange.requestBody.bufferedReader().readText()
                    when {
                        rotation == 0 -> { rotation++; 503 to "{}" }
                        (if (rotation == 1) "\"refresh\"" else "\"secret-$rotation\"") !in body -> 401 to "{}"
                        else -> {
                            rotation++
                            200 to tokens.replace("\"refresh\"", "\"secret-$rotation\"")
                        }
                    }
                }
                "/me" -> 200 to user
                "/auth/logout" -> 204 to ""
                else -> 503 to "{}"
            }
            exchange.sendResponseHeaders(status, if (status == 204) -1L else data.length.toLong())
            exchange.responseBody.use { it.write(data.toByteArray()) }
        }
        server.start()
        val api = DesktopApi("http://127.0.0.1:" + server.address.port)
        var host = DesktopAppContainer(root, api)
        suspend fun mounted(id: String?) = host.state.filterIsInstance<DesktopSpace>().first { it.context.accountId == id }
        try {
            withTimeout(20000) {
                mounted(null)
                withContext(Dispatchers.Main) { host.login("used@example.org", "password", "Tester") }
                assertTrue(host.accountStatus.first { it.error != null }.error!!.contains("邮箱已注册"))
                assertEquals(listOf("local"), root.list()?.toList())
                withContext(Dispatchers.Main) { host.login("new@example.org", "password", "Tester") }
                mounted(ACCOUNT_A).sources.tasks.createTask("draft")
                host.shutdown()
                host = DesktopAppContainer(root, api)
                assertEquals("draft", mounted(ACCOUNT_A).sources.tasks.listTasks().single().title)
                if (com.kaixu.desktop.sync.windowsProfile) {
                    host.accountStatus.first { it.result == com.kaixu.data.datasource.local.sync.SyncResult.UNAVAILABLE }
                    assertFalse(host.hasOnlineSession)
                    for (expected in 2..3) {
                        host.shutdown()
                        assertFalse(root.resolve("session.dat").readText().contains("refresh"))
                        host = DesktopAppContainer(root, api)
                        mounted(ACCOUNT_A)
                        host.accountStatus.first { !it.signingIn && host.hasOnlineSession }
                        assertEquals("secret-$expected", api.credentials(root)!!.load()!!.refresh)
                    }
                }
                withContext(Dispatchers.Main) { host.logout() }
                mounted(null)
                assertFalse(root.resolve("session.dat").exists())
                assertFalse(root.resolve("last-verified-account").exists())
                withContext(Dispatchers.Main) { host.login("new@example.org", "password") }
                assertEquals("draft", mounted(ACCOUNT_A).sources.tasks.listTasks().single().title)
            }
        } finally {
            host.shutdown()
            server.stop(0)
            root.deleteRecursively()
        }
    }
}
