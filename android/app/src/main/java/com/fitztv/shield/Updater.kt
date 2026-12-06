package com.fitztv.shield

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.app.PendingIntent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Self-update from the repo's `optimizer-latest` GitHub release (public repo, no token).
 * The release notes carry `build:N`; N is compared with this app's versionCode.
 * On the Shield the new APK is installed silently over local ADB; on a phone Android's
 * installer takes over (one tap, or none on 12+ once this app is the installer of record).
 */
object Updater {
    private const val API = "https://api.github.com/repos/fitzy1590/fitz-tv-optimizer/releases/tags/optimizer-latest"
    private const val ACTION = "com.fitztv.shield.UPDATE_STATUS"

    class Release(val build: Int, val url: String, val size: Long)

    @Suppress("DEPRECATION")
    fun installedBuild(ctx: Context): Int = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode

    /** The published release, or null if there isn't one / it has no build number. */
    fun latest(): Release? {
        val json = JSONObject(get(API).use { it.readBytes().toString(Charsets.UTF_8) })
        val build = Regex("""build:(\d+)""").find(json.optString("body"))?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val assets = json.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk")) return Release(build, a.getString("browser_download_url"), a.optLong("size"))
        }
        return null
    }

    fun download(ctx: Context, r: Release): File {
        val f = File(ctx.cacheDir, "update.apk")
        get(r.url).use { i -> f.outputStream().use { i.copyTo(it) } }
        if (r.size > 0 && f.length() != r.size) { f.delete(); error("Update download was incomplete (${f.length()} of ${r.size} bytes). Try again.") }
        return f
    }

    /** Installs [apk] over this app. May kill this process when it succeeds. */
    fun installSelf(ctx: Context, apk: File) {
        if (Engine.isTv(ctx)) { Engine.install("127.0.0.1", apk); return }
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            error("Allow 'Install unknown apps' for Fitz-TV Optimizer in the screen that just opened, then tap Check for updates again.")
        }
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("update", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val intent = Intent(ACTION).setPackage(ctx.packageName)
            s.commit(PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
        }
    }

    private fun get(url: String) = (URL(url).openConnection() as HttpURLConnection).run {
        connectTimeout = 15_000; readTimeout = 60_000
        setRequestProperty("Accept", "application/vnd.github+json")
        if (responseCode != 200) error("GitHub answered HTTP $responseCode. Is the repo public and the release published?")
        inputStream
    }
}

/** Receives the installer's progress; shows Android's confirm screen when it needs one. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            (i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
