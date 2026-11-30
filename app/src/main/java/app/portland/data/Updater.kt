package app.portland.data

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.portland.BuildConfig
import app.portland.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A build CI published as a GitHub release: its latest.json asset. [apk] is the APK asset’s download URL. */
data class Release(val versionCode: Int, val versionName: String, val apk: String, val sha256: String) {
    fun toJson(): String = JSONObject()
        .put("versionCode", versionCode).put("versionName", versionName).put("apk", apk).put("sha256", sha256)
        .toString()

    companion object {
        fun parse(json: String) = JSONObject(json).run {
            val apk = getString("apk")
            if (!apk.startsWith("https://")) throw JSONException("apk must be an https URL")
            Release(getInt("versionCode"), getString("versionName"), apk, getString("sha256").lowercase())
        }
    }
}

/**
 * Self-updates from the public GitHub releases (no keys in the app): download in the background, verify, then install when the user
 * taps Restart. Android 12+ needs no installer prompt for a self-update, but Play Protect still scans
 * each new build of an unverified sideloaded app, so installs only start while the user is here to see it.
 *
 * Checks and downloads run in WorkManager, not the screen: leaving the app or the process dying never throws a
 * download away. It resumes where it stopped, and a check every few hours means the update is usually ready
 * before the app is even opened.
 */
object Updater {
    // Debug builds are signed with a different key, so a CI build could never replace them; nor can it replace
    // the separately installed profiling build (app.portland.bp).
    private val enabled = !BuildConfig.DEBUG && BuildConfig.APPLICATION_ID == "app.portland"

    /** GitHub redirects this to the newest release’s asset, so it always names the latest build. */
    private const val LATEST = "https://github.com/GitNimay/portland/releases/latest/download/latest.json"
    private const val WORK = "update"
    private const val PERIODIC_WORK = "update-periodic"
    private const val PERIODIC_HOURS = 6L
    private val lock = Mutex()
    private val installLock = Mutex()
    private val _ready = MutableStateFlow<Release?>(null)

    /** A newer build that is downloaded, verified and waiting to install. */
    val ready: StateFlow<Release?> = _ready

    @Volatile var foreground = false

    /** The user asked to update but first had to allow "Install unknown apps"; resume when they return. */
    @Volatile var awaitingPermission = false

    /** Keeps a background check scheduled, so new builds download while the app is closed. Cheap to call again. */
    fun schedule(context: Context) {
        if (!enabled) return
        val work = PeriodicWorkRequestBuilder<UpdateWorker>(PERIODIC_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    /** Checks now (the app came to the front). A check already running or waiting to retry is kept, not restarted. */
    fun checkSoon(context: Context) {
        if (!enabled) return
        val work = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, work)
    }

    /**
     * Offers a build downloaded earlier (often by a background check while the app was closed) at once, with no
     * request, so the Restart pill shows even offline. Clears out builds that are already installed.
     */
    suspend fun restore(context: Context) {
        if (!enabled || _ready.value != null) return
        val release = withContext(Dispatchers.IO) {
            File(context.cacheDir, "update.apk").delete() // where builds before resumable downloads kept it
            val saved = runCatching { Release.parse(metaFile(context).readText()) }.getOrNull()
            when {
                saved == null -> null
                saved.versionCode <= BuildConfig.VERSION_CODE -> { clear(context); null }
                apkFile(context, saved).isFile -> saved // install re-checks the hash before using it
                else -> null
            }
        }
        if (release != null) _ready.compareAndSet(null, release)
    }

    /** Looks for a newer build and downloads it. Returns false when it should be tried again later. */
    suspend fun check(context: Context): Boolean {
        if (!enabled) return true
        return lock.withLock {
            try {
                restore(context)
                val release = fetchLatest()
                if (release == null || !UpdatePolicy.isNewer(release, BuildConfig.VERSION_CODE) || _ready.value == release) {
                    return@withLock true
                }
                withContext(Dispatchers.IO) {
                    val apk = apkFile(context, release)
                    // Anything else in the folder is an older build or its partial download.
                    dir(context).listFiles()?.forEach { if (it != apk && it.path != apk.path + ".part") it.delete() }
                    downloadResumable(R2.base, release, apk)
                    metaFile(context).writeText(release.toJson())
                }
                _ready.value = release
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Updater", "update check failed", e)
                false
            }
        }
    }

    /** Installs the ready build, first asking once for "Install unknown apps" if needed. Pass an Activity. */
    suspend fun install(activity: Activity) {
        val release = _ready.value ?: return
        if (!installLock.tryLock()) return
        try {
            val pm = activity.packageManager
            if (!pm.canRequestPackageInstalls()) {
                awaitingPermission = true
                // Started from the Activity, so Back returns to Portland rather than the Settings app.
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                return
            }
            val context = activity.applicationContext
            withContext(Dispatchers.IO) {
                val apk = apkFile(context, release)
                if (!apk.isFile || sha256Hex(apk) != release.sha256) {
                    // Damaged on disk: forget it so the next check downloads it again.
                    clear(context)
                    _ready.value = null
                    checkSoon(context)
                    throw IOException("update apk changed on disk")
                }
                val installer = pm.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    apk.inputStream().use { input ->
                        session.openWrite("portland.apk", 0, apk.length()).use { out ->
                            input.copyTo(out)
                            session.fsync(out)
                        }
                    }
                    val status = PendingIntent.getBroadcast(
                        context, id,
                        Intent(context, InstallStatusReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE, // the installer fills in the status extras
                    )
                    relaunchMarker(context).createNewFile()
                    try {
                        session.commit(status.intentSender)
                    } catch (e: Throwable) {
                        relaunchMarker(context).delete()
                        throw e
                    }
                }
            }
        } finally {
            installLock.unlock()
        }
    }

    // Outside the cache, which Android may empty and so throw away a big download; never backed up.
    private fun dir(context: Context) = File(context.noBackupFilesDir, "update").apply { mkdirs() }
    private fun apkFile(context: Context, release: Release) = File(dir(context), "portland-${release.versionCode}-${release.sha256.take(16)}.apk")
    private fun metaFile(context: Context) = File(dir(context), "release.json")
    internal fun relaunchMarker(context: Context) = File(context.filesDir, "relaunch-after-update")

    private fun clear(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }

    private suspend fun fetchLatest(): Release? = withContext(Dispatchers.IO) {
        R2.base.newCall(Request.Builder().url(LATEST).build()).execute().use { r ->
            when {
                r.code == 404 -> null // no release carries a manifest yet
                r.isSuccessful -> Release.parse(r.body.string())
                else -> throw IOException("latest.json ${r.code}")
            }
        }
    }
}

/** The rules, free of Android so they are unit-testable. */
object UpdatePolicy {
    fun isNewer(release: Release, installedVersionCode: Int) = release.versionCode > installedVersionCode
}

/**
 * Downloads [release] into [into], picking up from a `.part` left by an earlier, interrupted try (HTTP Range).
 * The file only takes its final name once its SHA-256 matches, so a half or tampered download is never offered.
 */
internal fun downloadResumable(http: OkHttpClient, release: Release, into: File) {
    if (into.isFile) {
        if (sha256Hex(into) == release.sha256) return
        into.delete()
    }
    val part = File(into.path + ".part")
    val have = if (part.isFile) part.length() else 0L
    val request = Request.Builder().url(release.apk)
        .apply { if (have > 0) header("Range", "bytes=$have-") }
        .build()
    http.newCall(request).execute().use { r ->
        when {
            // The part is already whole (the range starts at its end): only the hash check below is left.
            r.code == 416 && have > 0 -> Unit
            r.code == 206 && have > 0 -> r.body.byteStream().use { input -> FileOutputStream(part, true).buffered().use { input.copyTo(it) } }
            // A server that ignores Range sends the whole file again: start over.
            r.isSuccessful -> r.body.byteStream().use { input -> FileOutputStream(part, false).buffered().use { input.copyTo(it) } }
            else -> throw IOException("download ${r.code}")
        }
    }
    if (sha256Hex(part) != release.sha256) {
        part.delete()
        throw IOException("checksum mismatch for ${release.versionName}")
    }
    if (!part.renameTo(into)) throw IOException("could not move update into place")
}

/** Runs [Updater.check] off the screen, so a download survives the app closing; retries with backoff. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when {
        Updater.check(applicationContext) -> Result.success()
        runAttemptCount < 5 -> Result.retry()
        else -> Result.failure()
    }
}

/** Receives the install result; also handles the first update, which Android may still want confirmed. */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null && Updater.foreground) runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // this process is replaced by the new version
            else -> {
                Updater.relaunchMarker(context).delete()
                Log.w("Updater", "install failed ($status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            }
        }
    }
}

/** Brings Portland back after it replaced itself, so updating while in use feels like a quick refresh. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Only when the user tapped Restart; a silent update while they are elsewhere must not pop the app up.
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED || !Updater.relaunchMarker(context).delete()) return
        runCatching {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.i("Updater", "relaunch not allowed from background", it) }
    }
}
