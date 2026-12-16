package io.github.auconputer.app.data

import android.content.Context
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.*
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.*
import javax.xml.parsers.DocumentBuilderFactory

data class ExcelSheet(val name: String, val xmlEntryPath: String, val rows: List<List<String>>)
data class PptSlide(val slideNum: Int, val xmlEntryPath: String, val lines: List<String>)

sealed interface ParsedOfficeDoc {
    data class Word(val paragraphs: List<String>) : ParsedOfficeDoc
    data class Excel(val sheets: List<ExcelSheet>, val isCsv: Boolean = false) : ParsedOfficeDoc
    data class Ppt(val slides: List<PptSlide>) : ParsedOfficeDoc
}

object OfficeDocumentCodec {
    private const val MB = 1048576L
    private const val CHUNK = 65536
    private const val TTL = 7200000L
    private const val MAX_OFFICE_DOWNLOAD_BYTES = 256L * 1024L * 1024L
    private const val MAX_REMOTE_RANGE_BYTES = 16L * 1024L * 1024L
    private const val MAX_REMOTE_CD_BYTES = 10L * 1024L * 1024L
    private const val MAX_OFFICE_TOTAL_MEM_BYTES = 64L * 1024L * 1024L
    private data class ZE(val name: String, val method: Int, val comp: Long, val uncomp: Long, val off: Long)

    private fun client(ctx: Context): OkHttpClient =
        SharedHttpPool.newClient(connectSec = 8, readSec = 30, writeSec = 30, forceHttp1 = true)

    private fun dirOf(ctx: Context): File {
        val d = File(ctx.cacheDir, "doc_cache").apply { mkdirs() }
        val now = System.currentTimeMillis()
        d.listFiles()?.forEach { if (now - it.lastModified() > TTL) it.delete() }
        return d
    }

    private fun rangeReq(url: String, s: Long, e: Long) =
        Request.Builder().url(url).header("Range", "bytes=$s-$e").build()

    // ---------------- download ----------------

    suspend fun fetchFileMultiThread(
        context: Context,
        fileUrl: String,
        fileName: String,
        bypassCache: Boolean = false,
        ephemeral: Boolean = false,
        onProgress: (Float) -> Unit = {}
    ): File {
        ArchiveSecurity.resolveSafeLocalFile(context, fileUrl)?.let { local ->
            onProgress(1f)
            return local
        }
        if (fileUrl.trim().startsWith("file://", ignoreCase = true)) {
            throw SecurityException("已拦截非安全沙盒本地路径")
        }
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = if (ephemeral) context.cacheDir else dirOf(context)
        val name = if (ephemeral) {
            "ephemeral_preview_${System.nanoTime()}_$safeName"
        } else {
            val keyHash = fileUrl.substringBefore('?').hashCode().toUInt().toString(16)
            "${keyHash}_$safeName"
        }
        val target = File(dir, name)
        if (!ephemeral && !bypassCache && target.isFile && target.length() > 0) { onProgress(1f); return target }
        val client = client(context)
        val (total, ranged) = probe(client, fileUrl)
        if (total > MAX_OFFICE_DOWNLOAD_BYTES) {
            throw SecurityException("文件体积超过 256 MB 安全上限")
        }
        val part = File(dir, "$name.part")
        try {
            if (total >= 4 * MB && ranged) multiDownload(client, fileUrl, total, part, onProgress)
            else singleDownload(client, fileUrl, total, part, onProgress)
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
        } catch (t: Throwable) {
            runCatching { part.delete() }
            if (ephemeral) runCatching { target.delete() }
            throw t
        }
        onProgress(1f)
        return target
    }

    private fun probe(client: OkHttpClient, url: String): Pair<Long, Boolean> {
        val result = try {
            client.newCall(rangeReq(url, 0, 0)).execute().use { r ->
                val t = r.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
                if (r.code == 206 && t != null) t to true
                else (r.header("Content-Length")?.toLongOrNull() ?: 0L) to false
            }
        } catch (_: Throwable) {
            0L to false
        }
        if (result.first > MAX_OFFICE_DOWNLOAD_BYTES) {
            throw SecurityException("文件体积超过 256 MB 安全上限")
        }
        return result
    }

    private suspend fun multiDownload(
        client: OkHttpClient, url: String, total: Long, out: File, onProgress: (Float) -> Unit
    ) = coroutineScope {
        require(total in 1L..MAX_OFFICE_DOWNLOAD_BYTES) { "下载文件体积异常或超过 256 MB 安全上限" }
        val spaceDir = out.parentFile ?: out
        require(spaceDir.usableSpace > total + 16L * MB) { "设备可用缓存空间不足" }
        if (out.exists()) out.delete()
        RandomAccessFile(out, "rw").use { it.setLength(total) }
        val done = AtomicLong(0L)
        val lastUiReportMs = AtomicLong(0L)
        val per = (total / 4).coerceAtLeast(1L)
        (0 until 4).map { i ->
            async(Dispatchers.IO) {
                val s = i.toLong() * per
                val e = if (i == 3) total - 1 else minOf(s + per - 1, total - 1)
                if (s > e) return@async
                val expectedLen = e - s + 1
                var written = 0L
                RandomAccessFile(out, "rw").use { raf ->
                    client.newCall(rangeReq(url, s, e)).execute().use { resp ->
                        check(resp.isSuccessful) { "HTTP ${resp.code}" }
                        val inp = (resp.body ?: error("empty body")).byteStream()
                        val buf = ByteArray(CHUNK)
                        var pos = s
                        while (written < expectedLen) {
                            val toRead = minOf(buf.size.toLong(), expectedLen - written).toInt()
                            val n = inp.read(buf, 0, toRead); if (n <= 0) break
                            raf.seek(pos); raf.write(buf, 0, n); pos += n; written += n
                            val acc = done.addAndGet(n.toLong())
                            val now = System.currentTimeMillis()
                            val prev = lastUiReportMs.get()
                            if (now - prev >= 120L && lastUiReportMs.compareAndSet(prev, now)) {
                                onProgress((acc.toDouble() / total).toFloat().coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
        }.awaitAll()
    }

    private suspend fun singleDownload(
        client: OkHttpClient, url: String, total: Long, out: File, onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (total > MAX_OFFICE_DOWNLOAD_BYTES) {
            throw SecurityException("文件体积超过 256 MB 安全上限")
        }
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "HTTP ${resp.code}" }
            val len = if (total > 0) total else (resp.body?.contentLength() ?: -1L)
            if (len > MAX_OFFICE_DOWNLOAD_BYTES) {
                throw SecurityException("文件体积超过 256 MB 安全上限")
            }
            var done = 0L
            (resp.body ?: error("empty body")).byteStream().use { inp ->
                FileOutputStream(out).use { os ->
                    val buf = ByteArray(CHUNK)
                    while (true) {
                        val n = inp.read(buf); if (n <= 0) break
                        done += n
                        if (done > MAX_OFFICE_DOWNLOAD_BYTES) {
                            runCatching { out.delete() }
                            throw SecurityException("下载文件体积超过 256 MB 安全上限")
                        }
                        os.write(buf, 0, n)
                        if (len > 0) onProgress((done.toDouble() / len).toFloat().coerceIn(0f, 1f))
                    }
                }
            }
        }
    }

    // ---------------- remote parse ----------------

    suspend fun parseOfficeFromRemoteUrl(
        context: Context,
        fileUrl: String,
        fileName: String,
        bypassCache: Boolean = false,
        ephemeral: Boolean = false,
        onProgress: (Float) -> Unit = {}
    ): Pair<ParsedOfficeDoc, File?> {
        ArchiveSecurity.resolveSafeLocalFile(context, fileUrl)?.let { local ->
            onProgress(1f)
            return parseOfficeFile(local, fileName) to local
        }
        if (fileUrl.trim().startsWith("file://", ignoreCase = true)) {
            throw SecurityException("已拦截非安全沙盒本地路径")
        }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val client = client(context)
        if (ext == "csv") {
            val txt = fetchRange(client, fileUrl, 0, 512 * 1024L - 1).toString(Charsets.UTF_8)
            return ParsedOfficeDoc.Excel(parseCsv(txt), true) to null
        }
        suspend fun fallback(): Pair<ParsedOfficeDoc, File?> {
            val f = fetchFileMultiThread(
                context = context,
                fileUrl = fileUrl,
                fileName = fileName,
                bypassCache = bypassCache,
                ephemeral = ephemeral,
                onProgress = onProgress
            )
            return parseOfficeFile(f, fileName) to f
        }
        if (ext !in setOf("docx", "xlsx", "pptx")) return fallback()
        val (total, ranged) = probe(client, fileUrl)
        if (!ranged || total <= MB) return fallback()
        onProgress(0.05f)
        val files = fetchRemoteZip(client, fileUrl, total, ext)
        onProgress(1f)
        return toDoc(files, ext) to null
    }

    private fun fetchRange(client: OkHttpClient, url: String, s: Long, e: Long): ByteArray {
        require(s >= 0L && e >= s) { "非法 Range 区间: $s-$e" }
        client.newCall(rangeReq(url, s, e)).execute().use { r ->
            check(r.isSuccessful && (s == 0L || r.code == 206)) { "HTTP ${r.code}" }
            val limit = (e - s + 1).coerceAtMost(MAX_REMOTE_RANGE_BYTES)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(CHUNK)
            var got = 0L
            (r.body ?: error("empty body")).byteStream().use { inp ->
                while (got < limit) {
                    val toRead = minOf(buf.size.toLong(), limit - got).toInt()
                    val n = inp.read(buf, 0, toRead); if (n <= 0) break
                    out.write(buf, 0, n); got += n
                }
            }
            return out.toByteArray()
        }
    }

    private suspend fun fetchRemoteZip(
        client: OkHttpClient, url: String, total: Long, ext: String
    ): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val tailLen = minOf(65536L, total).toInt()
        val tailStart = total - tailLen
        val tail = fetchRange(client, url, tailStart, total - 1)
        val eocd = findEocd(tail)
        check(eocd >= 0) { "EOCD not found" }
        val cdSize = u32(tail, eocd + 12)
        val cdOffset = u32(tail, eocd + 16)
        require(cdSize in 0L..MAX_REMOTE_CD_BYTES) { "ZIP 中央目录体积超过 10 MB 安全上限" }
        require(cdOffset in 0L until total && cdOffset + cdSize <= total) { "ZIP 中央目录偏移越界" }
        val base = (cdOffset - tailStart).toInt()
        val cd = if (cdOffset >= tailStart && base >= 0 && base + cdSize.toInt() <= tail.size) {
            tail.copyOfRange(base, base + cdSize.toInt())
        } else {
            require(cdSize > 0L) { "ZIP 中央目录为空" }
            fetchRange(client, url, cdOffset, cdOffset + cdSize - 1)
        }
        val files = HashMap<String, ByteArray>()
        var totalMemBytes = 0L
        for (e in parseCentralDirectory(cd)) {
            val normName = ArchiveSecurity.normalizeZipEntryPath(e.name) ?: continue
            if (!isNeeded(normName, ext) || e.comp > 8 * MB || files.containsKey(normName)) continue
            val entryBytes = fetchEntry(client, url, e, total)
            totalMemBytes += entryBytes.size.toLong()
            require(totalMemBytes <= MAX_OFFICE_TOTAL_MEM_BYTES) { "文档总解压内存超过 64MB 安全上限" }
            files[normName] = entryBytes
        }
        files
    }

    private fun fetchEntry(client: OkHttpClient, url: String, e: ZE, total: Long): ByteArray {
        require(e.off in 0L until total && e.comp in 0L..(8L * MB)) { "ZIP 条目偏移或大小非法" }
        val end = minOf(e.off + 30 + e.name.toByteArray(Charsets.UTF_8).size + 256L + e.comp, total) - 1
        require(end >= e.off) { "ZIP 条目范围非法" }
        val raw = fetchRange(client, url, e.off, end)
        check(raw.size >= 30 && u32(raw, 0) == 0x04034b50L) { "bad local header" }
        val start = 30 + u16(raw, 26) + u16(raw, 28)
        require(start >= 30 && start.toLong() + e.comp <= raw.size.toLong()) { "ZIP 本地头长度越界" }
        val data = raw.copyOfRange(start, start + e.comp.toInt())
        return if (e.method == 0) data else inflate(data, e.uncomp)
    }

    private const val MAX_XML_ENTRY_BYTES = 16L * 1024L * 1024L // 单 XML 条目硬上限 16MB，防 Zip Bomb OOM

    private fun inflate(data: ByteArray, size: Long): ByteArray {
        require(size in 0L..MAX_XML_ENTRY_BYTES) { "文档条目体积异常（超过 16MB 安全上限）" }
        val inf = Inflater(true)
        try {
            inf.setInput(data)
            val out = ByteArray(size.toInt())
            var off = 0
            while (off < out.size && !inf.finished()) {
                val n = inf.inflate(out, off, out.size - off)
                if (n == 0) { if (inf.needsInput() || inf.needsDictionary()) break }
                off += n
            }
            return if (off < out.size) out.copyOf(off) else out
        } finally { inf.end() }
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int) = u16(b, o).toLong() or (u16(b, o + 2).toLong() shl 16)

    private fun findEocd(b: ByteArray): Int {
        for (i in b.size - 22 downTo 0)
            if (b[i] == 0x50.toByte() && b[i + 1] == 0x4b.toByte() &&
                b[i + 2] == 0x05.toByte() && b[i + 3] == 0x06.toByte()) return i
        return -1
    }

    private fun parseCentralDirectory(cd: ByteArray): List<ZE> {
        val list = ArrayList<ZE>()
        var i = 0
        while (i < cd.size) {
            require(i + 46 <= cd.size) { "ZIP 中央目录条目截断" }
            require(u32(cd, i) == 0x02014b50L) { "ZIP 中央目录签名非法" }
            val method = u16(cd, i + 10)
            val comp = u32(cd, i + 20)
            val uncomp = u32(cd, i + 24)
            val nameLen = u16(cd, i + 28)
            val extraLen = u16(cd, i + 30)
            val commentLen = u16(cd, i + 32)
            val offset = u32(cd, i + 42)
            require(nameLen in 0..4096) { "ZIP 文件名长度异常: $nameLen" }
            require(i + 46 + nameLen <= cd.size) { "ZIP 文件名越界" }
            val totalEntryLen = 46L + nameLen + extraLen + commentLen
            require(i + totalEntryLen <= cd.size) { "ZIP 中央目录条目越界" }
            list.add(ZE(String(cd, i + 46, nameLen, Charsets.UTF_8), method, comp, uncomp, offset))
            require(list.size <= ArchiveSecurity.MAX_ZIP_ENTRIES) {
                "ZIP 条目数超过 ${ArchiveSecurity.MAX_ZIP_ENTRIES} 安全上限"
            }
            i += totalEntryLen.toInt()
        }
        return list
    }

    private fun isNeeded(name: String, ext: String) = when (ext) {
        "docx" -> name == "word/document.xml"
        "xlsx" -> name == "xl/workbook.xml" || name == "xl/sharedStrings.xml" ||
                (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml"))
        else -> name.startsWith("ppt/slides/slide") && name.endsWith(".xml")
    }

    // ---------------- local parse ----------------

    fun parseOfficeFile(file: File, fileName: String): ParsedOfficeDoc {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "csv") {
            val maxBytes = 512 * 1024
            val bytes = file.inputStream().use { inp ->
                val buf = ByteArray(maxBytes)
                var total = 0
                while (total < maxBytes) {
                    val n = inp.read(buf, total, maxBytes - total)
                    if (n <= 0) break
                    total += n
                }
                buf.copyOf(total)
            }
            return ParsedOfficeDoc.Excel(parseCsv(String(bytes, Charsets.UTF_8)), true)
        }
        val files = HashMap<String, ByteArray>()
        var entryCount = 0
        var totalMemBytes = 0L
        ZipInputStream(file.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                entryCount++
                require(entryCount <= ArchiveSecurity.MAX_ZIP_ENTRIES) {
                    "文档压缩条目超过 ${ArchiveSecurity.MAX_ZIP_ENTRIES} 安全上限"
                }
                val normName = ArchiveSecurity.normalizeZipEntryPath(e.name)
                if (normName != null && isNeeded(normName, ext)) {
                    val baos = ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    var total = 0L
                    while (true) {
                        val n = z.read(buf)
                        if (n <= 0) break
                        total += n
                        totalMemBytes += n
                        require(total <= MAX_XML_ENTRY_BYTES) { "文档内容超过 16MB 安全上限（疑似压缩炸弹）" }
                        require(totalMemBytes <= MAX_OFFICE_TOTAL_MEM_BYTES) { "文档总解压内存超过 64MB 安全上限（疑似压缩炸弹）" }
                        baos.write(buf, 0, n)
                    }
                    files[normName] = baos.toByteArray()
                }
                z.closeEntry()
            }
        }
        return toDoc(files, ext)
    }

    private fun toDoc(files: Map<String, ByteArray>, ext: String): ParsedOfficeDoc = when (ext) {
        "docx" -> parseDocxXml(files["word/document.xml"]?.toString(Charsets.UTF_8).orEmpty())
        "xlsx" -> parseXlsx(files)
        "pptx" -> parsePptx(files)
        else -> throw IllegalArgumentException("unsupported: $ext")
    }

    private fun xml(s: String): Document {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = false
        f.isExpandEntityReferences = false
        runCatching { f.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        return f.newDocumentBuilder().parse(ByteArrayInputStream(s.toByteArray(Charsets.UTF_8)))
    }

    private fun parseDocxXml(s: String): ParsedOfficeDoc.Word {
        val ps = xml(s).getElementsByTagName("w:p")
        val out = ArrayList<String>(ps.length)
        for (i in 0 until ps.length) {
            val ts = (ps.item(i) as? Element)?.getElementsByTagName("w:t")
            val sb = StringBuilder()
            if (ts != null) for (j in 0 until ts.length) sb.append(ts.item(j).textContent)
            out.add(sb.toString())
        }
        return ParsedOfficeDoc.Word(out)
    }

    private fun parseXlsx(files: Map<String, ByteArray>): ParsedOfficeDoc.Excel {
        val shared = files["xl/sharedStrings.xml"]?.let { readShared(it.toString(Charsets.UTF_8)) } ?: emptyList()
        val names = files["xl/workbook.xml"]?.let { readNames(it.toString(Charsets.UTF_8)) } ?: emptyList()
        val paths = files.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedBy { it.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: 0 }
        val sheets = paths.mapIndexed { i, p ->
            ExcelSheet(names.getOrElse(i) { "Sheet${i + 1}" }, p, readRows(files[p]!!.toString(Charsets.UTF_8), shared))
        }
        return ParsedOfficeDoc.Excel(sheets, false)
    }

    private fun readShared(s: String): List<String> {
        val n = xml(s).getElementsByTagName("si")
        return (0 until n.length).map { i ->
            val ts = (n.item(i) as? Element)?.getElementsByTagName("t")
            buildString { if (ts != null) for (j in 0 until ts.length) append(ts.item(j).textContent) }
        }
    }

    private fun readNames(s: String): List<String> {
        val n = xml(s).getElementsByTagName("sheet")
        return (0 until n.length).map { (n.item(it) as Element).getAttribute("name") }
    }

    private fun readRows(s: String, shared: List<String>): List<List<String>> {
        val rows = xml(s).getElementsByTagName("row")
        val out = ArrayList<List<String>>(rows.length)
        for (i in 0 until rows.length) {
            val row = rows.item(i) as? Element ?: continue
            val cells = row.getElementsByTagName("c")
            val map = HashMap<Int, String>()
            var max = -1
            for (j in 0 until cells.length) {
                val c = cells.item(j) as? Element ?: continue
                val ref = c.getAttribute("r")
                val idx = if (ref.isEmpty()) max + 1 else colRefToIndex(ref)
                val t = c.getAttribute("t")
                val v = if (t == "inlineStr") {
                    val ts = c.getElementsByTagName("t")
                    buildString { for (k in 0 until ts.length) append(ts.item(k).textContent) }
                } else {
                    val raw = c.getElementsByTagName("v").let { if (it.length > 0) it.item(0).textContent else "" }
                    if (t == "s") shared.getOrElse(raw.toIntOrNull() ?: -1) { "" } else raw
                }
                if (idx in 0..255) {
                    map[idx] = v
                    if (idx > max) max = idx
                }
            }
            out.add(if (max >= 0) (0..max).map { map[it] ?: "" } else emptyList())
        }
        return out
    }

    private fun parsePptx(files: Map<String, ByteArray>): ParsedOfficeDoc.Ppt {
        val paths = files.keys.filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedBy { it.removePrefix("ppt/slides/slide").removeSuffix(".xml").toIntOrNull() ?: 0 }
        val slides = paths.map { p ->
            val ts = xml(files[p]!!.toString(Charsets.UTF_8)).getElementsByTagName("a:t")
            val num = p.removePrefix("ppt/slides/slide").removeSuffix(".xml").toIntOrNull() ?: 0
            PptSlide(num, p, (0 until ts.length).map { ts.item(it).textContent })
        }
        return ParsedOfficeDoc.Ppt(slides)
    }

    private fun parseCsv(text: String): List<ExcelSheet> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val sb = StringBuilder()
        var q = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (q) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { sb.append('"'); i++ } else q = false
                } else sb.append(c)
            } else when (c) {
                '"' -> q = true
                ',' -> { row.add(sb.toString()); sb.clear() }
                '\n' -> { row.add(sb.toString()); sb.clear(); rows.add(row); row = ArrayList() }
                '\r' -> {}
                else -> sb.append(c)
            }
            i++
        }
        if (sb.isNotEmpty() || row.isNotEmpty()) { row.add(sb.toString()); rows.add(row) }
        return listOf(ExcelSheet("Sheet1", "csv", rows))
    }

    private fun colRefToIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (!ch.isLetter()) break; n = n * 26 + (ch.uppercaseChar() - 'A' + 1) }
        return n - 1
    }

    private fun indexToColRef(i: Int): String {
        var n = i + 1
        val sb = StringBuilder()
        while (n > 0) { sb.insert(0, 'A' + (n - 1) % 26); n = (n - 1) / 26 }
        return sb.toString()
    }

    private fun escapeXml(s: String): String = buildString {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&apos;"); else -> append(c)
        }
    }

    // ---------------- save ----------------

    fun saveWordDocx(originalFile: File, outputFile: File, paragraphs: List<String>) {
        val body = buildString {
            append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?>")
            append("<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body>")
            paragraphs.forEach { append("<w:p><w:r><w:t xml:space='preserve'>").append(escapeXml(it)).append("</w:t></w:r></w:p>") }
            append("<w:sectPr/></w:body></w:document>")
        }
        rewriteZip(originalFile, outputFile) { name -> if (name == "word/document.xml") body.toByteArray() else null }
    }

    private fun rewriteZip(src: File, dst: File, replace: (String) -> ByteArray?) {
        ZipInputStream(src.inputStream().buffered()).use { zin ->
            ZipOutputStream(dst.outputStream().buffered()).use { zout ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val repl = replace(e.name)
                    zout.putNextEntry(ZipEntry(e.name))
                    if (repl != null) zout.write(repl) else zin.copyTo(zout)
                    zout.closeEntry(); zin.closeEntry()
                }
            }
        }
    }

    fun saveExcelFile(originalFile: File, outputFile: File, sheets: List<ExcelSheet>, isCsv: Boolean) {
        if (isCsv) { outputFile.writeText(buildCsv(sheets.firstOrNull()?.rows ?: emptyList())); return }
        ZipOutputStream(outputFile.outputStream().buffered()).use { z ->
            fun put(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
            val ct = buildString {
                append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?><Types xmlns='http://schemas.openxmlformats.org/package/2006/content-types'>")
                append("<Default Extension='rels' ContentType='application/vnd.openxmlformats-package.relationships+xml'/>")
                append("<Default Extension='xml' ContentType='application/xml'/>")
                append("<Override PartName='/xl/workbook.xml' ContentType='application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml'/>")
                sheets.indices.forEach { append("<Override PartName='/xl/worksheets/sheet${it + 1}.xml' ContentType='application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml'/>") }
                append("</Types>")
            }
            put("[Content_Types].xml", ct)
            put("_rels/.rels", "<?xml version='1.0' encoding='UTF-8' standalone='yes'?><Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'><Relationship Id='rId1' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument' Target='xl/workbook.xml'/></Relationships>")
            val wb = buildString {
                append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?><workbook xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main' xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'><sheets>")
                sheets.forEachIndexed { i, s -> append("<sheet name='").append(escapeXml(s.name.ifEmpty { "Sheet${i + 1}" })).append("' sheetId='${i + 1}' r:id='rId${i + 1}'/>") }
                append("</sheets></workbook>")
            }
            put("xl/workbook.xml", wb)
            val rels = buildString {
                append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?><Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'>")
                sheets.indices.forEach { append("<Relationship Id='rId${it + 1}' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet' Target='worksheets/sheet${it + 1}.xml'/>") }
                append("</Relationships>")
            }
            put("xl/_rels/workbook.xml.rels", rels)
            sheets.forEachIndexed { i, s ->
                val x = buildString {
                    append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?><worksheet xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'><sheetData>")
                    s.rows.forEachIndexed { r, row ->
                        append("<row r='${r + 1}'>")
                        row.forEachIndexed { c, v ->
                            if (v.isNotEmpty()) append("<c r='${indexToColRef(c)}${r + 1}' t='inlineStr'><is><t>").append(escapeXml(v)).append("</t></is></c>")
                        }
                        append("</row>")
                    }
                    append("</sheetData></worksheet>")
                }
                put("xl/worksheets/sheet${i + 1}.xml", x)
            }
        }
    }

    private fun buildCsv(rows: List<List<String>>): String = buildString {
        rows.forEach { r ->
            r.forEachIndexed { i, v ->
                if (i > 0) append(',')
                if (v.any { it == ',' || it == '"' || it == '\n' }) append('"').append(v.replace("\"", "\"\"")).append('"')
                else append(v)
            }
            append('\n')
        }
    }

    fun savePptxFile(originalFile: File, outputFile: File, slides: List<PptSlide>) {
        ZipOutputStream(outputFile.outputStream().buffered()).use { z ->
            fun put(n: String, s: String) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() }
            val n = slides.size
            val ct = buildString {
                append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?><Types xmlns='http://schemas.openxmlformats.org/package/2006/content-types'>")
                append("<Default Extension='rels' ContentType='application/vnd.openxmlformats-package.relationships+xml'/>")
                append("<Default Extension='xml' ContentType='application/xml'/>")
                append("<Override PartName='/ppt/presentation.xml' ContentType='application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml'/>")
                for (i in 1..n) append("<Override PartName='/ppt/slides/slide$i.xml' ContentType='application/vnd.openxmlformats-officedocument.presentationml.slide+xml'/>")
                append("</Types>")
            }
            put("[Content_Types].xml", ct)
            put("_rels/.rels", "<?xml version='1.0' encoding='UTF-8' standalone='yes'?><Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'><Relationship Id='rId1' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument' Target='ppt/presentation.xml'/></Relationships>")
            val pres = buildString {
                append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?><p:presentation xmlns:p='http://schemas.openxmlformats.org/presentationml/2006/main' xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'><p:sldIdLst>")
                for (i in 1..n) append("<p:sldId id='${255 + i}' r:id='rId$i'/>")
                append("</p:sldIdLst></p:presentation>")
            }
            put("ppt/presentation.xml", pres)
            val rels = buildString {
                append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?><Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'>")
                for (i in 1..n) append("<Relationship Id='rId$i' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide' Target='slides/slide$i.xml'/>")
                append("</Relationships>")
            }
            put("ppt/_rels/presentation.xml.rels", rels)
            slides.forEachIndexed { idx, s ->
                val x = buildString {
                    append("<?xml version='1.0' encoding='UTF-8' standalone='yes'?><p:sld xmlns:p='http://schemas.openxmlformats.org/presentationml/2006/main' xmlns:a='http://schemas.openxmlformats.org/drawingml/2006/main'><p:cSld><p:spTree>")
                    append("<p:nvGrpSpPr><p:cNvPr id='1' name=''/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>")
                    append("<p:sp><p:nvSpPr><p:cNvPr id='2' name='Content'/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/>")
                    if (s.lines.isEmpty()) append("<a:p><a:endParaRPr/></a:p>")
                    else s.lines.forEach { append("<a:p><a:r><a:t>").append(escapeXml(it)).append("</a:t></a:r></a:p>") }
                    append("</p:txBody></p:sp></p:spTree></p:cSld></p:sld>")
                }
                put("ppt/slides/slide${idx + 1}.xml", x)
            }
        }
    }
}
