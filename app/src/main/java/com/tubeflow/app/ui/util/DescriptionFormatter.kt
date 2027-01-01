package com.tubeflow.app.ui.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.tubeflow.app.R
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val HASHTAG_REGEX = Regex("#[\\p{L}\\p{N}_]+")
private val URL_REGEX = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"']+""")
private val TRAILING_URL_PUNCTUATION = ".,;:!?)]}\"'"
private val TITLE_REGEX = Regex("""(?is)<title[^>]*>(.*?)</title>""")
private val NUMERIC_ENTITY_REGEX = Regex("""&#(x?)([0-9A-Fa-f]+);""")

private fun normalizeUrl(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.startsWith("www.", ignoreCase = true)) "https://$trimmed" else trimmed
}

/** Extracts and normalizes http(s)/www URLs found in user-facing text. */
fun extractUrls(text: String?): List<String> {
    val raw = text.orEmpty()
    if (raw.isBlank()) return emptyList()
    val result = ArrayList<String>()
    for (match in URL_REGEX.findAll(raw)) {
        val value = cleanUrlMatch(match.value)
        if (value.isNotBlank()) result.add(normalizeUrl(value))
    }
    return result.distinct()
}

private fun cleanUrlMatch(raw: String): String {
    var end = raw.length
    while (end > 0 && raw[end - 1] in TRAILING_URL_PUNCTUATION) end--
    var value = raw.substring(0, end)
    while (value.endsWith(")") && value.count { it == ')' } > value.count { it == '(' }) {
        value = value.dropLast(1)
    }
    return value
}

private fun decodeHtmlEntities(input: String): String {
    var out = NUMERIC_ENTITY_REGEX.replace(input) { match ->
        val isHex = match.groupValues[1].isNotEmpty()
        val number = match.groupValues[2].toLongOrNull(if (isHex) 16 else 10)
        if (number != null && number in 1L..0x10FFFFL) {
            String(Character.toChars(number.toInt()))
        } else {
            ""
        }
    }
    val named = mapOf(
        "&amp;" to "&",
        "&quot;" to "\"",
        "&#39;" to "'",
        "&apos;" to "'",
        "&lt;" to "<",
        "&gt;" to ">",
        "&nbsp;" to " "
    )
    for ((entity, replacement) in named) {
        out = out.replace(entity, replacement, ignoreCase = true)
    }
    return out
}

/**
 * Resolves the HTML <title> of links found in descriptions/comments so the text can be
 * displayed as the link's title instead of a raw URL. Results are cached in memory.
 */
object LinkTitleResolver {
    private val cache = ConcurrentHashMap<String, String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<String?>>()

    fun cachedTitle(rawUrl: String): String? = cache[normalizeUrl(rawUrl)]

    fun needsResolve(rawUrl: String): Boolean {
        val key = normalizeUrl(rawUrl)
        return key.isNotBlank() && cache[key] == null && !failed.contains(key)
    }

    suspend fun resolve(rawUrl: String): String? {
        val key = normalizeUrl(rawUrl)
        if (key.isBlank()) return null
        cache[key]?.let { return it }
        if (failed.contains(key)) return null
        val mine = CompletableDeferred<String?>()
        val existing = inFlight.putIfAbsent(key, mine)
        if (existing != null) return existing.await()
        return try {
            val title = fetchTitle(key)
            if (title.isNullOrBlank()) {
                failed.add(key)
                mine.complete(null)
                null
            } else {
                cache[key] = title
                mine.complete(title)
                title
            }
        } catch (cancelled: CancellationException) {
            mine.completeExceptionally(cancelled)
            throw cancelled
        } catch (_: Throwable) {
            failed.add(key)
            mine.complete(null)
            null
        } finally {
            inFlight.remove(key, mine)
        }
    }

    private suspend fun fetchTitle(url: String): String? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val parsed = URL(url)
            if (parsed.protocol != "http" && parsed.protocol != "https") return@withContext null
            connection = (parsed.openConnection() as? HttpURLConnection) ?: return@withContext null
            connection.connectTimeout = 4_000
            connection.readTimeout = 5_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
            )
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
            val code = connection.responseCode
            if (code !in 200..299) return@withContext null
            val contentType = connection.contentType.orEmpty()
            if (contentType.isNotBlank() && !contentType.contains("html", ignoreCase = true)) {
                return@withContext null
            }
            val builder = StringBuilder()
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                var total = 0
                while (total < 64_000) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    builder.append(buffer, 0, read)
                    total += read
                }
            }
            val rawTitle = TITLE_REGEX.find(builder.toString())
                ?.groupValues
                ?.getOrNull(1)
                ?.let { decodeHtmlEntities(it) }
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
            rawTitle?.takeIf { it.isNotBlank() }?.take(120)
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}

private class UrlClickableSpan(
    private val url: String,
    private val linkColor: Int
) : ClickableSpan() {
    override fun onClick(widget: View) {
        val context = widget.context
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, context.getString(R.string.link_open_error), Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(context, context.getString(R.string.link_open_error), Toast.LENGTH_SHORT).show()
        }
    }

    override fun updateDrawState(ds: TextPaint) {
        ds.color = linkColor
        ds.isUnderlineText = true
    }
}

/**
 * Formats descriptions/comments: highlights #hashtags and makes URLs clickable. When a link's
 * page title is already resolved, the link is displayed using that title instead of the URL.
 */
fun formatRichText(context: Context, text: String?): CharSequence {
    val raw = text?.trim().orEmpty()
    if (raw.isEmpty()) return ""
    val hashtagColor = ContextCompat.getColor(context, R.color.tf_hashtag)
    val linkColor = ContextCompat.getColor(context, R.color.tf_link)
    val builder = SpannableStringBuilder()

    fun appendPlain(chunk: String) {
        if (chunk.isEmpty()) return
        val start = builder.length
        builder.append(chunk)
        for (match in HASHTAG_REGEX.findAll(chunk)) {
            builder.setSpan(
                ForegroundColorSpan(hashtagColor),
                start + match.range.first,
                start + match.range.last + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    var cursor = 0
    for (match in URL_REGEX.findAll(raw)) {
        val start = match.range.first
        if (start < cursor) continue
        val clean = cleanUrlMatch(match.value)
        if (clean.isBlank()) continue
        val url = normalizeUrl(clean)
        appendPlain(raw.substring(cursor, start))
        val label = LinkTitleResolver.cachedTitle(url) ?: url
        val spanStart = builder.length
        builder.append(label)
        builder.setSpan(
            UrlClickableSpan(url, linkColor),
            spanStart,
            builder.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        cursor = start + clean.length
    }
    appendPlain(raw.substring(cursor))
    return builder
}

/**
 * LinkMovementMethod that treats a tap on plain text (not on a link) as a click on the whole box.
 */
private class BoxLinkMovementMethod(
    private val onBlankClick: () -> Unit
) : LinkMovementMethod() {
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var moved = false
    private var touchSlop = -1

    override fun onTouchEvent(widget: TextView, buffer: Spannable, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (touchSlop < 0) {
                    touchSlop = ViewConfiguration.get(widget.context).scaledTouchSlop
                }
                downX = event.x
                downY = event.y
                downTime = event.eventTime
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.abs(event.x - downX) > touchSlop ||
                    kotlin.math.abs(event.y - downY) > touchSlop
                ) {
                    moved = true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (moved) return true
                if (hasLinkAt(widget, buffer, event.x, event.y)) {
                    return super.onTouchEvent(widget, buffer, event)
                }
                onBlankClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                moved = true
                return true
            }
        }
        return super.onTouchEvent(widget, buffer, event)
    }

    private fun hasLinkAt(widget: TextView, buffer: Spanned, x: Float, y: Float): Boolean {
        val layout = widget.layout ?: return false
        val px = x - widget.totalPaddingLeft + widget.scrollX
        val py = y - widget.totalPaddingTop + widget.scrollY
        val line = layout.getLineForVertical(py.toInt())
        if (line < 0 || line >= layout.lineCount) return false
        if (px < layout.getLineLeft(line) || px > layout.getLineRight(line)) return false
        val offset = layout.getOffsetForHorizontal(line, px)
        return buffer.getSpans(offset, offset, ClickableSpan::class.java).isNotEmpty()
    }
}

/**
 * Displays rich text in a TextView and asynchronously upgrades raw URLs to their page titles.
 * When [onBoxClick] is supplied, tapping plain text invokes it while tapping a link opens the link.
 */
fun bindRichText(
    textView: TextView,
    rawText: String?,
    scope: CoroutineScope,
    onBoxClick: (() -> Unit)? = null
) {
    val text = rawText.orEmpty()
    textView.setTag(R.id.tag_rich_text, text)
    textView.text = formatRichText(textView.context, text)
    textView.movementMethod = if (onBoxClick != null) {
        BoxLinkMovementMethod(onBoxClick)
    } else {
        LinkMovementMethod.getInstance()
    }
    textView.highlightColor = Color.TRANSPARENT
    val pending = extractUrls(text).filter { LinkTitleResolver.needsResolve(it) }
    if (pending.isEmpty()) return
    scope.launch {
        var changed = false
        for (url in pending) {
            if (LinkTitleResolver.resolve(url) != null) changed = true
        }
        if (changed && textView.getTag(R.id.tag_rich_text) == text) {
            textView.text = formatRichText(textView.context, text)
        }
    }
}

/**
 * Synchronous description formatter retained for existing callers. Links are clickable once a
 * movement method is attached (use [bindRichText] for automatic title resolution).
 */
fun formatDescription(context: Context, text: String?): CharSequence = formatRichText(context, text)
