package com.pwlive.app

import android.content.Context
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import java.io.IOException
import java.net.URLConnection

internal class DevToolsAssetServer(context: Context) : NanoHTTPD("127.0.0.1", 0) {
    companion object {
        private const val TAG = "DevToolsAssetServer"
        private const val ASSET_ROOT = "devtools_frontend"
    }

    private val appContext = context.applicationContext

    override fun serve(session: IHTTPSession): Response {
        val requestedPath = session.uri
        val path = if (requestedPath.isBlank() || requestedPath == "/") {
            "devtools_app.html"
        } else {
            requestedPath.trimStart('/')
        }

        if (path.split('/').any { it == "." || it == ".." }) {
            return newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                MIME_PLAINTEXT,
                "Invalid DevTools asset path"
            )
        }

        return try {
            val stream = appContext.assets.open("$ASSET_ROOT/$path")
            newChunkedResponse(Response.Status.OK, mimeType(path), stream)
        } catch (_: IOException) {
            newFixedLengthResponse(
                Response.Status.NOT_FOUND,
                MIME_PLAINTEXT,
                "DevTools asset not found"
            )
        } catch (exception: Exception) {
            Log.e(TAG, "Failed to serve DevTools asset", exception)
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                MIME_PLAINTEXT,
                "Unable to serve DevTools asset"
            )
        }
    }

    private fun mimeType(path: String): String = when {
        path.endsWith(".mjs", true) || path.endsWith(".js", true) -> "application/javascript"
        path.endsWith(".html", true) -> "text/html"
        path.endsWith(".css", true) -> "text/css"
        path.endsWith(".json", true) || path.endsWith(".map", true) -> "application/json"
        path.endsWith(".svg", true) -> "image/svg+xml"
        path.endsWith(".png", true) -> "image/png"
        path.endsWith(".avif", true) -> "image/avif"
        path.endsWith(".gif", true) -> "image/gif"
        path.endsWith(".jpg", true) || path.endsWith(".jpeg", true) -> "image/jpeg"
        path.endsWith(".woff2", true) -> "font/woff2"
        path.endsWith(".woff", true) -> "font/woff"
        path.endsWith(".ttf", true) -> "font/ttf"
        path.endsWith(".wasm", true) -> "application/wasm"
        else -> URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"
    }
}
