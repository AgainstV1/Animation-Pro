package com.animationpro

import android.content.Context
import java.security.SecureRandom
import java.util.Base64

/** Small persisted settings: the static Bearer token and the port. */
object Prefs {
    private const val FILE = "animation_pro_mcp"
    private const val KEY_TOKEN = "token"
    private const val KEY_PORT = "port"
    private const val KEY_DEVICE = "device_id"
    const val DEFAULT_PORT = 9876
    const val RELAY_BASE = "https://animation-pro-relay.againstv1.workers.dev"

    /** Stable per-install id used in the public relay URL: <RELAY_BASE>/t/<deviceId>/mcp */
    fun deviceId(ctx: Context): String {
        val sp = sp(ctx)
        var id = sp.getString(KEY_DEVICE, null)
        if (id.isNullOrBlank()) {
            val b = ByteArray(8)
            SecureRandom().nextBytes(b)
            id = b.joinToString("") { String.format("%02x", it) }
            sp.edit().putString(KEY_DEVICE, id).apply()
        }
        return id
    }

    fun publicUrl(ctx: Context): String = "${RELAY_BASE}/t/${deviceId(ctx)}/mcp"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun token(ctx: Context): String {
        val sp = sp(ctx)
        var t = sp.getString(KEY_TOKEN, null)
        if (t.isNullOrBlank()) {
            t = newToken()
            sp.edit().putString(KEY_TOKEN, t).apply()
        }
        return t
    }

    fun rotateToken(ctx: Context): String {
        val t = newToken()
        sp(ctx).edit().putString(KEY_TOKEN, t).apply()
        return t
    }

    fun port(ctx: Context): Int = sp(ctx).getInt(KEY_PORT, DEFAULT_PORT)

    fun setPort(ctx: Context, port: Int) {
        sp(ctx).edit().putInt(KEY_PORT, port).apply()
    }

    private fun newToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
