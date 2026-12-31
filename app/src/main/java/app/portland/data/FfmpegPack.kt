package app.portland.data

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import app.portland.BuildConfig
import com.yausername.ffmpeg.FFmpeg
import okhttp3.OkHttpClient
import java.io.File

/**
 * ffmpeg's libraries: more than half the size of the app, and needed only to join a video's picture and sound. So a
 * published build leaves them out, its GitHub release carries them as a file of their own (see app/build.gradle.kts and
 * android.yml), and the first video saved from a link fetches them. Builds made anywhere else have them built in.
 *
 * The program itself (libffmpeg.so) stays in the APK, the only place Android runs programs from. These are the libraries
 * it loads, which have always been unpacked into the app's files before use.
 */
internal object FfmpegPack {
    // The file inside the youtubedl-android ffmpeg library this app is built with; FfmpegPackTest fails when they differ.
    const val BYTES = 35_624_931L
    const val SHA256 = "4664a895283f9f31786be39b0c484c1f96631f02c7c7f9c70a4a4a2da324a092"
    private const val URL = "https://github.com/GitNimay/portland/releases/download/v${BuildConfig.VERSION_NAME}/ffmpeg-arm64-v8a.zip"

    // Names the library uses: its zip, and where it notes which zip (by size) it unpacked last.
    private const val ZIP = "libffmpeg.zip.so"
    private const val PREFS = "youtubedl-android"
    private const val PREF_VERSION = "ffmpegLibVersion"

    /** True when nothing has to be downloaded: built in, or unpacked before (an update keeps what is there). */
    fun isHere(app: Context): Boolean = builtIn(app) || (
        File(app.noBackupFilesDir, "youtubedl-android/packages/ffmpeg").isDirectory &&
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_VERSION, null) == BYTES.toString()
        )

    /** Makes ffmpeg usable, downloading it if need be. An interrupted download resumes the next time. Blocking. */
    fun install(app: Context, http: OkHttpClient = R2.base, url: String = URL) {
        if (builtIn(app)) return FFmpeg.getInstance().init(app)
        if (isHere(app)) return
        val dir = File(app.noBackupFilesDir, "ffmpeg-pack").apply { mkdirs() }
        downloadResumable(http, url, SHA256, File(dir, ZIP))
        FFmpeg.getInstance().init(LibraryDir(app, dir))
        dir.deleteRecursively()
    }

    private fun builtIn(app: Context) = File(app.applicationInfo.nativeLibraryDir, ZIP).isFile

    /** The app, but with its native libraries in [dir]: where the library looks for the zip it unpacks. */
    private class LibraryDir(app: Context, private val dir: File) : ContextWrapper(app) {
        override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply { nativeLibraryDir = dir.path }
    }
}
