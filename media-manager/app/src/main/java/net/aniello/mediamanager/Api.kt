package net.aniello.mediamanager

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One library item, as served by GET /media-admin/list. */
data class MediaItem(val key: String, val title: String, val size: Long, val poster: Boolean) {
    val posterKey: String get() = key.replace(Regex("\\.(mp4|webm)$", RegexOption.IGNORE_CASE), "-poster.jpg")
}

/** One existing item the server believes a submission duplicates. */
data class DupMatch(val name: String, val size: Long, val added: String, val url: String, val rule: String)

/**
 * Thrown when the server refuses an add as a believed duplicate
 * (HTTP 409, duplicate warning — Luddy, 2026-11-24). Nothing was
 * stored; the caller shows the matches with Add / Cancel, and Add
 * resubmits the same call with dupApproved = true.
 */
class DupException(val duplicates: List<DupMatch>) : Exception("This looks like an item already in the library.")

/** Parses a 409 duplicate-warning body; null when the body is not one. */
fun parseDupException(body: String): DupException? {
    return try {
        val o = JSONObject(body)
        if (o.optString("error") != "duplicate") return null
        val arr = o.optJSONArray("duplicates") ?: return null
        val out = ArrayList<DupMatch>()
        for (i in 0 until arr.length()) {
            val d = arr.getJSONObject(i)
            out.add(DupMatch(
                d.optString("name", ""),
                if (d.has("size") && !d.isNull("size")) d.optLong("size", -1) else -1,
                d.optString("added", ""),
                d.optString("url", ""),
                d.optString("rule", "")))
        }
        if (out.isEmpty()) null else DupException(out)
    } catch (e: Exception) { null }
}

/**
 * Thin client for the dashboard-authenticated media-admin API on
 * ljm3.me (Worker handlers added 2026-11-12). Every call carries the
 * saved dashboard sign-in; nothing else about the server is assumed.
 * The one exception (v1.25): the shopping calls at the bottom ride
 * the separate media sign-in, because the /shopping/ routes sit behind the
 * Worker's mediaGate rather than the dashboard gate.
 */
object Api {
    const val BASE = "https://ljm3.me"
    const val PART_BYTES = 50L * 1024 * 1024

    class ApiException(val code: Int, message: String) : Exception(message)

    private fun connect(context: Context, url: String, method: String, media: Boolean = false): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.useCaches = false
        conn.setRequestProperty("Cache-Control", "no-cache")
        conn.setRequestProperty("User-Agent", "MediaManager/" + BuildConfig.VERSION_NAME)
        // media = true rides the separate ljm3.me media sign-in (the
        // /shopping/ routes sit behind the Worker's mediaGate, which
        // does not take the dashboard sign-in once a media sign-in is
        // set — v1.25). Everything else uses the dashboard sign-in.
        val auth = if (media) Credentials.mediaAuthHeader(context) else Credentials.authHeader(context)
        if (auth != null) conn.setRequestProperty("Authorization", auth)
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.readText() ?: ""
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun list(context: Context, type: String): List<MediaItem> {
        val conn = connect(context, "$BASE/media-admin/list?type=$type", "GET")
        val body = readBody(conn)
        if (conn.responseCode != 200) throw ApiException(conn.responseCode, "List failed (HTTP ${conn.responseCode}).")
        val arr = JSONArray(body)
        val out = ArrayList<MediaItem>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(MediaItem(o.getString("key"), o.optString("title", ""), o.optLong("size", 0), o.optBoolean("poster", false)))
        }
        return out
    }

    /** Raw bytes of a stored file (thumbnails / posters), via the dashboard-gated file route. */
    fun fetchFileBytes(context: Context, key: String): ByteArray {
        val conn = connect(context, "$BASE/media-admin/file?k=${enc(key)}", "GET")
        if (conn.responseCode != 200) throw ApiException(conn.responseCode, "File fetch failed (HTTP ${conn.responseCode}).")
        return conn.inputStream.use { it.readBytes() }
    }

    private fun postJson(context: Context, path: String, payload: JSONObject): JSONObject {
        val conn = connect(context, BASE + path, "POST")
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use { it.write(bytes) }
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            if (conn.responseCode == 409) parseDupException(body)?.let { throw it }
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Request failed (HTTP ${conn.responseCode}).")
        }
        return if (body.isBlank()) JSONObject() else JSONObject(body)
    }

    fun rename(context: Context, from: String, to: String) {
        postJson(context, "/media-admin/rename", JSONObject().put("from", from).put("to", to))
    }

    fun delete(context: Context, key: String) {
        postJson(context, "/media-admin/delete", JSONObject().put("key", key))
    }

    // No bulk reorder call: the server's /media-admin/reorder copies every
    // changed item twice in one request (fatal for multi-GB videos) and is
    // refused for videos. Since v1.1 the app reorders step-wise through
    // rename() — see MainActivity.saveOrder.

    fun importUrl(context: Context, url: String, type: String, title: String, year: String, dupApproved: Boolean = false): String {
        val payload = JSONObject().put("url", url).put("type", type).put("title", title).put("year", year)
        if (dupApproved) payload.put("dup_approved", true)
        val r = postJson(context, "/media-admin/import-url", payload)
        return r.getString("key")
    }

    /** One Dropbox entry, as served by GET /media-admin/dropbox/list. */
    data class DbxEntry(val tag: String, val name: String, val path: String, val size: Long)

    /**
     * Browse the connected Dropbox (Stage 2): the server holds the
     * Dropbox sign-in and lists with it; the app never sees a token.
     */
    fun dropboxList(context: Context, path: String): List<DbxEntry> {
        val conn = connect(context, "$BASE/media-admin/dropbox/list?path=${enc(path)}", "GET")
        conn.readTimeout = 120_000
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Dropbox list failed (HTTP ${conn.responseCode}).")
        }
        val arr = JSONArray(body)
        val out = ArrayList<DbxEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(DbxEntry(o.getString("tag"), o.getString("name"), o.optString("path", ""), o.optLong("size", 0)))
        }
        return out
    }

    /**
     * A real visual preview for one Dropbox file (photo thumbnail /
     * video poster, generated by Dropbox and proxied by the server),
     * so items in the Dropbox browser can be picked by sight. Throws
     * when Dropbox has no thumbnail for the file; the caller falls
     * back to a clearly generic glyph.
     */
    fun dropboxThumb(context: Context, path: String, large: Boolean = false): ByteArray {
        // large (2026-11-28): the Dropbox browser's expanded-row
        // preview — the Worker asks Dropbox for w1024h768 bestfit
        // instead of the compact rows' w256h256 square.
        val suffix = if (large) "&size=large" else ""
        val conn = connect(context, "$BASE/media-admin/dropbox/thumb?path=${enc(path)}$suffix", "GET")
        if (conn.responseCode != 200) throw ApiException(conn.responseCode, "Thumbnail failed (HTTP ${conn.responseCode}).")
        return conn.inputStream.use { it.readBytes() }
    }

    /** Server-side copy of one Dropbox file into the library; returns the stored key. */
    fun dropboxImport(context: Context, path: String, type: String, title: String, year: String, size: Long = -1, dupApproved: Boolean = false): String {
        val payload = JSONObject().put("path", path).put("type", type).put("title", title).put("year", year)
        if (size >= 0) payload.put("size", size)
        if (dupApproved) payload.put("dup_approved", true)
        val r = postJson(context, "/media-admin/dropbox/import", payload)
        return r.getString("key")
    }

    /** One links-catalog entry, as served by GET /media-admin/links. */
    data class LinkItem(val id: String, val name: String, val url: String, val cat: String, val sub: String)

    private fun parseLink(o: JSONObject): LinkItem = LinkItem(
        o.getString("id"), o.optString("name", ""), o.optString("url", ""),
        o.optString("cat", ""), o.optString("sub", ""))

    /**
     * The links catalog: the categories list is DERIVED from the links
     * themselves server-side (there is no fixed taxonomy — the catalog
     * starts empty and categories exist only because links use them),
     * plus the links in catalog order.
     */
    fun linksList(context: Context): Pair<List<String>, List<LinkItem>> {
        val conn = connect(context, "$BASE/media-admin/links", "GET")
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Links list failed (HTTP ${conn.responseCode}).")
        }
        val obj = JSONObject(body)
        val cats = ArrayList<String>()
        val ca = obj.optJSONArray("categories")
        if (ca != null) for (i in 0 until ca.length()) cats.add(ca.getString(i))
        val items = ArrayList<LinkItem>()
        val la = obj.optJSONArray("links")
        if (la != null) for (i in 0 until la.length()) items.add(parseLink(la.getJSONObject(i)))
        return cats to items
    }

    /** Adds a link under a category / subcategory; returns the created link. */
    fun linksAdd(context: Context, name: String, url: String, cat: String, sub: String, dupApproved: Boolean = false): LinkItem {
        val payload = JSONObject().put("name", name).put("url", url).put("cat", cat).put("sub", sub)
        if (dupApproved) payload.put("dup_approved", true)
        val r = postJson(context, "/media-admin/links/add", payload)
        return parseLink(r)
    }

    fun linksRename(context: Context, id: String, name: String) {
        postJson(context, "/media-admin/links/rename", JSONObject().put("id", id).put("name", name))
    }

    /**
     * Saves an Edit Link in ONE call (v1.21, Luddy, 2026-11-24): name,
     * address, category, and subcategory all ride the Worker's
     * extended links/seturl route, which accepts any subset of the
     * four fields. When the new name or address collides with a
     * different link, the server refuses with the duplicate 409 and
     * postJson throws DupException — the caller warns with Add /
     * Cancel and resubmits with dupApproved = true to save anyway.
     * Returns the saved link as the server stored it.
     */
    fun linksUpdate(context: Context, id: String, name: String, url: String, cat: String, sub: String, dupApproved: Boolean = false): LinkItem {
        val payload = JSONObject().put("id", id).put("name", name).put("url", url).put("cat", cat).put("sub", sub)
        if (dupApproved) payload.put("dup_approved", true)
        val r = postJson(context, "/media-admin/links/seturl", payload)
        return parseLink(r)
    }

    fun linksDelete(context: Context, id: String) {
        postJson(context, "/media-admin/links/delete", JSONObject().put("id", id))
    }

    /** Moves a link to the END of the target category / subcategory group. */
    fun linksMove(context: Context, id: String, cat: String, sub: String) {
        postJson(context, "/media-admin/links/move", JSONObject().put("id", id).put("cat", cat).put("sub", sub))
    }

    /** Saves the order of one category / subcategory group; ids must be exactly that group's ids. */
    fun linksReorder(context: Context, cat: String, sub: String, ids: List<String>) {
        val arr = JSONArray()
        for (id in ids) arr.put(id)
        postJson(context, "/media-admin/links/reorder",
            JSONObject().put("cat", cat).put("sub", sub).put("ids", arr))
    }

    /** Single-shot PUT (photos). Reports byte progress; returns the stored size. */
    fun putFile(context: Context, key: String, file: File, onProgress: (Long, Long) -> Unit, dupApproved: Boolean = false): Long {
        val conn = connect(context, "$BASE/media-admin/put?key=${enc(key)}" + if (dupApproved) "&dup_approved=1" else "", "PUT")
        conn.doOutput = true
        conn.readTimeout = 600_000
        conn.setFixedLengthStreamingMode(file.length())
        val total = file.length()
        var sent = 0L
        FileInputStream(file).use { input ->
            conn.outputStream.use { output ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    sent += n
                    onProgress(sent, total)
                }
            }
        }
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            if (conn.responseCode == 409) parseDupException(body)?.let { throw it }
            throw ApiException(conn.responseCode, "Upload failed (HTTP ${conn.responseCode}).")
        }
        return JSONObject(body).optLong("size", total)
    }

    /** Single-shot PUT of in-memory bytes (video posters). Returns the stored size. */
    fun putBytes(context: Context, key: String, bytes: ByteArray): Long {
        val conn = connect(context, "$BASE/media-admin/put?key=${enc(key)}", "PUT")
        conn.doOutput = true
        conn.readTimeout = 120_000
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use { it.write(bytes) }
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            if (conn.responseCode == 409) parseDupException(body)?.let { throw it }
            throw ApiException(conn.responseCode, "Upload failed (HTTP ${conn.responseCode}).")
        }
        return JSONObject(body).optLong("size", bytes.size.toLong())
    }

    /**
     * Multipart upload (videos) in 50 MiB parts through mp-init /
     * mp-part / mp-complete. On any failure the upload is aborted
     * server-side so no partial object or dangling session remains.
     */
    fun multipartUpload(context: Context, key: String, file: File, onProgress: (Long, Long) -> Unit, dupApproved: Boolean = false): Long {
        // The duplicate check runs server-side at mp-init, before any
        // part is sent; a DupException from here means no session was
        // created and nothing was transferred.
        val initPayload = JSONObject().put("key", key).put("size", file.length())
        if (dupApproved) initPayload.put("dup_approved", true)
        val init = postJson(context, "/media-admin/mp-init", initPayload)
        val uploadId = init.getString("uploadId")
        val total = file.length()
        val parts = JSONArray()
        try {
            RandomAccessFile(file, "r").use { raf ->
                var offset = 0L
                var partNo = 1
                while (offset < total || (total == 0L && partNo == 1)) {
                    val len = if (total == 0L) 0 else minOf(PART_BYTES, total - offset).toInt()
                    val buf = ByteArray(len)
                    if (len > 0) { raf.seek(offset); raf.readFully(buf) }
                    val partUrl = "$BASE/media-admin/mp-part?key=${enc(key)}&uploadId=${enc(uploadId)}&part=$partNo"
                    val conn = connect(context, partUrl, "POST")
                    conn.doOutput = true
                    conn.readTimeout = 900_000
                    conn.setFixedLengthStreamingMode(len)
                    conn.outputStream.use { it.write(buf) }
                    val body = readBody(conn)
                    if (conn.responseCode != 200) throw ApiException(conn.responseCode, "Part $partNo failed (HTTP ${conn.responseCode}).")
                    val pj = JSONObject(body)
                    parts.put(JSONObject().put("partNumber", pj.getInt("partNumber")).put("etag", pj.getString("etag")))
                    offset += len
                    onProgress(offset, total)
                    partNo++
                    if (total == 0L) break
                }
            }
            val done = postJson(context, "/media-admin/mp-complete",
                JSONObject().put("key", key).put("uploadId", uploadId).put("parts", parts))
            return done.optLong("size", total)
        } catch (e: Exception) {
            try { postJson(context, "/media-admin/mp-abort", JSONObject().put("key", key).put("uploadId", uploadId)) } catch (ignored: Exception) { }
            throw e
        }
    }

    // ------------------------------------------------------------ shopping / Gift Registry (v1.25)
    // The LJM3 Shopping catalog (GET /shopping/catalog) and its gift
    // flags (POST /shopping/gift) live behind the Worker's mediaGate,
    // so these calls ride the MEDIA sign-in (see connect). The
    // catalog is people -> sections -> items, in the page's order
    // (John Manganiello first, then Lisa Manganiello).

    /** One purchase source on a shopping-list item (v1.26). */
    data class ShopSource(val retailer: String, val title: String, val price: String?, val url: String)

    /**
     * One lettered component of a shopping-list item (v1.27) — the
     * points the Shopping page enumerates beneath the item (A.,
     * B., C., ...), each with its own purchase sources. Points
     * carry their OWN Gift Registry flag (v1.28): [gift] is a var
     * so the list-row switch can flip it in place, like the item's.
     */
    data class ShopPoint(val text: String, val sources: List<ShopSource> = emptyList(),
                         var gift: Boolean = false, val purchased: Boolean = false,
                         val archived: Boolean = false)

    /** One shopping-list item, as served by GET /shopping/catalog. */
    data class ShopItem(val name: String, val quantity: String, val notes: String,
                        val checked: Boolean, var gift: Boolean,
                        val sources: List<ShopSource> = emptyList(),
                        val points: List<ShopPoint> = emptyList(),
                        val archived: Boolean = false,
                        val purchased: Boolean = false)

    /** One catalog section (id is the stable slug the gift route keys on). */
    data class ShopSection(val id: String, val name: String, val items: List<ShopItem>)

    /** One person's slice of the catalog. */
    data class ShopPerson(val name: String, val sections: List<ShopSection>)

    private fun postJsonMedia(context: Context, path: String, payload: JSONObject): JSONObject {
        val conn = connect(context, BASE + path, "POST", media = true)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use { it.write(bytes) }
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Request failed (HTTP ${conn.responseCode}).")
        }
        return if (body.isBlank()) JSONObject() else JSONObject(body)
    }

    /** The full shopping catalog, in page order. Throws ApiException(401) when the media sign-in is missing or wrong. */
    fun shoppingCatalog(context: Context): List<ShopPerson> {
        val conn = connect(context, "$BASE/shopping/catalog", "GET", media = true)
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Shopping list failed (HTTP ${conn.responseCode}).")
        }
        val root = JSONObject(body)
        val people = ArrayList<ShopPerson>()
        val pa = root.optJSONArray("people") ?: return people
        for (i in 0 until pa.length()) {
            val po = pa.getJSONObject(i)
            val sections = ArrayList<ShopSection>()
            val sa = po.optJSONArray("sections")
            if (sa != null) for (j in 0 until sa.length()) {
                val so = sa.getJSONObject(j)
                val items = ArrayList<ShopItem>()
                val ia = so.optJSONArray("items")
                if (ia != null) for (k in 0 until ia.length()) {
                    val io = ia.getJSONObject(k)
                    val sources = ArrayList<ShopSource>()
                    val xa = io.optJSONArray("sources")
                    if (xa != null) for (m in 0 until xa.length()) {
                        val xo = xa.getJSONObject(m)
                        sources.add(ShopSource(
                            xo.optString("retailer", ""),
                            xo.optString("title", ""),
                            if (xo.isNull("price")) null else xo.optString("price", ""),
                            xo.optString("url", "")))
                    }
                    val points = ArrayList<ShopPoint>()
                    val pa2 = io.optJSONArray("points")
                    if (pa2 != null) for (m in 0 until pa2.length()) {
                        val po2 = pa2.getJSONObject(m)
                        val psrc = ArrayList<ShopSource>()
                        val pxa = po2.optJSONArray("sources")
                        if (pxa != null) for (n in 0 until pxa.length()) {
                            val pxo = pxa.getJSONObject(n)
                            psrc.add(ShopSource(
                                pxo.optString("retailer", ""),
                                pxo.optString("title", ""),
                                if (pxo.isNull("price")) null else pxo.optString("price", ""),
                                pxo.optString("url", "")))
                        }
                        points.add(ShopPoint(po2.optString("text", ""), psrc, po2.optBoolean("gift", false),
                            po2.optBoolean("purchased", false),
                            po2.optBoolean("archived", false)))
                    }
                    items.add(ShopItem(
                        io.optString("name", ""),
                        io.optString("quantity", ""),
                        io.optString("notes", ""),
                        io.optBoolean("checked", false),
                        io.optBoolean("gift", false),
                        sources,
                        points,
                        io.optBoolean("archived", false),
                        io.optBoolean("purchased", false)))
                }
                sections.add(ShopSection(so.optString("id", ""), so.optString("name", ""), items))
            }
            people.add(ShopPerson(po.optString("name", ""), sections))
        }
        return people
    }

    /**
     * Sets one item's Gift Registry flag server-side (the Worker
     * updates the R2 catalog and its durable gift-state overlay, so
     * the Shopping page and its public registry view follow at once).
     */
    fun shoppingSetGift(context: Context, person: String, section: String, name: String, gift: Boolean) {
        val r = postJsonMedia(context, "/shopping/gift",
            JSONObject().put("person", person).put("section", section).put("name", name).put("gift", gift))
        if (!r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not save the change.")
        }
    }

    /**
     * Sets ONE lettered point's own Gift Registry flag server-side
     * (v1.28, POST /shopping/gift with pointIndex — the Worker
     * updates the R2 catalog and the durable items-state overlay, so
     * the flag survives a republish exactly as item flags do).
     * [pointIndex] is 0-based, in catalog order.
     */
    fun shoppingSetPointGift(context: Context, person: String, section: String, name: String,
                             pointIndex: Int, gift: Boolean) {
        val r = postJsonMedia(context, "/shopping/gift",
            JSONObject().put("person", person).put("section", section).put("name", name)
                .put("gift", gift).put("pointIndex", pointIndex))
        if (!r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not save the change.")
        }
    }

    /**
     * Adds, updates, or removes one shopping-list item server-side
     * (v1.26, POST /shopping/items — the Worker rewrites the R2
     * catalog and its durable items-state overlay, so the Shopping
     * page and this tab converge). [section] locates the item as it
     * stands; [destSection] is where an update files it (a move when
     * it differs); [newName] carries a rename on update.
     * [points] (v1.27): when non-null, the item's lettered points go
     * along and replace the stored ones wholesale — the Worker
     * derives the item's notes from them and ignores [notes]; when
     * null, the points key is omitted and the stored points (and a
     * pointed item's derived notes) are left exactly as they stand.
     * [sources] follows the same rule (v1.28): non-null replaces
     * the item's own sources; null omits the key and preserves them.
     * [archived] / [purchased] (v1.35): non-null sends the flag in
     * the same lean update (the arrays still omitted unless they
     * are the thing changing); null omits it and preserves the
     * stored value. Purchased=true archives server-side; restoring
     * (archived=false) keeps purchased as sent, and un-marking
     * purchased leaves archived as sent — callers pass the flag
     * they do not mean to change at its current value.
     */
    fun shoppingSaveItem(context: Context, op: String, person: String, section: String, name: String,
                         newName: String?, itemName: String, quantity: String, notes: String,
                         gift: Boolean, destSection: String, sources: List<ShopSource>?,
                         points: List<ShopPoint>? = null,
                         archived: Boolean? = null, purchased: Boolean? = null) {
        val item = JSONObject().put("name", itemName).put("quantity", quantity)
            .put("notes", notes).put("gift", gift).put("section", destSection)
        if (archived != null) item.put("archived", archived)
        if (purchased != null) item.put("purchased", purchased)
        // Sources (v1.28, select-then-act): like [points], a null
        // list omits the key — the Worker then preserves the stored
        // sources on update (and files none on add). Only the
        // source editor passes a list, so an item or point save can
        // never disturb sources it does not mean to touch.
        if (sources != null) {
            val sa = org.json.JSONArray()
            for (src in sources) {
                sa.put(JSONObject().put("retailer", src.retailer).put("title", src.title)
                    .put("price", src.price ?: JSONObject.NULL).put("url", src.url))
            }
            item.put("sources", sa)
        }
        if (points != null) {
            val parr = org.json.JSONArray()
            for (pt in points) {
                val psa = org.json.JSONArray()
                for (src in pt.sources) {
                    psa.put(JSONObject().put("retailer", src.retailer).put("title", src.title)
                        .put("price", src.price ?: JSONObject.NULL).put("url", src.url))
                }
                // A point's own gift flag (v1.28) round-trips through
                // every save — sent only when set, matching the
                // catalog's present-only shape — so editing a point
                // or a source never strips a component's flag.
                val po = JSONObject().put("text", pt.text).put("sources", psa)
                if (pt.gift) po.put("gift", true)
                // A point's purchased flag (v1.35) is sent
                // explicitly, true or false, so un-marking a point
                // clears it whether the Worker replaces the points
                // wholesale or merges them.
                po.put("purchased", pt.purchased)
                // Point archived (2026-12-15): sent explicitly so
                // Archive/Restore and purchased auto-archive round
                // trip exactly; the Worker also enforces purchased
                // => archived on a newly purchased point.
                po.put("archived", pt.archived)
                parr.put(po)
            }
            item.put("points", parr)
        }
        val payload = JSONObject().put("op", op).put("person", person)
            .put("section", section).put("name", name).put("item", item)
        if (newName != null) payload.put("newName", newName)
        val r = postJsonMedia(context, "/shopping/items", payload)
        if (!r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not save the change.")
        }
    }

    /**
     * Removes ONE lettered point from a shopping-list item
     * server-side (v1.27, POST /shopping/items with op
     * "remove-point") — the item and its remaining points stay, and
     * the Worker rebuilds the item's derived notes from what is
     * left. [pointIndex] is 0-based, in catalog order.
     */
    fun shoppingRemovePoint(context: Context, person: String, section: String, name: String, pointIndex: Int) {
        val r = postJsonMedia(context, "/shopping/items",
            JSONObject().put("op", "remove-point").put("person", person).put("section", section)
                .put("name", name).put("pointIndex", pointIndex))
        if (!r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not save the change.")
        }
    }

    /**
     * Removes ONE purchase source from a shopping-list item or from
     * one of its lettered points server-side (v1.28, POST
     * /shopping/items with op "remove-source") — the tertiary level
     * of the outline carries the same options as the levels above
     * it. The parent stays either way; a parent left with no
     * sources simply has none, the catalog's shape for that.
     * [pointIndex] is the point's 0-based index, or null for the
     * item's own sources.
     */
    fun shoppingRemoveSource(context: Context, person: String, section: String, name: String,
                             pointIndex: Int?, sourceIndex: Int) {
        val payload = JSONObject().put("op", "remove-source").put("person", person)
            .put("section", section).put("name", name).put("sourceIndex", sourceIndex)
        if (pointIndex != null) payload.put("pointIndex", pointIndex)
        val r = postJsonMedia(context, "/shopping/items", payload)
        if (!r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not save the change.")
        }
    }

    /** Removes one shopping-list item server-side (v1.26, POST /shopping/items with op "remove"). */
    fun shoppingRemoveItem(context: Context, person: String, section: String, name: String) {
        val r = postJsonMedia(context, "/shopping/items",
            JSONObject().put("op", "remove").put("person", person).put("section", section).put("name", name))
        if (!r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not save the change.")
        }
    }

    // ------------------------------------------------------------ travel collateral (v1.30)
    // The LJM3 Travel trip-document repository (R2
    // travel-collateral/<trip-key>/<file>, catalog at
    // travel-collateral/catalog.json) is managed through the same
    // mediaGate as shopping, so these calls ride the MEDIA sign-in
    // too: GET /travel/catalog lists every trip with its documents,
    // POST /travel/upload (multipart) files a new document under a
    // trip, POST /travel/delete removes one document and its
    // catalog entry. The Update page's Travel tab is the same
    // client; the Travel page's Collateral tiles read the same
    // catalog.

    /** One filed trip document, as served by GET /travel/catalog. */
    data class TravelDoc(val label: String, val file: String, val note: String, val size: Long)

    /** One trip and its filed documents, in catalog order. */
    data class TravelTrip(val key: String, val confirmation: String, val title: String,
                          val route: String, val dates: String, val docs: List<TravelDoc>,
                          val archived: Boolean = false)

    /** Every trip with its documents. Throws ApiException(401) when the media sign-in is missing or wrong. */
    fun travelCatalog(context: Context): List<TravelTrip> {
        val conn = connect(context, "$BASE/travel/catalog", "GET", media = true)
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Travel list failed (HTTP ${conn.responseCode}).")
        }
        val root = JSONObject(body)
        val trips = ArrayList<TravelTrip>()
        val ta = root.optJSONArray("trips") ?: return trips
        for (i in 0 until ta.length()) {
            val to = ta.getJSONObject(i)
            val docs = ArrayList<TravelDoc>()
            val da = to.optJSONArray("docs")
            if (da != null) for (j in 0 until da.length()) {
                val d = da.getJSONObject(j)
                docs.add(TravelDoc(
                    d.optString("label", d.optString("file", "")),
                    d.optString("file", ""),
                    d.optString("note", ""),
                    if (d.has("size") && !d.isNull("size")) d.optLong("size", -1) else -1))
            }
            trips.add(TravelTrip(
                to.optString("key", ""), to.optString("confirmation", ""),
                to.optString("title", ""), to.optString("route", ""),
                to.optString("dates", ""), docs,
                to.optBoolean("archived", false)))
        }
        return trips
    }

    /**
     * Archives or restores one whole trip (v1.35, POST
     * /travel/trip-archive {key, archived}, media sign-in). The
     * trip and its documents stay filed; archived trips are
     * hidden unless Show Archived is on.
     */
    fun travelArchiveTrip(context: Context, key: String, archived: Boolean) {
        val r = postJsonMedia(context, "/travel/trip-archive",
            JSONObject().put("key", key).put("archived", archived))
        if (!r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not save the change.")
        }
    }

    /** Removes one trip document server-side (POST /travel/delete) — the file and its catalog entry, nothing else. */
    fun travelDelete(context: Context, trip: String, file: String) {
        val r = postJsonMedia(context, "/travel/delete",
            JSONObject().put("trip", trip).put("file", file))
        if (!r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not delete the document.")
        }
    }

    /**
     * Files a new document under a trip (POST /travel/upload,
     * multipart form-data — the common denominator the Update page
     * sends too). [bytes] is the picked file's content, read by the
     * caller with the server's 25 MB sanity limit enforced before
     * the call. Returns the stored document as the server recorded
     * it (its collision-safe filename included).
     */
    fun travelUpload(context: Context, trip: String, label: String, fileName: String, bytes: ByteArray): TravelDoc {
        val boundary = "MediaManagerTravel" + System.currentTimeMillis().toString(16)
        val conn = connect(context, "$BASE/travel/upload", "POST", media = true)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        val out = conn.outputStream
        fun field(name: String, value: String) {
            out.write(("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n").toByteArray(Charsets.UTF_8))
        }
        field("trip", trip)
        if (label.isNotEmpty()) field("label", label)
        out.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\nContent-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.write(("\r\n--$boundary--\r\n").toByteArray(Charsets.UTF_8))
        out.flush()
        out.close()
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Upload failed (HTTP ${conn.responseCode}).")
        }
        val d = JSONObject(body).optJSONObject("doc")
            ?: throw ApiException(200, "The server did not record the upload.")
        return TravelDoc(
            d.optString("label", ""), d.optString("file", ""), d.optString("note", ""),
            if (d.has("size") && !d.isNull("size")) d.optLong("size", -1) else -1)
    }

    // ------------------------------------------------------------ commute routes (v1.34; variants v1.37)
    // The LJM3 Commute page's route management (Luddy, 2026-12-14):
    // the /commute/api/* routes sit behind the same mediaGate as
    // shopping/travel, so every call here rides the MEDIA sign-in
    // (media = true). The server owns validation (unique name, the
    // reserved "LJM3 Work Route" / "Work Route" names, 1-40 stages,
    // at most 50 saved routes) and camera matching: omit cameras on
    // add/update and it auto-matches from the stages; pass the
    // Find Cameras preview's list and it stores exactly that. The
    // built-in Front/Back/Alternate variants come back flagged
    // builtin and are fixed — the app shows them as the one
    // "LJM3 Work Route" and never edits or deletes them.

    /** One stage of a commute route: a road, with an optional description. */
    data class CommuteStage(val road: String, val detail: String)

    /**
     * One camera matched to a route. [rawJson] is the server's own
     * object verbatim, so a previewed match can be handed back on
     * save exactly as the server issued it (field types included).
     */
    data class CommuteCamera(val id: String, val imageId: String,
                             val location: String, val stage: String,
                             val rawJson: String)

    /**
     * One variant of a saved route (v1.37): "front", "back", or
     * "alternate", each with its own stages and matched cameras —
     * the same treatment as the LJM3 Work Route's variants.
     */
    data class CommuteVariant(val id: String, val name: String,
                              val stages: List<CommuteStage>,
                              val cameras: List<CommuteCamera>)

    /**
     * One variant as the route form sends it on save: [cameras]
     * null means the server auto-matches from the stages.
     */
    data class CommuteVariantSave(val id: String, val stages: List<CommuteStage>,
                                  val cameras: List<CommuteCamera>?)

    /** One commute route, as served by GET /commute/api/routes. */
    data class CommuteRoute(val id: String, val name: String, val builtin: Boolean,
                            val origin: String, val destination: String,
                            val stages: List<CommuteStage>,
                            val cameras: List<CommuteCamera>,
                            val cameraCount: Int = cameras.size,
                            val archived: Boolean = false,
                            val variants: List<CommuteVariant> = emptyList())

    private fun parseCommuteStage(v: Any?): CommuteStage = when (v) {
        is JSONObject -> CommuteStage(
            v.optString("road", v.optString("name", v.optString("title", ""))),
            v.optString("detail", v.optString("description", "")))
        else -> CommuteStage(v?.toString()?.trim() ?: "", "")
    }

    private fun parseCommuteCamera(v: Any?): CommuteCamera = when (v) {
        is JSONObject -> CommuteCamera(
            v.optString("id", ""), v.optString("imageId", ""),
            v.optString("location", ""),
            if (v.has("stage") && !v.isNull("stage")) v.opt("stage")?.toString() ?: "" else "",
            v.toString())
        else -> CommuteCamera(v?.toString() ?: "", "", "", "", "")
    }

    private fun parseCommuteRoute(o: JSONObject): CommuteRoute {
        val stages = ArrayList<CommuteStage>()
        val sa = o.optJSONArray("stages")
        if (sa != null) for (i in 0 until sa.length()) stages.add(parseCommuteStage(sa.opt(i)))
        val cameras = ArrayList<CommuteCamera>()
        val ca = o.optJSONArray("cameras")
        if (ca != null) for (i in 0 until ca.length()) cameras.add(parseCommuteCamera(ca.opt(i)))
        val count = when {
            ca != null -> cameras.size
            o.has("cameras") && !o.isNull("cameras") -> o.optInt("cameras", 0)
            o.has("cameraCount") -> o.optInt("cameraCount", 0)
            else -> o.optInt("camerasCount", 0)
        }
        val variants = ArrayList<CommuteVariant>()
        val va = o.optJSONArray("variants")
        if (va != null) for (i in 0 until va.length()) {
            val vo = va.optJSONObject(i) ?: continue
            val vstages = ArrayList<CommuteStage>()
            val vsa = vo.optJSONArray("stages")
            if (vsa != null) for (k in 0 until vsa.length()) vstages.add(parseCommuteStage(vsa.opt(k)))
            val vcameras = ArrayList<CommuteCamera>()
            val vca = vo.optJSONArray("cameras")
            if (vca != null) for (k in 0 until vca.length()) vcameras.add(parseCommuteCamera(vca.opt(k)))
            variants.add(CommuteVariant(vo.optString("id", ""), vo.optString("name", ""),
                vstages, vcameras))
        }
        return CommuteRoute(
            o.optString("id", ""), o.optString("name", ""),
            o.optBoolean("builtin", false),
            o.optString("origin", ""), o.optString("destination", ""),
            stages, cameras, count, o.optBoolean("archived", false), variants)
    }

    /**
     * postJsonMedia with any 2xx accepted (a create may answer 201):
     * the commute saves use this so a successful save is never
     * misread as a failure. Server errors surface their message —
     * including the 409 duplicate/reserved-name refusal.
     */
    private fun postJsonMedia2xx(context: Context, path: String, payload: JSONObject): JSONObject {
        val conn = connect(context, BASE + path, "POST", media = true)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use { it.write(bytes) }
        val body = readBody(conn)
        if (conn.responseCode !in 200..299) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Request failed (HTTP ${conn.responseCode}).")
        }
        return if (body.isBlank()) JSONObject() else JSONObject(body)
    }

    private fun commuteOk(r: JSONObject, what: String): JSONObject {
        if (r.has("ok") && !r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else what)
        }
        return r
    }

    /** Every commute route: the built-in Front/Back/Alternate variants plus the saved routes. Throws ApiException(401) when the media sign-in is missing or wrong. */
    fun commuteRoutes(context: Context): List<CommuteRoute> {
        val conn = connect(context, "$BASE/commute/api/routes", "GET", media = true)
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Commute routes failed (HTTP ${conn.responseCode}).")
        }
        val root = commuteOk(JSONObject(body), "The server did not return the commute routes.")
        val routes = ArrayList<CommuteRoute>()
        val ra = root.optJSONArray("routes") ?: return routes
        for (i in 0 until ra.length()) ra.optJSONObject(i)?.let { routes.add(parseCommuteRoute(it)) }
        return routes
    }

    private fun commuteStagesJson(stages: List<CommuteStage>): JSONArray {
        val sa = JSONArray()
        for (st in stages) sa.put(JSONObject().put("road", st.road).put("detail", st.detail))
        return sa
    }

    private fun commuteCamerasJson(cameras: List<CommuteCamera>): JSONArray {
        val ca = JSONArray()
        for (cam in cameras) {
            ca.put(if (cam.rawJson.isNotEmpty()) JSONObject(cam.rawJson)
                   else JSONObject().put("id", cam.id).put("imageId", cam.imageId)
                       .put("location", cam.location).put("stage", cam.stage))
        }
        return ca
    }

    /**
     * The save payload, the same shape the Commute page and the
     * Update page send (v1.37): the variants array (Front first,
     * Back/Alternate when they carry stages) plus the Front
     * variant's stages/cameras at top level, which is what older
     * readers see. A variant's cameras omitted = the server
     * auto-matches from that variant's stages.
     */
    private fun commuteVariantPayload(name: String, origin: String, destination: String,
                                      variants: List<CommuteVariantSave>): JSONObject {
        val front = variants.firstOrNull { it.id == "front" } ?: variants.first()
        val payload = JSONObject().put("name", name).put("origin", origin)
            .put("destination", destination).put("stages", commuteStagesJson(front.stages))
        if (front.cameras != null) payload.put("cameras", commuteCamerasJson(front.cameras))
        val va = JSONArray()
        for (v in variants) {
            val vo = JSONObject().put("id", v.id).put("stages", commuteStagesJson(v.stages))
            if (v.cameras != null) vo.put("cameras", commuteCamerasJson(v.cameras))
            va.put(vo)
        }
        payload.put("variants", va)
        return payload
    }

    private fun commuteSavedRoute(r: JSONObject): CommuteRoute? {
        r.optJSONObject("route")?.let { return parseCommuteRoute(it) }
        if (r.has("id") || r.has("name")) return parseCommuteRoute(r)
        return null
    }

    /** Adds a saved route (POST /commute/api/routes). Returns the stored route when the server echoes it. */
    fun commuteAdd(context: Context, name: String, origin: String, destination: String,
                   variants: List<CommuteVariantSave>): CommuteRoute? {
        val r = commuteOk(postJsonMedia2xx(context, "/commute/api/routes",
            commuteVariantPayload(name, origin, destination, variants)),
            "The server did not save the route.")
        return commuteSavedRoute(r)
    }

    /** Updates a saved route (POST /commute/api/routes/update). Returns the stored route when the server echoes it. */
    fun commuteUpdate(context: Context, id: String, name: String, origin: String,
                      destination: String,
                      variants: List<CommuteVariantSave>): CommuteRoute? {
        val payload = commuteVariantPayload(name, origin, destination, variants).put("id", id)
        val r = commuteOk(postJsonMedia2xx(context, "/commute/api/routes/update", payload),
            "The server did not save the route.")
        return commuteSavedRoute(r)
    }

    /**
     * Archives or restores one saved route (v1.35, POST
     * /commute/api/routes/archive {id, archived}, media sign-in).
     * The built-in LJM3 Work Route is never archived — the app
     * keeps its Archive button disabled for it.
     */
    fun commuteArchive(context: Context, id: String, archived: Boolean) {
        commuteOk(postJsonMedia2xx(context, "/commute/api/routes/archive",
            JSONObject().put("id", id).put("archived", archived)),
            "The server did not save the change.")
    }

    /** Deletes a saved route (POST /commute/api/routes/delete). */
    fun commuteDelete(context: Context, id: String) {
        commuteOk(postJsonMedia2xx(context, "/commute/api/routes/delete",
            JSONObject().put("id", id)), "The server did not delete the route.")
    }

    /** The cameras the server matches to these stages (POST /commute/api/match-cameras) — the form's Find Cameras preview.
     *  Origin/destination ride along so the server can rank on-route cameras first (corridor ranking, 2026-12-28). */
    fun commuteMatchCameras(context: Context, stages: List<CommuteStage>, origin: String, destination: String): List<CommuteCamera> {
        val sa = JSONArray()
        for (st in stages) sa.put(JSONObject().put("road", st.road).put("detail", st.detail))
        val r = commuteOk(postJsonMedia2xx(context, "/commute/api/match-cameras",
            JSONObject().put("stages", sa).put("origin", origin).put("destination", destination)), "The server did not match cameras.")
        val cameras = ArrayList<CommuteCamera>()
        val ca = r.optJSONArray("cameras") ?: return cameras
        for (i in 0 until ca.length()) cameras.add(parseCommuteCamera(ca.opt(i)))
        return cameras
    }


    // ------------------------------------------------------------ weather locales (v1.38)
    // The LJM3 Weather page's locale management (Luddy, 2026-12-30):
    // the /weather/api/* routes sit behind the same mediaGate as the
    // commute routes, so every call here rides the MEDIA sign-in
    // (media = true). The registry of record is R2
    // weather/locales.json, which build_current.py renders the
    // Weather page from; the Update page's Weather tab is this tab's
    // twin and shows and does exactly the same things. The server
    // derives a new locale's geocode, NWS gridpoint/office, and GOES
    // sector at add time and verifies any supplied news feeds live
    // (a roster verifies at two feeds; with fewer, the locale's
    // sidebar shows its weather alerts and its feeds read pending).
    // The two built-ins (Cumming, Pittston) come back flagged
    // builtin and are fixed — never archived or deleted.

    /** One news feed in a locale's roster. */
    data class WxFeed(val label: String, val url: String)

    /** NOAA Weather Radio derivation stored on an added locale
     *  (item 5, 2026-12-31): the transmitter covering the locale's
     *  county, from NOAA's published county coverage. streamUrl is
     *  set only when a stream for that exact transmitter verified
     *  live; otherwise the locale shows transmitter + frequency
     *  with the no-stream state and no radio block. */
    data class WxRadioInfo(val callsign: String, val site: String,
                           val frequency: String, val county: String,
                           val same: String, val streamUrl: String?)

    /** One candidate feed from POST /weather/api/locales/discover. */
    data class WxCandidate(val label: String, val url: String, val site: String,
                           val role: String, val verified: Boolean, val reason: String)

    /** One discover response: verified-first candidates plus notes. */
    data class WxDiscoverResult(val candidates: List<WxCandidate>, val notes: List<String>)

    /** One Weather page locale, as served by GET /weather/api/locales. */
    data class WxLocale(val key: String, val code: String, val label: String,
                        val city: String, val state: String,
                        val builtin: Boolean, val archived: Boolean,
                        val lat: Double, val lon: Double,
                        val gridId: String, val gridX: Int, val gridY: Int,
                        val zone: String, val office: String, val officeCity: String,
                        val goesSector: String, val goesName: String,
                        val radioLabel: String?,
                        val radioStatus: String, val radioInfo: WxRadioInfo?,
                        val feeds: List<WxFeed>, val feedsStatus: String,
                        val feedNotes: List<String>,
                        val hasFrozen: Boolean, val frozenAt: String)

    /** One GET /weather/api/locales response: the registry plus the builder's build times and the refresh flag's state. */
    data class WxLocalesResult(val locales: List<WxLocale>, val builtAt: String,
                               val weatherUpdatedAt: String,
                               val refreshRequestedAt: String?)

    private fun parseWxLocale(o: JSONObject): WxLocale {
        val feeds = ArrayList<WxFeed>()
        val fa = o.optJSONArray("feeds")
        if (fa != null) for (i in 0 until fa.length()) {
            val f = fa.getJSONObject(i)
            feeds.add(WxFeed(f.optString("label", ""), f.optString("url", "")))
        }
        val notes = ArrayList<String>()
        val na = o.optJSONArray("feedNotes")
        if (na != null) for (i in 0 until na.length()) notes.add(na.optString(i, ""))
        val radio = o.optJSONObject("radio")
        val ri = o.optJSONObject("radioInfo")
        val radioInfo = if (ri == null) null else WxRadioInfo(
            ri.optString("callsign", ""), ri.optString("site", ""),
            ri.optString("frequency", ""), ri.optString("county", ""),
            ri.optString("same", ""),
            ri.optString("streamUrl", "").ifEmpty { null })
        return WxLocale(
            o.optString("key", ""), o.optString("code", ""), o.optString("label", ""),
            o.optString("city", ""), o.optString("state", ""),
            o.optBoolean("builtin", false), o.optBoolean("archived", false),
            o.optDouble("lat", 0.0), o.optDouble("lon", 0.0),
            o.optString("gridId", ""), o.optInt("gridX", 0), o.optInt("gridY", 0),
            o.optString("zone", ""), o.optString("office", ""), o.optString("officeCity", ""),
            o.optString("goesSector", ""), o.optString("goesName", ""),
            radio?.optString("label", "")?.ifEmpty { null },
            o.optString("radioStatus", ""), radioInfo,
            feeds, o.optString("feedsStatus", ""), notes,
            o.optBoolean("hasFrozen", false), o.optString("frozenAt", ""))
    }

    private fun parseWxResult(r: JSONObject): WxLocalesResult {
        val arr = r.optJSONArray("locales")
        val out = ArrayList<WxLocale>()
        if (arr != null) for (i in 0 until arr.length()) out.add(parseWxLocale(arr.getJSONObject(i)))
        val refresh = r.optJSONObject("refresh")
        val req = if (refresh != null && !refresh.isNull("requestedAt")) refresh.optString("requestedAt", "") else ""
        return WxLocalesResult(out, r.optString("builtAt", ""),
            r.optString("weatherUpdatedAt", ""), if (req.isEmpty()) null else req)
    }

    /** Every Weather locale plus build state. Throws ApiException(401) when the media sign-in is missing or wrong. */
    fun weatherLocales(context: Context): WxLocalesResult {
        val conn = connect(context, "$BASE/weather/api/locales", "GET", media = true)
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "The server did not return the weather locales.")
        }
        return parseWxResult(commuteOk(JSONObject(body), "The server did not return the weather locales."))
    }

    /** Asks the builder for an out-of-cycle rebuild (POST /weather/api/refresh). Returns the request timestamp. */
    fun weatherRefresh(context: Context): String {
        val r = commuteOk(postJsonMedia2xx(context, "/weather/api/refresh", JSONObject()),
            "The server did not record the refresh request.")
        return r.optString("requestedAt", "")
    }

    /** Adds a locale (POST /weather/api/locales); the server derives and verifies. Returns the stored locale. */
    fun weatherAddLocale(context: Context, city: String, state: String, feeds: List<WxFeed>): WxLocale {
        val payload = JSONObject().put("city", city).put("state", state).put("via", "media-manager")
        val arr = JSONArray()
        for (f in feeds) arr.put(JSONObject().put("label", f.label).put("url", f.url))
        payload.put("feeds", arr)
        val r = commuteOk(postJsonMedia2xx(context, "/weather/api/locales", payload),
            "The server did not add the locale.")
        val loc = r.optJSONObject("locale")
            ?: throw ApiException(200, "The server did not return the added locale.")
        return parseWxLocale(loc)
    }

    /** Feed discovery (POST /weather/api/locales/discover; item 5,
     *  2026-12-31): the server proposes the place's local outlets —
     *  paper of record, TV affiliate, second local outlet — each
     *  verified with the add flow's standard. Runs only when the
     *  dialog's Find Feeds button is tapped; nothing is saved. */
    fun weatherDiscover(context: Context, city: String, state: String): WxDiscoverResult {
        val payload = JSONObject().put("city", city).put("state", state).put("via", "media-manager")
        val r = commuteOk(postJsonMedia2xx(context, "/weather/api/locales/discover", payload),
            "The server did not return feed candidates.")
        val arr = r.optJSONArray("candidates")
        val out = ArrayList<WxCandidate>()
        if (arr != null) for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            out.add(WxCandidate(c.optString("label", ""), c.optString("url", ""),
                c.optString("site", ""), c.optString("role", ""),
                c.optBoolean("verified", false), c.optString("reason", "")))
        }
        val notes = ArrayList<String>()
        val na = r.optJSONArray("notes")
        if (na != null) for (i in 0 until na.length()) notes.add(na.optString(i, ""))
        return WxDiscoverResult(out, notes)
    }

    /** Archives or restores an added locale (POST /weather/api/locales/archive). */
    fun weatherArchive(context: Context, key: String, archived: Boolean): WxLocalesResult {
        val r = commuteOk(postJsonMedia2xx(context, "/weather/api/locales/archive",
            JSONObject().put("key", key).put("archived", archived)),
            "The server did not change the locale.")
        return parseWxResult(r)
    }

    /** Deletes an added locale (POST /weather/api/locales/delete). */
    fun weatherDelete(context: Context, key: String): WxLocalesResult {
        val r = commuteOk(postJsonMedia2xx(context, "/weather/api/locales/delete",
            JSONObject().put("key", key)), "The server did not delete the locale.")
        return parseWxResult(r)
    }

    // ------------------------------------------------------------ LJM3 Files repository (v1.33)
    // The LJM3 Files repository at ljm3.me/files (private R2 bucket
    // ljm3-files) is dashboard-gated, so these calls ride the same
    // dashboard sign-in as media-admin (connect() default auth) —
    // NOT the media sign-in Shopping/Travel use. The Update page's
    // Files tab is the same client; both enumerate exactly what
    // GET /files/api/list returns.

    /** One folder or file entry, as served by GET /files/api/list. */
    data class FilesEntry(val path: String, val name: String, val folder: String,
                          val size: Long, val uploaded: String, val contentType: String,
                          val isFolder: Boolean, val archived: Boolean = false,
                          val archivedOwn: Boolean = false)

    /** One /files/api/list response: the folder's contents (or the
     *  search matches across the repository when q was given), every
     *  folder in the repository (for move pickers), and totals. */
    data class FilesList(val folder: String, val folders: List<FilesEntry>,
                         val files: List<FilesEntry>, val allFolders: List<String>,
                         val totalFiles: Long, val totalFolders: Long, val totalBytes: Long,
                         val archivedFiles: Long = -1, val archivedFolders: Long = -1)

    /** One saved-playlist item; [missing] when the file is gone. */
    data class PlaylistItem(val path: String, val name: String,
                            val contentType: String, val missing: Boolean,
                            val archived: Boolean = false)

    /** One saved playlist, as served by GET /files/api/playlists. */
    data class Playlist(val id: String, val name: String, val items: List<PlaylistItem>)

    /** One uploaded multipart part. */
    data class UploadPart(val partNumber: Int, val etag: String)

    /** A started multipart upload session (upload-init response). */
    data class FilesUploadInit(val key: String, val name: String, val uploadId: String)

    private fun getJson(context: Context, path: String): JSONObject {
        val conn = connect(context, BASE + path, "GET")
        conn.readTimeout = 120_000
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode, if (msg.isNotEmpty()) msg else "Request failed (HTTP ${conn.responseCode}).")
        }
        return if (body.isBlank()) JSONObject() else JSONObject(body)
    }

    private fun parseFilesEntry(o: JSONObject, isFolder: Boolean): FilesEntry = FilesEntry(
        o.optString("path", ""), o.optString("name", ""), o.optString("folder", ""),
        if (o.has("size") && !o.isNull("size")) o.optLong("size", -1) else -1,
        o.optString("uploaded", ""), o.optString("contentType", ""), isFolder,
        o.optBoolean("archived", false), o.optBoolean("archivedOwn", false))

    /**
     * Lists one folder (folder = "" is the repository root), or —
     * when [q] is non-empty — every entry whose name/path matches
     * across the whole repository. [sort] is name | date | size.
     * Archived entries are excluded by default (v1.35);
     * [showArchived] adds archived=1 so they are included, each
     * flagged archived (and archivedOwn when the entry itself,
     * not an ancestor folder, was archived).
     */
    fun filesList(context: Context, folder: String, q: String, sort: String,
                  showArchived: Boolean = false): FilesList {
        val r = getJson(context, "/files/api/list?folder=${enc(folder)}&q=${enc(q)}&sort=${enc(sort)}" +
            if (showArchived) "&archived=1" else "")
        val folders = ArrayList<FilesEntry>()
        val fa = r.optJSONArray("folders")
        if (fa != null) for (i in 0 until fa.length()) folders.add(parseFilesEntry(fa.getJSONObject(i), true))
        val files = ArrayList<FilesEntry>()
        val xa = r.optJSONArray("files")
        if (xa != null) for (i in 0 until xa.length()) files.add(parseFilesEntry(xa.getJSONObject(i), false))
        val all = ArrayList<String>()
        val aa = r.optJSONArray("allFolders")
        if (aa != null) for (i in 0 until aa.length()) {
            val v = aa.opt(i)
            // Tolerate either plain path strings or entry objects.
            if (v is JSONObject) all.add(v.optString("path", "")) else all.add(v?.toString() ?: "")
        }
        val totals = r.optJSONObject("totals")
        return FilesList(
            r.optString("folder", folder), folders, files, all.filter { it.isNotEmpty() },
            totals?.optLong("files", -1) ?: -1,
            totals?.optLong("folders", -1) ?: -1,
            totals?.optLong("bytes", -1) ?: -1,
            totals?.optLong("archivedFiles", -1) ?: -1,
            totals?.optLong("archivedFolders", -1) ?: -1)
    }

    /** Inline-streaming URL for one file (Range supported server-side). */
    fun filesPreviewUrl(path: String): String = "$BASE/files/api/preview?path=${enc(path)}"

    /** Attachment-download URL for one file. */
    fun filesDownloadUrl(path: String): String = "$BASE/files/api/download?path=${enc(path)}"

    /**
     * Streams one file to [dest] through the preview route with the
     * dashboard sign-in, reporting byte progress. Used for downloads
     * and for document open-via-intent.
     */
    fun filesDownloadToFile(context: Context, path: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val conn = connect(context, filesPreviewUrl(path), "GET")
        conn.readTimeout = 900_000
        if (conn.responseCode != 200) throw ApiException(conn.responseCode, "Download failed (HTTP ${conn.responseCode}).")
        val total = conn.contentLengthLong
        var got = 0L
        conn.inputStream.use { input ->
            dest.outputStream().use { output ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    got += n
                    onProgress(got, if (total > 0) total else got)
                }
            }
        }
    }

    /** Streams one file to an open [output] (MediaStore downloads). */
    fun filesDownloadToStream(context: Context, path: String, output: java.io.OutputStream, onProgress: (Long, Long) -> Unit) {
        val conn = connect(context, filesPreviewUrl(path), "GET")
        conn.readTimeout = 900_000
        if (conn.responseCode != 200) throw ApiException(conn.responseCode, "Download failed (HTTP ${conn.responseCode}).")
        val total = conn.contentLengthLong
        var got = 0L
        conn.inputStream.use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                output.write(buf, 0, n)
                got += n
                onProgress(got, if (total > 0) total else got)
            }
        }
        output.flush()
    }

    /** Raw bytes of one file (image preview / text view), capped at [limit] bytes. */
    fun filesFetchBytes(context: Context, path: String, limit: Long): ByteArray {
        val conn = connect(context, filesPreviewUrl(path), "GET")
        conn.readTimeout = 300_000
        if (conn.responseCode != 200) throw ApiException(conn.responseCode, "File fetch failed (HTTP ${conn.responseCode}).")
        val out = java.io.ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > limit) throw ApiException(200, "That file is too large to preview in the app — download it instead.")
            }
        }
        return out.toByteArray()
    }

    fun filesCreateFolder(context: Context, folder: String, name: String) {
        postJson(context, "/files/api/folder", JSONObject().put("folder", folder).put("name", name))
    }

    /** Renames one file or folder in place. [type] is "file" | "folder". */
    fun filesRename(context: Context, path: String, type: String, name: String) {
        postJson(context, "/files/api/rename",
            JSONObject().put("path", path).put("type", type).put("name", name))
    }

    /** Moves one file or folder into [destFolder] ("" = repository root). */
    fun filesMove(context: Context, path: String, type: String, destFolder: String) {
        postJson(context, "/files/api/move",
            JSONObject().put("path", path).put("type", type).put("destFolder", destFolder))
    }

    /**
     * Archives or restores one file or folder (v1.35, POST
     * /files/api/archive {path, type, archived}, dashboard
     * sign-in like the rest of the Files API). Restoring is only
     * offered for an entry archived in its own right
     * (archivedOwn) — one archived through an ancestor folder
     * comes back with that folder.
     */
    fun filesArchive(context: Context, path: String, type: String, archived: Boolean) {
        val r = postJson(context, "/files/api/archive",
            JSONObject().put("path", path).put("type", type).put("archived", archived))
        if (r.has("ok") && !r.optBoolean("ok", false)) {
            val msg = r.optString("error")
            throw ApiException(200, if (msg.isNotEmpty()) msg else "The server did not save the change.")
        }
    }

    /** Deletes one file, or one folder with everything under it. */
    fun filesDelete(context: Context, path: String, type: String) {
        postJson(context, "/files/api/delete",
            JSONObject().put("path", path).put("type", type))
    }

    // ---- multipart upload with resume (the large-file mechanism:
    // per-part retry and resume live in MainActivity; these are the
    // bare session calls. Nothing here aborts on failure — abort is
    // only ever the caller's explicit discard.)

    fun filesUploadInit(context: Context, folder: String, name: String, size: Long, contentType: String): FilesUploadInit {
        val r = postJson(context, "/files/api/upload-init",
            JSONObject().put("folder", folder).put("name", name).put("size", size).put("contentType", contentType))
        return FilesUploadInit(r.optString("key", ""), r.optString("name", name), r.getString("uploadId"))
    }

    /** Sends one raw part body; returns the stored part's etag record. */
    fun filesUploadPart(context: Context, key: String, uploadId: String, part: Int, bytes: ByteArray, len: Int): UploadPart {
        val conn = connect(context,
            "$BASE/files/api/upload-part?key=${enc(key)}&uploadId=${enc(uploadId)}&part=$part", "POST")
        conn.doOutput = true
        conn.readTimeout = 900_000
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        conn.setFixedLengthStreamingMode(len)
        conn.outputStream.use { it.write(bytes, 0, len) }
        val body = readBody(conn)
        if (conn.responseCode != 200) {
            val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
            throw ApiException(conn.responseCode,
                if (msg.isNotEmpty()) msg else "Part $part failed (HTTP ${conn.responseCode}).")
        }
        val pj = JSONObject(body)
        return UploadPart(pj.optInt("partNumber", part), pj.getString("etag"))
    }

    /** Resume reconciliation: does the session still exist, and which parts does the server hold? */
    fun filesUploadParts(context: Context, key: String, uploadId: String): Pair<Boolean, List<UploadPart>> {
        val r = postJson(context, "/files/api/upload-parts",
            JSONObject().put("key", key).put("uploadId", uploadId))
        val parts = ArrayList<UploadPart>()
        val pa = r.optJSONArray("parts")
        if (pa != null) for (i in 0 until pa.length()) {
            val p = pa.getJSONObject(i)
            parts.add(UploadPart(p.optInt("partNumber", 0), p.optString("etag", "")))
        }
        return r.optBoolean("exists", false) to parts
    }

    fun filesUploadComplete(context: Context, key: String, uploadId: String, parts: List<UploadPart>) {
        val arr = JSONArray()
        for (p in parts.sortedBy { it.partNumber }) {
            arr.put(JSONObject().put("partNumber", p.partNumber).put("etag", p.etag))
        }
        postJson(context, "/files/api/upload-complete",
            JSONObject().put("key", key).put("uploadId", uploadId).put("parts", arr))
    }

    /** Explicit discard of an upload session — never called on failure. */
    fun filesUploadAbort(context: Context, key: String, uploadId: String) {
        postJson(context, "/files/api/upload-abort",
            JSONObject().put("key", key).put("uploadId", uploadId))
    }

    // ---- saved playlists

    fun playlistsList(context: Context): List<Playlist> {
        val r = getJson(context, "/files/api/playlists")
        val out = ArrayList<Playlist>()
        val pa = r.optJSONArray("playlists") ?: return out
        for (i in 0 until pa.length()) {
            val p = pa.getJSONObject(i)
            val items = ArrayList<PlaylistItem>()
            val ia = p.optJSONArray("items")
            if (ia != null) for (j in 0 until ia.length()) {
                val it = ia.getJSONObject(j)
                items.add(PlaylistItem(
                    it.optString("path", ""), it.optString("name", ""),
                    it.optString("contentType", ""), it.optBoolean("missing", false),
                    it.optBoolean("archived", it.optBoolean("archivedOwn", false))))
            }
            out.add(Playlist(p.optString("id", ""), p.optString("name", ""), items))
        }
        return out
    }

    fun playlistCreate(context: Context, name: String, paths: List<String>) {
        val arr = JSONArray()
        for (p in paths) arr.put(p)
        postJson(context, "/files/api/playlists", JSONObject().put("name", name).put("items", arr))
    }

    fun playlistRename(context: Context, id: String, name: String) {
        postJson(context, "/files/api/playlists/rename", JSONObject().put("id", id).put("name", name))
    }

    fun playlistDelete(context: Context, id: String) {
        postJson(context, "/files/api/playlists/delete", JSONObject().put("id", id))
    }

    fun playlistAddItem(context: Context, id: String, path: String) {
        postJson(context, "/files/api/playlists/add-item", JSONObject().put("id", id).put("path", path))
    }

    fun playlistRemoveItem(context: Context, id: String, path: String, index: Int) {
        postJson(context, "/files/api/playlists/remove-item",
            JSONObject().put("id", id).put("path", path).put("index", index))
    }

    /** Downloads a file to the app cache (the WebDAV / network-share relay path). */
    fun downloadToCache(context: Context, url: String, basicAuth: String?, dest: File, onProgress: (Long, Long) -> Unit) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", "MediaManager/" + BuildConfig.VERSION_NAME)
        if (!basicAuth.isNullOrEmpty()) conn.setRequestProperty("Authorization", basicAuth)
        conn.connectTimeout = 20_000
        conn.readTimeout = 300_000
        if (conn.responseCode !in 200..299) throw ApiException(conn.responseCode, "Download failed (HTTP ${conn.responseCode}).")
        val total = conn.contentLengthLong
        var got = 0L
        conn.inputStream.use { input ->
            dest.outputStream().use { output ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    got += n
                    onProgress(got, if (total > 0) total else got)
                }
            }
        }
    }
}
