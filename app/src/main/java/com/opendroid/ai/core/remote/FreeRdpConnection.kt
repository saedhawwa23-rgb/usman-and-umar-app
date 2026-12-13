package com.opendroid.ai.core.remote

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Starts the vendored aRDP session screen. RemoteCanvasActivity owns the actual RemoteCanvas,
 * FreeRDP session lifecycle, input dispatch, and rendering; this bridge only supplies the four
 * connection values and does not persist credentials in the app's own storage.
 */
object FreeRdpConnection {
    private const val REMOTE_CANVAS_ACTIVITY = "com.iiordanov.bVNC.RemoteCanvasActivity"
    private const val RDP_USERNAME = "RdpUsername"
    private const val RDP_PASSWORD = "RdpPassword"
    private const val SAVE_CONNECTION = "saveConn"

    fun connect(
        context: Context,
        host: String,
        port: Int = DEFAULT_PORT,
        username: String,
        password: String,
    ) {
        val targetHost = host.trim()
        require(targetHost.isNotEmpty()) { "Enter a host name or IP address." }
        require(port in 1..65535) { "Port must be between 1 and 65535." }

        val authorityHost = if (targetHost.contains(':') && !targetHost.startsWith('[')) {
            "[$targetHost]"
        } else {
            targetHost
        }
        val uri = Uri.Builder()
            .scheme("rdp")
            .encodedAuthority("$authorityHost:$port")
            .appendQueryParameter(RDP_USERNAME, username)
            .appendQueryParameter(RDP_PASSWORD, password)
            // Credentials are supplied for this session only; do not save an aRDP bookmark.
            .appendQueryParameter(SAVE_CONNECTION, "false")
            .build()

        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setClassName(context, REMOTE_CANVAS_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK.takeIf { context !is android.app.Activity } ?: 0)
        context.startActivity(intent)
    }

    const val DEFAULT_PORT = 3389
}
