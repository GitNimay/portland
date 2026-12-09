package app.portland.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.portland.App
import app.portland.MainActivity
import app.portland.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Saves the image or video behind a pasted link, in the background: a link straight to a media file, a video on
 * YouTube, X, Instagram, TikTok and the like (via yt-dlp, see [Video]), or the media a page advertises to link
 * previews (og:video, og:image, …). An X post or Pinterest pin with several photos or videos saves all of them,
 * each as a parallel download of its own (see [Posts]).
 */
object Links {
    private const val TAG = "link"
    private const val UA = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    /** The first http(s) URL in [text] (shared text often wraps the link in a sentence), or null. */
    fun find(text: String): String? =
        URL_REGEX.find(text)?.value?.trimEnd('.', ',', ')', ']')?.takeIf { it.toHttpUrlOrNull() != null }

    fun enqueue(context: Context, url: String, boardId: String?) {
        WorkManager.getInstance(context).enqueue(request(workDataOf("url" to url, "board" to boardId)))
    }

    /**
     * Saves each item of a post that holds several (an X post's photos, a Pinterest carousel) as a download of its
     * own, so they run side by side and a failed one is retried alone. Unique per [parent] link job and position,
     * so a rerun of that job never saves an item twice. The items keep the post's order in the feed.
     */
    internal fun enqueueItems(context: Context, parent: String, items: List<PostMedia>, boardId: String?) {
        val now = System.currentTimeMillis()
        val wm = WorkManager.getInstance(context)
        items.forEachIndexed { i, item ->
            val data = workDataOf("url" to item.url, "board" to boardId, "item" to true, "created" to now - i)
            wm.enqueueUniqueWork("link:$parent:$i", ExistingWorkPolicy.KEEP, request(data))
        }
    }

    private fun request(data: Data) = OneTimeWorkRequestBuilder<LinkWorker>()
        .setInputData(data)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        // Starts at once, ahead of deferrable background work, even once the app is closed. Past the expedited quota
        // it still runs, as ordinary work.
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        // Linear, not exponential: Android stopping a run counts as an attempt too, and exponential backoff let a
        // link that was stopped a few times wait for hours (up to WorkManager's 5-hour cap) before trying again.
        .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
        .addTag(TAG)
        .build()

    /**
     * The notification a download shows while it runs as a foreground service, one per link. Android holds it back
     * for the first few seconds, so a link that saves quickly never shows one.
     */
    internal fun foregroundInfo(context: Context, notificationId: Int, url: String?): ForegroundInfo {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Saving links", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while a link you shared or pasted is downloading"
                    setShowBadge(false)
                },
            )
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Saving to Portland")
            .setContentText(url?.toHttpUrlOrNull()?.host?.removePrefix("www.") ?: "Downloading a link")
            .setProgress(0, 0, true)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
        return ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    /**
     * Every image and video of the X post or Pinterest pin at [url], read from the JSON those sites serve their own
     * embeds and web app. Empty when [url] is not such a post or the site would not say; the caller then saves the
     * link the usual way, so this never fails a save.
     */
    internal suspend fun postMedia(url: String): List<PostMedia> = withContext(Dispatchers.IO) {
        try {
            Posts.tweetId(url)?.let { id ->
                return@withContext fetchJson(Posts.tweetApi(id).toString())?.let(Posts::tweetMedia).orEmpty()
            }
            // A pin.it short link redirects to the pin; the redirects are followed to learn its id.
            val pinUrl = if (Posts.isPinShortLink(url)) runCatching { get(url).use { it.request.url.toString() } }.getOrNull() else url
            val id = pinUrl?.let(Posts::pinId) ?: return@withContext emptyList()
            fetchJson(
                Posts.pinApi(id).toString(),
                "Accept" to "application/json, text/javascript, */*, q=0.01",
                "X-Requested-With" to "XMLHttpRequest",
                "X-Pinterest-AppState" to "active",
                "X-Pinterest-PWS-Handler" to "www/pin/[id].js",
            )?.let(Posts::pinMedia).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Links", "couldn't read the post's media: $url", e)
            emptyList()
        }
    }

    private fun fetchJson(url: String, vararg headers: Pair<String, String>): String? {
        val builder = Request.Builder().url(url).header("User-Agent", UA)
        headers.forEach { (k, v) -> builder.header(k, v) }
        http.newCall(builder.build()).execute().use { r ->
            if (!r.isSuccessful) return null
            if (r.body.contentLength() > MAX_JSON) return null
            val source = r.body.source()
            source.request(MAX_JSON)
            return source.buffer.clone().readUtf8()
        }
    }

    /** Links still waiting or downloading. Lives in WorkManager, so it survives the app being closed. */
    fun pending(context: Context): Flow<Int> =
        WorkManager.getInstance(context).getWorkInfosFlow(
            WorkQuery.Builder.fromTags(listOf(TAG))
                .addStates(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED))
                .build(),
        ).map { it.size }

    /**
     * Downloads the media behind [url] into [dir] (a folder of its own, kept across retries so a long video
     * resumes). Returns the file and its MIME type. In order: a link straight to an image or video; the video on
     * a page, via yt-dlp (YouTube, X, Instagram, TikTok…); the media the page advertises for link previews.
     */
    suspend fun download(context: Context, url: String, dir: File): Downloaded {
        dir.mkdirs()
        // Platforms often answer a plain fetch with 4xx (login or bot walls) yet still work through yt-dlp.
        var direct: Downloaded? = null
        val page: Pair<String, String>? = try { // (html, final url after redirects)
            withContext(Dispatchers.IO) {
                get(url).use { r ->
                    val type = mediaType(r)
                    when {
                        type != null -> null.also { direct = save(r, type, dir).let { (f, m) -> Downloaded(f, m) } }
                        r.body.contentType()?.subtype != "html" -> null
                        else -> r.body.source().apply { request(MAX_PAGE) }.buffer.clone().readUtf8() to r.request.url.toString()
                    }
                }
            }
        } catch (e: NoMedia) {
            null
        }
        direct?.let { return it }
        Video.download(context, url, File(dir, "video"))?.let { return it }
        val (html, pageUrl) = page ?: throw NoMedia()
        // Page: try what it advertises, videos first. A candidate that turns out not to be media is skipped.
        return withContext(Dispatchers.IO) {
            for (candidate in mediaCandidates(html, pageUrl)) {
                runCatching {
                    get(candidate).use { m -> mediaType(m)?.let { return@withContext save(m, it, dir).let { (f, t) -> Downloaded(f, t) } } }
                }.onFailure { Log.w("Links", "candidate failed: $candidate", it) }
            }
            throw NoMedia()
        }
    }

    /**
     * Saves the file at [url] when it is an image or video (the single item of a post), or returns null when it is
     * not one or the server refuses it (4xx), so the caller can fall back to the page. Network errors propagate.
     * Never starts yt-dlp: a media URL that fails here goes straight to the page's own download.
     */
    internal suspend fun directOrNull(url: String, dir: File): Downloaded? = withContext(Dispatchers.IO) {
        dir.mkdirs()
        try {
            get(url).use { r -> mediaType(r)?.let { type -> save(r, type, dir).let { (f, m) -> Downloaded(f, m) } } }
        } catch (e: NoMedia) {
            null
        }
    }

    /**
     * The shared client (one connection pool for the whole app), but a connection that goes quiet for 30 seconds
     * fails, to be retried and resumed, instead of holding the link for the 5 minutes the bucket's uploads need.
     */
    private val http: OkHttpClient by lazy {
        R2.http.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    private fun get(url: String): Response {
        val r = http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute()
        if (!r.isSuccessful) {
            r.close()
            // 4xx will not fix itself; anything else is worth another try later.
            if (r.code in 400..499) throw NoMedia() else throw IOException("GET $url -> ${r.code}")
        }
        return r
    }

    private fun mediaType(r: Response): String? {
        val declared = r.body.contentType()?.let { "${it.type}/${it.subtype}" }
        // Some CDNs serve media as octet-stream; trust the file extension then.
        val mime = if (declared == null || declared.endsWith("/octet-stream")) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(r.request.url.encodedPath.substringAfterLast('.', "").lowercase())
        } else {
            declared
        }
        return mime?.takeIf { it.startsWith("image/") || it.startsWith("video/") }
    }

    private fun save(r: Response, mime: String, dir: File): Pair<File, String> {
        val length = r.body.contentLength()
        if (length > MAX_MEDIA_BYTES) throw IOException("media too large ($length bytes)")
        val f = File.createTempFile("link", null, dir)
        try {
            r.body.byteStream().use { input ->
                f.outputStream().buffered().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_MEDIA_BYTES) throw IOException("media exceeded $MAX_MEDIA_BYTES bytes")
                        output.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            f.delete()
            throw e
        }
        return f to mime
    }

    class NoMedia : Exception("no image or video at that link")

    private const val CHANNEL_ID = "link_downloads"
    private const val MAX_PAGE = 2L * 1024 * 1024
    private const val MAX_JSON = 8L * 1024 * 1024
    private const val MAX_MEDIA_BYTES = 512L * 1024 * 1024
    private val URL_REGEX = Regex("""https?://[^\s<>"']+""")
}

private val META_TAG_REGEX = Regex("""<meta\s[^>]*>""", RegexOption.IGNORE_CASE)
private val ATTR_REGEX = Regex("""([\w:-]+)\s*=\s*("([^"]*)"|'([^']*)')""")
private val SOURCE_REGEX = Regex("""<(?:video|source)\s[^>]*\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
private val ENTITY_REGEX = Regex("&#(x[0-9a-fA-F]+|\\d+);")

/**
 * Media URLs a page advertises for link previews, best first: videos, then images.
 * Relative URLs are resolved against [base]; HTML entities in attributes are decoded.
 */
internal fun mediaCandidates(html: String, base: String): List<String> {
    val baseUrl = base.toHttpUrlOrNull() ?: return emptyList()
    val meta = HashMap<String, String>()
    for (tag in META_TAG_REGEX.findAll(html)) {
        val attrs = ATTR_REGEX.findAll(tag.value)
            .associate { it.groupValues[1].lowercase() to it.groupValues[3].ifEmpty { it.groupValues[4] } }
        val key = (attrs["property"] ?: attrs["name"] ?: attrs["itemprop"])?.lowercase() ?: continue
        val content = attrs["content"]?.takeIf { it.isNotBlank() } ?: continue
        meta.putIfAbsent(key, unescape(content.trim())) // the first of repeated tags is the main one
    }
    val sources = SOURCE_REGEX.findAll(html).map { unescape(it.groupValues[1]) }
    val keys = listOf(
        "og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream", "contenturl",
    )
    val images = listOf("og:image:secure_url", "og:image:url", "og:image", "twitter:image", "twitter:image:src", "image")
    return (keys.mapNotNull(meta::get) + sources + images.mapNotNull(meta::get))
        .mapNotNull { baseUrl.resolve(it)?.toString() }
        .distinct()
}

private fun unescape(s: String): String = s
    .replace(ENTITY_REGEX) { m ->
        val n = m.groupValues[1]
        val code = if (n.startsWith("x")) n.drop(1).toIntOrNull(16) else n.toIntOrNull()
        if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
    }
    .replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

class LinkWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        Links.foregroundInfo(applicationContext, id.hashCode(), inputData.getString("url"))

    override suspend fun doWork(): Result {
        val url = inputData.getString("url") ?: return Result.failure()
        val board = inputData.getString("board")
        val item = inputData.getBoolean("item", false)
        val store = (applicationContext as App).store
        // One folder per link that outlives retries, so a half-downloaded video resumes instead of starting over.
        val dir = File(applicationContext.cacheDir, "links/$id")
        // Android stopping the run (its time limit, the network dropping) is not a failure and is not counted below,
        // but a link it keeps stopping must still end some time.
        if (runAttemptCount >= MAX_RUNS) return fail(dir)
        promote()
        if (!item) store.launch { Video.warm(applicationContext) } // unpacks yt-dlp while the page loads, if it is needed
        return try {
            var single: PostMedia? = null
            // A post with several photos or videos (X, Pinterest): each one becomes its own pin, downloaded in parallel.
            if (!item) {
                val media = Links.postMedia(url)
                if (media.size > 1) {
                    Links.enqueueItems(applicationContext, id.toString(), media, board)
                    return Result.success()
                }
                single = media.singleOrNull()
            }
            // A post with one photo or video: straight to its file, without loading the page or starting yt-dlp.
            // Its own folder, so a failed try leaves nothing the page's download could mistake for its own.
            val got = single?.let { Links.directOrNull(it.url, File(dir, "post")) }
                ?: Links.download(applicationContext, url, dir)
            val created = inputData.getLong("created", 0L).takeIf { it > 0L } ?: System.currentTimeMillis()
            store.addFile(got.file, got.mime, board, got.cover, created)
            dir.deleteRecursively()
            Result.success()
        } catch (e: CancellationException) {
            throw e // stopped by the system; WorkManager reruns it and the folder lets it resume
        } catch (e: Video.Refused) {
            Log.w("Links", "video refused: $url", e)
            fail(dir, e.message)
        } catch (e: IOException) {
            val failures = countFailure(dir)
            Log.w("Links", "will retry $url (failure $failures)", e)
            if (failures < MAX_FAILURES) Result.retry() else fail(dir)
        } catch (e: Exception) {
            Log.w("Links", "giving up on $url", e)
            fail(dir)
        }
    }

    /**
     * Runs the download as a foreground service when Android allows one to start (the app was just on screen, as
     * when a link is shared or pasted): it is then neither stopped after 10 minutes nor held back while the app is
     * closed. When Android does not allow it, the download goes on as ordinary background work.
     */
    private suspend fun promote() {
        try {
            setForeground(getForegroundInfo())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i("Links", "downloading without a foreground service", e)
        }
    }

    /** Counts a failed try in [dir], which outlives retries (unlike the run count, which Android's stops also raise). */
    private fun countFailure(dir: File): Int {
        val file = File(dir, ".failures")
        val n = (runCatching { file.readText().trim().toInt() }.getOrNull() ?: 0) + 1
        runCatching { dir.mkdirs(); file.writeText(n.toString()) }
        return n
    }

    private fun fail(dir: File, reason: String? = null): Result {
        dir.deleteRecursively()
        val msg = reason ?: if (inputData.getBoolean("item", false)) {
            "Couldn't save one of the post's images or videos"
        } else {
            "Couldn't find an image or video at that link"
        }
        Handler(Looper.getMainLooper()).post { Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show() }
        return Result.failure()
    }

    private companion object {
        const val MAX_FAILURES = 5
        const val MAX_RUNS = 30
    }
}
