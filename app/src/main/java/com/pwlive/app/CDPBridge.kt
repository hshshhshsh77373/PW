package com.pwlive.app

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal class CDPBridge(
    private val allowedWebSocketOrigin: String,
    private val accessToken: String
) {
    companion object {
        private const val TAG = "CDPBridge"
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val HEADER_READ_TIMEOUT_MS = 5_000
        private val HEADER_END = byteArrayOf(13, 10, 13, 10)
        private val HEADER_CHARSET = StandardCharsets.ISO_8859_1
    }

    private enum class ListenerKind { HTTP, WEB_SOCKET }

    private val running = AtomicBoolean(false)
    private val clients = Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())
    private val localSockets =
        Collections.newSetFromMap(ConcurrentHashMap<LocalSocket, Boolean>())
    private var httpServer: ServerSocket? = null
    private var webSocketServer: ServerSocket? = null
    private val socketName = "webview_devtools_remote_${Process.myPid()}"

    val httpPort: Int
        get() = checkNotNull(httpServer) { "CDP bridge has not started" }.localPort

    val webSocketPort: Int
        get() = checkNotNull(webSocketServer) { "CDP bridge has not started" }.localPort

    fun start() {
        check(!running.get()) { "CDP bridge is already running" }
        val http = createLoopbackServer()
        try {
            val webSocket = createLoopbackServer()
            httpServer = http
            webSocketServer = webSocket
            running.set(true)
            acceptConnections(http, ListenerKind.HTTP, "cdp-http")
            acceptConnections(webSocket, ListenerKind.WEB_SOCKET, "cdp-ws")
        } catch (exception: Exception) {
            runCatching { http.close() }
            throw exception
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { httpServer?.close() }
        runCatching { webSocketServer?.close() }
        clients.toList().forEach { runCatching { it.close() } }
        localSockets.toList().forEach { runCatching { it.close() } }
        clients.clear()
        localSockets.clear()
        httpServer = null
        webSocketServer = null
    }

    private fun createLoopbackServer(): ServerSocket =
        ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        }

    private fun acceptConnections(
        server: ServerSocket,
        listenerKind: ListenerKind,
        threadName: String
    ) {
        thread(name = threadName, isDaemon = true) {
            while (running.get()) {
                try {
                    val client = server.accept()
                    clients.add(client)
                    if (!running.get()) {
                        clients.remove(client)
                        client.close()
                        break
                    }
                    thread(name = "$threadName-connection", isDaemon = true) {
                        proxyConnection(client, listenerKind)
                    }
                } catch (exception: SocketException) {
                    if (running.get()) Log.e(TAG, "CDP accept failed", exception)
                    break
                } catch (exception: IOException) {
                    if (running.get()) Log.e(TAG, "CDP accept failed", exception)
                    break
                }
            }
        }
    }

    private fun proxyConnection(client: Socket, listenerKind: ListenerKind) {
        var local: LocalSocket? = null
        try {
            client.soTimeout = HEADER_READ_TIMEOUT_MS
            val clientInput = client.getInputStream()
            val requestHeaders = readHeaders(clientInput)
            if (!isAllowedRequest(requestHeaders, listenerKind)) {
                Log.w(
                    TAG,
                    "Rejected ${listenerKind.name} request: " +
                        requestPath(requestHeaders)
                )
                client.getOutputStream().write(
                    "HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                        .toByteArray(HEADER_CHARSET)
                )
                return
            }
            Log.d(TAG, "Accepted ${listenerKind.name} request: ${requestPath(requestHeaders)}")
            client.soTimeout = 0

            val socket = LocalSocket()
            local = socket
            socket.connect(
                LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT)
            )
            localSockets.add(socket)
            if (!running.get()) return

            val localInput = socket.inputStream
            val localOutput = socket.outputStream
            val clientOutput = client.getOutputStream()

            localOutput.write(stripBridgeMetadata(requestHeaders))
            localOutput.flush()

            val clientToWebView = thread(name = "cdp-client-to-webview", isDaemon = true) {
                copyStream(clientInput, localOutput)
                runCatching { socket.shutdownOutput() }
            }
            val webViewToClient = thread(name = "cdp-webview-to-client", isDaemon = true) {
                copyStream(localInput, clientOutput)
                runCatching { client.shutdownOutput() }
            }
            clientToWebView.join()
            webViewToClient.join()
        } catch (exception: Exception) {
            if (running.get()) Log.e(TAG, "CDP proxy connection failed", exception)
        } finally {
            clients.remove(client)
            local?.let {
                localSockets.remove(it)
                runCatching { it.close() }
            }
            runCatching { client.close() }
        }
    }

    private fun isAllowedRequest(headers: ByteArray, listenerKind: ListenerKind): Boolean {
        val lines = String(headers, HEADER_CHARSET).removeSuffix("\r\n\r\n").split("\r\n")
        val requestParts = lines.firstOrNull()?.split(' ') ?: return false
        if (requestParts.size < 2 || requestParts[0] != "GET") return false
        val target = requestParts[1]
        val path = target.substringBefore('?')
        val token = target.substringAfter('?', "")
            .split('&')
            .firstOrNull { it.substringBefore('=') == "token" }
            ?.substringAfter('=', "")
        val origin = lines.drop(1)
            .firstOrNull { it.startsWith("Origin:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()

        return when (listenerKind) {
            ListenerKind.HTTP ->
                origin == null &&
                    path in setOf("/json", "/json/list", "/json/version") &&
                    token == accessToken
            ListenerKind.WEB_SOCKET ->
                origin == allowedWebSocketOrigin &&
                    token == accessToken &&
                    path.startsWith("/devtools/page/") &&
                    lines.any {
                        it.startsWith("Upgrade:", ignoreCase = true) &&
                            it.substringAfter(':').trim().equals("websocket", ignoreCase = true)
                    }
        }
    }

    private fun readHeaders(input: java.io.InputStream): ByteArray {
        val result = ByteArrayOutputStream()
        var matched = 0
        while (result.size() < MAX_HEADER_BYTES) {
            val next = input.read()
            if (next == -1) throw IOException("CDP client closed before sending HTTP headers")
            result.write(next)
            if (next == HEADER_END[matched].toInt()) {
                matched++
                if (matched == HEADER_END.size) return result.toByteArray()
            } else {
                matched = if (next == HEADER_END[0].toInt()) 1 else 0
            }
        }
        throw IOException("CDP request headers exceed the supported size")
    }

    private fun stripBridgeMetadata(headers: ByteArray): ByteArray {
        val text = String(headers, HEADER_CHARSET)
        val headerLines = text.removeSuffix("\r\n\r\n").split("\r\n").toMutableList()
        if (headerLines.size <= 1) return headers

        val requestParts = headerLines.first().split(' ', limit = 3)
        if (requestParts.size == 3) {
            val targetParts = requestParts[1].split('?', limit = 2)
            if (targetParts.size == 2) {
                val backendQuery = targetParts[1]
                    .split('&')
                    .filterNot { it.substringBefore('=') == "token" }
                    .joinToString("&")
                val backendTarget = if (backendQuery.isEmpty()) {
                    targetParts[0]
                } else {
                    "${targetParts[0]}?$backendQuery"
                }
                headerLines[0] =
                    "${requestParts[0]} $backendTarget ${requestParts[2]}"
            }
        }

        val rewritten = buildList {
            add(headerLines.first())
            headerLines.drop(1)
                .filterNot { it.startsWith("Origin:", ignoreCase = true) }
                .forEach(::add)
        }.joinToString("\r\n") + "\r\n\r\n"
        return rewritten.toByteArray(HEADER_CHARSET)
    }

    private fun requestPath(headers: ByteArray): String =
        String(headers, HEADER_CHARSET)
            .lineSequence()
            .firstOrNull()
            ?.split(' ')
            ?.getOrNull(1)
            ?.substringBefore('?')
            ?: "<unknown>"

    private fun copyStream(input: java.io.InputStream, output: java.io.OutputStream) {
        val buffer = ByteArray(64 * 1024)
        try {
            while (running.get()) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                output.flush()
            }
        } catch (exception: IOException) {
            if (running.get()) Log.d(TAG, "CDP stream closed: ${exception.message}")
        }
    }
}
