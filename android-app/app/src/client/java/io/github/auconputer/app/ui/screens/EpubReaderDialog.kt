package io.github.auconputer.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.auconputer.app.data.ArchiveSecurity
import io.github.auconputer.app.data.OfficeDocumentCodec
import io.github.auconputer.app.data.StudyWorkspaceStore
import io.github.auconputer.app.ui.glass.AppleDockRadius
import io.github.auconputer.app.ui.glass.IosHairlineDivider
import io.github.auconputer.app.ui.glass.LiquidPalette
import io.github.auconputer.app.ui.glass.appleTween
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

private enum class EpubReaderTheme(
    val label: String,
    val bgHex: String,
    val fgHex: String,
    val secHex: String,
    val barBg: Color,
    val barFg: Color,
    val canvasColor: Int
) {
    PAPER(
        label = "纸白",
        bgHex = "#FFFFFF",
        fgHex = "#111827",
        secHex = "#4B5563",
        barBg = Color(0xFFF8FAFC),
        barFg = Color(0xFF111827),
        canvasColor = 0xFFFFFFFF.toInt()
    ),
    WARM(
        label = "暖黄",
        bgHex = "#F4ECD8",
        fgHex = "#3B2F1E",
        secHex = "#6B5B45",
        barBg = Color(0xFFECE2CE),
        barFg = Color(0xFF3B2F1E),
        canvasColor = 0xFFF4ECD8.toInt()
    ),
    NIGHT(
        label = "深灰",
        bgHex = "#181A1F",
        fgHex = "#E5E7EB",
        secHex = "#9CA3AF",
        barBg = Color(0xFF111318),
        barFg = Color(0xFFE5E7EB),
        canvasColor = 0xFF181A1F.toInt()
    );

    fun next(): EpubReaderTheme {
        val all = entries
        return all[(all.indexOf(this) + 1) % all.size]
    }
}

private data class EpubManifestItem(
    val id: String,
    val entryPath: String,
    val mediaType: String,
    val properties: String
)

data class EpubChapter(
    val index: Int,
    val entryPath: String,
    val title: String,
    val mediaType: String
)

data class EpubTocEntry(
    val title: String,
    val chapterIndex: Int,
    val fragment: String = "",
    val depth: Int = 0
)

class EpubBook(
    val title: String,
    val author: String,
    val chapters: List<EpubChapter>,
    val tocEntries: List<EpubTocEntry>,
    private val zipFile: ZipFile,
    private val exactEntries: Map<String, ZipEntry>,
    private val lowerEntries: Map<String, ZipEntry>,
    val blockedUnsafeEntries: Int
) {
    private val zipLock = Any()
    private val closed = AtomicBoolean(false)

    fun findEntry(normalizedPath: String): ZipEntry? {
        return exactEntries[normalizedPath] ?: lowerEntries[normalizedPath.lowercase()]
    }

    fun readEntryBytes(entry: ZipEntry, maxBytes: Long): ByteArray? = synchronized(zipLock) {
        if (closed.get()) return null
        ArchiveSecurity.readZipEntryBytesBounded(zipFile, entry, maxBytes)
    }

    fun closeQuietly() {
        synchronized(zipLock) {
            if (closed.compareAndSet(false, true)) {
                runCatching { zipFile.close() }
            }
        }
    }
}

private object EpubBookParser {
    private const val MAX_TOC_ENTRIES = 2_000

    private fun sanitizeAndValidateXml(xmlText: String): String {
        if (xmlText.contains("<!ENTITY", ignoreCase = true)) {
            throw SecurityException("EPUB XML 包含被禁止的 <!ENTITY 声明")
        }
        var cleaned = xmlText
        while (true) {
            val idx = cleaned.indexOf("<!DOCTYPE", ignoreCase = true)
            if (idx < 0) break
            val closeIdx = cleaned.indexOf('>', startIndex = idx)
            if (closeIdx < 0) {
                throw SecurityException("EPUB XML 包含未闭合的 <!DOCTYPE 声明")
            }
            val decl = cleaned.substring(idx, closeIdx + 1)
            if (decl.contains('[')) {
                throw SecurityException("EPUB XML 包含被禁止的内部 DTD 子集")
            }
            cleaned = cleaned.removeRange(idx, closeIdx + 1)
        }
        return cleaned
    }

    private fun parseSafeXmlDocument(xmlText: String): Document {
        val sanitized = sanitizeAndValidateXml(xmlText)
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        return factory.newDocumentBuilder().parse(InputSource(StringReader(sanitized)))
    }

    private fun localTagName(el: Element): String {
        return (el.localName ?: el.tagName.substringAfter(':')).lowercase()
    }

    fun parse(file: File, fallbackTitle: String): EpubBook {
        val zip = ZipFile(file)
        try {
            val exactMap = LinkedHashMap<String, ZipEntry>()
            val lowerMap = LinkedHashMap<String, ZipEntry>()
            var entryCount = 0
            var blockedCount = 0
            val enumEntries = zip.entries()
            while (enumEntries.hasMoreElements()) {
                val entry = enumEntries.nextElement()
                entryCount++
                if (entryCount > ArchiveSecurity.MAX_ZIP_ENTRIES) {
                    throw SecurityException("EPUB 条目数超过 ${ArchiveSecurity.MAX_ZIP_ENTRIES} 安全上限")
                }
                if (entry.isDirectory) continue
                val norm = ArchiveSecurity.normalizeZipEntryPath(entry.name)
                if (norm == null) {
                    blockedCount++
                    continue
                }
                exactMap[norm] = entry
                lowerMap[norm.lowercase()] = entry
            }

            fun find(path: String): ZipEntry? = exactMap[path] ?: lowerMap[path.lowercase()]

            val containerEntry = find("META-INF/container.xml")
                ?: throw IllegalStateException("无效 EPUB：缺少 META-INF/container.xml")
            val containerXml = ArchiveSecurity.readZipEntryBytesBounded(
                zip,
                containerEntry,
                ArchiveSecurity.MAX_TEXT_ENTRY_BYTES
            ).toString(Charsets.UTF_8)
            val opfRawPath = parseContainerOpfPath(containerXml)
                ?: throw IllegalStateException("无效 EPUB：未找到 OPF rootfile 路径")
            val opfPath = ArchiveSecurity.normalizeZipEntryPath(opfRawPath)
                ?: throw SecurityException("EPUB OPF 路径非法：$opfRawPath")
            val opfEntry = find(opfPath)
                ?: throw IllegalStateException("无效 EPUB：缺少 OPF 文件 ($opfPath)")

            val opfXml = ArchiveSecurity.readZipEntryBytesBounded(
                zip,
                opfEntry,
                ArchiveSecurity.MAX_TEXT_ENTRY_BYTES
            ).toString(Charsets.UTF_8)
            val opfBaseDir = opfPath.substringBeforeLast('/', "")
            val opfParsed = parseOpf(opfXml, opfBaseDir)

            val chapterList = ArrayList<EpubChapter>()
            val pathToChapterIdx = HashMap<String, Int>()
            opfParsed.spineIdRefs.forEach { idref ->
                val item = opfParsed.manifestById[idref] ?: return@forEach
                if (find(item.entryPath) == null) return@forEach
                val idx = chapterList.size
                chapterList.add(
                    EpubChapter(
                        index = idx,
                        entryPath = item.entryPath,
                        title = "",
                        mediaType = item.mediaType
                    )
                )
                pathToChapterIdx[item.entryPath] = idx
                pathToChapterIdx[item.entryPath.lowercase()] = idx
            }

            if (chapterList.isEmpty()) {
                throw IllegalStateException("EPUB 中未找到可阅读的章节内容")
            }

            // 优先解析 EPUB3 nav，其次 EPUB2 toc.ncx
            val navItem = opfParsed.manifestById.values.firstOrNull { item ->
                item.properties.split(Regex("\\s+")).any { it.equals("nav", ignoreCase = true) }
            }
            val parsedToc = mutableListOf<EpubTocEntry>()
            if (navItem != null) {
                find(navItem.entryPath)?.let { navEntry ->
                    val navText = ArchiveSecurity.readZipEntryBytesBounded(
                        zip,
                        navEntry,
                        ArchiveSecurity.MAX_TEXT_ENTRY_BYTES
                    ).toString(Charsets.UTF_8)
                    val navBase = navItem.entryPath.substringBeforeLast('/', "")
                    parsedToc.addAll(parseEpub3Nav(navText, navBase, pathToChapterIdx))
                }
            }
            if (parsedToc.isEmpty()) {
                val ncxItem = opfParsed.spineTocId?.let { opfParsed.manifestById[it] }
                    ?: opfParsed.manifestById.values.firstOrNull {
                        it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true)
                    }
                if (ncxItem != null) {
                    find(ncxItem.entryPath)?.let { ncxEntry ->
                        val ncxText = ArchiveSecurity.readZipEntryBytesBounded(
                            zip,
                            ncxEntry,
                            ArchiveSecurity.MAX_TEXT_ENTRY_BYTES
                        ).toString(Charsets.UTF_8)
                        val ncxBase = ncxItem.entryPath.substringBeforeLast('/', "")
                        parsedToc.addAll(parseNcxToc(ncxText, ncxBase, pathToChapterIdx))
                    }
                }
            }

            val chapterLabelByIdx = HashMap<Int, String>()
            parsedToc.forEach { toc ->
                if (!chapterLabelByIdx.containsKey(toc.chapterIndex) && toc.title.isNotBlank()) {
                    chapterLabelByIdx[toc.chapterIndex] = toc.title
                }
            }
            val finalChapters = chapterList.map { ch ->
                ch.copy(title = chapterLabelByIdx[ch.index] ?: "第 ${ch.index + 1} 章")
            }
            val finalToc = if (parsedToc.isNotEmpty()) {
                parsedToc
            } else {
                finalChapters.map { EpubTocEntry(it.title, it.index) }
            }

            return EpubBook(
                title = opfParsed.title.ifBlank { fallbackTitle.substringBeforeLast('.') },
                author = opfParsed.author,
                chapters = finalChapters,
                tocEntries = finalToc,
                zipFile = zip,
                exactEntries = exactMap,
                lowerEntries = lowerMap,
                blockedUnsafeEntries = blockedCount
            )
        } catch (t: Throwable) {
            runCatching { zip.close() }
            throw t
        }
    }

    private fun parseContainerOpfPath(xml: String): String? {
        val doc = parseSafeXmlDocument(xml)
        val all = doc.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i) as? Element ?: continue
            if (localTagName(el) == "rootfile") {
                val fullPath = el.getAttribute("full-path")
                if (fullPath.isNotBlank()) return fullPath.trim()
            }
        }
        return null
    }

    private data class OpfParseResult(
        val title: String,
        val author: String,
        val manifestById: Map<String, EpubManifestItem>,
        val spineIdRefs: List<String>,
        val spineTocId: String?
    )

    private fun parseOpf(xml: String, opfBaseDir: String): OpfParseResult {
        val doc = parseSafeXmlDocument(xml)
        var title = ""
        var author = ""
        val manifest = LinkedHashMap<String, EpubManifestItem>()
        val spine = ArrayList<String>()
        var spineTocId: String? = null

        val all = doc.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i) as? Element ?: continue
            when (localTagName(el)) {
                "title" -> if (title.isBlank()) {
                    title = el.textContent.orEmpty().trim()
                }
                "creator" -> if (author.isBlank()) {
                    author = el.textContent.orEmpty().trim()
                }
                "item" -> {
                    val id = el.getAttribute("id").trim()
                    val href = el.getAttribute("href").trim()
                    val mediaType = el.getAttribute("media-type").trim()
                    val props = el.getAttribute("properties").trim()
                    if (id.isNotBlank() && href.isNotBlank()) {
                        val resolved = ArchiveSecurity.resolveZipRelativePath(opfBaseDir, href)
                        if (resolved != null) {
                            manifest[id] = EpubManifestItem(id, resolved, mediaType, props)
                        }
                    }
                }
                "spine" -> {
                    spineTocId = el.getAttribute("toc").trim().takeIf { it.isNotBlank() }
                }
                "itemref" -> {
                    val idref = el.getAttribute("idref").trim()
                    if (idref.isNotBlank()) spine.add(idref)
                }
            }
        }
        return OpfParseResult(title, author, manifest, spine, spineTocId)
    }

    private fun extractTocNavBlockLinear(navHtml: String): String {
        var searchFrom = 0
        while (searchFrom < navHtml.length) {
            val navStart = navHtml.indexOf("<nav", startIndex = searchFrom, ignoreCase = true)
            if (navStart < 0) break
            val nextChar = navHtml.getOrNull(navStart + 4)
            if (nextChar != null && !nextChar.isWhitespace() && nextChar != '>') {
                searchFrom = navStart + 4
                continue
            }
            val openEnd = navHtml.indexOf('>', startIndex = navStart + 4)
            if (openEnd < 0) break
            val navClose = navHtml.indexOf("</nav>", startIndex = openEnd + 1, ignoreCase = true)
            if (navClose < 0) break
            val header = navHtml.substring(navStart, openEnd + 1)
            if (header.contains("toc", ignoreCase = true)) {
                return navHtml.substring(openEnd + 1, navClose)
            }
            searchFrom = navClose + 6
        }
        return navHtml
    }

    private fun extractHrefAttrLinear(attrs: String): String {
        var i = 0
        val len = attrs.length
        while (i < len) {
            while (i < len && attrs[i].isWhitespace()) i++
            if (i >= len) break
            val nameStart = i
            while (i < len && !attrs[i].isWhitespace() && attrs[i] != '=' && attrs[i] != '>') i++
            val attrName = attrs.substring(nameStart, i)
            while (i < len && attrs[i].isWhitespace()) i++
            if (i < len && attrs[i] == '=') {
                i++
                while (i < len && attrs[i].isWhitespace()) i++
                if (i >= len) break
                val quote = attrs[i]
                val value: String
                if (quote == '"' || quote == '\'') {
                    i++
                    val valStart = i
                    while (i < len && attrs[i] != quote) i++
                    value = attrs.substring(valStart, i)
                    if (i < len) i++
                } else {
                    val valStart = i
                    while (i < len && !attrs[i].isWhitespace() && attrs[i] != '>') i++
                    value = attrs.substring(valStart, i)
                }
                if (attrName.equals("href", ignoreCase = true)) {
                    return value.trim()
                }
            }
        }
        return ""
    }

    private fun stripTagsAndCollapseLinear(raw: String): String {
        val sb = StringBuilder(raw.length)
        var inTag = false
        var lastWasSpace = true
        for (ch in raw) {
            when {
                ch == '<' -> {
                    inTag = true
                    if (!lastWasSpace) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                }
                ch == '>' -> inTag = false
                inTag -> Unit
                ch.isWhitespace() -> {
                    if (!lastWasSpace) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                }
                else -> {
                    sb.append(ch)
                    lastWasSpace = false
                }
            }
        }
        return sb.toString().trim()
    }

    private fun parseEpub3Nav(
        navHtml: String,
        navBaseDir: String,
        pathToChapterIdx: Map<String, Int>
    ): List<EpubTocEntry> {
        val out = ArrayList<EpubTocEntry>()
        val navBlock = extractTocNavBlockLinear(navHtml)
        var pos = 0
        while (pos < navBlock.length && out.size < MAX_TOC_ENTRIES) {
            val aStart = navBlock.indexOf("<a", startIndex = pos, ignoreCase = true)
            if (aStart < 0) break
            val nextCh = navBlock.getOrNull(aStart + 2)
            if (nextCh == null || !nextCh.isWhitespace()) {
                pos = aStart + 2
                continue
            }
            val openEnd = navBlock.indexOf('>', startIndex = aStart + 2)
            if (openEnd < 0) break
            val aClose = navBlock.indexOf("</a>", startIndex = openEnd + 1, ignoreCase = true)
            if (aClose < 0) break
            val attrs = navBlock.substring(aStart + 2, openEnd)
            val href = extractHrefAttrLinear(attrs)
            val label = stripTagsAndCollapseLinear(navBlock.substring(openEnd + 1, aClose))
            pos = aClose + 4
            if (href.isBlank() || label.isBlank()) continue
            val resolved = ArchiveSecurity.resolveZipRelativePath(navBaseDir, href) ?: continue
            val chIdx = pathToChapterIdx[resolved] ?: pathToChapterIdx[resolved.lowercase()] ?: continue
            val frag = href.substringAfter('#', "")
            out.add(EpubTocEntry(title = label, chapterIndex = chIdx, fragment = frag))
        }
        return out
    }

    private fun parseNcxToc(
        ncxXml: String,
        ncxBaseDir: String,
        pathToChapterIdx: Map<String, Int>
    ): List<EpubTocEntry> {
        val out = ArrayList<EpubTocEntry>()
        runCatching {
            val doc = parseSafeXmlDocument(ncxXml)

            fun walkNavPoint(np: Element, depth: Int) {
                if (out.size >= MAX_TOC_ENTRIES) return
                var label = ""
                var src = ""
                val childNavPoints = ArrayList<Element>()
                val children = np.childNodes
                for (i in 0 until children.length) {
                    val child = children.item(i) as? Element ?: continue
                    when (localTagName(child)) {
                        "navlabel" -> if (label.isBlank()) {
                            val sub = child.getElementsByTagName("*")
                            for (j in 0 until sub.length) {
                                val textEl = sub.item(j) as? Element ?: continue
                                if (localTagName(textEl) == "text") {
                                    label = textEl.textContent.orEmpty().trim()
                                    if (label.isNotBlank()) break
                                }
                            }
                        }
                        "content" -> if (src.isBlank()) {
                            src = child.getAttribute("src").trim()
                        }
                        "navpoint" -> childNavPoints.add(child)
                    }
                }
                if (src.isNotBlank()) {
                    val resolved = ArchiveSecurity.resolveZipRelativePath(ncxBaseDir, src)
                    val chIdx = resolved?.let { pathToChapterIdx[it] ?: pathToChapterIdx[it.lowercase()] }
                    if (chIdx != null) {
                        val frag = src.substringAfter('#', "")
                        out.add(
                            EpubTocEntry(
                                title = label.ifBlank { "第 ${chIdx + 1} 章" },
                                chapterIndex = chIdx,
                                fragment = frag,
                                depth = depth.coerceIn(0, 3)
                            )
                        )
                    }
                }
                for (subNp in childNavPoints) {
                    if (out.size >= MAX_TOC_ENTRIES) break
                    walkNavPoint(subNp, depth + 1)
                }
            }

            val rootChildren = doc.documentElement?.childNodes ?: return@runCatching
            for (i in 0 until rootChildren.length) {
                val el = rootChildren.item(i) as? Element ?: continue
                if (localTagName(el) == "navmap") {
                    val navChildren = el.childNodes
                    for (j in 0 until navChildren.length) {
                        val np = navChildren.item(j) as? Element ?: continue
                        if (localTagName(np) == "navpoint") {
                            walkNavPoint(np, 0)
                        }
                    }
                }
            }
        }
        return out
    }
}

private const val EPUB_LOCAL_HOST = "epub.local"
private const val MAX_EPUB_CHAPTER_BYTES = 60L * 1024L * 1024L
private const val EPUB_HTML_CSP =
    "default-src 'none'; base-uri 'none'; form-action 'none'; style-src 'unsafe-inline' https://epub.local; img-src data: https://epub.local; font-src data: https://epub.local;"
private const val EPUB_SVG_CSP =
    "default-src 'none'; style-src 'unsafe-inline'"

private fun emptyEpubResponse(status: Int, reason: String): WebResourceResponse =
    WebResourceResponse("text/plain", "UTF-8", status, reason, emptyMap(), ByteArrayInputStream(ByteArray(0)))

private fun guessEpubMime(path: String): Pair<String, String?> {
    val ext = path.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "xhtml", "html", "htm" -> "text/html" to "UTF-8"
        "css" -> "text/css" to "UTF-8"
        "svg" -> "image/svg+xml" to "UTF-8"
        "png" -> "image/png" to null
        "jpg", "jpeg" -> "image/jpeg" to null
        "webp" -> "image/webp" to null
        "gif" -> "image/gif" to null
        "ttf" -> "font/ttf" to null
        "otf" -> "font/otf" to null
        "woff" -> "font/woff" to null
        "woff2" -> "font/woff2" to null
        else -> "application/octet-stream" to null
    }
}

private fun injectEpubReaderCss(rawHtml: String, theme: EpubReaderTheme): ByteArray {
    val cssBlock = """
        <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=3.0">
        <style id="nas-epub-theme-css">
            html, body {
                background-color: ${theme.bgHex} !important;
                color: ${theme.fgHex} !important;
                margin: 0 !important;
                padding: 16px 18px 48px 18px !important;
                line-height: 1.75 !important;
                max-width: 100vw !important;
                overflow-x: hidden !important;
                word-wrap: break-word !important;
                overflow-wrap: anywhere !important;
                -webkit-text-size-adjust: 100%;
            }
            body, p, div, section, article, span, h1, h2, h3, h4, h5, h6, li, blockquote, dd, dt {
                color: ${theme.fgHex} !important;
                background-color: transparent !important;
            }
            img, svg, image {
                max-width: 100% !important;
                height: auto !important;
                display: block;
                margin: 8px auto;
            }
            table { display: block !important; max-width: 100% !important; overflow-x: auto !important; }
            a { color: #0A84FF !important; text-decoration: none; }
            blockquote {
                border-left: 3px solid ${theme.secHex};
                margin-left: 0;
                padding-left: 12px;
                color: ${theme.secHex} !important;
            }
        </style>
    """.trimIndent()
    val headClose = rawHtml.indexOf("</head>", ignoreCase = true)
    val out = when {
        headClose >= 0 -> rawHtml.substring(0, headClose) + cssBlock + rawHtml.substring(headClose)
        rawHtml.contains("<body", ignoreCase = true) -> {
            val bodyIdx = rawHtml.indexOf("<body", ignoreCase = true)
            rawHtml.substring(0, bodyIdx) + "<head>$cssBlock</head>" + rawHtml.substring(bodyIdx)
        }
        else -> "<!DOCTYPE html><html><head>$cssBlock</head><body>$rawHtml</body></html>"
    }
    return out.toByteArray(Charsets.UTF_8)
}

/**
 * 零第三方依赖原生 EPUB 电子书阅读器：
 * - 虚拟域沙盒 https://epub.local/<entry-path>，禁用 JS / file / content / 第三方 Cookie，严格拦截外部请求
 * - 严格防 ZipSlip（路径规范化 + 校验）与防 ZipBomb（20,000 条目上限 + 实时流式字节上限）
 * - 支持目录抽屉、纸白/暖黄/深灰主题、85%-160% 字号调节、章节进度条与断点续读
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EpubReaderDialog(
    fileName: String,
    fileUrl: String,
    fullPath: String = fileUrl,
    onDownload: (() -> Unit)? = null,
    onDocumentLoaded: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { StudyWorkspaceStore.get(context) }

    var book by remember { mutableStateOf<EpubBook?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var currentChapterIndex by remember { mutableIntStateOf(0) }
    var pendingRestoreRatio by remember { mutableFloatStateOf(0f) }
    var currentScrollRatio by remember { mutableFloatStateOf(0f) }
    var theme by remember { mutableStateOf(EpubReaderTheme.PAPER) }
    var textZoom by remember { mutableIntStateOf(105) }
    var showTocSheet by remember { mutableStateOf(false) }
    var chapterFragment by remember { mutableStateOf("") }
    var blockedNotice by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(blockedNotice) {
        if (blockedNotice != null) {
            delay(2600L)
            blockedNotice = null
        }
    }

    LaunchedEffect(fileUrl, fullPath) {
        book?.closeQuietly()
        book = null
        errorMsg = null
        downloadProgress = 0f
        try {
            val parsed = withContext(Dispatchers.IO) {
                val localFile = store.resolveCachedFile(fullPath)
                    ?: ArchiveSecurity.resolveSafeLocalFile(context, fileUrl)
                    ?: run {
                        val fetched = OfficeDocumentCodec.fetchFileMultiThread(context, fileUrl, fileName) {
                            downloadProgress = it
                        }
                        if (fetched.isFile && fetched.length() > 0L && fullPath.startsWith("/") && !store.isPathProtected(fullPath)) {
                            store.putCacheFile(fullPath, fetched, pin = false, name = fileName)
                        } else {
                            fetched
                        }
                    }
                EpubBookParser.parse(localFile, fileName)
            }
            val (savedCh, savedRatio) = store.getEpubProgress(fullPath)
            val safeCh = savedCh.coerceIn(0, parsed.chapters.lastIndex)
            currentChapterIndex = safeCh
            pendingRestoreRatio = savedRatio
            currentScrollRatio = savedRatio
            book = parsed
            if (parsed.blockedUnsafeEntries > 0) {
                blockedNotice = "已自动过滤 ${parsed.blockedUnsafeEntries} 个异常压缩路径"
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            errorMsg = t.message ?: "EPUB 解析失败"
        }
    }

    // 节流保存当前章节与滚动比例
    LaunchedEffect(currentChapterIndex, currentScrollRatio, book) {
        if (book != null && !store.isPathProtected(fullPath)) {
            delay(350L)
            store.saveEpubProgress(fullPath, currentChapterIndex, currentScrollRatio)
        }
    }

    val latestFullPath by rememberUpdatedState(fullPath)
    val latestChapterIndex by rememberUpdatedState(currentChapterIndex)
    val latestScrollRatio by rememberUpdatedState(currentScrollRatio)
    val latestBook by rememberUpdatedState(book)
    val latestTheme by rememberUpdatedState(theme)
    val latestTextZoom by rememberUpdatedState(textZoom)
    val latestOnDocumentLoaded by rememberUpdatedState(onDocumentLoaded)
    val notifiedDocKeys = remember { mutableSetOf<Pair<String, String>>() }
    val chapterLoadedBytes = remember { AtomicLong(0L) }

    DisposableEffect(Unit) {
        onDispose {
            if (latestBook != null && !store.isPathProtected(latestFullPath)) {
                store.saveEpubProgress(latestFullPath, latestChapterIndex, latestScrollRatio)
            }
            webViewRef?.apply {
                stopLoading()
                removeAllViews()
                destroy()
            }
            webViewRef = null
            latestBook?.closeQuietly()
        }
    }

    fun selectChapter(index: Int, fragment: String = "", restoreRatio: Float = 0f) {
        val activeBook = book ?: return
        val clamped = index.coerceIn(0, activeBook.chapters.lastIndex)
        currentChapterIndex = clamped
        chapterFragment = fragment
        pendingRestoreRatio = restoreRatio
        currentScrollRatio = restoreRatio
        if (!store.isPathProtected(fullPath)) {
            store.saveEpubProgress(fullPath, clamped, restoreRatio)
        }
    }

    val activeBook = book
    val currentChapter = activeBook?.chapters?.getOrNull(currentChapterIndex)

    LaunchedEffect(activeBook, currentChapter, errorMsg, fullPath, fileUrl) {
        if (errorMsg == null &&
            activeBook != null &&
            activeBook.chapters.isNotEmpty() &&
            currentChapter != null
        ) {
            if (notifiedDocKeys.add(fullPath to fileUrl)) {
                latestOnDocumentLoaded?.invoke()
            }
        }
    }

    LaunchedEffect(activeBook, currentChapterIndex, chapterFragment, theme) {
        chapterLoadedBytes.set(0L)
        val wv = webViewRef ?: return@LaunchedEffect
        val ch = activeBook?.chapters?.getOrNull(currentChapterIndex) ?: return@LaunchedEffect
        wv.setBackgroundColor(theme.canvasColor)
        val fragSuffix = if (chapterFragment.isNotBlank()) "#$chapterFragment" else ""
        wv.loadUrl("https://$EPUB_LOCAL_HOST/${ch.entryPath}$fragSuffix")
    }

    Surface(modifier = Modifier.fillMaxSize(), color = theme.barBg) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(theme.barBg)
                .navigationBarsPadding()
        ) {
            // 顶栏
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.barBg)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = theme.barFg, modifier = Modifier.size(20.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeBook?.title ?: fileName,
                            color = theme.barFg,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = currentChapter?.title ?: if (activeBook != null) "共 ${activeBook.chapters.size} 章" else "正在解析...",
                            color = theme.barFg.copy(alpha = 0.65f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (activeBook != null) {
                        IconButton(onClick = { showTocSheet = true }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.AutoMirrored.Rounded.FormatListBulleted,
                                contentDescription = "目录",
                                tint = theme.barFg,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { textZoom = (textZoom - 10).coerceAtLeast(85) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.TextDecrease, contentDescription = "缩小字号", tint = theme.barFg, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { textZoom = (textZoom + 10).coerceAtMost(160) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.TextIncrease, contentDescription = "放大字号", tint = theme.barFg, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { theme = theme.next() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        val icon = when (theme) {
                            EpubReaderTheme.PAPER -> Icons.Rounded.LightMode
                            EpubReaderTheme.WARM -> Icons.Rounded.Palette
                            EpubReaderTheme.NIGHT -> Icons.Rounded.DarkMode
                        }
                        Icon(icon, contentDescription = "切换主题", tint = theme.barFg, modifier = Modifier.size(18.dp))
                    }
                    if (onDownload != null) {
                        IconButton(onClick = onDownload, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Download, contentDescription = "下载", tint = theme.barFg, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                IosHairlineDivider(startIndent = 0.dp)
            }

            AnimatedVisibility(
                visible = blockedNotice != null,
                enter = expandVertically(appleTween(180)) + fadeIn(appleTween(180)),
                exit = shrinkVertically(appleTween(180)) + fadeOut(appleTween(180))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LiquidPalette.SystemOrange.copy(alpha = 0.16f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = blockedNotice.orEmpty(),
                        color = theme.barFg,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 内容区
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    errorMsg != null -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("EPUB 打开失败", color = theme.barFg, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Text(errorMsg.orEmpty(), color = theme.barFg.copy(alpha = 0.7f), fontSize = 13.sp)
                    }

                    activeBook == null || currentChapter == null -> Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = LiquidPalette.FireflyTeal)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (downloadProgress in 0.01f..0.99f) "下载中 ${(downloadProgress * 100).toInt()}%" else "正在解析电子书...",
                            color = theme.barFg.copy(alpha = 0.7f),
                            fontSize = 13.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }

                    else -> AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                setBackgroundColor(latestTheme.canvasColor)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                settings.apply {
                                    javaScriptEnabled = false
                                    domStorageEnabled = false
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    allowFileAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    allowUniversalAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    saveFormData = false
                                    databaseEnabled = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    cacheMode = WebSettings.LOAD_NO_CACHE
                                    textZoom = latestTextZoom
                                    setSupportZoom(true)
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    javaScriptCanOpenWindowsAutomatically = false
                                    setSupportMultipleWindows(false)
                                }
                                setOnScrollChangeListener { v, _, scrollY, _, _ ->
                                    val wv = v as? WebView ?: return@setOnScrollChangeListener
                                    val maxScroll = (wv.contentHeight * wv.scale - wv.height).coerceAtLeast(1f)
                                    currentScrollRatio = (scrollY / maxScroll).coerceIn(0f, 1f)
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri = request?.url ?: return true
                                        if (uri.scheme.equals("https", ignoreCase = true) &&
                                            uri.host.equals(EPUB_LOCAL_HOST, ignoreCase = true)
                                        ) {
                                            val rawRel = uri.path?.removePrefix("/").orEmpty()
                                            val norm = ArchiveSecurity.normalizeZipEntryPath(rawRel)
                                            val bookNow = latestBook
                                            if (norm != null && bookNow != null) {
                                                val targetIdx = bookNow.chapters.indexOfFirst {
                                                    it.entryPath == norm || it.entryPath.equals(norm, ignoreCase = true)
                                                }
                                                if (targetIdx >= 0) {
                                                    selectChapter(targetIdx, uri.fragment.orEmpty(), 0f)
                                                    return true
                                                }
                                            }
                                        }
                                        blockedNotice = "阅读器已拦截外部链接跳转"
                                        return true
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse {
                                        val uri = request?.url ?: return emptyEpubResponse(403, "Forbidden")
                                        if (!uri.scheme.equals("https", ignoreCase = true) ||
                                            !uri.host.equals(EPUB_LOCAL_HOST, ignoreCase = true) ||
                                            uri.port != -1
                                        ) {
                                            return emptyEpubResponse(403, "Forbidden")
                                        }
                                        val rawRel = uri.path?.removePrefix("/").orEmpty()
                                        val normPath = ArchiveSecurity.normalizeZipEntryPath(rawRel)
                                            ?: return emptyEpubResponse(403, "Forbidden")
                                        val bookNow = latestBook ?: return emptyEpubResponse(404, "Not Found")
                                        val entry = bookNow.findEntry(normPath)
                                            ?: return emptyEpubResponse(404, "Not Found")

                                        val (mime, encoding) = guessEpubMime(normPath)
                                        val isHtmlDoc = mime == "text/html"
                                        val maxBytes = if (isHtmlDoc || mime == "text/css") {
                                            ArchiveSecurity.MAX_TEXT_ENTRY_BYTES
                                        } else {
                                            ArchiveSecurity.MAX_IMAGE_ENTRY_BYTES
                                        }
                                        val remainingChapter = MAX_EPUB_CHAPTER_BYTES - chapterLoadedBytes.get()
                                        if (remainingChapter <= 0L) {
                                            return emptyEpubResponse(403, "Chapter Budget Exceeded")
                                        }
                                        val rawBytes = runCatching {
                                            bookNow.readEntryBytes(entry, minOf(maxBytes, remainingChapter))
                                        }.getOrNull() ?: return emptyEpubResponse(403, "Payload Limit Exceeded")
                                        if (chapterLoadedBytes.addAndGet(rawBytes.size.toLong()) > MAX_EPUB_CHAPTER_BYTES) {
                                            return emptyEpubResponse(403, "Chapter Budget Exceeded")
                                        }

                                        return if (isHtmlDoc) {
                                            val injected = injectEpubReaderCss(
                                                String(rawBytes, Charsets.UTF_8),
                                                latestTheme
                                            )
                                            WebResourceResponse(
                                                "text/html",
                                                "UTF-8",
                                                200,
                                                "OK",
                                                mapOf(
                                                    "Content-Security-Policy" to EPUB_HTML_CSP,
                                                    "X-Content-Type-Options" to "nosniff"
                                                ),
                                                ByteArrayInputStream(injected)
                                            )
                                        } else if (mime == "image/svg+xml") {
                                            WebResourceResponse(
                                                mime,
                                                encoding,
                                                200,
                                                "OK",
                                                mapOf(
                                                    "Content-Security-Policy" to EPUB_SVG_CSP,
                                                    "X-Content-Type-Options" to "nosniff"
                                                ),
                                                ByteArrayInputStream(rawBytes)
                                            )
                                        } else {
                                            WebResourceResponse(
                                                mime,
                                                encoding,
                                                200,
                                                "OK",
                                                mapOf("X-Content-Type-Options" to "nosniff"),
                                                ByteArrayInputStream(rawBytes)
                                            )
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        val restore = pendingRestoreRatio
                                        if (view != null && restore > 0.01f && chapterFragment.isBlank()) {
                                            pendingRestoreRatio = 0f
                                            view.postDelayed({
                                                val maxScroll = (view.contentHeight * view.scale - view.height).coerceAtLeast(0f)
                                                if (maxScroll > 0f) {
                                                    view.scrollTo(0, (maxScroll * restore).roundToInt())
                                                }
                                            }, 100L)
                                        }
                                    }
                                }
                                val fragSuffix = if (chapterFragment.isNotBlank()) "#$chapterFragment" else ""
                                loadUrl("https://$EPUB_LOCAL_HOST/${currentChapter.entryPath}$fragSuffix")
                            }
                        },
                        update = { wv ->
                            wv.setBackgroundColor(latestTheme.canvasColor)
                            if (wv.settings.textZoom != latestTextZoom) {
                                wv.settings.textZoom = latestTextZoom
                            }
                        }
                    )
                }
            }

            // 底栏：上一章 / 章节进度滑块 / 下一章
            if (activeBook != null && activeBook.chapters.isNotEmpty()) {
                val total = activeBook.chapters.size
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(theme.barBg)
                ) {
                    IosHairlineDivider(startIndent = 0.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = { selectChapter(currentChapterIndex - 1) },
                            enabled = currentChapterIndex > 0,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ChevronLeft,
                                contentDescription = "上一章",
                                tint = if (currentChapterIndex > 0) theme.barFg else theme.barFg.copy(alpha = 0.35f)
                            )
                        }

                        if (total > 1) {
                            Slider(
                                value = currentChapterIndex.toFloat(),
                                onValueChange = { nextVal ->
                                    val idx = nextVal.roundToInt().coerceIn(0, total - 1)
                                    if (idx != currentChapterIndex) selectChapter(idx)
                                },
                                valueRange = 0f..(total - 1).toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = LiquidPalette.FireflyTeal,
                                    activeTrackColor = LiquidPalette.FireflyTeal,
                                    inactiveTrackColor = theme.barFg.copy(alpha = 0.18f)
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }

                        Text(
                            text = "${currentChapterIndex + 1} / $total",
                            color = theme.barFg.copy(alpha = 0.78f),
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium
                        )

                        IconButton(
                            onClick = { selectChapter(currentChapterIndex + 1) },
                            enabled = currentChapterIndex < total - 1,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = "下一章",
                                tint = if (currentChapterIndex < total - 1) theme.barFg else theme.barFg.copy(alpha = 0.35f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTocSheet && activeBook != null) {
        ModalBottomSheet(
            onDismissRequest = { showTocSheet = false },
            shape = RoundedCornerShape(topStart = AppleDockRadius, topEnd = AppleDockRadius),
            containerColor = LiquidPalette.DialogSurface,
            contentColor = LiquidPalette.TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = activeBook.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (activeBook.author.isNotBlank()) {
                    Text(
                        text = activeBook.author,
                        color = LiquidPalette.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IosHairlineDivider(startIndent = 0.dp)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(activeBook.tocEntries) { toc ->
                        val isCurrent = toc.chapterIndex == currentChapterIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isCurrent) LiquidPalette.FireflyTeal.copy(alpha = 0.14f)
                                    else Color.Transparent
                                )
                                .clickable {
                                    showTocSheet = false
                                    selectChapter(toc.chapterIndex, toc.fragment, 0f)
                                }
                                .padding(
                                    start = (12 + toc.depth * 14).dp,
                                    end = 12.dp,
                                    top = 10.dp,
                                    bottom = 10.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = toc.title,
                                color = if (isCurrent) LiquidPalette.FireflyTeal else LiquidPalette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${toc.chapterIndex + 1}",
                                color = LiquidPalette.TextMuted,
                                fontSize = 12.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                }
            }
        }
    }
}
