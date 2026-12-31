package net.aniello.mediamanager

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.VideoView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * LJM3 Media Manager — the phone companion to the ljm3.me media page.
 * Manages the ljm3-multimedia bucket through the dashboard-authenticated
 * media-admin API: browse photos, videos, and audio in their live order,
 * drag to reorder (the server renames the NNN key prefixes, so the
 * bucket stays the catalog), delete, and add new items from the phone,
 * a web link (Dropbox included), a network share (WebDAV relay), or
 * the guided export paths for Amazon Photos, Facebook and Instagram.
 * A fourth tab manages the links catalog (add, rename, move between
 * categories / subcategories, reorder, delete). A fifth tab
 * (v1.25) shows the LJM3 Shopping list and manages its Gift
 * Registry — it rides the separate media sign-in, not the dashboard
 * one, because the /shopping/ routes sit behind the Worker's mediaGate.
 * An eighth tab (v1.34), Commute, sits just before Travel and
 * manages the LJM3 Commute page's saved routes (add, edit, delete,
 * Find Cameras preview) over the same media sign-in; the built-in
 * LJM3 Work Route (Front / Back / Alternate) shows as one fixed
 * entry. A ninth tab (v1.38), Weather, sits between Commute and
 * Travel and manages the LJM3 Weather page's locales (add with
 * server-side derivation, archive, delete, Refresh Page Now) over
 * the same media sign-in and the same /weather/api/ endpoints as
 * the Update page's Weather tab; the two built-in locales
 * (Cumming, Pittston) are fixed. Self-update rides
 * ljm3.me behind the sign-in first and software.aniello.net second,
 * like the other estate apps.
 */
class MainActivity : Activity() {

    companion object {
        private const val BASE = "https://ljm3.me"
        private const val VERSION_URL_LJM3 = "$BASE/mediamanager/app-version.json"
        private const val VERSION_URL_SOFTWARE = "https://software.aniello.net/apps/media-manager-version.json"
        private const val APK_BASE_SOFTWARE = "https://software.aniello.net/apps/"
        private const val REQ_GALLERY = 1001
        private const val REQ_FILES = 1002
        private const val REQ_TRAVEL = 1003
        private const val REQ_FILES_UPLOAD = 1004
        private const val NEW_CATEGORY_LABEL = "New category…"
        // Unsaved-order hold (v1.24): a fresh token per app PROCESS.
        // The pending-order store is stamped with the token of the
        // process that wrote it; a later process reads a different
        // token and discards the hold — that is what makes "close the
        // app and reopen it" drop an unsaved order while a refresh or
        // an activity recreation inside the same process keeps it.
        private val PROCESS_TOKEN: String = java.util.UUID.randomUUID().toString()
        val BG: Int = Color.rgb(11, 15, 22)
        val CARD: Int = Color.rgb(20, 33, 47)
        val GOLD: Int = Color.rgb(201, 168, 106)
        val SUB: Int = Color.rgb(159, 179, 200)
        val TEXT: Int = Color.rgb(232, 237, 242)
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private var currentType = "photos"
    private val lists = HashMap<String, MutableList<MediaItem>>()
    private val dirty = HashMap<String, Boolean>()
    private lateinit var adapter: MediaAdapter
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var statusLine: TextView
    private lateinit var optionsPanel: LinearLayout
    private lateinit var addPhotoBtn: Button
    private lateinit var addVideoBtn: Button
    private lateinit var addAudioBtn: Button
    private lateinit var addLinkBtn: Button
    private lateinit var renameBtn: Button
    private lateinit var moveLinkBtn: Button
    private lateinit var searchField: EditText
    private var selectedKey: String? = null
    // Multi-select MOVE state (v1.17): per media type, the KEYS of the
    // items whose row checkbox is ticked. Deliberately independent of
    // selectedKey (the single row-tap selection Rename acts on): ticking
    // checkboxes never changes the Rename selection, and tapping a row
    // never changes this set. The move itself is local only — it
    // reorders lists[type] and marks the tab dirty until Save Order.
    private val moveSelection = HashMap<String, MutableSet<String>>()
    // Per-tab search text, kept in memory while the app runs (v1.11).
    // Filtering only ever narrows what is DISPLAYED — the underlying
    // lists and their order are never touched by a search.
    private val searchQueries = HashMap<String, String>()
    private val statusByType = HashMap<String, String>()
    private lateinit var saveOrderBtn: Button
    private lateinit var tabPhotos: Button
    private lateinit var tabVideos: Button
    private lateinit var tabAudio: Button
    private lateinit var tabLinks: Button
    private lateinit var tabShopping: Button
    private lateinit var tabTravel: Button
    private lateinit var actionsRow: LinearLayout
    private lateinit var searchRowLayout: LinearLayout
    private lateinit var linksAdapter: LinksAdapter
    private lateinit var linksRv: RecyclerView
    private lateinit var linksTouchHelper: ItemTouchHelper
    // Shopping tab state (v1.25): the catalog as last fetched, in
    // page order (people -> sections -> items). The Gift Registry
    // filter is display-only, like the searches — it never mutates
    // the catalog. shopGiftSaving holds the "person|section|name"
    // keys with a gift save in flight, so a row's switch renders
    // disabled (and a second tap is ignored) until its save lands.
    private lateinit var shopPanel: LinearLayout
    private lateinit var shopSwipe: SwipeRefreshLayout
    private lateinit var shoppingRv: RecyclerView
    private lateinit var shoppingAdapter: ShoppingAdapter
    private lateinit var shopGiftOnlyBox: CheckBox
    private var shopLoaded = false
    private var shopPeople: List<Api.ShopPerson> = emptyList()
    // Travel tab state (v1.30): the trip-document repository as
    // last fetched from GET /travel/catalog, in catalog order.
    // Like Shopping it rides the media sign-in, saves at once
    // (upload / delete), and has no local order to hold.
    private lateinit var travelPanel: LinearLayout
    private lateinit var travelSwipe: SwipeRefreshLayout
    private lateinit var travelRv: RecyclerView
    private lateinit var travelAdapter: TravelAdapter
    private var travelShowArchived = false
    private var travelLoaded = false
    private var travelTrips: List<Api.TravelTrip> = emptyList()
    private var pendingTravelTrip: String? = null
    // Commute tab state (v1.34): the commute routes as last fetched
    // from GET /commute/api/routes — the built-in Front/Back/
    // Alternate variants (shown as the one fixed "LJM3 Work Route")
    // plus the saved routes. Like Shopping/Travel it rides the
    // media sign-in and saves at once; the selection is a route id
    // (or the work-route sentinel), so it survives the refetch every
    // save performs and clears to the work route when its route is
    // gone.
    private lateinit var tabCommute: Button
    private lateinit var commutePanel: LinearLayout
    private lateinit var commuteSwipe: SwipeRefreshLayout
    private lateinit var commuteRv: RecyclerView
    private lateinit var commuteAdapter: CommuteAdapter
    private lateinit var commuteEditBtn: Button
    private lateinit var commuteDeleteBtn: Button
    private lateinit var commuteArchiveBtn: Button
    private var commuteShowArchived = false
    private var commuteLoaded = false
    private var commuteRoutes: List<Api.CommuteRoute> = emptyList()
    private var commuteSelId: String? = null
    // Weather tab state (v1.38): the Weather page's locales as last
    // fetched from GET /weather/api/locales, plus the builder's
    // build times and the refresh flag's requestedAt, so the tab
    // can show the page's last update and a pending rebuild. Like
    // Commute it rides the media sign-in.
    private lateinit var tabWeather: Button
    private lateinit var weatherPanel: LinearLayout
    private lateinit var weatherSwipe: SwipeRefreshLayout
    private lateinit var weatherRv: RecyclerView
    private lateinit var weatherAdapter: WeatherAdapter
    private lateinit var weatherRefreshPageBtn: Button
    private var weatherShowArchived = false
    private var weatherLoaded = false
    private var weatherLocales: List<Api.WxLocale> = emptyList()
    private var weatherBuiltAt: String = ""
    private var weatherUpdatedAt: String = ""
    private var weatherRefreshRequestedAt: String? = null
    // Files tab state (v1.33): the LJM3 Files repository
    // (ljm3.me/files, private R2 bucket ljm3-files), managed like
    // Shopping/Travel in its own panel with the shared actions row
    // and search field hidden — but riding the DASHBOARD sign-in,
    // because /files/api/* sits behind the dashboard gate. The
    // listing enumerates exactly what GET /files/api/list returns;
    // the last browsed folder is remembered (nav_state, 24 hours),
    // like every other browsable source.
    private lateinit var tabFiles: Button
    private lateinit var filesPanel: LinearLayout
    private lateinit var filesSwipe: SwipeRefreshLayout
    private lateinit var filesRv: RecyclerView
    private lateinit var filesAdapter: FilesAdapter
    private lateinit var filesPathLabel: TextView
    private lateinit var filesSearchField: EditText
    private lateinit var filesSortBtn: Button
    private lateinit var filesUploadBtn: Button
    private lateinit var filesNewFolderBtn: Button
    private lateinit var filesPlayFolderBtn: Button
    private lateinit var filesPlaylistsBtn: Button
    private var filesLoaded = false
    private var filesFolder = ""
    private var filesQuery = ""
    private var filesSort = "name"
    private var filesFolders: List<Api.FilesEntry> = emptyList()
    private var filesFiles: List<Api.FilesEntry> = emptyList()
    private var filesAllFolders: List<String> = emptyList()
    private var filesTotalFiles = -1L
    private var filesTotalFolders = -1L
    private var filesTotalBytes = -1L
    private var filesArchivedFiles = -1L
    private var filesArchivedFolders = -1L
    private lateinit var filesShowArchivedBox: CheckBox
    private var filesShowArchived = false
    private var filesMode = "browse" // browse | playlists | playlistItems
    private var filesPlaylists: List<Api.Playlist> = emptyList()
    private var filesPlaylistsLoaded = false
    private var filesOpenPlaylist: Api.Playlist? = null
    private var filesSearchSeq = 0
    private var filesUploadActive = false
    private var filesUploadCancel = false
    private var shopGiftOnly = false
    private var shopShowArchived = false
    private val shopGiftSaving = HashSet<String>()
    // Select-then-act (v1.28, Luddy 2026-11-30): the Shopping tab
    // works like the app's other tabs — ONE action bar at the top
    // (Add Item, Add Point, Add Source, Edit, Remove) acts on the
    // selected node of the outline. The selection is an identity
    // (person + section + item name + indices), so it survives the
    // catalog refetch every save performs; it clears when the node
    // is gone. Rows carry no buttons of their own except the Gift
    // switches.
    private data class ShopSel(val kind: String, val person: String, val sectionId: String,
                               val itemName: String, val pointIndex: Int = -1,
                               val sourceIndex: Int = -1)
    private var shopSel: ShopSel? = null
    private lateinit var shopAddPointBtn: Button
    private lateinit var shopAddSourceBtn: Button
    private lateinit var shopEditBtn: Button
    private lateinit var shopRemoveBtn: Button
    private lateinit var shopArchiveBtn: Button
    private lateinit var shopPurchasedBtn: Button
    private var mediaPromptShowing = false
    // Links catalog state. There is NO predefined category list: the
    // catalog starts empty, and categories / subcategories exist only
    // because links were placed under them.
    private var linksLoaded = false
    private var linksCategories: List<String> = emptyList()
    private val linksItems = mutableListOf<Api.LinkItem>()
    // Links selection + unsaved local group orders (v1.11): tapping a
    // row selects it for the Rename / Move buttons, and ▲/▼ moves only
    // change the local order until Save Order posts each dirty group.
    private var selectedLinkId: String? = null
    // Multi-select MOVE state for links (v1.17): the ids whose row
    // checkbox is ticked, independent of selectedLinkId (the single
    // row-tap selection). While this set is non-empty the Move button
    // acts on the whole set; with it empty, Move Link keeps its exact
    // single-selection behavior. Bulk link moves are server-side
    // immediate (Api.linksMove per link) — no Save Order.
    private val linkMoveSelection = LinkedHashSet<String>()
    private val linksDirtyGroups = HashSet<Pair<String, String>>()
    // Set by the Links drag helper whenever a drag step actually
    // swapped two links; clearView turns it into the status line and
    // the lit Save Order button once the drag ends (v1.12).
    private var linksDragMoved = false
    private val faviconCache = HashMap<String, Bitmap>()
    private val faviconLoading = HashSet<String>()
    private val faviconPool = Executors.newFixedThreadPool(2)
    private var lastUpdateCheckMs = 0L
    private var lastPromptedVersionCode = 0L
    private var signedInOnce = false
    private var reorderRunning = false


    // ------------------------------------------------------------ photo orientation (v1.19)
    // The bucket stores phone photos exactly as captured, EXIF tag and
    // all. Browsers honor the EXIF orientation tag automatically;
    // BitmapFactory does not, so before v1.19 the app showed
    // EXIF-rotated photos sideways (Luddy's photo 002, from 1985).
    // These helpers read the tag with the framework ExifInterface and
    // bake it into the pixels wherever the app decodes a photo.

    /** EXIF orientation of stored image bytes; 0 when absent/unreadable. */
    private fun exifOrientationOf(bytes: ByteArray): Int {
        return try {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (e: Exception) { 0 }
    }

    /** Returns bmp transformed per the EXIF orientation value (a new
     *  bitmap when a transform applies; bmp itself for 0/1/undefined). */
    private fun applyExifOrientation(bmp: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            else -> return bmp
        }
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (out !== bmp) bmp.recycle()
        return out
    }

    /** Decodes image bytes and bakes any EXIF orientation into the pixels. */
    private fun decodeOriented(bytes: ByteArray, sampleSize: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return applyExifOrientation(raw, exifOrientationOf(bytes))
    }

    private fun rotateBitmap(bmp: Bitmap, degrees: Float): Bitmap {
        val m = Matrix(); m.postRotate(degrees)
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (out !== bmp) bmp.recycle()
        return out
    }

    private fun flipBitmap(bmp: Bitmap, horizontal: Boolean): Bitmap {
        val m = Matrix()
        if (horizontal) m.postScale(-1f, 1f) else m.postScale(1f, -1f)
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (out !== bmp) bmp.recycle()
        return out
    }

    /** True image format from magic bytes (the bucket holds two JPEGs
     *  wearing .png/.webp names, so the extension cannot be trusted). */
    private fun imageFormatOf(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return "jpeg"
        if (bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) return "png"
        if (bytes.size >= 3 && bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte()) return "gif"
        return "jpeg"
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun post(block: () -> Unit) { ui.post(block) }
    private fun toast(msg: String) { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diag.install(this)
        root = FrameLayout(this).apply { setBackgroundColor(BG) }
        setContentView(root)
        if (Credentials.hasCredentials(this)) {
            signedInOnce = true
            showLibrary()
            checkForUpdate(manual = false)
        } else {
            showLogin(null)
        }
        Diag.phase(this, "ui built")
    }

    override fun onBackPressed() {
        if (playerView != null) { closePlayer(); return }
        if (currentType == "files" && filesBack()) return
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        if (signedInOnce && Credentials.hasCredentials(this)) checkForUpdate(manual = false)
    }

    // ------------------------------------------------------------ shared bits

    private fun roundedBg(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(10).toFloat()
        setColor(color)
    }

    private fun selectedBg(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(10).toFloat()
        setColor(CARD)
        setStroke(dp(2), GOLD)
    }

    private fun goldButton(text: String): Button = Button(this).apply {
        this.text = text
        setTextColor(Color.rgb(11, 15, 22))
        background = roundedBg(GOLD)
        textSize = 14f
    }

    private fun darkButton(text: String): Button = Button(this).apply {
        this.text = text
        setTextColor(TEXT)
        background = roundedBg(CARD)
        textSize = 14f
    }

    // v1.13/v1.14: the Links tab shows FOUR action buttons in the
    // shared row (Add Link / Edit Link / Move Link / Save Order)
    // where the media tabs showed three, and at the stock 14sp size
    // with default button padding and min-width the labels wrapped
    // to two lines - so Links went compact: single line, 11.5sp,
    // tight horizontal padding, no min-width floor, and equal
    // layout weights (1/1/1/1 - Save Order no wider than the rest),
    // so every label fits on one line. v1.14 captured the stock
    // values and restored them on the media tabs (the restore in
    // PIXELS: feeding getTextSize()'s px back through the sp-based
    // setter was the v1.13 leak that blew the media buttons up by
    // the display's scaled-density factor).
    // v1.18 (Luddy, Sunday, November 15, 2026): "Need same text and
    // sizing as on links option - for buttons." The compact Links
    // styling now applies to the shared action row on EVERY tab;
    // the v1.14 capture/restore switching is retired, and switching
    // tabs never changes the buttons' size. The values are applied
    // exactly as the Links path always applied them: 11.5sp through
    // the textSize property (COMPLEX_UNIT_SP - never px through the
    // sp setter), horizontal padding dp(4), min-width floors 0,
    // single line, weights 1/1/1/1.
    private fun actionRowBtns() = listOf(addLinkBtn, renameBtn, moveLinkBtn, saveOrderBtn)

    private fun styleActionBtnCompact(b: Button) {
        b.maxLines = 1
        b.isSingleLine = true
        b.textSize = 11.5f
        b.setPadding(dp(4), b.paddingTop, dp(4), b.paddingBottom)
        b.minWidth = 0
        b.minimumWidth = 0
    }

    private fun setActionBtnWeight(b: Button, w: Float) {
        if (w < 0f) return
        val lp = b.layoutParams as? LinearLayout.LayoutParams ?: return
        if (lp.weight != w) {
            lp.weight = w
            b.layoutParams = lp
        }
    }

    private fun styleActionBtns() {
        for (b in actionRowBtns()) {
            styleActionBtnCompact(b)
            setActionBtnWeight(b, 1f)
        }
    }

    private fun field(hint: String, inputType: Int? = null): EditText = EditText(this).apply {
        this.hint = hint
        setTextColor(TEXT)
        setHintTextColor(SUB)
        textSize = 15f
        if (inputType != null) this.inputType = inputType
        setPadding(dp(10), dp(8), dp(10), dp(8))
    }

    private fun setStatus(s: String, type: String = currentType) {
        statusByType[type] = s
        if (type == currentType) statusLine.text = "Status: $s"
    }

    private fun showStatusForCurrentTab() {
        statusLine.text = "Status: " + (statusByType[currentType] ?: "")
    }

    /**
     * The Show Archived toggle (v1.35), one per archive-aware tab
     * (Shopping, Commute, Travel, Files) — built whole from the
     * Shopping tab's "Gift Registry only" checkbox: same text
     * size and color, wrap-content height in its weighted row,
     * never a MATCH_PARENT height. Archived entries are hidden
     * until it is checked.
     */
    private fun showArchivedCheckBox(onChecked: (Boolean) -> Unit): CheckBox =
        CheckBox(this).apply {
            text = "Show Archived"
            textSize = 14f
            setTextColor(TEXT)
            setOnCheckedChangeListener { _, checked -> onChecked(checked) }
        }

    private fun label(text: String, size: Float = 14f, color: Int = TEXT): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
    }

    /** Display kind for a media type: "Photo" / "Video" / "Audio". */
    private fun kindName(type: String): String = when (type) {
        "photos" -> "Photo"
        "videos" -> "Video"
        else -> "Audio"
    }

    /** Lowercase kind for sentences: "photo" / "video" / "audio file". */
    private fun kindLower(type: String): String = when (type) {
        "photos" -> "photo"
        "videos" -> "video"
        else -> "audio file"
    }

    private fun fmtSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = -1
        do { v /= 1024.0; i++ } while (v >= 1024 && i < units.size - 1)
        return String.format("%.1f %s", v, units[i])
    }

    // ------------------------------------------------------------ login

    private fun showLogin(error: String?) {
        root.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(48), dp(28), dp(28))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ljm3_logo)
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        col.addView(logo)
        col.addView(label("LJM3 Media Manager", 22f, GOLD).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4))
        })
        col.addView(label("Manage the photos, videos, audio, links, commute routes, and files on your ljm3.me page. Sign in with your dashboard username and password.", 13.5f, SUB).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(18))
        })
        val user = field("Username")
        val pass = field("Password", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        col.addView(user)
        col.addView(pass)
        val err = label(error ?: "", 13.5f, Color.rgb(255, 154, 138))
        col.addView(err)
        val btn = goldButton("Sign In")
        col.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply { topMargin = dp(14) })
        btn.setOnClickListener {
            val u = user.text.toString().trim()
            val p = pass.text.toString()
            if (u.isEmpty() || p.isEmpty()) { err.text = "Enter both the username and the password."; return@setOnClickListener }
            btn.isEnabled = false
            err.text = "Signing in…"
            thread {
                try {
                    Credentials.save(this, u, p)
                    Api.list(this, "photos")
                    post { signedInOnce = true; showLibrary(); checkForUpdate(manual = false) }
                } catch (e: Exception) {
                    Credentials.clear(this)
                    Diag.record(this, "signIn", e)
                    post { showLogin("Sign-in failed — check the username and password and try again.") }
                }
            }
        }
        root.addView(col)
    }

    // ------------------------------------------------------------ library

    private fun showLibrary() {
        root.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(6))
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ljm3_logo)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(label("LJM3 Media Manager", 18f, GOLD))
        // Installed version, shown small right under the app title —
        // the Daily Reports Player / Approve Player format (Luddy,
        // 2026-11-13). Read from the package so it can never drift
        // from the build actually on the phone.
        val versionText = try {
            "Version:  " + (packageManager.getPackageInfo(packageName, 0).versionName ?: "")
        } catch (e: Exception) { "" }
        if (versionText.isNotBlank()) {
            titleCol.addView(label(versionText, 12f, SUB).apply {
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(1) }
            })
        }
        header.addView(titleCol)
        val optionsBtn = darkButton("Options").apply { textSize = 12f }
        optionsBtn.setOnClickListener {
            optionsPanel.visibility = if (optionsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        header.addView(optionsBtn)
        col.addView(header)

        optionsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(6))
            visibility = View.GONE
        }
        optionsPanel.addView(label("User: ${Credentials.username(this) ?: ""}", 13f, SUB).apply {
            setPadding(dp(2), dp(4), 0, dp(6))
        })
        val logOutBtn = darkButton("Log Out").apply { textSize = 13f }
        logOutBtn.setOnClickListener {
            optionsPanel.visibility = View.GONE
            AlertDialog.Builder(this)
                .setTitle("Log out?")
                .setMessage("Your sign-in will be removed from this phone. The library itself is not changed.")
                .setPositiveButton("Log Out") { _, _ ->
                    Credentials.clear(this)
                    showLogin(null)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        optionsPanel.addView(logOutBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { bottomMargin = dp(6) })
        // Diagnostics (v1.31, Luddy 2026-12-06): in the panel after
        // Log Out (v1.32, Luddy 2026-12-06 — the user/account control
        // sits above Diagnostics), mirroring Approve Player's Options
        // menu (…, Check for Updates last).
        val diagBtn = darkButton("Diagnostics").apply { textSize = 13f }
        diagBtn.setOnClickListener {
            optionsPanel.visibility = View.GONE
            showDiagnostics()
        }
        optionsPanel.addView(diagBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { bottomMargin = dp(6) })
        val refreshBtn = darkButton("Refresh").apply { textSize = 13f }
        refreshBtn.setOnClickListener {
            optionsPanel.visibility = View.GONE
            when (currentType) {
                "links" -> refreshLinks()
                "shopping" -> refreshShopping()
                "commute" -> refreshCommute()
                "weather" -> refreshWeather()
                "travel" -> refreshTravel()
                "files" -> refreshFiles()
                else -> refresh(currentType, keepOrder = false)
            }
        }
        optionsPanel.addView(refreshBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { bottomMargin = dp(6) })
        val updateBtn = darkButton("Check For Updates").apply { textSize = 13f }
        updateBtn.setOnClickListener {
            optionsPanel.visibility = View.GONE
            checkForUpdate(manual = true)
        }
        optionsPanel.addView(updateBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
        col.addView(optionsPanel)

        // v1.34 (Luddy, 2026-12-14): eight tabs warrant two rows of
        // four — Photos / Videos / Audio / Links, then Shopping /
        // Commute / Travel / Files (Commute just before Travel, his
        // placement) — so no label is squeezed. v1.38: Weather joins
        // the second row between Commute and Travel (five across),
        // keeping the same placement order as the Update page. The buttons keep
        // the compact treatment the action row learned in v1.13
        // (single line, no min-width floor, tight horizontal
        // padding); at four to a row the size returns to 13sp, and
        // every button carries an explicit dp height in its
        // weighted row, per the standing layout rule.
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        fun tabBtn(text: String): Button = darkButton(text).apply {
            textSize = 13f
            maxLines = 1
            isSingleLine = true
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(2), paddingTop, dp(2), paddingBottom)
        }
        tabPhotos = tabBtn("Photos")
        tabVideos = tabBtn("Videos")
        tabAudio = tabBtn("Audio")
        tabLinks = tabBtn("Links")
        tabShopping = tabBtn("Shopping")
        tabCommute = tabBtn("Commute")
        tabWeather = tabBtn("Weather")
        tabTravel = tabBtn("Travel")
        tabFiles = tabBtn("Files")
        tabPhotos.setOnClickListener { switchTab("photos") }
        tabVideos.setOnClickListener { switchTab("videos") }
        tabAudio.setOnClickListener { switchTab("audio") }
        tabLinks.setOnClickListener { switchTab("links") }
        tabShopping.setOnClickListener { switchTab("shopping") }
        tabCommute.setOnClickListener { switchTab("commute") }
        tabWeather.setOnClickListener { switchTab("weather") }
        tabTravel.setOnClickListener { switchTab("travel") }
        tabFiles.setOnClickListener { switchTab("files") }
        fun tabRow(vararg btns: Button): LinearLayout {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btns.forEachIndexed { i, b ->
                row.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    if (i < btns.size - 1) marginEnd = dp(6)
                })
            }
            return row
        }
        tabs.addView(tabRow(tabPhotos, tabVideos, tabAudio, tabLinks))
        tabs.addView(tabRow(tabShopping, tabCommute, tabWeather, tabTravel, tabFiles),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        col.addView(tabs)

        actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        val actions = actionsRow
        addPhotoBtn = darkButton("Add Photo")
        addVideoBtn = darkButton("Add Video")
        addAudioBtn = darkButton("Add Audio")
        addLinkBtn = goldButton("Add Link")
        renameBtn = darkButton("Rename Photo")
        moveLinkBtn = darkButton("Move Link")
        saveOrderBtn = goldButton("Save Order")
        addPhotoBtn.setOnClickListener { showSourceSheet("photos") }
        addVideoBtn.setOnClickListener { showSourceSheet("videos") }
        addAudioBtn.setOnClickListener { showSourceSheet("audio") }
        addLinkBtn.setOnClickListener { showAddLinkDialog() }
        renameBtn.setOnClickListener {
            if (currentType == "links") {
                selectedLink()?.let { showEditLinkDialog(it) }
            } else if (currentType == "photos") showEditPhoto()
            else showRename()
        }
        moveLinkBtn.setOnClickListener {
            when {
                // Links, checkboxes ticked: bulk move of the whole set.
                currentType == "links" && linkMoveSelection.isNotEmpty() -> showBulkMoveLinksDialog()
                // Links, no checkboxes: today's single-selection move.
                currentType == "links" -> selectedLink()?.let { showMoveLinkDialog(it) }
                // Media tabs: move the checkbox-selected block locally.
                else -> showMoveSelectedMediaDialog()
            }
        }
        saveOrderBtn.setOnClickListener { if (currentType == "links") saveLinksOrder() else saveOrder() }
        actions.addView(addPhotoBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        actions.addView(addVideoBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        actions.addView(addAudioBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        actions.addView(addLinkBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        actions.addView(renameBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        actions.addView(moveLinkBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        actions.addView(saveOrderBtn, LinearLayout.LayoutParams(0, dp(42), 1.2f))
        col.addView(actions)

        // Search (v1.11): one field above the list on every tab, in
        // the Update page's format. Each tab keeps its own text; the
        // watcher only stores the text and re-filters the display.
        searchRowLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), 0, dp(14), dp(4))
        }
        val searchRow = searchRowLayout
        searchField = field("Search")
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) { }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { }
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString() ?: ""
                if (searchQueries[currentType] == q) return
                searchQueries[currentType] = q
                if (currentType == "links") renderLinks() else adapter.notifyDataSetChanged()
            }
        })
        searchRow.addView(searchField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        col.addView(searchRow)

        adapter = MediaAdapter()
        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.adapter
        }
        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                if (reorderRunning) return false
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                val items = lists[currentType] ?: return false
                // Adapter positions are positions in the (possibly
                // search-filtered) display; translate them to full-list
                // indices so a drag swaps the right two items in the
                // underlying order (v1.11).
                val vis = visibleMediaItems()
                if (from < 0 || to < 0 || from >= vis.size || to >= vis.size) return false
                val fi = vis[from].first
                val ti = vis[to].first
                if (fi !in items.indices || ti !in items.indices) return false
                if (fi != ti) {
                    Collections.swap(items, fi, ti)
                    dirty[currentType] = true
                    persistPendingMedia(currentType)
                    updateSaveOrder()
                }
                adapter.notifyItemMoved(from, to)
                return true
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                adapter.refreshPositions()
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) { }
            override fun isLongPressDragEnabled(): Boolean = false
        })
        touchHelper.attachToRecyclerView(rv)
        adapter.touchHelper = touchHelper

        swipe = SwipeRefreshLayout(this).apply {
            setOnRefreshListener { refresh(currentType, keepOrder = false) }
            addView(rv)
        }
        col.addView(swipe, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // The Links tab's list (v1.12): a RecyclerView like the media
        // tabs', shown instead of the media RecyclerView while Links
        // is active. Group headers are plain rows in the same list;
        // link rows carry a ≡ drag handle at the left edge, exactly
        // like the Update page. Dragging is confined to the dragged
        // link's own category/subcategory group (a move across a
        // header or into another group is refused — changing groups
        // stays the Move Link dialog's job), and it is disabled while
        // a Links search is filtering the display.
        linksAdapter = LinksAdapter()
        linksRv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.linksAdapter
            visibility = View.GONE
            setPadding(dp(14), dp(4), dp(14), dp(10))
            clipToPadding = false
        }
        linksTouchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
                val q = (searchQueries["links"] ?: "").trim()
                val draggable = vh is LinksAdapter.EntryHolder && q.isEmpty()
                val dragFlags = if (draggable) ItemTouchHelper.UP or ItemTouchHelper.DOWN else 0
                return makeMovementFlags(dragFlags, 0)
            }
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                val rows = linksAdapter.rows
                if (from !in rows.indices || to !in rows.indices) return false
                val src = rows[from] as? LinkRow.Entry ?: return false
                val dst = rows[to] as? LinkRow.Entry ?: return false
                // Group constraint: the dragged link may only trade
                // places with a link in its own group — never across
                // a group header or into another group.
                if (src.item.cat != dst.item.cat || src.item.sub != dst.item.sub) return false
                swapLinksForDrag(src.item, dst.item)
                // Keep the display rows in step in place (a rebuild
                // mid-drag would fight the helper's bookkeeping); the
                // two entries trade their display places along with
                // their catalog places.
                rows[from] = dst.copy(displayIdx = src.displayIdx)
                rows[to] = src.copy(displayIdx = dst.displayIdx)
                linksAdapter.notifyItemMoved(from, to)
                return true
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                // A full rebind settles the "N of M" sub-lines, and a
                // drag that changed anything leaves the same trail as
                // an ▲/▼ move: group dirty, Save Order lit, status set.
                linksAdapter.notifyDataSetChanged()
                if (linksDragMoved) {
                    linksDragMoved = false
                    updateSaveOrder()
                    setStatus("Order changed — tap Save Order to save it.", "links")
                }
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) { }
            override fun isLongPressDragEnabled(): Boolean = false
        })
        linksTouchHelper.attachToRecyclerView(linksRv)
        linksAdapter.touchHelper = linksTouchHelper
        col.addView(linksRv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // The Shopping tab's panel (v1.25): a filter row — the
        // "Gift Registry only" checkbox and a Refresh button — over
        // its own pull-to-refresh list, shown instead of the media
        // and links lists while Shopping is active. The shared
        // action row and search field hide on this tab (updateTabs):
        // shopping's own controls live here — the Gift Registry
        // filter (v1.25) and, since the v1.28 select-then-act
        // redesign, its own action bar (Add Item, Add Point, Add
        // Source, Edit, Remove) acting on the selected row, like
        // the other tabs. No view inside these rows takes a
        // MATCH_PARENT height — heights are wrap-content or
        // explicit dp, per the standing layout rule for
        // weighted/pinned rows.
        shopPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val shopFilterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(6))
        }
        shopGiftOnlyBox = CheckBox(this).apply {
            text = "Gift Registry only"
            textSize = 14f
            setTextColor(TEXT)
        }
        shopGiftOnlyBox.setOnCheckedChangeListener { _, checked ->
            shopGiftOnly = checked
            renderShopping()
        }
        shopFilterRow.addView(shopGiftOnlyBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Show Archived (v1.35) sits beside Gift Registry only, in
        // the same row and the same checkbox shape; the two
        // checkboxes share the weighted width and Refresh keeps
        // its explicit dp height at a slightly narrower width so
        // all three fit one line.
        shopFilterRow.addView(showArchivedCheckBox { checked ->
            shopShowArchived = checked
            renderShopping()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val shopRefreshBtn = darkButton("Refresh").apply { textSize = 12.5f }
        shopRefreshBtn.setOnClickListener { refreshShopping() }
        shopFilterRow.addView(shopRefreshBtn, LinearLayout.LayoutParams(dp(88), dp(38)))
        shopPanel.addView(shopFilterRow)
        // The action bar (v1.28, select-then-act): ONE bar under
        // the filter row with exactly Add Item, Add Point, Add
        // Source, Edit, Remove — the shared action row's compact
        // styling and equal weights — acting on the selected node
        // of the outline (see shopSelTarget / updateShopActions).
        // Add Item is always live (its form defaults person and
        // section from the selection when there is one); the rest
        // follow the Rename rule and stay disabled until a row is
        // selected. The Gift Registry components stay as they were
        // (filter row above, Gift switches on the rows).
        val shopActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        val shopAddItemBtn = goldButton("Add Item")
        shopAddItemBtn.setOnClickListener {
            if (!Credentials.hasMediaCredentials(this@MainActivity)) {
                showMediaSignIn(null)
            } else if (!shopLoaded) {
                refreshShopping()
            } else {
                showShopItemDialog(null, shopSel?.person, shopSel?.sectionId)
            }
        }
        shopAddPointBtn = darkButton("Add Point")
        shopAddPointBtn.setOnClickListener {
            // Add Point acts on the selected item — or on the
            // parent item of a selected point or source.
            when (val t = shopSelTarget()) {
                is ShopRow.Entry -> showShopPointDialog(t.person, t.section, t.item, null)
                is ShopRow.PointEntry -> showShopPointDialog(t.person, t.section, t.item, null)
                is ShopRow.SourceEntry -> showShopPointDialog(t.person, t.section, t.item, null)
                else -> {}
            }
        }
        shopAddSourceBtn = darkButton("Add Source")
        shopAddSourceBtn.setOnClickListener {
            val t = shopSelTarget() ?: return@setOnClickListener
            when (t) {
                is ShopRow.Entry -> showShopSourceDialog(t.person, t.section, t.item, -1, null)
                is ShopRow.PointEntry -> showShopSourceDialog(t.person, t.section, t.item, t.index, null)
                is ShopRow.SourceEntry -> showShopSourceDialog(t.person, t.section, t.item, t.pointIndex, null)
                else -> {}
            }
        }
        shopEditBtn = darkButton("Edit")
        shopEditBtn.setOnClickListener {
            when (val t = shopSelTarget()) {
                is ShopRow.Entry -> showShopItemDialog(t)
                is ShopRow.PointEntry -> showShopPointDialog(t.person, t.section, t.item, t.index)
                is ShopRow.SourceEntry -> showShopSourceDialog(t.person, t.section, t.item, t.pointIndex, t.sourceIndex)
                else -> {}
            }
        }
        shopRemoveBtn = darkButton("Remove")
        shopRemoveBtn.setOnClickListener {
            when (val t = shopSelTarget()) {
                is ShopRow.Entry -> confirmRemoveShopItem(t)
                is ShopRow.PointEntry -> confirmRemoveShopPoint(t)
                is ShopRow.SourceEntry -> confirmRemoveShopSource(t)
                else -> {}
            }
        }
        for (b in listOf(shopAddItemBtn, shopAddPointBtn, shopAddSourceBtn, shopEditBtn, shopRemoveBtn)) {
            styleActionBtnCompact(b)
            shopActionsRow.addView(b, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        shopPanel.addView(shopActionsRow)
        // The archive row (v1.35): the action bar above is full
        // (five buttons), so Archive/Restore and Purchased ("I
        // bought this") get a second row in the same compact
        // styling, equal weights, explicit dp(40) heights —
        // copied whole from the action bar's buttons. They act
        // on the selection like the bar above (updateShopActions
        // owns their labels and enabled state): Archive/Restore
        // on a selected item, Purchased on a selected item or
        // point.
        val shopArchiveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        shopArchiveBtn = darkButton("Archive")
        shopArchiveBtn.setOnClickListener {
            when (val t = shopSelTarget()) {
                is ShopRow.Entry -> setShopItemArchived(t, !t.item.archived)
                is ShopRow.PointEntry -> setShopPointArchived(t, !t.point.archived)
                else -> {}
            }
        }
        shopPurchasedBtn = darkButton("I bought this")
        shopPurchasedBtn.setOnClickListener {
            when (val t = shopSelTarget()) {
                is ShopRow.Entry -> setShopItemPurchased(t, !t.item.purchased)
                is ShopRow.PointEntry -> setShopPointPurchased(t, !t.point.purchased)
                else -> {}
            }
        }
        for (b in listOf(shopArchiveBtn, shopPurchasedBtn)) {
            styleActionBtnCompact(b)
            shopArchiveRow.addView(b, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        shopPanel.addView(shopArchiveRow)
        shoppingAdapter = ShoppingAdapter()
        shoppingRv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.shoppingAdapter
            setPadding(dp(14), dp(4), dp(14), dp(10))
            clipToPadding = false
        }
        shopSwipe = SwipeRefreshLayout(this).apply {
            setOnRefreshListener { refreshShopping() }
            addView(shoppingRv)
        }
        shopPanel.addView(shopSwipe, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(shopPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Commute panel (v1.34): the LJM3 Commute page's route
        // management, mirroring the Shopping/Travel panels — a
        // header row with a Refresh button, its own action row
        // (Add Route / Edit Route / Delete Route, select-then-act
        // like the other tabs), then the pull-to-refresh route
        // list. The shared action row and search field hide on
        // this tab (updateTabs). No view inside these rows takes a
        // MATCH_PARENT height — explicit dp heights, per the
        // standing layout rule for weighted/pinned rows.
        commutePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val commuteHeadRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(6))
        }
        commuteHeadRow.addView(label("Commute routes", 14f, SUB),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        commuteHeadRow.addView(showArchivedCheckBox { checked ->
            commuteShowArchived = checked
            // Hiding the archived routes again drops a selection
            // that is no longer in the list back to the fixed
            // LJM3 Work Route (the selection fallback).
            if (selectedCommuteRoute() == null) commuteSelId = commuteWorkSel
            if (commuteLoaded) setStatus(commuteStatusText(), "commute")
            renderCommute()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val commuteRefreshBtn = darkButton("Refresh").apply { textSize = 12.5f }
        commuteRefreshBtn.setOnClickListener { refreshCommute() }
        commuteHeadRow.addView(commuteRefreshBtn, LinearLayout.LayoutParams(dp(96), dp(38)))
        commutePanel.addView(commuteHeadRow)
        val commuteActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        val commuteAddBtn = goldButton("Add Route")
        commuteAddBtn.setOnClickListener {
            if (!Credentials.hasMediaCredentials(this@MainActivity)) showMediaSignIn(null)
            else showCommuteRouteDialog(null)
        }
        commuteEditBtn = darkButton("Edit Route")
        commuteEditBtn.setOnClickListener { selectedCommuteRoute()?.let { showCommuteRouteDialog(it) } }
        commuteDeleteBtn = darkButton("Delete Route")
        commuteDeleteBtn.setOnClickListener { selectedCommuteRoute()?.let { confirmDeleteCommuteRoute(it) } }
        // Archive/Restore (v1.35) joins the action row in the
        // same compact styling; it stays disabled for the fixed
        // LJM3 Work Route (updateCommuteActions), which is never
        // archived.
        commuteArchiveBtn = darkButton("Archive")
        commuteArchiveBtn.setOnClickListener {
            selectedCommuteRoute()?.let { setCommuteRouteArchived(it, !it.archived) }
        }
        for (b in listOf(commuteAddBtn, commuteEditBtn, commuteDeleteBtn, commuteArchiveBtn)) {
            styleActionBtnCompact(b)
            commuteActionsRow.addView(b, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        commutePanel.addView(commuteActionsRow)
        commuteAdapter = CommuteAdapter()
        commuteRv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.commuteAdapter
            setPadding(dp(14), dp(4), dp(14), dp(10))
            clipToPadding = false
        }
        commuteSwipe = SwipeRefreshLayout(this).apply {
            setOnRefreshListener { refreshCommute() }
            addView(commuteRv)
        }
        commutePanel.addView(commuteSwipe, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(commutePanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))


        // Weather panel (v1.38): the LJM3 Weather page's locale
        // management, mirroring the Commute/Travel panels — a header
        // row (label, Show Archived, Refresh) and an action row
        // (Add Locale / Refresh Page Now), then the pull-to-refresh
        // locale list. The shared action row and search field hide
        // on this tab (updateTabs). No view inside these rows takes
        // a MATCH_PARENT height — explicit dp heights, per the
        // standing layout rule for weighted/pinned rows.
        weatherPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val weatherHeadRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(6))
        }
        weatherHeadRow.addView(label("Weather locales", 14f, SUB),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        weatherHeadRow.addView(showArchivedCheckBox { checked ->
            weatherShowArchived = checked
            renderWeather()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val weatherRefreshBtn = darkButton("Refresh").apply { textSize = 12.5f }
        weatherRefreshBtn.setOnClickListener { refreshWeather() }
        weatherHeadRow.addView(weatherRefreshBtn, LinearLayout.LayoutParams(dp(96), dp(38)))
        weatherPanel.addView(weatherHeadRow)
        val weatherActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        val weatherAddBtn = goldButton("Add Locale")
        weatherAddBtn.setOnClickListener {
            if (!Credentials.hasMediaCredentials(this@MainActivity)) showMediaSignIn(null)
            else showWeatherLocaleDialog()
        }
        weatherRefreshPageBtn = darkButton("Refresh Page Now")
        weatherRefreshPageBtn.setOnClickListener { weatherRefreshPageNow() }
        for (b in listOf(weatherAddBtn, weatherRefreshPageBtn)) {
            styleActionBtnCompact(b)
            weatherActionsRow.addView(b, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        weatherPanel.addView(weatherActionsRow)
        weatherAdapter = WeatherAdapter()
        weatherRv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.weatherAdapter
            setPadding(dp(14), dp(4), dp(14), dp(10))
            clipToPadding = false
        }
        weatherSwipe = SwipeRefreshLayout(this).apply {
            setOnRefreshListener { refreshWeather() }
            addView(weatherRv)
        }
        weatherPanel.addView(weatherSwipe, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(weatherPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Travel panel (v1.30): the trip-document repository,
        // mirroring the Shopping panel's shape — a header row with
        // a Refresh button, then the swipe list. Each trip's header
        // row in the list carries that trip's Upload button, and
        // each document row its Delete; there is no shared action
        // row or search field on this tab. No view inside these
        // rows takes a MATCH_PARENT height — explicit dp, per the
        // standing layout rule.
        travelPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val travelHeadRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(6))
        }
        travelHeadRow.addView(label("Trips and their filed documents", 14f, SUB),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        travelHeadRow.addView(showArchivedCheckBox { checked ->
            travelShowArchived = checked
            renderTravel()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val travelRefreshBtn = darkButton("Refresh").apply { textSize = 12.5f }
        travelRefreshBtn.setOnClickListener { refreshTravel() }
        travelHeadRow.addView(travelRefreshBtn, LinearLayout.LayoutParams(dp(96), dp(38)))
        travelPanel.addView(travelHeadRow)
        travelAdapter = TravelAdapter()
        travelRv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.travelAdapter
            setPadding(dp(14), dp(4), dp(14), dp(10))
            clipToPadding = false
        }
        travelSwipe = SwipeRefreshLayout(this).apply {
            setOnRefreshListener { refreshTravel() }
            addView(travelRv)
        }
        travelPanel.addView(travelSwipe, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(travelPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Files panel (v1.33): the LJM3 Files repository, mirroring
        // the Shopping/Travel panels whole — its own header,
        // search, and action rows over a pull-to-refresh list, with
        // the shared actions row and search field hidden on this
        // tab (updateTabs). No view inside these rows takes a
        // MATCH_PARENT height — explicit dp heights, per the
        // standing layout rule for weighted/pinned rows.
        filesPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val filesHeadRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(6))
        }
        filesPathLabel = label("Files", 14f, SUB)
        filesHeadRow.addView(filesPathLabel,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Show Archived (v1.35): re-lists with archived=1 so
        // archived entries are included (badged and muted);
        // without it the server excludes them. It belongs to the
        // browse/search listing — renderFiles disables it in the
        // playlist views, where archived items are always
        // labeled and skipped.
        filesShowArchivedBox = showArchivedCheckBox { checked ->
            filesShowArchived = checked
            if (filesMode == "browse") refreshFiles() else renderFiles()
        }
        filesHeadRow.addView(filesShowArchivedBox,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val filesRefreshBtn = darkButton("Refresh").apply { textSize = 12.5f }
        filesRefreshBtn.setOnClickListener { refreshFiles() }
        filesHeadRow.addView(filesRefreshBtn, LinearLayout.LayoutParams(dp(96), dp(38)))
        filesPanel.addView(filesHeadRow)
        val filesSearchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        filesSearchField = field("Search all files…")
        filesSearchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) { }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { }
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim() ?: ""
                if (q == filesQuery) return
                filesQuery = q
                // Debounced: search runs against the server (name /
                // path across the whole repository), so wait for a
                // pause in typing before asking.
                val seq = ++filesSearchSeq
                ui.postDelayed({
                    if (seq == filesSearchSeq && currentType == "files" && filesMode == "browse") refreshFiles()
                }, 600)
            }
        })
        filesSearchRow.addView(filesSearchField,
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        filesSortBtn = darkButton("Sort: Name").apply { textSize = 12.5f }
        filesSortBtn.setOnClickListener {
            filesSort = when (filesSort) {
                "name" -> "date"
                "date" -> "size"
                else -> "name"
            }
            filesSortBtn.text = "Sort: " + filesSort.replaceFirstChar { it.uppercase() }
            refreshFiles()
        }
        filesSearchRow.addView(filesSortBtn, LinearLayout.LayoutParams(dp(104), dp(44)))
        filesPanel.addView(filesSearchRow)
        val filesActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        filesUploadBtn = goldButton("Upload")
        filesUploadBtn.setOnClickListener { launchFilesUploadPicker() }
        filesNewFolderBtn = darkButton("New Folder")
        filesNewFolderBtn.setOnClickListener { showNewFilesFolderDialog() }
        filesPlayFolderBtn = darkButton("Play Folder")
        filesPlayFolderBtn.setOnClickListener { playCurrentFilesFolder() }
        filesPlaylistsBtn = darkButton("Playlists")
        filesPlaylistsBtn.setOnClickListener { toggleFilesPlaylists() }
        for (b in listOf(filesUploadBtn, filesNewFolderBtn, filesPlayFolderBtn, filesPlaylistsBtn)) {
            styleActionBtnCompact(b)
            filesActionsRow.addView(b, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        filesPanel.addView(filesActionsRow)
        filesAdapter = FilesAdapter()
        filesRv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            this.adapter = this@MainActivity.filesAdapter
            setPadding(dp(14), dp(4), dp(14), dp(10))
            clipToPadding = false
        }
        filesSwipe = SwipeRefreshLayout(this).apply {
            setOnRefreshListener { refreshFiles() }
            addView(filesRv)
        }
        filesPanel.addView(filesSwipe, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(filesPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(6), dp(14), dp(12))
        }
        statusLine = label("Status: ", 12.5f, SUB)
        footer.addView(statusLine)
        col.addView(footer)

        root.addView(col)
        updateTabs()
        updateSaveOrder()
        if (lists["photos"] == null) refresh("photos", keepOrder = false)
        if (lists["videos"] == null) refresh("videos", keepOrder = false)
        if (lists["audio"] == null) refresh("audio", keepOrder = false)
    }

    private fun switchTab(type: String) {
        if (currentType == type) return
        currentType = type
        selectedKey = null
        selectedLinkId = null
        // The search field shows this tab's own remembered text; the
        // watcher stores it back under the new tab and re-filters.
        searchField.setText(searchQueries[type] ?: "")
        updateTabs()
        adapter.notifyDataSetChanged()
        updateSaveOrder()
        if (type == "links") {
            if (linksLoaded) renderLinks() else refreshLinks()
        }
        if (type == "shopping") {
            if (shopLoaded) renderShopping() else refreshShopping()
        }
        if (type == "commute") {
            if (commuteLoaded) renderCommute() else refreshCommute()
        }
        if (type == "weather") {
            if (weatherLoaded) renderWeather() else refreshWeather()
        }
        if (type == "travel") {
            if (travelLoaded) renderTravel() else refreshTravel()
        }
        if (type == "files") {
            if (filesLoaded) renderFiles() else refreshFiles()
        }
    }

    /**
     * The media rows currently on display for the current tab, as
     * (full-list index, item) pairs with the tab's search applied
     * (title contains, case-insensitive). With no search text this is
     * the whole list in order. Filtering never mutates the list.
     */
    private fun visibleMediaItems(): List<Pair<Int, MediaItem>> {
        val items = lists[currentType] ?: return emptyList()
        val q = (searchQueries[currentType] ?: "").trim().lowercase()
        val indexed = items.mapIndexed { i, it -> i to it }
        if (q.isEmpty()) return indexed
        return indexed.filter { it.second.title.lowercase().contains(q) }
    }

    private fun updateTabs() {
        val on = GOLD; val off = CARD
        tabPhotos.background = roundedBg(if (currentType == "photos") on else off)
        tabPhotos.setTextColor(if (currentType == "photos") Color.rgb(11, 15, 22) else TEXT)
        tabVideos.background = roundedBg(if (currentType == "videos") on else off)
        tabVideos.setTextColor(if (currentType == "videos") Color.rgb(11, 15, 22) else TEXT)
        tabAudio.background = roundedBg(if (currentType == "audio") on else off)
        tabAudio.setTextColor(if (currentType == "audio") Color.rgb(11, 15, 22) else TEXT)
        tabLinks.background = roundedBg(if (currentType == "links") on else off)
        tabLinks.setTextColor(if (currentType == "links") Color.rgb(11, 15, 22) else TEXT)
        tabShopping.background = roundedBg(if (currentType == "shopping") on else off)
        tabShopping.setTextColor(if (currentType == "shopping") Color.rgb(11, 15, 22) else TEXT)
        tabCommute.background = roundedBg(if (currentType == "commute") on else off)
        tabCommute.setTextColor(if (currentType == "commute") Color.rgb(11, 15, 22) else TEXT)
        tabWeather.background = roundedBg(if (currentType == "weather") on else off)
        tabWeather.setTextColor(if (currentType == "weather") Color.rgb(11, 15, 22) else TEXT)
        tabTravel.background = roundedBg(if (currentType == "travel") on else off)
        tabTravel.setTextColor(if (currentType == "travel") Color.rgb(11, 15, 22) else TEXT)
        tabFiles.background = roundedBg(if (currentType == "files") on else off)
        tabFiles.setTextColor(if (currentType == "files") Color.rgb(11, 15, 22) else TEXT)
        val isLinks = currentType == "links"
        val isShopping = currentType == "shopping"
        val isCommute = currentType == "commute"
        val isWeather = currentType == "weather"
        val isTravel = currentType == "travel"
        val isFiles = currentType == "files"
        // v1.25: the Shopping tab has no use for the shared action
        // row or search field — both hide, and its own panel shows.
        // v1.30: the Travel tab is the same. v1.34: Commute too.
        actionsRow.visibility = if (isShopping || isCommute || isWeather || isTravel || isFiles) View.GONE else View.VISIBLE
        searchRowLayout.visibility = if (isShopping || isCommute || isWeather || isTravel || isFiles) View.GONE else View.VISIBLE
        shopPanel.visibility = if (isShopping) View.VISIBLE else View.GONE
        commutePanel.visibility = if (isCommute) View.VISIBLE else View.GONE
        weatherPanel.visibility = if (isWeather) View.VISIBLE else View.GONE
        travelPanel.visibility = if (isTravel) View.VISIBLE else View.GONE
        filesPanel.visibility = if (isFiles) View.VISIBLE else View.GONE
        addPhotoBtn.visibility = if (currentType == "photos") View.VISIBLE else View.GONE
        addVideoBtn.visibility = if (currentType == "videos") View.VISIBLE else View.GONE
        addAudioBtn.visibility = if (currentType == "audio") View.VISIBLE else View.GONE
        addLinkBtn.visibility = if (isLinks) View.VISIBLE else View.GONE
        // v1.17: the Move button now shows on EVERY tab — on media
        // tabs it moves the checkbox-selected block, on Links it moves
        // the checkbox set (or the single selection, as before).
        moveLinkBtn.visibility = View.VISIBLE
        swipe.visibility = if (isLinks || isShopping || isCommute || isWeather || isTravel || isFiles) View.GONE else View.VISIBLE
        linksRv.visibility = if (isLinks) View.VISIBLE else View.GONE
        renameBtn.text = if (isLinks) "Edit Link" else if (currentType == "photos") "Edit Photo" else "Rename ${kindName(currentType)}"
        styleActionBtns()
        searchField.hint = if (isLinks) "Search links by name, address, or category…"
            else "Search ${currentType} by name…"
        updateRename()
        showStatusForCurrentTab()
    }

    private fun updateRename() {
        // Rename acts on the single selected row and stays disabled
        // until there is one — the Update page's rule. The Move
        // button's state is its own rule now (v1.17): see
        // updateMoveButton.
        val has = if (currentType == "links") selectedLinkId != null else selectedKey != null
        renameBtn.isEnabled = has
        renameBtn.alpha = if (has) 1f else 0.45f
        updateMoveButton()
    }

    /**
     * The Move button's label and enabled state (v1.17), refreshed
     * whenever a checkbox set changes, a selection changes, or the
     * tab switches (updateRename and updateTabs both funnel here).
     * Media tabs: "Move Selected (N)", enabled only while N >= 1 for
     * the CURRENT tab's set (each tab keeps its own set). Links tab:
     * while any link checkbox is ticked, "Move Selected (N)" acting
     * on the set; with none ticked, "Move Link" with the exact old
     * single-selection enable rule.
     */
    private fun updateMoveButton() {
        if (!::moveLinkBtn.isInitialized) return
        if (currentType == "links") {
            val n = linkMoveSelection.size
            if (n >= 1) {
                moveLinkBtn.text = "Move Selected ($n)"
                moveLinkBtn.isEnabled = true
                moveLinkBtn.alpha = 1f
            } else {
                moveLinkBtn.text = "Move Link"
                val has = selectedLinkId != null
                moveLinkBtn.isEnabled = has
                moveLinkBtn.alpha = if (has) 1f else 0.45f
            }
        } else {
            val n = moveSelection[currentType]?.size ?: 0
            moveLinkBtn.text = "Move Selected ($n)"
            moveLinkBtn.isEnabled = n >= 1
            moveLinkBtn.alpha = if (n >= 1) 1f else 0.45f
        }
    }

    private fun updateSaveOrder() {
        val d = if (currentType == "links") linksDirtyGroups.isNotEmpty() else dirty[currentType] == true
        saveOrderBtn.isEnabled = d
        saveOrderBtn.alpha = if (d) 1f else 0.45f
    }

    private fun selectedLink(): Api.LinkItem? = linksItems.firstOrNull { it.id == selectedLinkId }

    // ------------------------------------------------------------ unsaved-order hold (v1.24)
    // Luddy, Saturday, November 28, 2026: "If an item is moved, but
    // not saved, the order should survive a refresh and only be
    // cleared by a save or close out and reopen of the site/app."
    // Every local reorder (media drag, media multi-select move,
    // links drag, links ▲/▼) writes the pending order to the
    // "pending_order" preferences, stamped with this process's
    // token. A refresh — pull-to-refresh, the Refresh button, a
    // reload after another operation, an activity recreation —
    // re-applies the pending order over the freshly fetched server
    // list and keeps the tab dirty, so Save Order still commits it.
    // Save Order clears the hold as it commits. A cold start (a new
    // process) reads a stale token and discards the hold, so the
    // reopened app shows the last SAVED order. Items added elsewhere
    // since the move ride at the end in server order; items removed
    // elsewhere drop out of the held order.

    private fun pendingPrefs() = getSharedPreferences("pending_order", MODE_PRIVATE)

    /** True when the stored hold belongs to THIS process; a stale
     *  hold (written before the app was closed) is wiped and reads
     *  as absent. */
    private fun pendingSessionValid(): Boolean {
        val p = pendingPrefs()
        val stored = p.getString("token", null) ?: return false
        if (stored != PROCESS_TOKEN) {
            p.edit().clear().apply()
            return false
        }
        return true
    }

    private fun persistPendingMedia(type: String) {
        val keys = lists[type]?.map { it.key } ?: return
        try {
            pendingPrefs().edit()
                .putString("token", PROCESS_TOKEN)
                .putString("media_$type", org.json.JSONArray(keys).toString())
                .apply()
        } catch (e: Exception) { /* the in-memory order still holds for this session */ }
    }

    private fun clearPendingMedia(type: String) {
        pendingPrefs().edit().remove("media_$type").apply()
    }

    /** The held key order for a media tab, or null when there is no
     *  live hold for it in this process. */
    private fun pendingMediaKeys(type: String): List<String>? {
        if (!pendingSessionValid()) return null
        val raw = pendingPrefs().getString("media_$type", null) ?: return null
        return try {
            val a = org.json.JSONArray(raw)
            List(a.length()) { a.getString(it) }
        } catch (e: Exception) { null }
    }

    /** Rewrites the links hold from the groups currently dirty: each
     *  dirty group's ids in their current local order. */
    private fun persistPendingLinks() {
        try {
            val e = pendingPrefs().edit().putString("token", PROCESS_TOKEN)
            if (linksDirtyGroups.isEmpty()) {
                e.remove("links")
            } else {
                val obj = org.json.JSONObject()
                for ((cat, sub) in linksDirtyGroups) {
                    val ids = linksItems.filter { it.cat == cat && it.sub == sub }.map { it.id }
                    obj.put(cat + "\u0001" + sub, org.json.JSONArray(ids))
                }
                e.putString("links", obj.toString())
            }
            e.apply()
        } catch (e: Exception) { /* the in-memory order still holds for this session */ }
    }

    /** The held per-group id orders for links, or null when there is
     *  no live hold in this process. */
    private fun pendingLinkOrders(): Map<Pair<String, String>, List<String>>? {
        if (!pendingSessionValid()) return null
        val raw = pendingPrefs().getString("links", null) ?: return null
        return try {
            val obj = org.json.JSONObject(raw)
            val out = LinkedHashMap<Pair<String, String>, List<String>>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val parts = k.split("\u0001", limit = 2)
                if (parts.size != 2) continue
                val a = obj.getJSONArray(k)
                out[parts[0] to parts[1]] = List(a.length()) { a.getString(it) }
            }
            out
        } catch (e: Exception) { null }
    }

    private fun refresh(type: String, keepOrder: Boolean) {
        if (type == currentType) swipe.isRefreshing = true
        setStatus("Loading $type…", type)
        thread {
            try {
                val items = Api.list(this, type)
                post {
                    // Unsaved-order hold (v1.24): a live pending order
                    // for this tab is re-applied over the freshly
                    // fetched list — held items in held order (fresh
                    // objects), items added elsewhere appended in
                    // server order — and the tab stays dirty, ahead of
                    // the keepOrder / replace logic below.
                    val pendingKeys = pendingMediaKeys(type)
                    if (pendingKeys != null) {
                        val byKey = items.associateBy { it.key }
                        val held = pendingKeys.mapNotNull { byKey[it] }
                        val heldSet = held.map { it.key }.toSet()
                        val rest = items.filter { it.key !in heldSet }
                        lists[type] = (held + rest).toMutableList()
                        dirty[type] = true
                        moveSelection[type]?.retainAll(items.map { it.key }.toSet())
                        if (type == currentType) updateMoveButton()
                    } else if (!(keepOrder && dirty[type] == true)) {
                        lists[type] = items.toMutableList()
                        dirty[type] = false
                        // A reload replaces the list wholesale (v1.17):
                        // drop move-checkbox keys that no longer exist
                        // so a stale key can never inflate the count.
                        moveSelection[type]?.retainAll(items.map { it.key }.toSet())
                        if (type == currentType) updateMoveButton()
                    }
                    // The finished status is recorded for the tab whether
                    // or not it is on screen (Luddy, 2026-11-14): both tabs
                    // load at startup, and a tab whose load finished in the
                    // background used to sit on "Loading..." forever when
                    // switched to. setStatus already paints only the
                    // visible tab; storing must be unconditional.
                    setStatus("${lists[type]?.size ?: 0} $type, in the order they appear on the page. Drag the ≡ handle to reorder, then Save Order.", type)
                    if (type == currentType) {
                        adapter.notifyDataSetChanged()
                        updateSaveOrder()
                        swipe.isRefreshing = false
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "refresh $type", e)
                post {
                    setStatus("Could not load $type: ${e.message}", type)
                    if (type == currentType) {
                        swipe.isRefreshing = false
                    }
                }
            }
        }
    }

    /**
     * Step-wise reorder (v1.1). The v1.0 bulk /media-admin/reorder copied
     * every changed item TWICE inside one request; on multi-GB videos the
     * request died partway and stranded an item in a temp key (2026-11-12,
     * videos/007 — recovered server-side). Now Save Order plans the whole
     * permutation up front and executes it as single-item renames:
     * direct moves whose target key is free, plus exactly one parked item
     * per permutation cycle, parked at inbox/mm-reorder-<yyyyMMddHHmmss>/
     * <n><ext> (the rename endpoint permits that reserved prefix, and a
     * video's poster follows it server-side). On any step failure the
     * parked item is restored best-effort — original key first, its final
     * key if that is taken — and the list reloads from the server: a
     * partly applied order is acceptable, a lost item is not.
     */
    private data class ReorderStep(val itemIdx: Int, val from: String, val to: String, val park: Boolean)

    private fun finalKeyFor(type: String, position: Int, currentKey: String): String {
        val base = currentKey.substringAfterLast('/')
        val dot = base.lastIndexOf('.')
        val ext = base.substring(dot)
        val stem = base.substring(0, dot).replace(Regex("^\\d+\\s*-\\s*"), "")
        return type + "/" + String.format(java.util.Locale.US, "%03d", position + 1) + " - " + stem + ext
    }

    private fun saveOrder() {
        if (reorderRunning) return
        val type = currentType
        val localItems = lists[type]?.toList() ?: return
        if (localItems.isEmpty()) return
        // Stale-list hardening (v1.17, parity with the Update page's
        // reconcileOrderItems): the library may have changed since
        // this tab's list loaded, so re-fetch it on a background
        // thread BEFORE planning any rename. The reconciled list —
        // local order kept for items that still exist (using the
        // FRESH item objects), removed items dropped, added items
        // appended at the end in server order — replaces lists[type]
        // and becomes the plan's input. If the fetch fails, the local
        // list is planned unchanged, exactly as before. Setting
        // reorderRunning here also blocks drags during the fetch, so
        // the local order cannot shift under the reconcile.
        reorderRunning = true
        if (::swipe.isInitialized) swipe.isEnabled = false
        thread {
            val fresh = try { Api.list(this, type) } catch (e: Exception) { null }
            post {
                var note = ""
                var items = localItems
                if (fresh != null) {
                    val freshByKey = fresh.associateBy { it.key }
                    val localKeys = localItems.map { it.key }.toSet()
                    val kept = localItems.mapNotNull { freshByKey[it.key] }
                    val addedItems = fresh.filter { it.key !in localKeys }
                    val added = addedItems.size
                    val dropped = localItems.size - kept.size
                    val reconciled = kept + addedItems
                    lists[type] = reconciled.toMutableList()
                    moveSelection[type]?.retainAll(reconciled.map { it.key }.toSet())
                    if (type == currentType) {
                        adapter.notifyDataSetChanged()
                        updateMoveButton()
                    }
                    if (added > 0 || dropped > 0) {
                        val clauses = ArrayList<String>()
                        if (added > 0) clauses.add("$added item${if (added == 1) "" else "s"} added at the end")
                        if (dropped > 0) clauses.add("$dropped item${if (dropped == 1) "" else "s"} removed")
                        note = " The library had changed since this list loaded \u2014 " +
                            clauses.joinToString(" / ") +
                            " \u2014 so the order was matched to the current library first."
                    }
                    items = reconciled
                }
                if (items.isEmpty()) {
                    // Everything local was removed server-side and
                    // nothing replaced it: nothing left to save.
                    reorderRunning = false
                    swipe.isEnabled = true
                    dirty[type] = false
                    clearPendingMedia(type)
                    updateSaveOrder()
                    setStatus("That is already the saved order." + note, type)
                    return@post
                }
                executeSaveOrder(type, items, note)
            }
        }
    }

    /**
     * The original saveOrder body (planning + step-wise execution),
     * unchanged except for its inputs: [items] is the (possibly
     * reconciled) list to plan from, and [reconcileNote] is appended
     * to the success status when the reconcile changed anything.
     * Called with reorderRunning already set by saveOrder; every exit
     * path here clears it, as the old synchronous entry did by
     * setting it only once planning succeeded.
     */
    private fun executeSaveOrder(type: String, items: List<MediaItem>, reconcileNote: String) {
        val targets = items.mapIndexed { i, it -> finalKeyFor(type, i, it.key) }

        // Pure simulation: build the full ordered step list first.
        val cur = items.map { it.key }.toMutableList()
        val occupied = items.map { it.key }.toMutableSet()
        val pending = (0 until items.size).filter { cur[it] != targets[it] }.toMutableSet()
        if (pending.isEmpty()) {
            reorderRunning = false
            if (::swipe.isInitialized) swipe.isEnabled = true
            dirty[type] = false
            clearPendingMedia(type)
            updateSaveOrder()
            setStatus("That is already the saved order." + reconcileNote, type)
            return
        }
        val stamp = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US).format(java.util.Date())
        val plan = ArrayList<ReorderStep>()
        var parkN = 0
        while (pending.isNotEmpty()) {
            val ready = pending.firstOrNull { targets[it] !in occupied }
            if (ready != null) {
                plan.add(ReorderStep(ready, cur[ready], targets[ready], false))
                occupied.remove(cur[ready]); occupied.add(targets[ready])
                cur[ready] = targets[ready]; pending.remove(ready)
            } else {
                val idx = pending.first()
                val ext = cur[idx].substring(cur[idx].lastIndexOf('.'))
                val tmp = "inbox/mm-reorder-$stamp/${parkN++}$ext"
                plan.add(ReorderStep(idx, cur[idx], tmp, true))
                occupied.remove(cur[idx]); occupied.add(tmp)
                cur[idx] = tmp
            }
        }

        reorderRunning = true
        saveOrderBtn.isEnabled = false
        swipe.isEnabled = false
        val progressText = label("Moving item 1 of ${plan.size} — do not close the app.", 14f, TEXT).apply {
            setPadding(dp(24), dp(20), dp(24), dp(8))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Saving the new order")
            .setView(progressText)
            .setCancelable(false)
            .create()
        dialog.show()
        setStatus("Saving the new order…", type)
        thread {
            var parkedIdx = -1
            var parkedTemp = ""
            var parkedOriginal = ""
            var failure: Exception? = null
            var failedItem = ""
            try {
                for ((n, step) in plan.withIndex()) {
                    post { progressText.text = "Moving item ${n + 1} of ${plan.size} — do not close the app." }
                    try {
                        Api.rename(this, step.from, step.to)
                    } catch (e: Exception) {
                        failedItem = items[step.itemIdx].title
                        throw e
                    }
                    if (step.park) {
                        parkedIdx = step.itemIdx; parkedTemp = step.to; parkedOriginal = step.from
                    } else if (step.itemIdx == parkedIdx) {
                        parkedIdx = -1; parkedTemp = ""; parkedOriginal = ""
                    }
                }
            } catch (e: Exception) {
                failure = e
                if (parkedIdx >= 0) {
                    try { Api.rename(this, parkedTemp, parkedOriginal) }
                    catch (e2: Exception) {
                        try { Api.rename(this, parkedTemp, targets[parkedIdx]) } catch (ignored: Exception) { }
                    }
                }
            }
            val err = failure
            post {
                dialog.dismiss()
                reorderRunning = false
                swipe.isEnabled = true
                if (err == null) {
                    dirty[type] = false
                    setStatus("Order saved — the page now shows this order." + reconcileNote, type)
                    toast("Order saved.")
                } else {
                    Diag.record(this, "saveOrder stepwise", err)
                    setStatus("Saving the order stopped at “$failedItem”: ${err.message} The list has been reloaded from the server — no item was lost, but the order may be partly applied.", type)
                    toast("Saving the order stopped — the list was reloaded.")
                }
                // The hold ends here either way (v1.24): a success
                // committed the order, and a failure reloads from the
                // server, whose order may be partly applied — the
                // held local order no longer describes either.
                clearPendingMedia(type)
                refresh(type, keepOrder = false)
            }
        }
    }

    private fun confirmDelete(item: MediaItem) {
        AlertDialog.Builder(this)
            .setTitle("Delete this ${kindLower(currentType)}?")
            .setMessage("“${item.title}” will be removed from the bucket and from the page. This cannot be undone from the app.")
            .setPositiveButton("Delete") { _, _ ->
                setStatus("Deleting…")
                thread {
                    try {
                        Api.delete(this, item.key)
                        post { refresh(currentType, keepOrder = dirty[currentType] == true) }
                    } catch (e: Exception) {
                        Diag.record(this, "delete", e)
                        post { setStatus("Delete failed: ${e.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------ edit photo (v1.19)
    // Edit Photo replaces Rename Photo on the Photos tab (Luddy,
    // Monday, November 16, 2026): one dialog holding Rename,
    // Orientation (rotate / flip), and Crop. The editor starts from
    // the EXIF-applied image, so a stored-sideways photo opens
    // upright. Saving with changed pixels first parks the untouched
    // original at inbox/originals/<filename>, then writes the
    // re-encoded image (full resolution, JPEG quality 90, PNG kept
    // PNG, no EXIF orientation tag) back under the SAME key, so the
    // photo keeps its number, title, year, and place in the order;
    // a title change then rides the ordinary rename route, exactly
    // like the old Rename Photo. A title-only save never touches the
    // pixels and makes no backup.

    /** The crop surface: the photo fitted whole, a gold crop box over
     *  it that can be dragged to move, dragged by a corner to resize,
     *  or drawn fresh by dragging outside the box. Crop coordinates
     *  are image fractions (0..1); an optional pixel aspect (w/h)
     *  constrains resizes and fresh draws. */
    inner class PhotoCropView : View(this@MainActivity) {
        var bmp: Bitmap? = null
        var cropL = 0f; var cropT = 0f; var cropR = 1f; var cropB = 1f
        var aspect: Float? = null
        private var mode = 0 // 0 idle, 1 move, 2 resize corner, 3 draw new
        private var corner = -1 // 0 TL, 1 TR, 2 BR, 3 BL (the corner being dragged)
        private var grabDX = 0f; private var grabDY = 0f
        private var anchorX = 0f; private var anchorY = 0f
        private val dimPaint = Paint().apply { color = Color.argb(150, 3, 6, 10) }
        private val linePaint = Paint().apply { color = GOLD; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat() }
        private val handlePaint = Paint().apply { color = GOLD; style = Paint.Style.FILL }

        fun cropIsFull(): Boolean = cropL <= 0.001f && cropT <= 0.001f && cropR >= 0.999f && cropB >= 0.999f

        fun resetCrop() { cropL = 0f; cropT = 0f; cropR = 1f; cropB = 1f; invalidate() }

        /** Largest centered crop with the given pixel aspect (null = free). */
        fun applyAspect(a: Float?) {
            aspect = a
            val b = bmp ?: return
            if (a == null) { invalidate(); return }
            var fw = 1f
            var fh = fw * b.width / (a * b.height)
            if (fh > 1f) { fh = 1f; fw = fh * a * b.height / b.width }
            val cx = (cropL + cropR) / 2f
            val cy = (cropT + cropB) / 2f
            cropL = (cx - fw / 2f).coerceIn(0f, 1f - fw); cropR = cropL + fw
            cropT = (cy - fh / 2f).coerceIn(0f, 1f - fh); cropB = cropT + fh
            invalidate()
        }

        private fun imgRect(): RectF {
            val b = bmp ?: return RectF(0f, 0f, width.toFloat(), height.toFloat())
            val s = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
            val w = b.width * s
            val h = b.height * s
            return RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val b = bmp
            var h = if (b != null && b.width > 0) w * b.height / b.width else w
            h = h.coerceIn(dp(140), dp(520))
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val b = bmp ?: return
            val r = imgRect()
            canvas.drawBitmap(b, null, r, null)
            val cl = r.left + cropL * r.width()
            val ct = r.top + cropT * r.height()
            val cr = r.left + cropR * r.width()
            val cb = r.top + cropB * r.height()
            canvas.drawRect(r.left, r.top, r.right, ct, dimPaint)
            canvas.drawRect(r.left, cb, r.right, r.bottom, dimPaint)
            canvas.drawRect(r.left, ct, cl, cb, dimPaint)
            canvas.drawRect(cr, ct, r.right, cb, dimPaint)
            canvas.drawRect(cl, ct, cr, cb, linePaint)
            val hs = dp(9).toFloat()
            for ((hx, hy) in listOf(cl to ct, cr to ct, cr to cb, cl to cb))
                canvas.drawRect(hx - hs / 2, hy - hs / 2, hx + hs / 2, hy + hs / 2, handlePaint)
        }

        private fun toFrac(ev: MotionEvent): Pair<Float, Float> {
            val r = imgRect()
            val fx = ((ev.x - r.left) / r.width()).coerceIn(0f, 1f)
            val fy = ((ev.y - r.top) / r.height()).coerceIn(0f, 1f)
            return fx to fy
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val b = bmp ?: return false
            val r = imgRect()
            val tolX = dp(30) / r.width(); val tolY = dp(30) / r.height()
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val (fx, fy) = toFrac(ev)
                    val corners = listOf(cropL to cropT, cropR to cropT, cropR to cropB, cropL to cropB)
                    corner = corners.indexOfFirst { (cx, cy) -> kotlin.math.abs(fx - cx) <= tolX && kotlin.math.abs(fy - cy) <= tolY }
                    when {
                        corner >= 0 -> mode = 2
                        fx in cropL..cropR && fy in cropT..cropB -> { mode = 1; grabDX = fx - cropL; grabDY = fy - cropT }
                        else -> { mode = 3; anchorX = fx; anchorY = fy; cropL = fx; cropT = fy; cropR = fx; cropB = fy }
                    }
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (mode == 0) return false
                    val (fx, fy) = toFrac(ev)
                    when (mode) {
                        1 -> {
                            val w = cropR - cropL
                            val h = cropB - cropT
                            cropL = (fx - grabDX).coerceIn(0f, 1f - w); cropR = cropL + w
                            cropT = (fy - grabDY).coerceIn(0f, 1f - h); cropB = cropT + h
                        }
                        2, 3 -> {
                            val ax = if (mode == 3) anchorX else when (corner) { 0, 3 -> cropR; else -> cropL }
                            val ay = if (mode == 3) anchorY else when (corner) { 0, 1 -> cropB; else -> cropT }
                            var nl = minOf(ax, fx)
                            var nr = maxOf(ax, fx)
                            var nt = minOf(ay, fy)
                            var nb = maxOf(ay, fy)
                            val a = aspect
                            if (a != null) {
                                var fh = (nr - nl) * b.width / (a * b.height)
                                if (ay == nt) { nb = nt + fh; if (nb > 1f) { nb = 1f; fh = nb - nt; nr = nl + fh * a * b.height / b.width } }
                                else { nt = nb - fh; if (nt < 0f) { nt = 0f; fh = nb - nt; nr = nl + fh * a * b.height / b.width } }
                            }
                            if (nr - nl >= 0.04f && nb - nt >= 0.04f) { cropL = nl; cropR = nr; cropT = nt; cropB = nb }
                        }
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { mode = 0; corner = -1; return true }
            }
            return super.onTouchEvent(ev)
        }
    }

    private fun showEditPhoto() {
        val type = "photos"
        val item = lists[type]?.firstOrNull { it.key == selectedKey } ?: return
        val file = item.key.substringAfter('/')
        val withYear = Regex("^(\\d+) - (.*) - (\\d{4})(\\.[^.]+)$").matchEntire(file)
        val noYear = Regex("^(\\d+) - (.*?)(\\.[^.]+)$").matchEntire(file)
        val num: String; val oldTitle: String; val year: String?; val ext: String
        if (withYear != null) {
            num = withYear.groupValues[1]; oldTitle = withYear.groupValues[2]
            year = withYear.groupValues[3]; ext = withYear.groupValues[4]
        } else if (noYear != null) {
            num = noYear.groupValues[1]; oldTitle = noYear.groupValues[2]
            year = null; ext = noYear.groupValues[3]
        } else {
            toast("This item's name can't be edited here.")
            return
        }
        setStatus("Loading the photo…", type)
        thread {
            try {
                val bytes = Api.fetchFileBytes(this, item.key)
                val fmt = imageFormatOf(bytes)
                val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (raw == null) {
                    post { setStatus("Edit failed: the photo could not be read.", type) }
                    return@thread
                }
                val orientation = exifOrientationOf(bytes)
                val hadExifRotation = orientation != 0 && orientation != 1 &&
                    orientation != ExifInterface.ORIENTATION_UNDEFINED
                val oriented = applyExifOrientation(raw, orientation)
                post {
                    setStatus("", type)
                    buildEditPhotoDialog(item, bytes, oriented, fmt, hadExifRotation, num, oldTitle, year, ext)
                }
            } catch (e: Exception) {
                Diag.record(this, "editPhoto load", e)
                post { setStatus("Edit failed: ${e.message}", type) }
            }
        }
    }

    private fun buildEditPhotoDialog(item: MediaItem, origBytes: ByteArray, startBmp: Bitmap,
                                     fmt: String, hadExifRotation: Boolean,
                                     num: String, oldTitle: String, year: String?, ext: String) {
        val type = "photos"
        val isGif = fmt == "gif"
        var workBmp = startBmp
        var pixelsDirty = hadExifRotation && !isGif

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
        }
        col.addView(label("Rename Photo", 13f, SUB))
        val titleInput = field("Title").apply { setText(oldTitle); setSelection(text.length) }
        col.addView(titleInput)

        var cropView: PhotoCropView? = null
        if (isGif) {
            col.addView(label("GIF photos can't be edited here — rename still works.", 13f, SUB))
        } else {
            val cv = PhotoCropView()
            cv.bmp = workBmp
            cropView = cv
            col.addView(label("Orientation", 13f, SUB))
            val orow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun obtn(text: String, onClick: () -> Unit): Button {
                val b = darkButton(text)
                b.setOnClickListener { onClick() }
                orow.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
                return b
            }
            obtn("⟲ Left") { workBmp = rotateBitmap(workBmp, -90f); pixelsDirty = true; cv.bmp = workBmp; cv.resetCrop(); cv.requestLayout(); cv.invalidate() }
            obtn("⟳ Right") { workBmp = rotateBitmap(workBmp, 90f); pixelsDirty = true; cv.bmp = workBmp; cv.resetCrop(); cv.requestLayout(); cv.invalidate() }
            obtn("Flip ↔") { workBmp = flipBitmap(workBmp, true); pixelsDirty = true; cv.bmp = workBmp; cv.invalidate() }
            obtn("Flip ↕") { workBmp = flipBitmap(workBmp, false); pixelsDirty = true; cv.bmp = workBmp; cv.invalidate() }
            col.addView(orow)
            col.addView(label("Crop Photo — drag the box to move it, a corner to resize, or drag outside it to draw a new one.", 13f, SUB))
            val arow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val aspectBtns = ArrayList<Button>()
            fun abtn(text: String, a: Float?) {
                val b = darkButton(text)
                b.setOnClickListener {
                    // "Original" follows the current bitmap (a rotate
                    // swaps its aspect); the rest are fixed values.
                    val useA = if (text == "Original") {
                        val bb = cv.bmp; if (bb != null && bb.height > 0) bb.width.toFloat() / bb.height else null
                    } else a
                    cv.applyAspect(useA)
                    for (x in aspectBtns) x.alpha = if (x === b) 1f else 0.55f
                }
                aspectBtns.add(b)
                arow.addView(b, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) })
            }
            abtn("Free", null)
            abtn("Original", null)
            abtn("Square", 1f)
            abtn("4:3", 4f / 3f)
            abtn("3:2", 3f / 2f)
            abtn("16:9", 16f / 9f)
            for (x in aspectBtns) x.alpha = 0.55f
            aspectBtns[0].alpha = 1f
            col.addView(arow)
            col.addView(cv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            if (hadExifRotation) col.addView(label("This photo was stored sideways; it opens upright here, and saving bakes that in.", 12.5f, SUB))
        }

        val scroll = android.widget.ScrollView(this).apply { addView(col) }
        AlertDialog.Builder(this)
            .setTitle("Edit Photo")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                val newTitle = titleInput.text.toString().trim().replace('/', '-')
                val titleChanged = newTitle.isNotEmpty() && newTitle != oldTitle
                val cv = cropView
                val cropFull = cv == null || cv.cropIsFull()
                val doPixels = !isGif && (pixelsDirty || !cropFull)
                if (!titleChanged && !doPixels) return@setPositiveButton
                val srcBmp = workBmp
                val cl = cv?.cropL ?: 0f; val ct = cv?.cropT ?: 0f
                val cr = cv?.cropR ?: 1f; val cb = cv?.cropB ?: 1f
                setStatus("Saving the photo…", type)
                thread {
                    try {
                        if (doPixels) {
                            // Park the untouched original first, then
                            // overwrite the same key with the edit.
                            Api.putBytes(this, "inbox/originals/" + item.key.substringAfter('/'), origBytes)
                            var outBmp = srcBmp
                            if (!cropFull) {
                                val x = (cl * srcBmp.width).toInt().coerceIn(0, srcBmp.width - 1)
                                val y = (ct * srcBmp.height).toInt().coerceIn(0, srcBmp.height - 1)
                                val w = ((cr - cl) * srcBmp.width).toInt().coerceIn(1, srcBmp.width - x)
                                val h = ((cb - ct) * srcBmp.height).toInt().coerceIn(1, srcBmp.height - y)
                                outBmp = Bitmap.createBitmap(srcBmp, x, y, w, h)
                            }
                            val baos = ByteArrayOutputStream()
                            if (fmt == "png") outBmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
                            else outBmp.compress(Bitmap.CompressFormat.JPEG, 90, baos)
                            Api.putBytes(this, item.key, baos.toByteArray())
                            adapter.evict(item.key)
                        }
                        if (titleChanged) {
                            val newFile = if (year != null) "$num - $newTitle - $year$ext" else "$num - $newTitle$ext"
                            Api.rename(this, item.key, "$type/$newFile")
                        }
                        post {
                            selectedKey = null
                            toast("Photo saved.")
                            refresh(type, keepOrder = false)
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "editPhoto save", e)
                        post { setStatus("Save failed: ${e.message}", type) }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRename() {
        val type = currentType
        val item = lists[type]?.firstOrNull { it.key == selectedKey } ?: return
        val kind = kindName(type)
        val file = item.key.substringAfter('/')
        val withYear = Regex("^(\\d+) - (.*) - (\\d{4})(\\.[^.]+)$").matchEntire(file)
        val noYear = Regex("^(\\d+) - (.*?)(\\.[^.]+)$").matchEntire(file)
        val num: String; val oldTitle: String; val year: String?; val ext: String
        if (withYear != null) {
            num = withYear.groupValues[1]; oldTitle = withYear.groupValues[2]
            year = withYear.groupValues[3]; ext = withYear.groupValues[4]
        } else if (noYear != null) {
            num = noYear.groupValues[1]; oldTitle = noYear.groupValues[2]
            year = null; ext = noYear.groupValues[3]
        } else {
            toast("This item's name can't be edited here.")
            return
        }
        val input = field("Title").apply { setText(oldTitle); setSelection(text.length) }
        AlertDialog.Builder(this)
            .setTitle("Rename $kind")
            .setMessage("Only the title changes — the item keeps its number, year, and place in the order.")
            .setView(input)
            .setPositiveButton("Rename") { _, _ ->
                val newTitle = input.text.toString().trim().replace('/', '-')
                if (newTitle.isEmpty() || newTitle == oldTitle) return@setPositiveButton
                val newFile = if (year != null) "$num - $newTitle - $year$ext" else "$num - $newTitle$ext"
                val newKey = "$type/$newFile"
                setStatus("Renaming…", type)
                thread {
                    try {
                        Api.rename(this, item.key, newKey)
                        post {
                            selectedKey = null
                            toast("Renamed to “$newTitle”.")
                            refresh(type, keepOrder = false)
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "rename", e)
                        post { setStatus("Rename failed: ${e.message}", type) }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Multi-select media move (v1.17): pick where the checkbox-selected
     * block goes. The dialog lists the UNSELECTED items of the current
     * tab in full-list order, each with its 1-based full-list position
     * — tapping one inserts the block immediately BEFORE it — plus a
     * final "Move to the end" row. (The list is the adapter's filtered
     * display's opposite: it is built from lists[type] itself, so a
     * search filter on the tab never changes the positions shown or
     * the order operated on.) The splice is LOCAL only: the selected
     * items are removed keeping their relative order and inserted as
     * one block; the tab is marked dirty and nothing reaches the
     * server until Save Order.
     */
    private fun showMoveSelectedMediaDialog() {
        val type = currentType
        val items = lists[type] ?: return
        val selectedKeys = moveSelection[type] ?: return
        if (selectedKeys.isEmpty()) return
        val block = items.filter { it.key in selectedKeys }
        if (block.isEmpty()) {
            selectedKeys.clear()
            updateMoveButton()
            return
        }
        val unselected = items.withIndex().filter { it.value.key !in selectedKeys }
        val labels = ArrayList<String>()
        for ((fullIdx, item) in unselected) labels.add("${fullIdx + 1}. ${item.title}")
        labels.add("Move to the end")
        AlertDialog.Builder(this)
            .setTitle("Move ${block.size} selected files")
            .setItems(labels.toTypedArray()) { _, which ->
                val rest = items.filter { it.key !in selectedKeys }
                val insertAt = if (which >= unselected.size) {
                    rest.size
                } else {
                    val targetKey = unselected[which].value.key
                    rest.indexOfFirst { it.key == targetKey }
                }
                if (insertAt >= 0) {
                    val newList = rest.toMutableList()
                    newList.addAll(insertAt, block)
                    val n = block.size
                    selectedKeys.clear()
                    if (newList.map { it.key } == items.map { it.key }) {
                        // Already exactly there (e.g. every item
                        // selected and "Move to the end" tapped): no
                        // order change, so no dirty mark — just clear
                        // the checkboxes.
                        adapter.notifyDataSetChanged()
                        updateMoveButton()
                        setStatus("$n files are already in that position \u2014 no change.", type)
                    } else {
                        lists[type] = newList
                        dirty[type] = true
                        persistPendingMedia(type)
                        adapter.notifyDataSetChanged()
                        updateSaveOrder()
                        updateMoveButton()
                        setStatus("$n files moved \u2014 Save Order to save.", type)
                        toast("$n files moved \u2014 Save Order to save.")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------ list adapter

    inner class MediaAdapter : RecyclerView.Adapter<MediaAdapter.Holder>() {
        var touchHelper: ItemTouchHelper? = null
        private val cache = HashMap<String, Bitmap>()
        private val loading = HashSet<String>()
        private val thumbPool = Executors.newFixedThreadPool(3)

        inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(1)
            val glyph: TextView = v.findViewById(2)
            val title: TextView = v.findViewById(3)
            val sub: TextView = v.findViewById(4)
            val del: Button = v.findViewById(5)
            val handle: TextView = v.findViewById(6)
            val moveCheck: CheckBox = v.findViewById(7)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(CARD)
                setPadding(dp(10), dp(8), dp(6), dp(8))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
            }
            val frame = FrameLayout(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(58)).apply { marginEnd = dp(10) }
                setBackgroundColor(BG)
            }
            val img = ImageView(this@MainActivity).apply { id = 1; scaleType = ImageView.ScaleType.CENTER_CROP }
            frame.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val glyph = TextView(this@MainActivity).apply {
                id = 2; text = "▶"; textSize = 18f; setTextColor(GOLD); gravity = Gravity.CENTER
            }
            frame.addView(glyph, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            row.addView(frame)
            // Multi-select move checkbox (v1.17), a clickable child of
            // the row like the Dropbox browser's: a tap on it is
            // consumed by the checkbox itself, so it never reaches the
            // row's tap/selection handler, and drag is untouched (drag
            // starts only from the ≡ handle's own touch listener).
            row.addView(CheckBox(this@MainActivity).apply { id = 7 })
            val texts = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            texts.addView(TextView(this@MainActivity).apply { id = 3; textSize = 14.5f; setTextColor(TEXT) })
            texts.addView(TextView(this@MainActivity).apply { id = 4; textSize = 12f; setTextColor(SUB) })
            row.addView(texts)
            val handle = TextView(this@MainActivity).apply {
                id = 6; text = "≡"; textSize = 22f; setTextColor(SUB); gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            row.addView(handle)
            val del = Button(this@MainActivity).apply {
                id = 5; text = "✕"; textSize = 14f; setTextColor(Color.rgb(255, 154, 138)); setBackgroundColor(Color.TRANSPARENT)
            }
            row.addView(del, LinearLayout.LayoutParams(dp(44), dp(48)))
            return Holder(row)
        }

        /** Drops one cached thumbnail (after an Edit Photo save replaced the file). */
        fun evict(key: String) {
            synchronized(cache) { cache.remove(key) }
        }

        fun refreshPositions() {
            // Position numbers are part of the sub-line; simplest correct
            // refresh is a full rebind of visible rows.
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = visibleMediaItems().size

        override fun onBindViewHolder(h: Holder, position: Int) {
            val items = lists[currentType] ?: return
            val vis = visibleMediaItems()
            if (position !in vis.indices) return
            // The position shown is the item's place in the FULL list,
            // so numbering stays truthful while a search is filtering.
            val (fullIdx, item) = vis[position]
            h.glyph.text = if (currentType == "audio") "🎵" else "▶"
            h.title.text = item.title
            h.sub.text = "${fullIdx + 1} of ${items.size} · ${fmtSize(item.size)}"
            h.del.setOnClickListener { confirmDelete(item) }
            // Checkbox state comes from the move-selection set for
            // this tab (keyed by item key, so it is correct on filtered
            // rows too). Clear the listener before setting isChecked so
            // a recycled holder never fires for the previous item; the
            // new listener touches ONLY the set and the Move button —
            // never the row selection, never a rebind.
            val boundType = currentType
            h.moveCheck.setOnCheckedChangeListener(null)
            h.moveCheck.isChecked = moveSelection[boundType]?.contains(item.key) == true
            h.moveCheck.setOnCheckedChangeListener { _, checked ->
                val set = moveSelection.getOrPut(boundType) { mutableSetOf() }
                if (checked) set.add(item.key) else set.remove(item.key)
                updateMoveButton()
            }
            h.itemView.background = if (item.key == selectedKey) selectedBg() else roundedBg(CARD)
            h.itemView.setOnClickListener {
                selectedKey = if (selectedKey == item.key) null else item.key
                notifyDataSetChanged()
                updateRename()
            }
            h.handle.setOnTouchListener { _, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) touchHelper?.startDrag(h)
                false
            }
            val thumbKey = when {
                currentType == "photos" -> item.key
                item.poster -> item.posterKey
                else -> null
            }
            h.thumb.tag = thumbKey ?: ""
            if (thumbKey == null) {
                h.thumb.setImageBitmap(null)
                h.glyph.visibility = View.VISIBLE
                return
            }
            val cached = cache[thumbKey]
            if (cached != null) {
                h.thumb.setImageBitmap(cached)
                h.glyph.visibility = View.GONE
            } else {
                h.thumb.setImageBitmap(null)
                h.glyph.visibility = if (currentType == "videos") View.VISIBLE else View.GONE
                loadThumb(thumbKey)
            }
        }

        private fun loadThumb(key: String) {
            synchronized(loading) { if (!loading.add(key)) return }
            thumbPool.execute {
                try {
                    val bytes = Api.fetchFileBytes(this@MainActivity, key)
                    val bmp = decodeOriented(bytes, 4)
                    if (bmp != null) {
                        synchronized(cache) { cache[key] = bmp }
                        post { notifyDataSetChanged() }
                    }
                } catch (e: Exception) {
                    Diag.record(this@MainActivity, "thumb $key", e)
                } finally {
                    synchronized(loading) { loading.remove(key) }
                }
            }
        }
    }

    // ------------------------------------------------------------ adding media

    private var pendingType = "photos"
    private var queueActive = false
    private var queueCancelled = false
    // Shared year for a multi-file upload queue (v1.16): set when Luddy
    // picks "Use this year for all" in the queue's opening dialog, then
    // every per-file dialog in that queue asks Title only. Null means
    // each file is asked for its own year, as before.
    private var queueSharedYear: String? = null
    private var progressDialog: AlertDialog? = null
    private var progressBar: ProgressBar? = null
    private var progressText: TextView? = null

    // The import menu is one common list on every media tab (Luddy,
    // 2026-11-14): the same ten sources in the same order everywhere;
    // only the first entry's wording follows the tab (Photo / Video / Audio).
    // Sources not yet connected (Google Drive, Microsoft OneDrive) stay
    // on the list and say so when tapped.
    private fun showSourceSheet(type: String) {
        pendingType = type
        val kind = kindName(type)
        val options = arrayOf(
            "From Device - $kind",
            "From Device - Files",
            "From Web Link",
            "From Network Share",
            "From Dropbox",
            "From Google Drive",
            "From Microsoft OneDrive",
            "From Amazon Photo",
            "From Facebook",
            "From Instagram")
        AlertDialog.Builder(this)
            .setTitle("Add a $kind")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> launchGallery(type)
                    1 -> launchFiles(type, exportMode = false)
                    2 -> showImportUrlDialog(type)
                    3 -> showWebDavDialog(type)
                    4 -> openDropboxBrowser(type)
                    5 -> showNotConnectedDialog("Google Drive")
                    6 -> showNotConnectedDialog("Microsoft OneDrive")
                    7 -> showGuidedDialog("amazon")
                    8 -> showGuidedDialog("facebook")
                    9 -> showGuidedDialog("instagram")
                }
            }
            .show()
    }

    private fun launchGallery(type: String) {
        pendingType = type
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            this.type = when (type) {
                "photos" -> "image/*"
                "videos" -> "video/*"
                else -> "audio/*"
            }
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            navDeviceInitialUri()?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
        startActivityForResult(Intent.createChooser(intent, "Choose media"), REQ_GALLERY)
    }

    private fun launchFiles(type: String, exportMode: Boolean) {
        pendingType = type
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            this.type = when {
                exportMode -> "*/*"
                type == "photos" -> "image/*"
                type == "videos" -> "video/*"
                else -> "audio/*"
            }
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            navDeviceInitialUri()?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
        startActivityForResult(intent, REQ_FILES)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == REQ_TRAVEL) {
            val uri = data.data ?: return
            val tripKey = pendingTravelTrip ?: return
            pendingTravelTrip = null
            onTravelFilePicked(tripKey, uri)
            return
        }
        if (requestCode == REQ_FILES_UPLOAD) {
            val uris = ArrayList<Uri>()
            data.clipData?.let { cd -> for (i in 0 until cd.itemCount) cd.getItemAt(i).uri?.let { uris.add(it) } }
            if (uris.isEmpty()) data.data?.let { uris.add(it) }
            if (uris.isEmpty()) return
            navSaveDevicePlace(uris.first())
            startFilesUploads(uris)
            return
        }
        if (requestCode != REQ_GALLERY && requestCode != REQ_FILES) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { cd -> for (i in 0 until cd.itemCount) cd.getItemAt(i).uri?.let { uris.add(it) } }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return
        navSaveDevicePlace(uris.first())
        startUploadQueue(pendingType, uris)
    }

    private fun displayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        } catch (e: Exception) { null } ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun nextNumber(items: List<MediaItem>): Int {
        var max = 0
        for (it in items) {
            val m = Regex("^(\\d+)").find(it.key.substringAfterLast('/')) ?: continue
            max = maxOf(max, m.groupValues[1].toIntOrNull() ?: 0)
        }
        return max + 1
    }

    private fun extFor(name: String, mime: String?, type: String): String {
        val allowed = when (type) {
            "photos" -> setOf("jpg", "jpeg", "png", "webp", "gif")
            "videos" -> setOf("mp4", "webm")
            else -> setOf("mp3", "m4a", "wav", "ogg", "flac", "aac")
        }
        val suffix = name.substringAfterLast('.', "").lowercase()
        if (suffix in allowed) return ".$suffix"
        return when (mime) {
            "image/jpeg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/gif" -> ".gif"
            "video/mp4" -> ".mp4"
            "video/webm" -> ".webm"
            "audio/mpeg", "audio/mp3" -> ".mp3"
            "audio/mp4", "audio/x-m4a" -> ".m4a"
            "audio/wav", "audio/x-wav", "audio/wave" -> ".wav"
            "audio/ogg" -> ".ogg"
            "audio/flac", "audio/x-flac" -> ".flac"
            "audio/aac" -> ".aac"
            else -> when (type) {
                "photos" -> ".jpg"
                "videos" -> ".mp4"
                else -> ".mp3"
            }
        }
    }

    private fun startUploadQueue(type: String, uris: List<Uri>) {
        if (queueActive) { toast("An upload is already running."); return }
        queueActive = true
        queueCancelled = false
        setStatus("Preparing uploads…", pendingType)
        thread {
            val fresh = try { Api.list(this, type) } catch (e: Exception) { lists[type] ?: emptyList() }
            val start = nextNumber(fresh)
            post {
                if (uris.size > 1) askSharedYearForQueue(type, uris, start)
                else { queueSharedYear = null; processQueueItem(type, uris, 0, start) }
            }
        }
    }

    /** The year parsed from a patterned file name ("NNN - Title - YYYY.ext"), or null. */
    private fun parseQueueYear(displayName: String): String? {
        val m = Regex("^\\d+\\s*-\\s*(.+?)\\s*-\\s*(\\d{4})\\.[^.]+$").find(displayName)
        return m?.groupValues?.get(2)
    }

    /**
     * Multi-file queues only (v1.16): before the per-file dialogs, ask
     * ONCE whether every file in this upload shares one year. "Use this
     * year for all" validates the year and keeps the dialog open on an
     * invalid entry; "Ask for each file" proceeds exactly as before.
     * The field is prefilled when every file name parses to the SAME
     * year, and left blank otherwise.
     */
    private fun askSharedYearForQueue(type: String, uris: List<Uri>, start: Int) {
        val years = uris.map { parseQueueYear(displayName(it) ?: "") }
        val prefill = if (years.all { it != null } && years.distinct().size == 1) years.first() ?: "" else ""
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(TextView(this).apply {
            text = "${uris.size} files selected. Give them all the same year, or name each file with its own year."
            textSize = 13f; setTextColor(SUB)
        })
        val yearF = field("Year (4 digits)").apply {
            setText(prefill)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        col.addView(yearF)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Year for these files")
            .setView(col)
            .setPositiveButton("Use this year for all", null)
            .setNegativeButton("Ask for each file") { _, _ ->
                queueSharedYear = null
                processQueueItem(type, uris, 0, start)
            }
            .setOnCancelListener {
                queueSharedYear = null
                queueActive = false
                toast("Upload cancelled.")
                refresh(type, keepOrder = false)
            }
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val y = yearF.text.toString().trim()
            if (!Regex("^\\d{4}$").matches(y)) {
                yearF.error = "Enter a 4-digit year"
                return@setOnClickListener
            }
            queueSharedYear = y
            dialog.dismiss()
            processQueueItem(type, uris, 0, start)
        }
    }

    private fun processQueueItem(type: String, uris: List<Uri>, index: Int, nextNum: Int) {
        if (index >= uris.size || queueCancelled) {
            queueActive = false
            queueSharedYear = null
            toast(if (queueCancelled) "Upload cancelled." else "Upload complete.")
            refresh(type, keepOrder = false)
            return
        }
        val uri = uris[index]
        val name = displayName(uri) ?: "upload"
        showProgress("Adding ${index + 1} of ${uris.size}", "Preparing “$name”…", indeterminate = true)
        thread {
            val staged: File? = try {
                val dir = File(cacheDir, "stage").apply { mkdirs() }
                val f = File(dir, "stage-$index-" + name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                contentResolver.openInputStream(uri)?.use { input ->
                    f.outputStream().use { input.copyTo(it) }
                } ?: throw IllegalStateException("Could not open the picked file.")
                f
            } catch (e: Exception) {
                Diag.record(this, "stage", e)
                null
            }
            post {
                hideProgress()
                if (staged == null) {
                    toast("Could not read “$name” — skipped.")
                    processQueueItem(type, uris, index + 1, nextNum)
                } else {
                    uploadCursor = nextNum
                    askTitleYearThenUpload(type, staged, name, queueSharedYear) { success ->
                        staged.delete()
                        processQueueItem(type, uris, index + 1, if (success) nextNum + 1 else nextNum)
                    }
                }
            }
        }
    }

    /** Asks Title + Year (prefilled from the file name when it follows the pattern), then uploads the staged file. */
    private fun askTitleYearThenUpload(type: String, file: File, displayName: String, sharedYear: String? = null, onDone: (Boolean) -> Unit) {
        var fired = false
        val doneOnce: (Boolean) -> Unit = { ok -> if (!fired) { fired = true; onDone(ok) } }
        var preTitle = displayName.substringBeforeLast('.', displayName)
        var preYear = ""
        val m = Regex("^\\d+\\s*-\\s*(.+?)\\s*-\\s*(\\d{4})\\.[^.]+$").find(displayName)
        if (m != null) { preTitle = m.groupValues[1]; preYear = m.groupValues[2] }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val titleF = field("Title").apply { setText(preTitle) }
        // Shared-year queues (v1.16) ask Title only: the year is already
        // settled for the whole upload and is shown as a plain line
        // below instead of a field.
        val yearF: EditText? = if (sharedYear != null) null else field("Year (4 digits)").apply {
            setText(preYear)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        col.addView(TextView(this).apply { text = "“$displayName” will be added as the next ${kindLower(type)}. The name follows the page pattern: number - Title - Year."; textSize = 13f; setTextColor(SUB) })
        col.addView(titleF)
        if (sharedYear != null) {
            col.addView(TextView(this).apply {
                text = "Year: $sharedYear (same for all files in this upload)"
                textSize = 13f; setTextColor(SUB)
                setPadding(0, dp(10), 0, 0)
            })
        } else if (yearF != null) {
            col.addView(yearF)
        }
        AlertDialog.Builder(this)
            .setTitle("Name this ${kindLower(type)}")
            .setView(col)
            .setPositiveButton("Upload") { _, _ ->
                val title = titleF.text.toString().trim().replace('/', '-')
                val year = sharedYear ?: (yearF?.text?.toString()?.trim() ?: "")
                if (title.isEmpty() || !Regex("^\\d{4}$").matches(year)) {
                    toast("A title and a 4-digit year are needed — item skipped.")
                    doneOnce(false)
                    return@setPositiveButton
                }
                val mime = try { contentResolver.getType(Uri.fromFile(file)) } catch (e: Exception) { null }
                val ext = extFor(displayName, mime, type)
                val key = "$type/" + String.format("%03d", nextNumberForUpload(type)) + " - $title - $year$ext"
                uploadStagedFile(type, file, key, doneOnce)
            }
            .setNegativeButton("Skip") { _, _ -> doneOnce(false) }
            .setOnCancelListener { doneOnce(false) }
            .show()
    }

    // The queue tracks its own running number; this is refreshed from the
    // server list when a standalone (non-queue) upload starts.
    @Volatile private var standaloneNext: Int = -1
    private fun nextNumberForUpload(type: String): Int {
        if (queueActive) return uploadCursor
        return standaloneNext
    }
    @Volatile private var uploadCursor: Int = 1

    // ------------------------------------------------------------ posters
    // A video's page poster is a frame a few seconds in, at most 640 px on
    // the long edge, JPEG quality 80 — the same shape as the posters the
    // migration made. Uploaded under the video's poster key; the
    // server-side poster sweep backstops anything the app cannot make.

    private fun posterJpeg(frame: Bitmap?): ByteArray? {
        if (frame == null) return null
        val scale = minOf(1f, 640f / maxOf(frame.width, frame.height).toFloat())
        val bmp = if (scale < 1f) Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true) else frame
        val out = ByteArrayOutputStream()
        val ok = bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        if (bmp !== frame) bmp.recycle()
        frame.recycle()
        return if (ok) out.toByteArray() else null
    }

    private fun posterFromFile(file: File): ByteArray? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            posterJpeg(mmr.getFrameAtTime(5_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC))
        } catch (e: Exception) { null } finally { try { mmr.release() } catch (e: Exception) { } }
    }

    private fun posterFromUrl(url: String): ByteArray? {
        // Mirror the server's Dropbox normalization so the retriever reaches the file itself.
        val direct = if (url.contains("dropbox.com")) url.replace("dl=0", "dl=1") else url
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(direct, HashMap<String, String>())
            posterJpeg(mmr.getFrameAtTime(5_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC))
        } catch (e: Exception) { null } finally { try { mmr.release() } catch (e: Exception) { } }
    }

    /** Best-effort poster upload for a stored video; failure never reaches the caller. */
    private fun uploadPoster(videoKey: String, jpeg: ByteArray?): Boolean {
        if (jpeg == null || jpeg.isEmpty()) return false
        return try {
            Api.putBytes(this, MediaItem(videoKey, "", 0, false).posterKey, jpeg)
            true
        } catch (e: Exception) {
            Diag.record(this, "poster $videoKey", e)
            false
        }
    }

    /**
     * The duplicate warning (Luddy, 2026-11-24): the server refused an
     * add because it believes the item is already in the library. The
     * dialog names the matched item(s) — name, size, date added — and
     * offers exactly Add / Cancel. The decision is delivered on the UI
     * thread: Add means resubmit the same call with approval, Cancel
     * means drop the submission.
     */
    private fun confirmDuplicate(dups: List<DupMatch>, onDecision: (Boolean) -> Unit) {
        val sb = StringBuilder("This looks like an item already in the library:")
        for (d in dups) {
            sb.append("\n\n").append(d.name)
            if (d.url.isNotEmpty()) sb.append("\n").append(d.url)
            val meta = ArrayList<String>()
            if (d.size >= 0) meta.add(fmtSize(d.size))
            if (d.added.isNotEmpty()) meta.add("added " + d.added.substringBefore('T'))
            if (meta.isNotEmpty()) sb.append("\n").append(meta.joinToString(" · "))
        }
        AlertDialog.Builder(this)
            .setTitle("Possible duplicate")
            .setMessage(sb.toString())
            .setPositiveButton("Add") { _, _ -> onDecision(true) }
            .setNegativeButton("Cancel") { _, _ -> onDecision(false) }
            .setOnCancelListener { onDecision(false) }
            .show()
    }

    private fun uploadStagedFile(type: String, file: File, key: String, onDone: (Boolean) -> Unit, dupApproved: Boolean = false) {
        showProgress("Uploading", key.substringAfterLast('/'), indeterminate = false)
        thread {
            try {
                val cb: (Long, Long) -> Unit = { sent, total ->
                    post { setProgress(if (total > 0) (sent * 1000 / total).toInt() else 0, "${fmtSize(sent)} of ${fmtSize(total)}") }
                }
                if (type == "videos") Api.multipartUpload(this, key, file, cb, dupApproved) else Api.putFile(this, key, file, cb, dupApproved)
                val posterOk = if (type == "videos") uploadPoster(key, posterFromFile(file)) else false
                post {
                    hideProgress()
                    toast("Added: ${key.substringAfterLast('/')}" + if (type == "videos") (if (posterOk) " · poster added" else " · poster comes from the sweep") else "")
                    onDone(true)
                }
            } catch (e: DupException) {
                // Nothing was stored: for multipart the refusal came at
                // init, before any part was sent. Add retries the whole
                // upload with approval; Cancel skips the file quietly.
                post {
                    hideProgress()
                    confirmDuplicate(e.duplicates) { add ->
                        if (add) uploadStagedFile(type, file, key, onDone, true) else onDone(false)
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "upload $key", e)
                post {
                    hideProgress()
                    AlertDialog.Builder(this)
                        .setTitle("Upload failed")
                        .setMessage("${e.message}\n\nTry this file again, or skip it?")
                        .setPositiveButton("Retry") { _, _ -> uploadStagedFile(type, file, key, onDone) }
                        .setNegativeButton("Skip") { _, _ -> onDone(false) }
                        .show()
                }
            }
        }
    }

    private fun showProgress(title: String, message: String, indeterminate: Boolean) {
        hideProgress()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(10), dp(22), 0)
        }
        progressText = TextView(this).apply { text = message; textSize = 13.5f; setTextColor(SUB) }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            isIndeterminate = indeterminate
        }
        col.addView(progressText)
        col.addView(progressBar)
        progressDialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(col)
            .setNegativeButton("Cancel uploads") { _, _ -> queueCancelled = true }
            .setCancelable(false)
            .show()
    }

    private fun setProgress(v: Int, message: String) {
        progressBar?.isIndeterminate = false
        progressBar?.progress = v
        progressText?.text = message
    }

    private fun hideProgress() {
        try { progressDialog?.dismiss() } catch (e: Exception) { }
        progressDialog = null
    }

    // ------------------------------------------------------------ place memory
    // The app remembers where browsing left off, per source, so coming
    // back does not mean walking the whole path again (Luddy, 2026-11-14).
    // The place is kept for 24 hours; after that, browsing starts at the
    // top level again. The same store serves every browsable source.
    private fun navRememberedPath(source: String): String {
        val p = getSharedPreferences("nav_state", MODE_PRIVATE)
        val at = p.getLong("path_${source}_at", 0L)
        if (at == 0L) return ""
        if (System.currentTimeMillis() - at > 24L * 60L * 60L * 1000L) return ""
        return p.getString("path_$source", "") ?: ""
    }

    private fun navSavePath(source: String, path: String) {
        getSharedPreferences("nav_state", MODE_PRIVATE).edit()
            .putString("path_$source", path)
            .putLong("path_${source}_at", System.currentTimeMillis())
            .apply()
    }

    // The device pickers are Android's own screens, so the app cannot
    // hold them in place directly — the best it can do is hand the Files
    // picker the folder the last pick came from as its starting point
    // (EXTRA_INITIAL_URI), kept under the same 24-hour rule.
    private fun navDeviceInitialUri(): Uri? {
        val p = getSharedPreferences("nav_state", MODE_PRIVATE)
        val at = p.getLong("device_parent_at", 0L)
        if (at == 0L) return null
        if (System.currentTimeMillis() - at > 24L * 60L * 60L * 1000L) return null
        val stored = p.getString("device_parent_uri", null) ?: return null
        return try { Uri.parse(stored) } catch (e: Exception) { null }
    }

    private fun navSaveDevicePlace(uri: Uri) {
        try {
            val docId = DocumentsContract.getDocumentId(uri)
            if (!docId.contains('/')) return
            val parent = DocumentsContract.buildDocumentUri(uri.authority, docId.substringBeforeLast('/'))
            getSharedPreferences("nav_state", MODE_PRIVATE).edit()
                .putString("device_parent_uri", parent.toString())
                .putLong("device_parent_at", System.currentTimeMillis())
                .apply()
        } catch (e: Exception) {
            // Not a documents-provider pick (for example a media-store
            // pick) — there is no folder the app can hand back later.
        }
    }

    // The network-share dialog remembers the address it last used — the
    // share address is the "place" there — under the same 24-hour rule.
    private fun navWebDavAddress(): String {
        val p = getSharedPreferences("nav_state", MODE_PRIVATE)
        val at = p.getLong("webdav_at", 0L)
        if (at == 0L) return ""
        if (System.currentTimeMillis() - at > 24L * 60L * 60L * 1000L) return ""
        return p.getString("webdav_url", "") ?: ""
    }

    private fun navSaveWebDavAddress(u: String) {
        getSharedPreferences("nav_state", MODE_PRIVATE).edit()
            .putString("webdav_url", u)
            .putLong("webdav_at", System.currentTimeMillis())
            .apply()
    }

    // Dropbox picker thumbnails (2026-11-15): real previews — a photo's
    // thumbnail, a video's poster — fetched through the server (which
    // asks Dropbox for them), cached for the session, so files in the
    // Dropbox browser can be picked by sight. Same loading shape as
    // the library adapter's thumbnails. A file Dropbox cannot
    // thumbnail keeps the row's clearly generic glyph.
    private val dbxThumbCache = HashMap<String, Bitmap>()
    private val dbxThumbLoading = HashSet<String>()
    private val dbxThumbPool = Executors.newFixedThreadPool(3)

    private fun loadDbxThumb(path: String, onLoaded: () -> Unit) {
        synchronized(dbxThumbLoading) { if (!dbxThumbLoading.add(path)) return }
        dbxThumbPool.execute {
            try {
                val bytes = Api.dropboxThumb(this, path)
                val bmp = decodeOriented(bytes, 1)
                if (bmp != null) {
                    synchronized(dbxThumbCache) { dbxThumbCache[path] = bmp }
                    post { onLoaded() }
                }
            } catch (e: Exception) {
                Diag.record(this, "dbx thumb $path", e)
            } finally {
                synchronized(dbxThumbLoading) { dbxThumbLoading.remove(path) }
            }
        }
    }

    // Large thumbnails for the Dropbox browser's expanded rows
    // (2026-11-28): same loading shape as the compact ones, but the
    // Worker is asked for size=large (w1024h768 bestfit) so the
    // expanded row can show the picture/poster big, aspect intact.
    private val dbxLargeThumbCache = HashMap<String, Bitmap>()
    private val dbxLargeThumbLoading = HashSet<String>()

    private fun loadDbxLargeThumb(path: String, onLoaded: () -> Unit) {
        synchronized(dbxLargeThumbLoading) { if (!dbxLargeThumbLoading.add(path)) return }
        dbxThumbPool.execute {
            try {
                val bytes = Api.dropboxThumb(this, path, large = true)
                val bmp = decodeOriented(bytes, 1)
                if (bmp != null) {
                    synchronized(dbxLargeThumbCache) { dbxLargeThumbCache[path] = bmp }
                    post { onLoaded() }
                }
            } catch (e: Exception) {
                Diag.record(this, "dbx large thumb $path", e)
            } finally {
                synchronized(dbxLargeThumbLoading) { dbxLargeThumbLoading.remove(path) }
            }
        }
    }

    // Dropbox browser scroll memory (2026-11-28): folder path ->
    // (first visible row, top offset) for this browser session.
    // Saved whenever a folder view is left (subfolder, Up, a file
    // dialog, a bulk import) and restored whenever that folder is
    // shown again, so picking files is a loop that keeps returning
    // to the same spot. Cleared when the browser is Closed for good.
    private val dbxScrollMemory = HashMap<String, Pair<Int, Int>>()

    private fun dbxSaveScroll(path: String, listView: ListView) {
        val pos = listView.firstVisiblePosition
        val top = (listView.getChildAt(0)?.top ?: 0) - listView.paddingTop
        dbxScrollMemory[path] = pos to top
    }

    private fun openDropboxBrowser(type: String) {
        showDropboxBrowser(type, navRememberedPath("dropbox"))
    }

    private fun showNotConnectedDialog(name: String) {
        AlertDialog.Builder(this)
            .setTitle("From $name")
            .setMessage("$name is on the import list but is not connected yet. Connecting it takes the same one-time setup Dropbox got; until then this entry is a placeholder.")
            .setPositiveButton("OK", null)
            .show()
    }

    // ------------------------------------------------------------ Dropbox browse (Stage 2)
    // The server holds the Dropbox sign-in (connected once at
    // ljm3.me/oauth/dropbox); the app only browses and picks. Picking a
    // file asks Title + Year, then the server copies it straight from
    // Dropbox into the library — the file never passes through the phone.
    // File rows also carry checkboxes for multi-select (v1.16):
    // "Import selected (N)" imports several files at once under one
    // shared year, each file keeping its own name as its title; the
    // imports run sequentially so the server assigns each file its
    // next number in turn. The "Up one level" row is pinned above
    // the scrolling list (always in view; dimmed at the top level)
    // and every row's label text is vertically centered in its row
    // (2026-11-28). The browser is a loop (2026-11-28): finishing a
    // pick — import done, import failed, duplicate declined, name
    // dialog cancelled, bulk import done — returns to the same
    // folder at the same scroll spot (dbxScrollMemory); only the
    // Close button leaves for good. A first tap on a photo/video
    // row expands it to a LARGE preview of its thumbnail/poster
    // (seeing the picture is the point); a first tap on a folder
    // or audio row whose label is truncated expands the name
    // instead; a tap on an expanded row runs its normal action.

    private fun showDropboxBrowser(type: String, path: String, isFallback: Boolean = false) {
        showProgress("Dropbox", "Loading…", indeterminate = true)
        thread {
            try {
                val entries = Api.dropboxList(this, path)
                post { hideProgress(); showDropboxEntries(type, path, entries) }
            } catch (e: Exception) {
                Diag.record(this, "dropboxList", e)
                if (path.isNotEmpty() && !isFallback) {
                    // A remembered folder may have been moved or deleted:
                    // forget it and reopen at the top level rather than fail.
                    navSavePath("dropbox", "")
                    post { hideProgress(); toast("That Dropbox folder is no longer there — opening the top level."); showDropboxBrowser(type, "", isFallback = true) }
                } else {
                    post { hideProgress(); toast("Dropbox: ${e.message}") }
                }
            }
        }
    }

    private fun showDropboxEntries(type: String, path: String, entries: List<Api.DbxEntry>) {
        navSavePath("dropbox", path)
        val allowed = when (type) {
            "photos" -> setOf("jpg", "jpeg", "png", "webp", "gif")
            "videos" -> setOf("mp4", "webm")
            else -> setOf("mp3", "m4a", "wav", "ogg", "flac", "aac")
        }
        // One picker row: its text label, the Dropbox entry whose
        // thumbnail should show beside it (photo/video files only),
        // the file entry itself on file rows (null on folders and the
        // empty placeholder — those rows get no checkbox), and the
        // tap action — the same rows, order, and actions as the
        // text-only list this replaces; only the previews are new.
        // The "Up one level" row is NOT one of these rows (2026-11-28):
        // it is pinned above the list in the dialog's custom view so
        // it stays in view while the folder contents scroll — see the
        // dialog construction below.
        class DbxRow(val label: String, val thumbEntry: Api.DbxEntry?, val entry: Api.DbxEntry?, val action: () -> Unit)
        val rows = ArrayList<DbxRow>()
        var hidden = 0
        for (e in entries) {
            if (e.tag == "folder") {
                val p = e.path
                rows.add(DbxRow("📁  ${e.name}", null, null) { showDropboxBrowser(type, p) })
            } else if (e.name.substringAfterLast('.', "").lowercase() in allowed) {
                val thumb = if (type == "photos" || type == "videos") e else null
                rows.add(DbxRow("${e.name}  (${fmtSize(e.size)})", thumb, e) { showDropboxNameDialog(type, e) })
            } else hidden++
        }
        if (rows.isEmpty()) {
            rows.add(DbxRow("(nothing here that can be added)", null, null) { })
        }
        // Multi-select (v1.16): the paths of the file rows whose
        // checkbox is ticked. The browser dialog's positive button is
        // "Import selected (N)", shown and enabled only while N >= 1.
        val selectedPaths = LinkedHashSet<String>()
        // Rows expanded in THIS folder view (2026-11-28): a first
        // tap expands — the LARGE picture for photo/video rows, the
        // full name for folder/audio rows whose label is truncated.
        // Per-view state, so expansion clears on navigation.
        val expandedPositions = HashSet<Int>()
        var browserDialog: AlertDialog? = null
        fun updateImportButton() {
            val dlg = browserDialog ?: return
            val btn = try { dlg.getButton(AlertDialog.BUTTON_POSITIVE) } catch (e: Exception) { null } ?: return
            val n = selectedPaths.size
            btn.text = "Import selected ($n)"
            btn.visibility = if (n >= 1) View.VISIBLE else View.GONE
            btn.isEnabled = n >= 1
        }
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = rows.size
            override fun getItem(position: Int): Any = rows[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = rows[position]
                val expanded = position in expandedPositions
                val e = row.thumbEntry
                val fileEntry = row.entry
                // The row's checkbox, when it has one — built here
                // because both the compact and the expanded layout
                // carry it. It toggles selection ONLY: a clickable
                // child of the row, so a tap on it never reaches
                // the row's tap/expand handling, while tapping the
                // row body keeps the single-file flow. Audio rows
                // have no thumbnail frame but still get one.
                val cb = if (fileEntry != null) CheckBox(this@MainActivity).apply {
                    setOnCheckedChangeListener(null)
                    isChecked = selectedPaths.contains(fileEntry.path)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedPaths.add(fileEntry.path) else selectedPaths.remove(fileEntry.path)
                        updateImportButton()
                    }
                } else null
                // The label: compact rows show one line with an
                // end ellipsis; expanded rows wrap to the full
                // text. MATCH_PARENT height + CENTER_VERTICAL
                // gravity (2026-11-28): the text sits vertically
                // centered in the full row height, tall thumbnail
                // rows included. Tagged so the tap handler can ask
                // its layout whether the compact text is truncated.
                val label = TextView(this@MainActivity).apply {
                    text = row.label; textSize = 15f; setTextColor(TEXT)
                    tag = "dbxlabel"
                    gravity = Gravity.CENTER_VERTICAL
                    if (expanded) { maxLines = Int.MAX_VALUE; ellipsize = null }
                    else { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                }
                if (e != null && expanded) {
                    // Expanded photo/video row (2026-11-28): the
                    // LARGE preview is the point of expanding —
                    // checkbox + name on a header line, then the
                    // picture/poster big below it: full row width,
                    // aspect preserved (FIT_CENTER with view-bounds
                    // adjustment), never the 64dp cropped square.
                    // Until the large fetch lands, the compact
                    // bitmap stands in scaled up; if neither exists
                    // yet, a big glyph placeholder shows instead
                    // (and stays if Dropbox has no thumbnail).
                    val col = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = roundedBg(CARD)
                        setPadding(dp(10), dp(8), dp(10), dp(10))
                    }
                    val head = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    if (cb != null) head.addView(cb)
                    head.addView(label)
                    col.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    val bigCached = synchronized(dbxLargeThumbCache) { dbxLargeThumbCache[e.path] }
                    val smallCached = synchronized(dbxThumbCache) { dbxThumbCache[e.path] }
                    if (bigCached == null) loadDbxLargeThumb(e.path) { notifyDataSetChanged() }
                    if (bigCached != null || smallCached != null) {
                        col.addView(ImageView(this@MainActivity).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            adjustViewBounds = true
                            setMaxHeight(dp(360))
                            setBackgroundColor(BG)
                            setImageBitmap(bigCached ?: smallCached)
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
                        })
                    } else {
                        col.addView(TextView(this@MainActivity).apply {
                            text = if (type == "videos") "▶" else "🖼"
                            textSize = 48f; setTextColor(GOLD); gravity = Gravity.CENTER
                            setBackgroundColor(BG)
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180)).apply { topMargin = dp(8) }
                        })
                    }
                    return col
                }
                val ll = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBg(CARD)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
                if (e != null) {
                    val frame = FrameLayout(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(10) }
                        setBackgroundColor(BG)
                    }
                    val img = ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    val glyph = TextView(this@MainActivity).apply {
                        text = if (type == "videos") "▶" else "🖼"
                        textSize = 20f; setTextColor(GOLD); gravity = Gravity.CENTER
                    }
                    frame.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    frame.addView(glyph, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    val cached = synchronized(dbxThumbCache) { dbxThumbCache[e.path] }
                    if (cached != null) {
                        img.setImageBitmap(cached)
                        glyph.visibility = View.GONE
                    } else {
                        loadDbxThumb(e.path) { notifyDataSetChanged() }
                    }
                    ll.addView(frame)
                }
                if (cb != null) ll.addView(cb)
                ll.addView(label)
                return ll
            }
        }
        // Pinned Up row + scrolling list (2026-11-28): the dialog's
        // custom view is a vertical column — the Up row on top,
        // always in view however far the folder contents scroll, and
        // the entries ListView below it. The Up row is built like the
        // other rows (same card background, padding, text size); at
        // the top level it is dimmed and non-clickable, inside a
        // folder it navigates to the parent. Tapping a list row
        // runs the row's action (after a first tap expands it, for
        // rows that expand — see the item-click listener below).
        val upRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(CARD)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        upRow.addView(TextView(this).apply {
            text = "⬆  Up one level"; textSize = 15f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(if (path.isEmpty()) SUB else TEXT)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        })
        val listView = ListView(this).apply {
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(6) }
        }
        if (path.isNotEmpty()) {
            val parent = path.substringBeforeLast('/', "")
            upRow.setOnClickListener {
                dbxSaveScroll(path, listView)
                browserDialog?.dismiss()
                showDropboxBrowser(type, parent)
            }
        }
        // Row taps (2026-11-28): a first tap on a photo/video row
        // expands its LARGE preview; a first tap on a folder or
        // audio row expands its name when — and only when — the
        // compact label is actually truncated (its layout reports
        // an ellipsis on line 0). A tap on an expanded row, or on
        // a row that needs no expansion, leaves the view: this
        // folder's scroll spot is saved, the dialog dismisses, and
        // the row's action runs — exactly as the old setAdapter
        // item click did. Checkbox taps never reach this listener
        // (the checkbox is a clickable child of the row).
        listView.setOnItemClickListener { _, view, position, _ ->
            val row = rows[position]
            val nameTruncated = row.thumbEntry == null &&
                ((view.findViewWithTag<TextView>("dbxlabel")?.layout?.getEllipsisCount(0)) ?: 0) > 0
            if (position !in expandedPositions && (row.thumbEntry != null || nameTruncated)) {
                expandedPositions.add(position)
                adapter.notifyDataSetChanged()
            } else {
                dbxSaveScroll(path, listView)
                browserDialog?.dismiss()
                row.action()
            }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(4))
            addView(upRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(listView)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (path.isEmpty()) "Dropbox — top level" else "Dropbox — ${path.substringAfterLast('/')}")
            .setView(container)
            .setPositiveButton("Import selected (0)", null)
            .setNegativeButton("Close", null)
            .create()
        browserDialog = dialog
        dialog.show()
        val importBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        importBtn.visibility = View.GONE
        importBtn.isEnabled = false
        importBtn.setOnClickListener {
            val selected = rows.mapNotNull { it.entry }.filter { selectedPaths.contains(it.path) }
            if (selected.isEmpty()) return@setOnClickListener
            dbxSaveScroll(path, listView)
            showDropboxMultiImport(type, selected, dialog)
        }
        // Close is the browser's only full exit (2026-11-28): it
        // also clears the session's scroll memory.
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            dbxScrollMemory.clear()
            dialog.dismiss()
        }
        // Land back on this folder's remembered scroll spot, if
        // one was saved when the view was last left.
        dbxScrollMemory[path]?.let { saved ->
            listView.post { listView.setSelectionFromTop(saved.first, saved.second) }
        }
        if (hidden > 0) toast("$hidden file(s) here are not $type and are not shown.")
    }

    /** Trailing year of a Dropbox file name: the name minus its extension, then "- YYYY" at the end. */
    private fun dbxYearOf(name: String): String? {
        val base = name.substringBeforeLast('.', name)
        val m = Regex("^(.+?)\\s*-\\s*(\\d{4})$").find(base)
        return m?.groupValues?.get(2)
    }

    /** The single-flow title prefill for a Dropbox file name: name minus extension, minus a trailing "- YYYY". */
    private fun dbxTitleOf(name: String): String {
        var base = name.substringBeforeLast('.', name)
        val m = Regex("^(.+?)\\s*-\\s*(\\d{4})$").find(base)
        if (m != null) base = m.groupValues[1]
        return base.trim()
    }

    /**
     * Multi-select import (v1.16): ONE shared-year dialog for the whole
     * selection — each file keeps its own name as its title — then the
     * files import sequentially on a background thread (the server
     * assigns the next number per call, so they number in turn). The
     * year is prefilled when every selected name parses to the same
     * trailing year. Ends with a summary ("Imported X of N", naming
     * any failures), a reload of the tab's list, and a return to
     * the browser at the folder the files were picked from, at its
     * remembered scroll spot (2026-11-28). Cancelling the year
     * dialog never closed the browser — it is still open beneath —
     * so a cancel needs no return.
     */
    private fun showDropboxMultiImport(type: String, selected: List<Api.DbxEntry>, browserDialog: AlertDialog) {
        val folderPath = selected.firstOrNull()?.path?.substringBeforeLast('/', "") ?: ""
        val years = selected.map { dbxYearOf(it.name) }
        val prefill = if (years.all { it != null } && years.distinct().size == 1) years.first() ?: "" else ""
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(TextView(this).apply {
            text = "${selected.size} files selected. Each file keeps its own name as its title — give them all the same year:"
            textSize = 13f; setTextColor(SUB)
        })
        for (e in selected) {
            col.addView(TextView(this).apply {
                text = "• ${dbxTitleOf(e.name)}"
                textSize = 13f; setTextColor(SUB)
                setPadding(dp(8), dp(2), 0, 0)
            })
        }
        val yearF = field("Year (4 digits)").apply {
            setText(prefill)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        col.addView(yearF)
        val yearDialog = AlertDialog.Builder(this)
            .setTitle("Year for these files")
            .setView(col)
            .setPositiveButton("Import", null)
            .setNegativeButton("Cancel", null)
            .create()
        yearDialog.show()
        yearDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val y = yearF.text.toString().trim()
            if (!Regex("^\\d{4}$").matches(y)) {
                yearF.error = "Enter a 4-digit year"
                return@setOnClickListener
            }
            yearDialog.dismiss()
            val progressText = TextView(this).apply {
                text = "Importing 1 of ${selected.size}…"
                textSize = 14f; setTextColor(TEXT)
                setPadding(dp(24), dp(20), dp(24), dp(12))
            }
            val progressDialog = AlertDialog.Builder(this)
                .setTitle("Importing from Dropbox")
                .setView(progressText)
                .setCancelable(false)
                .create()
            progressDialog.show()
            thread {
                var ok = 0
                val failures = ArrayList<String>()
                for ((i, e) in selected.withIndex()) {
                    post { progressText.text = "Importing ${i + 1} of ${selected.size}…" }
                    try {
                        Api.dropboxImport(this, e.path, type, dbxTitleOf(e.name), y, e.size)
                        ok++
                    } catch (ex: DupException) {
                        // Ask on the UI thread while this import thread
                        // waits. Add imports this file with approval;
                        // Cancel skips it — a choice, not a failure.
                        val latch = CountDownLatch(1)
                        var addIt = false
                        post {
                            confirmDuplicate(ex.duplicates) { add -> addIt = add; latch.countDown() }
                        }
                        latch.await()
                        if (addIt) {
                            try {
                                Api.dropboxImport(this, e.path, type, dbxTitleOf(e.name), y, e.size, true)
                                ok++
                            } catch (ex2: Exception) {
                                Diag.record(this, "dropboxImport multi", ex2)
                                failures.add(e.name)
                            }
                        }
                    } catch (ex: Exception) {
                        Diag.record(this, "dropboxImport multi", ex)
                        failures.add(e.name)
                    }
                }
                post {
                    progressDialog.dismiss()
                    try { browserDialog.dismiss() } catch (ignored: Exception) { }
                    refresh(type, keepOrder = false)
                    if (failures.isEmpty()) {
                        toast("Imported $ok of ${selected.size}")
                        showDropboxBrowser(type, folderPath)
                    } else {
                        // The summary's dismissal — OK or Back —
                        // returns to the browser (2026-11-28).
                        val summary = AlertDialog.Builder(this)
                            .setTitle("Dropbox import")
                            .setMessage("Imported $ok of ${selected.size}.\n\nFailed:\n" + failures.joinToString("\n") { "• $it" })
                            .setPositiveButton("OK", null)
                            .create()
                        summary.setOnDismissListener { showDropboxBrowser(type, folderPath) }
                        summary.show()
                    }
                }
            }
        }
    }

    private fun showDropboxNameDialog(type: String, entry: Api.DbxEntry) {
        // The folder this file was picked from: when this dialog's
        // flow ends — import done or failed, duplicate declined,
        // or Cancel — the browser returns to that folder view at
        // its remembered scroll spot (2026-11-28).
        val folderPath = entry.path.substringBeforeLast('/', "")
        var preTitle = entry.name.substringBeforeLast('.', entry.name)
        var preYear = ""
        val m = Regex("^(.+?)\\s*-\\s*(\\d{4})$").find(preTitle)
        if (m != null) { preTitle = m.groupValues[1]; preYear = m.groupValues[2] }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(TextView(this).apply { text = "“${entry.name}” (${fmtSize(entry.size)}) will be copied from Dropbox as the next ${kindLower(type)}."; textSize = 13f; setTextColor(SUB) })
        val titleF = field("Title").apply { setText(preTitle) }
        val yearF = field("Year (4 digits)").apply {
            setText(preYear)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        col.addView(titleF)
        col.addView(yearF)
        AlertDialog.Builder(this)
            .setTitle("Name this ${kindLower(type)}")
            .setView(col)
            .setPositiveButton("Import") { _, _ ->
                val t = titleF.text.toString().trim()
                val y = yearF.text.toString().trim()
                if (t.isEmpty() || !Regex("^\\d{4}$").matches(y)) {
                    toast("A title and a 4-digit year are needed.")
                    showDropboxBrowser(type, folderPath)
                    return@setPositiveButton
                }
                runDropboxImport(type, entry, t, y, false)
            }
            .setNegativeButton("Cancel") { _, _ -> showDropboxBrowser(type, folderPath) }
            .show()
    }

    private fun runDropboxImport(type: String, entry: Api.DbxEntry, t: String, y: String, dupApproved: Boolean) {
        // Every end of this flow returns to the browser at the
        // folder the file came from (2026-11-28) — success, failure,
        // and a declined duplicate alike; the duplicate retry stays
        // inside the flow and returns only once it fully ends.
        val folderPath = entry.path.substringBeforeLast('/', "")
        showProgress("Importing", "The server is copying the file from Dropbox…", indeterminate = true)
        thread {
            try {
                val key = Api.dropboxImport(this, entry.path, type, t, y, entry.size, dupApproved)
                post { hideProgress(); toast("Imported: ${key.substringAfterLast('/')}" + if (type == "videos") " · poster comes from the sweep" else ""); refresh(type, keepOrder = false); showDropboxBrowser(type, folderPath) }
            } catch (e: DupException) {
                post {
                    hideProgress()
                    confirmDuplicate(e.duplicates) { add ->
                        if (add) runDropboxImport(type, entry, t, y, true)
                        else showDropboxBrowser(type, folderPath)
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "dropboxImport", e)
                post { hideProgress(); toast("Import failed: ${e.message}"); showDropboxBrowser(type, folderPath) }
            }
        }
    }

    // ------------------------------------------------------------ link import

    private fun showImportUrlDialog(type: String) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(TextView(this).apply {
            text = "Paste a link to the file — a Dropbox share link works (the server fetches it directly, so a large file never passes through the phone)."
            textSize = 13f; setTextColor(SUB)
        })
        val urlF = field("https://…")
        val titleF = field("Title")
        val yearF = field("Year (4 digits)").apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        col.addView(urlF); col.addView(titleF); col.addView(yearF)
        AlertDialog.Builder(this)
            .setTitle("Import a ${kindLower(type)} from a link")
            .setView(col)
            .setPositiveButton("Import") { _, _ ->
                val u = urlF.text.toString().trim()
                val t = titleF.text.toString().trim()
                val y = yearF.text.toString().trim()
                if (u.isEmpty() || t.isEmpty() || !Regex("^\\d{4}$").matches(y)) {
                    toast("The link, a title, and a 4-digit year are all needed.")
                    return@setPositiveButton
                }
                runImportUrl(type, u, t, y, false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runImportUrl(type: String, u: String, t: String, y: String, dupApproved: Boolean) {
        showProgress("Importing", "The server is fetching the file…", indeterminate = true)
        thread {
            try {
                val key = Api.importUrl(this, u, type, t, y, dupApproved)
                val posterOk = if (type == "videos") uploadPoster(key, posterFromUrl(u)) else false
                post { hideProgress(); toast("Imported: ${key.substringAfterLast('/')}" + if (type == "videos") (if (posterOk) " · poster added" else " · poster comes from the sweep") else ""); refresh(type, keepOrder = false) }
            } catch (e: DupException) {
                post {
                    hideProgress()
                    confirmDuplicate(e.duplicates) { add ->
                        if (add) runImportUrl(type, u, t, y, true)
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "importUrl", e)
                post { hideProgress(); toast("Import failed: ${e.message}") }
            }
        }
    }

    // ------------------------------------------------------------ WebDAV relay

    private fun showWebDavDialog(type: String) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(TextView(this).apply {
            text = "Enter the WebDAV address of the file itself. The phone downloads it, then uploads it to the page. Username and password are optional."
            textSize = 13f; setTextColor(SUB)
        })
        val urlF = field("https://server/…/file")
        navWebDavAddress().takeIf { it.isNotEmpty() }?.let { urlF.setText(it) }
        val userF = field("Username (optional)")
        val passF = field("Password (optional)", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        col.addView(urlF); col.addView(userF); col.addView(passF)
        AlertDialog.Builder(this)
            .setTitle("From Network Share")
            .setView(col)
            .setPositiveButton("Download") { _, _ ->
                val u = urlF.text.toString().trim()
                if (u.isEmpty()) { toast("The file address is needed."); return@setPositiveButton }
                navSaveWebDavAddress(u)
                val auth = if (userF.text.toString().isNotEmpty()) {
                    "Basic " + Base64.encodeToString("${userF.text}:${passF.text}".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                } else null
                val name = u.substringAfterLast('/').substringBefore('?').ifEmpty { "download" }
                showProgress("Downloading", name, indeterminate = false)
                thread {
                    val dest = File(cacheDir, "stage").apply { mkdirs() }
                    val f = File(dest, "dav-" + name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                    try {
                        Api.downloadToCache(this, u, auth, f) { got, total ->
                            post { setProgress(if (total > 0) (got * 1000 / total).toInt() else 0, "${fmtSize(got)} of ${fmtSize(total)}") }
                        }
                        val fresh = try { Api.list(this, type) } catch (e: Exception) { lists[type] ?: emptyList() }
                        standaloneNext = nextNumber(fresh)
                        post {
                            hideProgress()
                            askTitleYearThenUpload(type, f, name) { success ->
                                f.delete()
                                if (success) refresh(type, keepOrder = false)
                            }
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "webdav", e)
                        post { hideProgress(); toast("Download failed: ${e.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------ guided sources

    private fun showGuidedDialog(source: String) {
        val (title, body) = when (source) {
            "amazon" -> "From Amazon Photos" to
                "Amazon Photos does not let apps pull from your library directly, so the working path is two steps:\n\n1. In the Amazon Photos app or on its website, download the items you want onto this phone.\n\n2. Come back here and pick them with the Files picker — they upload like any other phone file."
            "facebook" -> "From Facebook" to
                "Facebook does not let apps pull your photos and videos directly. The sanctioned path is Facebook's own export:\n\n1. In Facebook: Settings → Download Your Information → request your Photos and Videos.\n\n2. When the export is ready, download the ZIP to this phone and unzip it (open it in the Files app).\n\n3. Come back here and pick the media files from the unzipped folders."
            else -> "From Instagram" to
                "Instagram does not let apps pull your media directly. The sanctioned path is Instagram's own export:\n\n1. In Instagram: Accounts Center → Your information and permissions → Download your information → request your media.\n\n2. When the export is ready, download the ZIP to this phone and unzip it (open it in the Files app).\n\n3. Come back here and pick the media files from the unzipped folders."
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton("Open Files") { _, _ -> launchFiles(pendingType, exportMode = true) }
            .setNegativeButton("Close", null)
            .show()
    }

    // ------------------------------------------------------------ shopping / Gift Registry
    // ------------------------------------------------------------ commute routes (v1.34; variants v1.37)
    // The LJM3 Commute page's route management, in the app (Luddy,
    // 2026-12-14: wire the commute page into the app so routes can
    // be added from here; the tab sits just before Travel). The tab
    // is a pure client of the media-gated Worker routes —
    // GET /commute/api/routes lists the built-in Front/Back/
    // Alternate variants plus the saved routes, POST
    // /commute/api/routes adds, /routes/update edits,
    // /routes/delete deletes, and /match-cameras previews the
    // cameras a set of stages matches. The builtins show as the
    // ONE fixed "LJM3 Work Route" entry — never editable or
    // deletable, so Edit/Delete stay disabled while it is selected
    // (the Commute page's rule). Select-then-act like the other
    // tabs: tapping a route selects it (gold outline) and expands
    // its origin, destination, and stages in place. Saves ride the
    // MEDIA sign-in, like Shopping's and Travel's, and every save
    // refetches the list whole, so what shows is always the
    // server's answer.

    /** Selection sentinel for the fixed LJM3 Work Route entry. */
    private val commuteWorkSel = "__ljm3_work_route__"

    private fun commuteBuiltins(): List<Api.CommuteRoute> {
        fun rank(r: Api.CommuteRoute): Int {
            val k = (r.id + " " + r.name).lowercase()
            return when {
                k.contains("front") -> 0
                k.contains("back") -> 1
                k.contains("alternate") -> 2
                else -> 3
            }
        }
        return commuteRoutes.filter { it.builtin }.sortedBy { rank(it) }
    }

    private fun commuteSaved(): List<Api.CommuteRoute> = commuteRoutes.filter { !it.builtin }

    /** Archived routes (v1.35) are in the list only while Show Archived is on. */
    private fun commuteRouteVisible(route: Api.CommuteRoute): Boolean =
        !route.archived || commuteShowArchived

    private fun selectedCommuteRoute(): Api.CommuteRoute? =
        commuteSaved().firstOrNull { it.id == commuteSelId && commuteRouteVisible(it) }

    /**
     * The tab's count line: the saved-route count excludes
     * archived routes, which are named separately when any exist
     * (whether or not Show Archived is revealing them).
     */
    private fun commuteStatusText(): String {
        val saved = commuteSaved()
        val n = saved.count { !it.archived }
        val a = saved.count { it.archived }
        return "LJM3 Work Route (Front / Back / Alternate) · $n saved ${if (n == 1) "route" else "routes"}" +
            (if (a > 0) " · $a archived" else "") + "."
    }

    /**
     * Edit/Delete/Archive act on the selected saved route only —
     * the LJM3 Work Route is fixed, so Archive/Restore stays
     * disabled while it (or nothing) is selected. The button
     * names the action it will take on the selection.
     */
    private fun updateCommuteActions() {
        if (!::commuteEditBtn.isInitialized) return
        val sel = selectedCommuteRoute()
        val has = commuteLoaded && sel != null
        for (b in listOf(commuteEditBtn, commuteDeleteBtn, commuteArchiveBtn)) {
            b.isEnabled = has
            b.alpha = if (has) 1f else 0.45f
        }
        commuteArchiveBtn.text = if (sel?.archived == true) "Restore" else "Archive"
    }

    private fun refreshCommute(selectId: String? = null, selectName: String? = null,
                               doneStatus: String? = null) {
        if (!Credentials.hasMediaCredentials(this)) {
            if (::commuteSwipe.isInitialized) commuteSwipe.isRefreshing = false
            setStatus("Commute uses the ljm3.me media sign-in.", "commute")
            if (currentType == "commute") {
                renderCommute()
                showMediaSignIn(null)
            }
            return
        }
        setStatus("Loading the commute routes…", "commute")
        thread {
            try {
                val routes = Api.commuteRoutes(this)
                post {
                    commuteRoutes = routes
                    commuteLoaded = true
                    commuteSwipe.isRefreshing = false
                    // Selection: the route a save just named, else
                    // the standing selection while it still exists
                    // and is visible, else the LJM3 Work Route.
                    // Archiving the selected route with Show
                    // Archived off therefore falls back to the
                    // work route instead of pointing at a route
                    // the list no longer shows.
                    val saved = commuteSaved().filter { commuteRouteVisible(it) }
                    commuteSelId = when {
                        selectId != null && saved.any { it.id == selectId } -> selectId
                        selectName != null && saved.any { it.name == selectName } ->
                            saved.first { it.name == selectName }.id
                        commuteSelId == commuteWorkSel -> commuteWorkSel
                        saved.any { it.id == commuteSelId } -> commuteSelId
                        else -> commuteWorkSel
                    }
                    setStatus(doneStatus ?: commuteStatusText(), "commute")
                    updateCommuteActions()
                    if (currentType == "commute") renderCommute()
                }
            } catch (e: Exception) {
                Diag.record(this, "commuteRoutes", e)
                post {
                    commuteSwipe.isRefreshing = false
                    if (e is Api.ApiException && e.code == 401) {
                        Credentials.clearMedia(this)
                        commuteLoaded = false
                        setStatus("The media sign-in was not accepted.", "commute")
                        updateCommuteActions()
                        if (currentType == "commute") {
                            renderCommute()
                            showMediaSignIn("That media sign-in was not accepted — try again.")
                        }
                    } else {
                        setStatus("Could not load the commute routes: ${e.message}", "commute")
                        if (currentType == "commute") renderCommute()
                    }
                }
            }
        }
    }

    /** One row of the Commute RecyclerView: the fixed work route, one saved route, or a message line. */
    sealed class CommuteRow {
        data class WorkEntry(val variants: List<Api.CommuteRoute>) : CommuteRow()
        data class SavedEntry(val route: Api.CommuteRoute) : CommuteRow()
        data class Message(val text: String) : CommuteRow()
    }

    private fun visibleCommuteRows(): MutableList<CommuteRow> {
        if (!commuteLoaded) {
            return mutableListOf(CommuteRow.Message(
                if (Credentials.hasMediaCredentials(this)) "Loading the commute routes…"
                else "Sign in with the media sign-in to see the commute routes and add your own."))
        }
        val rows = ArrayList<CommuteRow>()
        val builtins = commuteBuiltins()
        if (builtins.isNotEmpty()) rows.add(CommuteRow.WorkEntry(builtins))
        for (route in commuteSaved()) {
            if (commuteRouteVisible(route)) rows.add(CommuteRow.SavedEntry(route))
        }
        if (rows.isEmpty()) rows.add(CommuteRow.Message(
            if (commuteSaved().any { it.archived })
                "No active routes — turn on Show Archived to see the archived ones, or tap Add Route."
            else "No routes yet — tap Add Route to add the first one."))
        return rows
    }

    private fun renderCommute() {
        if (::commuteAdapter.isInitialized) {
            commuteAdapter.rows = visibleCommuteRows()
            commuteAdapter.notifyDataSetChanged()
        }
        updateCommuteActions()
    }

    private fun commuteVariantLabel(route: Api.CommuteRoute): String {
        val k = (route.id + " " + route.name).lowercase()
        return when {
            k.contains("front") -> "Front"
            k.contains("back") -> "Back"
            k.contains("alternate") -> "Alternate"
            route.name.isNotEmpty() -> route.name
            else -> route.id
        }
    }

    /** A route's expanded detail: origin → destination, its stages numbered, its camera count. */
    private fun commuteRouteDetail(route: Api.CommuteRoute): String {
        if (route.variants.size > 1) {
            // Variants shown the LJM3 Work Route way (v1.37): a
            // heading per variant, its stages, its camera count.
            val lines = ArrayList<String>()
            if (route.origin.isNotEmpty() || route.destination.isNotEmpty()) {
                lines.add("${route.origin} → ${route.destination}")
            }
            for (v in route.variants) {
                lines.add("")
                lines.add(v.name.ifEmpty { v.id })
                v.stages.forEachIndexed { i, st ->
                    lines.add("    ${i + 1}. ${st.road}" + if (st.detail.isNotEmpty()) " — ${st.detail}" else "")
                }
                if (v.cameras.isNotEmpty()) {
                    lines.add("    ${v.cameras.size} ${if (v.cameras.size == 1) "camera" else "cameras"} matched.")
                }
            }
            return lines.joinToString("\n")
        }
        val lines = ArrayList<String>()
        if (route.origin.isNotEmpty() || route.destination.isNotEmpty()) {
            lines.add("${route.origin} → ${route.destination}")
        }
        route.stages.forEachIndexed { i, st ->
            lines.add("${i + 1}. ${st.road}" + if (st.detail.isNotEmpty()) " — ${st.detail}" else "")
        }
        if (route.cameraCount > 0) {
            lines.add("${route.cameraCount} ${if (route.cameraCount == 1) "camera" else "cameras"} matched.")
        }
        return lines.joinToString("\n")
    }

    /** The work route's expanded detail: each variant's own origin, destination, and stages. */
    private fun commuteWorkDetail(variants: List<Api.CommuteRoute>): String {
        val blocks = ArrayList<String>()
        for (v in variants) {
            val head = commuteVariantLabel(v) +
                if (v.origin.isNotEmpty() || v.destination.isNotEmpty())
                    ": ${v.origin} → ${v.destination}" else ""
            val stageLines = v.stages.mapIndexed { i, st ->
                "    ${i + 1}. ${st.road}" + if (st.detail.isNotEmpty()) " — ${st.detail}" else ""
            }
            blocks.add((listOf(head) + stageLines).joinToString("\n"))
        }
        return blocks.joinToString("\n\n")
    }

    /** Stages from the form's multiline field: one road per line, optionally "Road — description" (the Commute page's format). */
    private fun parseCommuteStages(text: String): List<Api.CommuteStage> {
        val out = ArrayList<Api.CommuteStage>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val cut = listOf(" — ", " – ", " - ").map { line.indexOf(it) }.filter { it > 0 }.minOrNull()
            if (cut != null) {
                out.add(Api.CommuteStage(line.substring(0, cut).trim(),
                    line.substring(cut + 3).trim()))
            } else {
                out.add(Api.CommuteStage(line, ""))
            }
        }
        return out
    }

    private fun commuteStagesText(route: Api.CommuteRoute): String =
        commuteStagesText(route.stages)

    private fun commuteStagesText(stages: List<Api.CommuteStage>): String =
        stages.joinToString("\n") { st ->
            st.road + if (st.detail.isNotEmpty()) " — ${st.detail}" else ""
        }

    /**
     * One variant's stages as form text (v1.37): the stored
     * variant's stages, falling back to the route's top-level
     * (Front-mirroring) stages for "front" when the route carries
     * no variants list.
     */
    private fun commuteVariantStagesText(route: Api.CommuteRoute, vid: String): String {
        val v = route.variants.firstOrNull { it.id == vid }
        if (v != null) return commuteStagesText(v.stages)
        return if (vid == "front") commuteStagesText(route.stages) else ""
    }

    /**
     * The Add Route form (edit == null) and the Edit Route form,
     * mirroring the Commute page's form whole — with saved-route
     * variants since v1.37 (Luddy, 2026-12-28): Route name,
     * Origin, Destination, Front stages (required), Back and
     * Alternate stages (optional — empty means no such variant),
     * a Find Cameras preview per variant, and Save. Validation
     * mirrors the server's (name required and at most 80
     * characters, the reserved work-route names and duplicates
     * refused, origin and destination required, Front 1-40
     * stages, Back/Alternate at most 40 each) and keeps the
     * dialog open; a server refusal (409 and the rest) is shown
     * in the form the same way, so nothing typed is lost. A
     * previewed camera match rides the save exactly as previewed
     * for the variant it was matched on; with no preview that
     * variant's cameras are omitted and the server auto-matches —
     * except an edit that left a variant's stages untouched,
     * which keeps that variant's stored cameras. The save sends
     * the same variants payload as the Commute page and the
     * Update page, so a route round-trips losslessly between the
     * three surfaces.
     */
    private fun showCommuteRouteDialog(edit: Api.CommuteRoute?) {
        if (!Credentials.hasMediaCredentials(this)) { showMediaSignIn(null); return }
        val editing = edit != null
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label(
            if (editing) "Change any part of this route and save it all at once."
            else "The route goes on the Commute page right away, beside the LJM3 Work Route.",
            13f, SUB).apply { setPadding(0, 0, 0, dp(8)) })
        col.addView(label("Route name", 13f, SUB))
        val nameF = field("Route name").apply { setText(edit?.name ?: "") }
        col.addView(nameF)
        col.addView(label("Origin", 13f, SUB))
        val originF = field("Origin").apply { setText(edit?.origin ?: "") }
        col.addView(originF)
        col.addView(label("Destination", 13f, SUB))
        val destF = field("Destination").apply { setText(edit?.destination ?: "") }
        col.addView(destF)
        fun stageField(seed: String): EditText = field("Stages — one road per line").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isSingleLine = false
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            setText(seed)
        }
        col.addView(label("Front stages", 13f, SUB))
        col.addView(label("One road per line, in order. Add a description after an em dash if you like: Road — description.",
            12.5f, SUB).apply { setPadding(0, dp(2), 0, dp(4)) })
        val frontF = stageField(edit?.let { commuteVariantStagesText(it, "front") } ?: "")
        col.addView(frontF)
        col.addView(label("Back stages", 13f, SUB))
        col.addView(label("Optional — leave empty for no Back route.",
            12.5f, SUB).apply { setPadding(0, dp(2), 0, dp(4)) })
        val backF = stageField(edit?.let { commuteVariantStagesText(it, "back") } ?: "")
        col.addView(backF)
        col.addView(label("Alternate stages", 13f, SUB))
        col.addView(label("Optional — leave empty for no Alternate route.",
            12.5f, SUB).apply { setPadding(0, dp(2), 0, dp(4)) })
        val altF = stageField(edit?.let { commuteVariantStagesText(it, "alternate") } ?: "")
        col.addView(altF)
        val findBtn = darkButton("Find Cameras").apply { textSize = 13f }
        col.addView(findBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply {
            topMargin = dp(10)
        })
        val preview = label("", 12.5f, SUB).apply { setPadding(0, dp(8), 0, 0) }
        col.addView(preview)
        val err = label("", 13f, Color.rgb(255, 154, 138)).apply { setPadding(0, dp(8), 0, 0) }
        col.addView(err)
        // The previewed match per variant, with the exact stages
        // it was matched for; editing a variant's stages past that
        // point voids that variant's preview rather than saving
        // cameras matched to other roads.
        val matchedByVariant = HashMap<String, Pair<List<Api.CommuteStage>, List<Api.CommuteCamera>>>()
        fun watchField(f: EditText, vid: String) {
            f.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) { }
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { }
                override fun afterTextChanged(s: Editable?) {
                    val m = matchedByVariant[vid]
                    if (m != null && parseCommuteStages(s?.toString() ?: "") != m.first) {
                        matchedByVariant.remove(vid)
                        preview.text = "Stages changed — tap Find Cameras to preview the match again."
                    }
                }
            })
        }
        watchField(frontF, "front")
        watchField(backF, "back")
        watchField(altF, "alternate")
        fun formVariants(): List<Pair<String, List<Api.CommuteStage>>> {
            val out = ArrayList<Pair<String, List<Api.CommuteStage>>>()
            for ((vid, f) in listOf("front" to frontF, "back" to backF, "alternate" to altF)) {
                val st = parseCommuteStages(f.text.toString())
                if (st.isNotEmpty()) out.add(vid to st)
            }
            return out
        }
        val scroll = ScrollView(this).apply { addView(col) }
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (editing) "Edit Route" else "Add Route")
            .setView(scroll)
            .setPositiveButton(if (editing) "Save" else "Add Route", null)
            .setNegativeButton("Cancel", null)
            .create()
        findBtn.setOnClickListener {
            val vs = formVariants()
            if (vs.isEmpty()) { err.text = "Enter at least the Front stages first."; return@setOnClickListener }
            if (vs.any { it.second.size > 40 }) { err.text = "A variant can have at most 40 stages."; return@setOnClickListener }
            err.text = ""
            findBtn.isEnabled = false
            findBtn.text = "Finding cameras…"
            thread {
                try {
                    val results = ArrayList<Triple<String, List<Api.CommuteStage>, List<Api.CommuteCamera>>>()
                    for ((vid, st) in vs) {
                        results.add(Triple(vid, st, Api.commuteMatchCameras(this, st,
                            originF.text.toString().trim(), destF.text.toString().trim())))
                    }
                    post {
                        if (!dlg.isShowing) return@post
                        findBtn.isEnabled = true
                        findBtn.text = "Find Cameras"
                        val lines = ArrayList<String>()
                        for ((vid, st, cams) in results) {
                            matchedByVariant[vid] = st to cams
                            val vname = vid.replaceFirstChar { it.uppercase() }
                            lines.add(if (cams.isEmpty()) {
                                "$vname: no cameras matched these stages."
                            } else {
                                "$vname: ${cams.size} ${if (cams.size == 1) "camera" else "cameras"} matched:\n" +
                                    cams.joinToString("\n") { cam ->
                                        "• " + (cam.location.ifEmpty { cam.id }) +
                                            (if (cam.location.isNotEmpty() && cam.id.isNotEmpty()) " (${cam.id})" else "") +
                                            (if (cam.stage.isNotEmpty()) " — ${cam.stage}" else "")
                                    }
                            })
                        }
                        preview.text = lines.joinToString("\n")
                    }
                } catch (e: Exception) {
                    Diag.record(this, "commuteMatchCameras", e)
                    post {
                        if (!dlg.isShowing) return@post
                        findBtn.isEnabled = true
                        findBtn.text = "Find Cameras"
                        if (e is Api.ApiException && e.code == 401) {
                            Credentials.clearMedia(this)
                            dlg.dismiss()
                            setStatus("The media sign-in was not accepted.", "commute")
                            showMediaSignIn("That media sign-in was not accepted — try again.")
                        } else {
                            err.text = "Cameras not matched: ${e.message}"
                        }
                    }
                }
            }
        }
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameF.text.toString().trim()
                val origin = originF.text.toString().trim()
                val destination = destF.text.toString().trim()
                val vs = formVariants()
                val frontStages = vs.firstOrNull { it.first == "front" }?.second
                val problem = when {
                    name.isEmpty() -> "A route name is required."
                    name.length > 80 -> "The route name can be at most 80 characters."
                    name.equals("LJM3 Work Route", ignoreCase = true) ||
                        name.equals("Work Route", ignoreCase = true) ->
                        "That name is reserved for the fixed work route."
                    commuteRoutes.any { it.id != edit?.id && it.name.equals(name, ignoreCase = true) } ->
                        "A route named “$name” already exists."
                    origin.isEmpty() -> "An origin is required."
                    destination.isEmpty() -> "A destination is required."
                    frontStages == null -> "The Front stages are required — enter at least one stage road for Front."
                    vs.any { it.second.size > 40 } -> "A variant can have at most 40 stages."
                    else -> null
                }
                if (problem != null) { err.text = problem; return@setOnClickListener }
                err.text = ""
                val saveBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                saveBtn.isEnabled = false
                val saves = vs.map { (vid, st) ->
                    val stored = edit?.variants?.firstOrNull { it.id == vid }
                    val cams: List<Api.CommuteCamera>? = when {
                        matchedByVariant[vid]?.first == st -> matchedByVariant[vid]?.second
                        edit != null && stored != null && st == stored.stages -> stored.cameras
                        else -> null
                    }
                    Api.CommuteVariantSave(vid, st, cams)
                }
                setStatus(if (editing) "Saving route…" else "Adding route…", "commute")
                thread {
                    try {
                        val saved = if (editing) {
                            Api.commuteUpdate(this, edit!!.id, name, origin, destination, saves)
                        } else {
                            Api.commuteAdd(this, name, origin, destination, saves)
                        }
                        post {
                            dlg.dismiss()
                            toast(if (editing) "Saved: $name" else "Added: $name")
                            refreshCommute(selectId = saved?.id?.ifEmpty { null },
                                selectName = name,
                                doneStatus = if (editing) "Saved route “$name”."
                                             else "Added route “$name”.")
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "commuteSaveRoute", e)
                        post {
                            if (e is Api.ApiException && e.code == 401) {
                                Credentials.clearMedia(this)
                                dlg.dismiss()
                                setStatus("The media sign-in was not accepted.", "commute")
                                showMediaSignIn("That media sign-in was not accepted — try again.")
                            } else {
                                // The server's refusal (a 409 duplicate
                                // among them) shows in the form, with
                                // everything typed still in place.
                                if (dlg.isShowing) {
                                    saveBtn.isEnabled = true
                                    err.text = e.message ?: "The route was not saved."
                                }
                                setStatus("Route not saved: ${e.message}", "commute")
                            }
                        }
                    }
                }
            }
        }
        dlg.show()
    }

    /**
     * Archive/Restore one saved route (v1.35): saves at once
     * through POST /commute/api/routes/archive and refetches the
     * list whole; with Show Archived off, archiving the selected
     * route falls the selection back to the LJM3 Work Route
     * (refreshCommute's visibility rule). No confirmation — the
     * route is kept, and Restore brings it back.
     */
    private fun setCommuteRouteArchived(route: Api.CommuteRoute, archived: Boolean) {
        if (!Credentials.hasMediaCredentials(this)) { showMediaSignIn(null); return }
        setStatus(if (archived) "Archiving route…" else "Restoring route…", "commute")
        thread {
            try {
                Api.commuteArchive(this, route.id, archived)
                post {
                    toast(if (archived) "Archived: ${route.name}" else "Restored: ${route.name}")
                    refreshCommute(selectId = route.id,
                        doneStatus = if (archived) "Archived route “${route.name}”."
                                     else "Restored route “${route.name}”.")
                }
            } catch (e: Exception) {
                Diag.record(this, "commuteArchive", e)
                post {
                    if (e is Api.ApiException && e.code == 401) {
                        Credentials.clearMedia(this)
                        setStatus("The media sign-in was not accepted.", "commute")
                        showMediaSignIn("That media sign-in was not accepted — try again.")
                    } else {
                        setStatus("Route not ${if (archived) "archived" else "restored"}: ${e.message}", "commute")
                        toast("Route not changed — “${route.name}” was not ${if (archived) "archived" else "restored"}.")
                    }
                }
            }
        }
    }

    /** Delete confirmation, the confirmDeleteTravelDoc shape: the saved route goes, for good. */
    private fun confirmDeleteCommuteRoute(route: Api.CommuteRoute) {
        if (!Credentials.hasMediaCredentials(this)) { showMediaSignIn(null); return }
        AlertDialog.Builder(this)
            .setTitle("Delete this route?")
            .setMessage("“${route.name}” will be removed from the Commute page. This cannot be undone from the app.")
            .setPositiveButton("Delete") { _, _ ->
                setStatus("Deleting route…", "commute")
                thread {
                    try {
                        Api.commuteDelete(this, route.id)
                        post {
                            toast("Deleted: ${route.name}")
                            refreshCommute(selectId = commuteWorkSel,
                                doneStatus = "Deleted route “${route.name}”.")
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "commuteDelete", e)
                        post {
                            if (e is Api.ApiException && e.code == 401) {
                                Credentials.clearMedia(this)
                                setStatus("The media sign-in was not accepted.", "commute")
                                showMediaSignIn("That media sign-in was not accepted — try again.")
                            } else {
                                setStatus("Route not deleted: ${e.message}", "commute")
                                toast("Route not deleted — “${route.name}” was not changed.")
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    inner class CommuteAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var rows: MutableList<CommuteRow> = ArrayList()

        inner class EntryHolder(v: View) : RecyclerView.ViewHolder(v) {
            val title: TextView = v.findViewById(71)
            val sub: TextView = v.findViewById(72)
            val detail: TextView = v.findViewById(73)
        }

        inner class MessageHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is CommuteRow.Message -> 1
            else -> 0
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return if (viewType == 1) {
                MessageHolder(TextView(this@MainActivity).apply {
                    textSize = 13.5f; setTextColor(SUB)
                    setPadding(0, dp(8), 0, dp(8))
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
            } else {
                // A route card: name, a one-line summary, and the
                // expanded detail (shown only while selected),
                // stacked — wrap-content heights throughout, no
                // MATCH_PARENT height anywhere in the row.
                val card = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                }
                card.addView(TextView(this@MainActivity).apply {
                    id = 71; textSize = 15.5f; setTextColor(TEXT)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                card.addView(TextView(this@MainActivity).apply {
                    id = 72; textSize = 12.5f; setTextColor(SUB)
                    setPadding(0, dp(2), 0, 0)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                card.addView(TextView(this@MainActivity).apply {
                    id = 73; textSize = 13f; setTextColor(TEXT)
                    setPadding(0, dp(8), 0, 0)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                EntryHolder(card)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is CommuteRow.WorkEntry -> {
                    val h = holder as EntryHolder
                    val selected = commuteSelId == commuteWorkSel
                    h.itemView.background = if (selected) selectedBg() else roundedBg(CARD)
                    h.itemView.alpha = 1f
                    h.title.setTextColor(TEXT)
                    h.title.text = "LJM3 Work Route"
                    h.sub.text = row.variants.joinToString(" / ") { commuteVariantLabel(it) } +
                        " · Fixed route"
                    h.detail.text = commuteWorkDetail(row.variants)
                    h.detail.visibility = if (selected) View.VISIBLE else View.GONE
                    h.itemView.setOnClickListener {
                        commuteSelId = commuteWorkSel
                        renderCommute()
                    }
                }
                is CommuteRow.SavedEntry -> {
                    val h = holder as EntryHolder
                    val route = row.route
                    val selected = commuteSelId == route.id
                    h.itemView.background = if (selected) selectedBg() else roundedBg(CARD)
                    // Archived (v1.35): badged in the sub-line and
                    // muted whole; both reset on every bind so a
                    // recycled holder never carries them over.
                    h.itemView.alpha = if (route.archived) 0.65f else 1f
                    h.title.setTextColor(if (route.archived) SUB else TEXT)
                    h.title.text = route.name
                    val bits = ArrayList<String>()
                    if (route.archived) bits.add("Archived")
                    if (route.origin.isNotEmpty() || route.destination.isNotEmpty()) {
                        bits.add("${route.origin} → ${route.destination}")
                    }
                    bits.add("${route.stages.size} ${if (route.stages.size == 1) "stage" else "stages"}")
                    if (route.cameraCount > 0) {
                        bits.add("${route.cameraCount} ${if (route.cameraCount == 1) "camera" else "cameras"}")
                    }
                    h.sub.text = bits.joinToString(" · ")
                    h.detail.text = commuteRouteDetail(route)
                    h.detail.visibility = if (selected) View.VISIBLE else View.GONE
                    h.itemView.setOnClickListener {
                        commuteSelId = route.id
                        renderCommute()
                    }
                }
                is CommuteRow.Message -> {
                    (holder as MessageHolder).text.text = row.text
                }
            }
        }
    }

    // The Shopping tab (v1.25, Luddy, 2026-11-30): the LJM3
    // Shopping list with a Gift switch on every item — his curation
    // surface for the Gift Registry the Shopping page publishes.
    // ------------------------------------------------------------ travel collateral (v1.30)
    // The trip-document repository (R2 travel-collateral/<trip-
    // key>/<file>, catalog travel-collateral/catalog.json) is
    // managed here like Shopping is in its tab: the tab is a pure
    // client of the media-gated Worker routes — GET /travel/catalog
    // lists every trip with its documents, POST /travel/upload
    // files a new document under a trip (the trip header's Upload
    // button, via the Android file picker), POST /travel/delete
    // removes one document and its catalog entry. The list comes
    // from the endpoint on every load, never from a static copy,
    // and the Travel page's Collateral tiles read the same
    // catalog. Deletion is permanent, so it confirms first, in
    // the confirmRemoveShopItem shape. The catalog and the saves
    // ride the MEDIA sign-in, like Shopping's.


    // ------------------------------------------------------------ weather tab (v1.38)
    // The LJM3 Weather page's locale management (Luddy, 2026-12-30),
    // twin of the Update page's Weather tab: the same registry data,
    // the same controls, the same /weather/api/* endpoints over the
    // media sign-in. Refresh (header) reloads this list; Refresh
    // Page Now writes the builder's refresh-request flag, which the
    // 2-minute check job honors. Added locales carry per-card
    // Archive/Delete (the Travel per-entry shape); the two built-ins
    // are fixed.

    private fun fmtWxTime(iso: String): String {
        if (iso.isEmpty()) return ""
        return try {
            val d = java.time.Instant.parse(iso)
            val f = java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy 'at' h:mm a 'ET'", java.util.Locale.US)
            f.format(d.atZone(java.time.ZoneId.of("America/New_York")))
        } catch (e: Exception) { "" }
    }

    private fun weatherRefreshPending(): Boolean {
        val req = weatherRefreshRequestedAt ?: return false
        if (weatherBuiltAt.isEmpty()) return true
        return try {
            java.time.Instant.parse(req) > java.time.Instant.parse(weatherBuiltAt)
        } catch (e: Exception) { false }
    }

    private fun weatherStatusText(): String {
        val active = weatherLocales.filter { !it.archived }
        val arch = weatherLocales.size - active.size
        var s = "${active.size} ${if (active.size == 1) "locale" else "locales"}"
        if (arch > 0) s += " · $arch archived ${if (arch == 1) "locale" else "locales"}"
        val upd = fmtWxTime(weatherUpdatedAt)
        if (upd.isNotEmpty()) s += " — the Weather page was last updated $upd."
        if (weatherRefreshPending()) s += " A page rebuild is requested and lands within about two minutes."
        return s
    }

    private fun refreshWeather() {
        if (!Credentials.hasMediaCredentials(this)) {
            weatherSwipe.isRefreshing = false
            setStatus("Weather uses the ljm3.me media sign-in.", "weather")
            if (currentType == "weather") {
                renderWeather()
                showMediaSignIn(null)
            }
            return
        }
        setStatus("Loading the weather locales…", "weather")
        thread {
            try {
                val res = Api.weatherLocales(this)
                post {
                    weatherLocales = res.locales
                    weatherBuiltAt = res.builtAt
                    weatherUpdatedAt = res.weatherUpdatedAt
                    weatherRefreshRequestedAt = res.refreshRequestedAt
                    weatherLoaded = true
                    weatherSwipe.isRefreshing = false
                    updateWeatherRefreshBtn()
                    setStatus(weatherStatusText(), "weather")
                    if (currentType == "weather") renderWeather()
                }
            } catch (e: Exception) {
                Diag.record(this, "weatherLocales", e)
                post {
                    weatherSwipe.isRefreshing = false
                    if (e is Api.ApiException && e.code == 401) {
                        Credentials.clearMedia(this)
                        weatherLoaded = false
                        setStatus("The media sign-in was not accepted.", "weather")
                        if (currentType == "weather") {
                            renderWeather()
                            showMediaSignIn("That media sign-in was not accepted — try again.")
                        }
                    } else {
                        setStatus("Could not load the weather locales: ${e.message}", "weather")
                        if (currentType == "weather") renderWeather()
                    }
                }
            }
        }
    }

    private fun updateWeatherRefreshBtn() {
        if (::weatherRefreshPageBtn.isInitialized) {
            val pending = weatherRefreshPending()
            weatherRefreshPageBtn.text = if (pending) "Refresh Requested…" else "Refresh Page Now"
            weatherRefreshPageBtn.isEnabled = !pending
            weatherRefreshPageBtn.alpha = if (pending) 0.45f else 1f
        }
    }

    private fun weatherRefreshPageNow() {
        if (!Credentials.hasMediaCredentials(this)) { showMediaSignIn(null); return }
        setStatus("Requesting a Weather page rebuild…", "weather")
        thread {
            try {
                val at = Api.weatherRefresh(this)
                post {
                    weatherRefreshRequestedAt = if (at.isNotEmpty()) at
                        else java.time.Instant.now().toString()
                    updateWeatherRefreshBtn()
                    setStatus("Rebuild requested — the builder picks it up within about two minutes.", "weather")
                }
            } catch (e: Exception) {
                Diag.record(this, "weatherRefresh", e)
                post { setStatus("Refresh request failed: ${e.message}", "weather") }
            }
        }
    }

    /** One row of the Weather RecyclerView: a locale card or a message line. */
    sealed class WeatherRow {
        data class LocaleCard(val loc: Api.WxLocale) : WeatherRow()
        data class Message(val text: String) : WeatherRow()
    }

    private fun visibleWeatherRows(): MutableList<WeatherRow> {
        if (!weatherLoaded) {
            return mutableListOf(WeatherRow.Message(
                if (Credentials.hasMediaCredentials(this)) "Loading the weather locales…"
                else "Sign in with the media sign-in to see the Weather page's locales and add new ones."))
        }
        val rows = ArrayList<WeatherRow>()
        for (loc in weatherLocales) {
            if (loc.archived && !weatherShowArchived) continue
            rows.add(WeatherRow.LocaleCard(loc))
        }
        if (rows.isEmpty()) rows.add(WeatherRow.Message(
            if (weatherLocales.any { it.archived })
                "No active locales — turn on Show Archived to see the archived ones."
            else "No locales."))
        return rows
    }

    private fun renderWeather() {
        if (::weatherAdapter.isInitialized) {
            weatherAdapter.rows = visibleWeatherRows()
            weatherAdapter.notifyDataSetChanged()
        }
    }

    private fun setWeatherLocaleArchived(loc: Api.WxLocale, archived: Boolean) {
        thread {
            try {
                val res = Api.weatherArchive(this, loc.key, archived)
                post {
                    weatherLocales = res.locales
                    setStatus((if (archived) "Locale archived: " else "Locale restored: ") +
                        loc.label + " — it takes effect at the next build.", "weather")
                    renderWeather()
                }
            } catch (e: Exception) {
                Diag.record(this, "weatherArchive", e)
                post {
                    setStatus("Archive change failed: ${e.message}", "weather")
                    if (e is Api.ApiException && e.code == 401) {
                        Credentials.clearMedia(this@MainActivity)
                        showMediaSignIn("That media sign-in was not accepted — try again.")
                    }
                }
            }
        }
    }

    private fun confirmDeleteWeatherLocale(loc: Api.WxLocale) {
        AlertDialog.Builder(this)
            .setTitle("Delete this locale?")
            .setMessage("“${loc.label}” will be removed from the locale registry and from the Weather page at the next build. This cannot be undone from here.")
            .setPositiveButton("Delete") { _, _ ->
                thread {
                    try {
                        val res = Api.weatherDelete(this, loc.key)
                        post {
                            weatherLocales = res.locales
                            setStatus("Locale deleted: ${loc.label}.", "weather")
                            renderWeather()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "weatherDelete", e)
                        post { setStatus("Delete failed: ${e.message}", "weather") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWeatherLocaleDialog() {
        if (!Credentials.hasMediaCredentials(this)) { showMediaSignIn(null); return }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label("The locale joins the Weather page's dropdown at the next build — Refresh Page Now makes it the next build.", 13f, SUB)
            .apply { setPadding(0, 0, 0, dp(8)) })
        col.addView(label("City", 13f, SUB))
        val cityF = field("City, e.g. State College")
        col.addView(cityF)
        col.addView(label("State", 13f, SUB))
        val stateF = field("State, e.g. Pennsylvania or PA")
        col.addView(stateF)
        col.addView(label("The server derives the rest: coordinates, the NWS gridpoint, forecast office and zone, the GOES East sector, and the NOAA Weather Radio transmitter and frequency from NOAA's county coverage (a listen block appears only when a stream for that exact transmitter verifies). News feeds: tap Find Feeds for the server's verified proposals for this city, or fill the manual fields — the roster carries the sidebar news once two verify, with fewer the locale's sidebar shows its weather alerts and the feeds read pending.", 12.5f, SUB)
            .apply { setPadding(0, dp(10), 0, dp(4)) })
        val candRows = ArrayList<Triple<CheckBox, EditText, EditText>>()
        val candBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val findNote = label("", 12.5f, SUB)
        val findBtn = darkButton("Find Feeds for This City")
        findBtn.setOnClickListener {
            val city0 = cityF.text.toString().trim()
            val state0 = stateF.text.toString().trim()
            if (city0.isEmpty() || state0.isEmpty()) {
                findNote.text = "Enter the city and state first, then find feeds."
                return@setOnClickListener
            }
            findBtn.isEnabled = false
            findNote.text = "Finding this city's local outlets and verifying their feeds…"
            thread {
                try {
                    val res = Api.weatherDiscover(this, city0, state0)
                    post {
                        findBtn.isEnabled = true
                        candBox.removeAllViews()
                        candRows.clear()
                        if (res.candidates.isEmpty()) {
                            findNote.text = "No local outlets were found — the manual feed fields below still work."
                        } else {
                            findNote.text = "Tick the feeds to keep — names and URLs can be edited before adding."
                            for (c in res.candidates) {
                                val cbx = CheckBox(this).apply {
                                    text = (if (c.role.isNotEmpty()) c.role + " — " else "") + c.label +
                                        (if (c.verified) " (verified)"
                                         else " (not verified" + (if (c.reason.isNotEmpty()) ": " + c.reason else "") + ")")
                                    isChecked = c.verified
                                    setTextColor(TEXT)
                                }
                                candBox.addView(cbx)
                                val nm = field("Feed name"); nm.setText(c.label); candBox.addView(nm)
                                val uu = field("Feed URL, https://…"); uu.setText(c.url); candBox.addView(uu)
                                candRows.add(Triple(cbx, nm, uu))
                            }
                        }
                    }
                } catch (e: Exception) {
                    Diag.record(this, "weatherDiscover", e)
                    post {
                        findBtn.isEnabled = true
                        findNote.text = "Feed discovery failed: " + (e.message ?: "unknown error") + " — the manual feed fields below still work."
                    }
                }
            }
        }
        col.addView(findBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(6) })
        col.addView(findNote)
        col.addView(candBox)
        val feedFields = ArrayList<Pair<EditText, EditText>>()
        for (i in 1..3) {
            col.addView(label("Feed $i name", 13f, SUB))
            val lab = field("Feed $i name, e.g. Centre Daily Times")
            col.addView(lab)
            col.addView(label("Feed $i URL", 13f, SUB))
            val url = field("Feed $i URL, https://…")
            col.addView(url)
            feedFields.add(lab to url)
        }
        val err = label("", 13f, Color.rgb(255, 154, 138)).apply { setPadding(0, dp(8), 0, 0) }
        val scroll = ScrollView(this).apply { addView(col) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Add Locale")
            .setView(scroll)
            .setPositiveButton("Add Locale", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val city = cityF.text.toString().trim()
                val state = stateF.text.toString().trim()
                if (city.isEmpty() || state.isEmpty()) {
                    err.text = "City and state are both required."
                    return@setOnClickListener
                }
                val feeds = ArrayList<Api.WxFeed>()
                for ((lab, url) in feedFields) {
                    val u = url.text.toString().trim()
                    if (u.isNotEmpty()) feeds.add(Api.WxFeed(lab.text.toString().trim(), u))
                }
                for ((cbx, nm, uu) in candRows) {
                    val u = uu.text.toString().trim()
                    if (!cbx.isChecked || u.isEmpty()) continue
                    if (feeds.any { it.url == u }) continue
                    feeds.add(Api.WxFeed(nm.text.toString().trim(), u))
                }
                while (feeds.size > 6) feeds.removeAt(feeds.size - 1)
                err.text = "Adding — deriving the locale and verifying any feeds…"
                thread {
                    try {
                        val loc = Api.weatherAddLocale(this, city, state, feeds)
                        post {
                            dialog.dismiss()
                            weatherLoaded = false
                            refreshWeather()
                            setStatus("Locale added: ${loc.label}" +
                                (if (loc.feedsStatus == "verified") " — feeds verified."
                                 else " — feeds pending; its sidebar shows weather alerts.") +
                                " It appears on the Weather page at the next build.", "weather")
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "weatherAddLocale", e)
                        post { err.text = "Add failed: ${e.message}" }
                    }
                }
            }
        }
        dialog.show()
    }

    inner class WeatherAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var rows: MutableList<WeatherRow> = ArrayList()

        inner class LocaleHolder(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(71)
            val sub: TextView = v.findViewById(72)
            val archiveBtn: Button = v.findViewById(73)
            val deleteBtn: Button = v.findViewById(74)
        }

        inner class MessageHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is WeatherRow.LocaleCard -> 0
            is WeatherRow.Message -> 1
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return when (viewType) {
                0 -> {
                    // A locale card: name and detail lines stacked,
                    // then the per-card Archive/Delete row with
                    // explicit dp heights, like every control in a
                    // weighted/pinned row.
                    val card = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, dp(12), 0, dp(6))
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    card.addView(TextView(this@MainActivity).apply {
                        id = 71; textSize = 15f; setTextColor(TEXT)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    card.addView(TextView(this@MainActivity).apply {
                        id = 72; textSize = 12.5f; setTextColor(SUB)
                        setPadding(0, dp(2), 0, 0)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    val btns = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(8), 0, 0)
                    }
                    val arch = darkButton("Archive").apply { id = 73; textSize = 12.5f }
                    btns.addView(arch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)))
                    val del = darkButton("Delete").apply { id = 74; textSize = 12.5f }
                    btns.addView(del, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38))
                        .apply { marginStart = dp(6) })
                    card.addView(btns, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    LocaleHolder(card)
                }
                else -> MessageHolder(TextView(this@MainActivity).apply {
                    textSize = 13.5f; setTextColor(SUB)
                    setPadding(0, dp(8), 0, dp(8))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is WeatherRow.LocaleCard -> {
                    val h = holder as LocaleHolder
                    val loc = row.loc
                    h.itemView.alpha = if (loc.archived) 0.65f else 1f
                    h.name.setTextColor(if (loc.archived) SUB else TEXT)
                    h.name.text = loc.label + when {
                        loc.builtin && loc.archived -> " · Built-in · Archived"
                        loc.builtin -> " · Built-in"
                        loc.archived -> " · Archived"
                        else -> ""
                    }
                    val lines = ArrayList<String>()
                    lines.add("NWS ${loc.officeCity} (${loc.office}) · Grid ${loc.gridId}/${loc.gridX},${loc.gridY} · Zone ${loc.zone} · GOES ${loc.goesName} (${loc.goesSector}) · ${loc.lat}, ${loc.lon}")
                    if (loc.feedsStatus == "verified" && loc.feeds.isNotEmpty()) {
                        lines.add("News feeds: " + loc.feeds.joinToString(", ") { it.label } + ".")
                    } else if (loc.feeds.isNotEmpty()) {
                        lines.add("News feeds: pending — " + loc.feeds.joinToString(", ") { it.label } +
                            " verified so far; the sidebar shows this locale's weather alerts until the roster verifies at two feeds.")
                    } else {
                        lines.add("News feeds: pending — the sidebar shows this locale's weather alerts until feeds are verified.")
                    }
                    if (loc.feedNotes.isNotEmpty()) lines.add("Feed checks: " + loc.feedNotes.joinToString("; "))
                    when {
                        loc.radioLabel != null -> lines.add(loc.radioLabel + ".")
                        loc.radioInfo != null -> {
                            val ri = loc.radioInfo!!
                            lines.add("NOAA Weather Radio: " + ri.callsign + " — " + ri.site + ", " + ri.frequency + " MHz" +
                                (if (ri.same.isNotEmpty()) " (SAME " + ri.same + " for " + ri.county + " County)" else "") +
                                (if (ri.streamUrl != null) " — a stream for this transmitter is verified; the listen block is on the Weather page."
                                 else " — no verified online stream for this transmitter, so no radio block is shown for it."))
                        }
                        else -> lines.add("NOAA Weather Radio: not derived for this locale — no radio block is shown for it.")
                    }
                    if (loc.archived) {
                        lines.add(if (loc.hasFrozen)
                            "Archived — the page shows its last collected weather" +
                                (if (loc.frozenAt.isNotEmpty()) ", from ${fmtWxTime(loc.frozenAt)}" else "") + "."
                        else "Archived — no collected weather was captured before it was archived.")
                    }
                    h.sub.text = lines.joinToString("\n")
                    val showBtns = !loc.builtin
                    h.archiveBtn.visibility = if (showBtns) View.VISIBLE else View.GONE
                    h.deleteBtn.visibility = if (showBtns) View.VISIBLE else View.GONE
                    h.archiveBtn.text = if (loc.archived) "Restore" else "Archive"
                    h.archiveBtn.setOnClickListener { setWeatherLocaleArchived(loc, !loc.archived) }
                    h.deleteBtn.setOnClickListener { confirmDeleteWeatherLocale(loc) }
                }
                is WeatherRow.Message -> {
                    (holder as MessageHolder).text.text = row.text
                }
            }
        }
    }

    private fun refreshTravel() {
        if (!Credentials.hasMediaCredentials(this)) {
            travelSwipe.isRefreshing = false
            setStatus("Travel uses the ljm3.me media sign-in.", "travel")
            if (currentType == "travel") {
                renderTravel()
                showMediaSignIn(null)
            }
            return
        }
        setStatus("Loading the trip documents…", "travel")
        thread {
            try {
                val trips = Api.travelCatalog(this)
                post {
                    travelTrips = trips
                    travelLoaded = true
                    travelSwipe.isRefreshing = false
                    // The counts cover active trips only (v1.35);
                    // archived trips are named separately.
                    val active = trips.filter { !it.archived }
                    val n = active.sumOf { it.docs.size }
                    val a = trips.size - active.size
                    setStatus("$n ${if (n == 1) "document" else "documents"} filed across ${active.size} ${if (active.size == 1) "trip" else "trips"}" +
                        (if (a > 0) " · $a archived ${if (a == 1) "trip" else "trips"}" else "") + ".", "travel")
                    if (currentType == "travel") renderTravel()
                }
            } catch (e: Exception) {
                Diag.record(this, "travelCatalog", e)
                post {
                    travelSwipe.isRefreshing = false
                    if (e is Api.ApiException && e.code == 401) {
                        Credentials.clearMedia(this)
                        travelLoaded = false
                        setStatus("The media sign-in was not accepted.", "travel")
                        if (currentType == "travel") {
                            renderTravel()
                            showMediaSignIn("That media sign-in was not accepted — try again.")
                        }
                    } else {
                        setStatus("Could not load the trip documents: ${e.message}", "travel")
                        if (currentType == "travel") renderTravel()
                    }
                }
            }
        }
    }

    /** One row of the Travel RecyclerView: a trip header (with its Upload button), one filed document, or a message line. */
    sealed class TravelRow {
        data class TripHeader(val trip: Api.TravelTrip) : TravelRow()
        data class DocEntry(val trip: Api.TravelTrip, val doc: Api.TravelDoc) : TravelRow()
        data class Message(val text: String) : TravelRow()
    }

    private fun visibleTravelRows(): MutableList<TravelRow> {
        if (!travelLoaded) {
            return mutableListOf(TravelRow.Message(
                if (Credentials.hasMediaCredentials(this)) "Loading the trip documents…"
                else "Sign in with the media sign-in to see the trip documents and file new ones."))
        }
        val rows = ArrayList<TravelRow>()
        for (trip in travelTrips) {
            // Archived trips (v1.35) show only with Show Archived.
            if (trip.archived && !travelShowArchived) continue
            rows.add(TravelRow.TripHeader(trip))
            if (trip.docs.isEmpty()) {
                rows.add(TravelRow.Message("No documents filed yet."))
            } else {
                for (doc in trip.docs) rows.add(TravelRow.DocEntry(trip, doc))
            }
        }
        if (rows.isEmpty()) rows.add(TravelRow.Message(
            if (travelTrips.any { it.archived })
                "No active trips — turn on Show Archived to see the archived ones."
            else "No trips."))
        return rows
    }

    private fun renderTravel() {
        if (::travelAdapter.isInitialized) {
            travelAdapter.rows = visibleTravelRows()
            travelAdapter.notifyDataSetChanged()
        }
    }

    private fun travelHumanSize(n: Long): String {
        if (n < 0) return ""
        if (n < 1024) return "$n B"
        fun trim(x: Double): String {
            val s = String.format(java.util.Locale.US, "%.1f", x)
            return if (s.endsWith(".0")) s.dropLast(2) else s
        }
        if (n < 1024 * 1024) return trim(n / 1024.0) + " KB"
        return trim(n / (1024.0 * 1024.0)) + " MB"
    }

    /** The label the server would default to for a filename — shown pre-filled in the label prompt. */
    private fun travelDefaultLabel(fileName: String): String {
        var s = fileName.replace(Regex("\\.[A-Za-z0-9]+$"), "").replace(Regex("[-_]+"), " ").replace(Regex("\\s+"), " ").trim()
        if (s.isNotEmpty()) s = s.substring(0, 1).uppercase() + s.substring(1)
        return if (s.isEmpty()) "Document" else s
    }

    private fun launchTravelPicker(trip: Api.TravelTrip) {
        if (!Credentials.hasMediaCredentials(this)) { showMediaSignIn(null); return }
        pendingTravelTrip = trip.key
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQ_TRAVEL)
    }

    private fun onTravelFilePicked(tripKey: String, uri: Uri) {
        val trip = travelTrips.firstOrNull { it.key == tripKey }
        val name = displayName(uri) ?: "document"
        thread {
            val bytes = try {
                contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: Exception) { null }
            post {
                if (bytes == null) {
                    setStatus("Could not read the picked file.", "travel")
                    toast("Could not read the picked file.")
                    return@post
                }
                if (bytes.size > 25 * 1024 * 1024) {
                    setStatus("That file is over the 25 MB limit for trip documents.", "travel")
                    toast("That file is over the 25 MB limit for trip documents.")
                    return@post
                }
                promptTravelLabel(trip, tripKey, name, bytes)
            }
        }
    }

    private fun promptTravelLabel(trip: Api.TravelTrip?, tripKey: String, fileName: String, bytes: ByteArray) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label("“$fileName” will be filed under ${trip?.title ?: tripKey}. The label is what the Travel page and this list show; leave it as the filename's own words, or name it yourself.", 13f, SUB).apply {
            setPadding(0, 0, 0, dp(8))
        })
        val labelField = field("Document label")
        labelField.setText(travelDefaultLabel(fileName))
        col.addView(labelField)
        AlertDialog.Builder(this)
            .setTitle("File this document?")
            .setView(col)
            .setPositiveButton("Upload") { _, _ ->
                doTravelUpload(tripKey, labelField.text.toString().trim(), fileName, bytes)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun doTravelUpload(tripKey: String, label: String, fileName: String, bytes: ByteArray) {
        setStatus("Uploading $fileName…", "travel")
        thread {
            try {
                val doc = Api.travelUpload(this, tripKey, label, fileName, bytes)
                post {
                    toast("Filed: ${doc.label}")
                    refreshTravel()
                }
            } catch (e: Exception) {
                Diag.record(this, "travelUpload", e)
                post {
                    if (e is Api.ApiException && e.code == 401) {
                        Credentials.clearMedia(this)
                        setStatus("The media sign-in was not accepted.", "travel")
                        showMediaSignIn("That media sign-in was not accepted — try again.")
                    } else {
                        setStatus("Upload failed: ${e.message}", "travel")
                        toast("Upload failed — $fileName was not filed.")
                    }
                }
            }
        }
    }

    /**
     * Archive/Restore one whole trip (v1.35), from its header
     * row's button beside Upload: saves at once through POST
     * /travel/trip-archive and refetches the catalog whole. No
     * confirmation — the trip and its documents stay filed, and
     * Restore brings them back.
     */
    private fun setTravelTripArchived(trip: Api.TravelTrip, archived: Boolean) {
        if (!Credentials.hasMediaCredentials(this)) { showMediaSignIn(null); return }
        val title = if (trip.title.isNotEmpty()) trip.title else trip.key
        setStatus(if (archived) "Archiving $title…" else "Restoring $title…", "travel")
        thread {
            try {
                Api.travelArchiveTrip(this, trip.key, archived)
                post {
                    toast(if (archived) "Archived: $title" else "Restored: $title")
                    refreshTravel()
                }
            } catch (e: Exception) {
                Diag.record(this, "travelArchiveTrip", e)
                post {
                    if (e is Api.ApiException && e.code == 401) {
                        Credentials.clearMedia(this)
                        setStatus("The media sign-in was not accepted.", "travel")
                        showMediaSignIn("That media sign-in was not accepted — try again.")
                    } else {
                        setStatus("Trip not ${if (archived) "archived" else "restored"}: ${e.message}", "travel")
                        toast("Trip not changed — “$title” was not ${if (archived) "archived" else "restored"}.")
                    }
                }
            }
        }
    }

    /** Delete confirmation (v1.30), the confirmRemoveShopItem shape: the file and its catalog entry go, for good. */
    private fun confirmDeleteTravelDoc(row: TravelRow.DocEntry) {
        AlertDialog.Builder(this)
            .setTitle("Delete this document?")
            .setMessage("“${row.doc.label}” will be removed from the ${row.trip.title} trip documents — the file and its catalog entry, for good. This cannot be undone from the app.")
            .setPositiveButton("Delete") { _, _ ->
                setStatus("Deleting…", "travel")
                thread {
                    try {
                        Api.travelDelete(this, row.trip.key, row.doc.file)
                        post {
                            toast("Deleted: ${row.doc.label}")
                            refreshTravel()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "travelDelete", e)
                        post {
                            setStatus("Document not deleted: ${e.message}", "travel")
                            toast("Document not deleted — “${row.doc.label}” was not changed.")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    inner class TravelAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var rows: MutableList<TravelRow> = ArrayList()

        inner class TripHolder(v: View) : RecyclerView.ViewHolder(v) {
            val title: TextView = v.findViewById(51)
            val sub: TextView = v.findViewById(52)
            val uploadBtn: Button = v.findViewById(53)
            val archiveBtn: Button = v.findViewById(57)
        }

        inner class DocHolder(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(54)
            val sub: TextView = v.findViewById(55)
            val delBtn: Button = v.findViewById(56)
        }

        inner class MessageHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is TravelRow.TripHeader -> 0
            is TravelRow.DocEntry -> 1
            is TravelRow.Message -> 2
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return when (viewType) {
                0 -> {
                    // A trip header: the trip's title and route line
                    // stacked at the left, the trip's Upload button
                    // at the right with an explicit dp height, like
                    // every control in a weighted/pinned row.
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(12), 0, dp(6))
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    val texts = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    texts.addView(TextView(this@MainActivity).apply {
                        id = 51; textSize = 15f; setTextColor(GOLD)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    texts.addView(TextView(this@MainActivity).apply {
                        id = 52; textSize = 12.5f; setTextColor(SUB)
                        setPadding(0, dp(2), 0, 0)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val up = goldButton("Upload").apply { id = 53; textSize = 12.5f }
                    row.addView(up, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)))
                    // Archive/Restore (v1.35) beside Upload, copied
                    // whole from it — dark instead of gold, same
                    // text size, wrap width, explicit dp(38) height.
                    val arch = darkButton("Archive").apply { id = 57; textSize = 12.5f }
                    row.addView(arch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38))
                        .apply { marginStart = dp(6) })
                    TripHolder(row)
                }
                1 -> {
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(8), dp(6), dp(8))
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    val texts = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    texts.addView(TextView(this@MainActivity).apply {
                        id = 54; textSize = 14.5f; setTextColor(TEXT)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    texts.addView(TextView(this@MainActivity).apply {
                        id = 55; textSize = 12.5f; setTextColor(SUB)
                        setPadding(0, dp(2), 0, 0)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val del = darkButton("Delete").apply { id = 56; textSize = 12.5f }
                    row.addView(del, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)))
                    DocHolder(row)
                }
                else -> MessageHolder(TextView(this@MainActivity).apply {
                    textSize = 13.5f; setTextColor(SUB)
                    setPadding(0, dp(8), 0, dp(8))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is TravelRow.TripHeader -> {
                    val h = holder as TripHolder
                    // Archived (v1.35): badged in the sub-line and
                    // muted; reset on every bind for recycled
                    // holders.
                    h.itemView.alpha = if (row.trip.archived) 0.65f else 1f
                    h.title.setTextColor(if (row.trip.archived) SUB else GOLD)
                    h.title.text = if (row.trip.title.isNotEmpty()) row.trip.title else row.trip.key
                    val bits = ArrayList<String>()
                    if (row.trip.archived) bits.add("Archived")
                    if (row.trip.route.isNotEmpty()) bits.add(row.trip.route)
                    if (row.trip.dates.isNotEmpty()) bits.add(row.trip.dates)
                    if (row.trip.confirmation.isNotEmpty()) bits.add("Confirmation " + row.trip.confirmation)
                    h.sub.text = bits.joinToString(" · ")
                    h.uploadBtn.setOnClickListener { launchTravelPicker(row.trip) }
                    h.archiveBtn.text = if (row.trip.archived) "Restore" else "Archive"
                    h.archiveBtn.setOnClickListener {
                        setTravelTripArchived(row.trip, !row.trip.archived)
                    }
                }
                is TravelRow.DocEntry -> {
                    val h = holder as DocHolder
                    // An archived trip's documents mute with it.
                    h.itemView.alpha = if (row.trip.archived) 0.65f else 1f
                    h.name.setTextColor(if (row.trip.archived) SUB else TEXT)
                    h.name.text = row.doc.label
                    val bits = ArrayList<String>()
                    if (row.doc.note.isNotEmpty()) bits.add(row.doc.note)
                    val sz = travelHumanSize(row.doc.size)
                    if (sz.isNotEmpty()) bits.add(sz)
                    bits.add(row.doc.file)
                    h.sub.text = bits.joinToString(" · ")
                    h.delBtn.setOnClickListener { confirmDeleteTravelDoc(row) }
                }
                is TravelRow.Message -> {
                    (holder as MessageHolder).text.text = row.text
                }
            }
        }
    }

    // The catalog and the gift saves ride the MEDIA sign-in (the
    // Worker's mediaGate), not the dashboard sign-in the rest of
    // the app uses: the first visit prompts for it, and it is kept
    // in the same Credentials store. Toggling a switch saves at
    // once (POST /shopping/gift); there is no local order and no
    // Save Order on this tab.

    private fun refreshShopping() {
        if (!Credentials.hasMediaCredentials(this)) {
            shopSwipe.isRefreshing = false
            setStatus("Shopping uses the ljm3.me media sign-in.", "shopping")
            if (currentType == "shopping") {
                renderShopping()
                showMediaSignIn(null)
            }
            return
        }
        setStatus("Loading the shopping list…", "shopping")
        thread {
            try {
                val people = Api.shoppingCatalog(this)
                post {
                    shopPeople = people
                    shopLoaded = true
                    shopSwipe.isRefreshing = false
                    // v1.27: the header counts carry the full
                    // enumeration — every numbered item plus its
                    // lettered points. v1.28: the registry count
                    // follows effective membership — a gift item
                    // counts itself plus ALL its points; an
                    // unflagged item counts only its flagged
                    // points (components carry their own flags).
                    // v1.35: the counts exclude archived items (and
                    // purchased points, which are bought and off
                    // the active list); the registry count also
                    // excludes purchased items and points. Archived
                    // items are named separately when any exist.
                    val total = people.sumOf { p -> p.sections.sumOf { s -> s.items
                        .filter { !it.archived }
                        .sumOf { 1 + it.points.count { pt -> !pt.archived } } } }
                    val gifts = people.sumOf { p -> p.sections.sumOf { s -> s.items
                        .filter { !it.archived && !it.purchased }
                        .sumOf {
                            if (it.gift) 1 + it.points.count { pt -> !pt.purchased && !pt.archived }
                            else it.points.count { pt -> pt.gift && !pt.purchased && !pt.archived } } } }
                    val archivedN = people.sumOf { p -> p.sections.sumOf { s -> s.items.sumOf {
                        if (it.archived) 1 else it.points.count { pt -> pt.archived } } } }
                    setStatus("$total items on the shopping list · $gifts on the Gift Registry" +
                        (if (archivedN > 0) " · $archivedN archived" else "") + ".", "shopping")
                    if (currentType == "shopping") renderShopping()
                }
            } catch (e: Exception) {
                Diag.record(this, "shoppingCatalog", e)
                post {
                    shopSwipe.isRefreshing = false
                    if (e is Api.ApiException && e.code == 401) {
                        // The stored media sign-in is wrong (or was
                        // changed server-side): drop it and prompt
                        // again rather than failing silently.
                        Credentials.clearMedia(this)
                        shopLoaded = false
                        setStatus("The media sign-in was not accepted.", "shopping")
                        if (currentType == "shopping") {
                            renderShopping()
                            showMediaSignIn("That media sign-in was not accepted — try again.")
                        }
                    } else {
                        setStatus("Could not load the shopping list: ${e.message}", "shopping")
                        if (currentType == "shopping") renderShopping()
                    }
                }
            }
        }
    }

    /**
     * The media sign-in prompt (v1.25): the Shopping tab's own
     * sign-in, because the media pages' credentials are separate
     * from the dashboard's by design. Shown on the first Shopping
     * visit and again after a 401; never more than one at a time.
     */
    private fun showMediaSignIn(error: String?) {
        if (mediaPromptShowing) return
        mediaPromptShowing = true
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label("The shopping list, commute routes, and travel documents use the ljm3.me media sign-in — the separate sign-in for the media pages — not the dashboard sign-in this app opened with.", 13f, SUB).apply {
            setPadding(0, 0, 0, dp(8))
        })
        if (error != null) {
            col.addView(label(error, 13f, Color.rgb(255, 154, 138)).apply {
                setPadding(0, 0, 0, dp(8))
            })
        }
        val user = field("Media username")
        val pass = field("Media password", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        col.addView(user)
        col.addView(pass)
        AlertDialog.Builder(this)
            .setTitle("Media Sign In")
            .setView(col)
            .setPositiveButton("Sign In") { _, _ ->
                val u = user.text.toString().trim()
                val p = pass.text.toString()
                if (u.isEmpty() || p.isEmpty()) {
                    toast("Enter both the media username and the media password.")
                    return@setPositiveButton
                }
                Credentials.saveMedia(this, u, p)
                refreshShopping()
                if (currentType == "commute") refreshCommute()
                if (currentType == "travel") refreshTravel()
            }
            .setNegativeButton("Cancel") { _, _ ->
                when (currentType) {
                    "commute" -> setStatus("Commute needs the media sign-in.", "commute")
                    "travel" -> setStatus("Travel needs the media sign-in.", "travel")
                    else -> setStatus("Shopping needs the media sign-in.", "shopping")
                }
            }
            .setOnDismissListener { mediaPromptShowing = false }
            .show()
    }

    /** One row of the Shopping RecyclerView: a person header, a section header, an item, one of an item's lettered points, or a message line. */
    sealed class ShopRow {
        data class PersonHeader(val name: String) : ShopRow()
        data class SectionHeader(val name: String) : ShopRow()
        data class Entry(val person: String, val section: Api.ShopSection, val item: Api.ShopItem,
                         val number: Int) : ShopRow()
        data class PointEntry(val person: String, val section: Api.ShopSection, val item: Api.ShopItem,
                              val index: Int, val point: Api.ShopPoint) : ShopRow()
        // v1.28: the tertiary level as rows of its own — one
        // bulleted source under its parent (pointIndex -1 for the
        // item's own sources, else the point's index), and the
        // quiet Add rows that sit at each parent.
        data class SourceEntry(val person: String, val section: Api.ShopSection, val item: Api.ShopItem,
                               val pointIndex: Int, val sourceIndex: Int,
                               val source: Api.ShopSource) : ShopRow()
        data class Message(val text: String) : ShopRow()
    }

    /**
     * Resolves the current selection to a display row built from
     * the LOADED catalog (v1.28), or null when there is no
     * selection or the node no longer exists. The action bar and
     * its enabled state both read through here, so they can never
     * act on a stale node.
     */
    private fun shopSelTarget(): ShopRow? {
        val sel = shopSel ?: return null
        val person = shopPeople.firstOrNull { it.name == sel.person } ?: return null
        val section = person.sections.firstOrNull { it.id == sel.sectionId } ?: return null
        val ix = section.items.indexOfFirst { it.name == sel.itemName }
        if (ix < 0) return null
        val item = section.items[ix]
        return when (sel.kind) {
            "item" -> ShopRow.Entry(sel.person, section, item, ix + 1)
            "point" -> item.points.getOrNull(sel.pointIndex)?.let {
                ShopRow.PointEntry(sel.person, section, item, sel.pointIndex, it) }
            "source" -> {
                val srcs = if (sel.pointIndex >= 0) {
                    item.points.getOrNull(sel.pointIndex)?.sources ?: return null
                } else item.sources
                srcs.getOrNull(sel.sourceIndex)?.let {
                    ShopRow.SourceEntry(sel.person, section, item, sel.pointIndex, sel.sourceIndex, it) }
            }
            else -> null
        }
    }

    /**
     * The action bar's enabled state (v1.28), mirroring
     * updateRename's rule: Add Point, Add Source, Edit, and Remove
     * act on the selection and stay disabled (alpha 0.45) until
     * one exists; Add Item is always live. The archive row
     * (v1.35) follows the same rule at its own levels:
     * Archive/Restore acts on a selected item, Purchased ("I
     * bought this" / "Unmark Purchased") on a selected item or
     * point; each button names the action it will take.
     */
    private fun updateShopActions() {
        if (!::shopEditBtn.isInitialized) return
        val target = shopSelTarget()
        val has = target != null
        for (b in listOf(shopAddPointBtn, shopAddSourceBtn, shopEditBtn, shopRemoveBtn)) {
            b.isEnabled = has
            b.alpha = if (has) 1f else 0.45f
        }
        val archivedSel: Boolean? = when (target) {
            is ShopRow.Entry -> target.item.archived
            is ShopRow.PointEntry -> target.point.archived
            else -> null
        }
        shopArchiveBtn.isEnabled = archivedSel != null
        shopArchiveBtn.alpha = if (archivedSel != null) 1f else 0.45f
        shopArchiveBtn.text = if (archivedSel == true) "Restore" else "Archive"
        val purchased: Boolean? = when (target) {
            is ShopRow.Entry -> target.item.purchased
            is ShopRow.PointEntry -> target.point.purchased
            else -> null
        }
        shopPurchasedBtn.isEnabled = purchased != null
        shopPurchasedBtn.alpha = if (purchased != null) 1f else 0.45f
        shopPurchasedBtn.text = if (purchased == true) "Unmark Purchased" else "I bought this"
    }

    /**
     * The Shopping display rows for the loaded catalog. People keep
     * the catalog's order (John Manganiello, then Lisa Manganiello);
     * with the Gift Registry filter on, only flagged items show and
     * a person or section with none is not shown at all. Filtering
     * never mutates the catalog.
     * The outline (v1.27) mirrors the Shopping page: items are
     * numbered within their person/section block (the block as
     * shown, so the registry view numbers its own block, as the
     * page's registry view does) and each item's points follow it
     * as lettered rows.
     */
    private fun visibleShopRows(): MutableList<ShopRow> {
        if (!shopLoaded) {
            return mutableListOf(ShopRow.Message(
                if (Credentials.hasMediaCredentials(this)) "Loading the shopping list…"
                else "Sign in with the media sign-in to see the shopping list and manage the Gift Registry."))
        }
        val rows = ArrayList<ShopRow>()
        var shown = 0
        for (person in shopPeople) {
            val personRows = ArrayList<ShopRow>()
            for (section in person.sections) {
                // Archived items (v1.35) show only with Show
                // Archived. The registry filter follows effective
                // membership (v1.28) — an item shows when its own
                // flag is set OR any of its points is flagged —
                // and excludes purchased items and points, which
                // are off the registry once bought. (The strict
                // point-only projection is the public registry's;
                // this management filter shows the item whole.)
                val visible = section.items.filter { item ->
                    (shopShowArchived || !item.archived) &&
                        (!shopGiftOnly ||
                            (!item.purchased &&
                                (item.gift || item.points.any { p -> p.gift && !p.purchased && !p.archived })))
                }
                if (visible.isEmpty()) continue
                personRows.add(ShopRow.SectionHeader(section.name))
                visible.forEachIndexed { ix, item ->
                    personRows.add(ShopRow.Entry(person.name, section, item, ix + 1))
                    // v1.28: the full outline under the item, in
                    // the Shopping page's order — each point with
                    // its own bulleted sources beneath it, then the
                    // item's own bulleted sources. Rows are
                    // selectable; the action bar acts on the
                    // selection (no per-row Add rows any more).
                    // A purchased point (v1.35) is bought and off
                    // the active list: it (and its sources) shows
                    // only with Show Archived, badged — unless its
                    // item is archived and already showing whole.
                    item.points.forEachIndexed { pi, pt ->
                        if (pt.archived && !shopShowArchived) return@forEachIndexed
                        personRows.add(ShopRow.PointEntry(person.name, section, item, pi, pt))
                        pt.sources.forEachIndexed { si, src ->
                            personRows.add(ShopRow.SourceEntry(person.name, section, item, pi, si, src))
                        }
                    }
                    item.sources.forEachIndexed { si, src ->
                        personRows.add(ShopRow.SourceEntry(person.name, section, item, -1, si, src))
                    }
                    shown++
                }
            }
            if (personRows.isNotEmpty()) {
                rows.add(ShopRow.PersonHeader(person.name))
                rows.addAll(personRows)
            }
        }
        if (shown == 0) {
            val anyArchived = shopPeople.any { p -> p.sections.any { s ->
                s.items.any { it.archived } } }
            return mutableListOf(ShopRow.Message(when {
                shopGiftOnly -> "No gift items selected yet — turn off the Gift Registry filter and flip an item's Gift switch to add it."
                anyArchived && !shopShowArchived ->
                    "Nothing active on the shopping list — turn on Show Archived to see the archived items."
                else -> "The shopping list is empty."
            }))
        }
        return rows
    }

    private fun renderShopping() {
        // A selection whose node is gone (removed, renamed) clears
        // rather than pointing at whatever now sits in its place.
        // So does one the archive view now hides (v1.35): an item
        // just archived (or a point just marked purchased) with
        // Show Archived off leaves the list, and the action bars
        // must not keep acting on a row that is not shown.
        val target = shopSelTarget()
        if (shopSel != null && (target == null || (!shopShowArchived && when (target) {
                is ShopRow.Entry -> target.item.archived
                is ShopRow.PointEntry -> target.item.archived || target.point.archived
                is ShopRow.SourceEntry -> target.item.archived ||
                    (target.pointIndex >= 0 &&
                        target.item.points.getOrNull(target.pointIndex)?.archived == true)
                else -> false
            }))) shopSel = null
        if (::shoppingAdapter.isInitialized) {
            shoppingAdapter.rows = visibleShopRows()
            shoppingAdapter.notifyDataSetChanged()
        }
        updateShopActions()
    }

    /**
     * One Gift switch flip (v1.25): the save goes out at once and
     * the local flag follows the SERVER's answer — on success the
     * item's flag is updated (and, with the registry filter on, the
     * list re-renders so a removed item leaves the registry view);
     * on failure the list re-renders from the unchanged flag, which
     * reverts the switch, and the failure is both toasted and put
     * on the status line. A second flip of the same item while its
     * save is in flight is ignored (the switch renders disabled).
     */
    private fun toggleGift(row: ShopRow.Entry, gift: Boolean) {
        val item = row.item
        val key = "${row.person}|${row.section.id}|${item.name}"
        if (!shopGiftSaving.add(key)) return
        renderShopping()
        setStatus(
            if (gift) "Adding \u201C${item.name}\u201D to the Gift Registry…"
            else "Removing \u201C${item.name}\u201D from the Gift Registry…", "shopping")
        thread {
            try {
                Api.shoppingSetGift(this, row.person, row.section.id, item.name, gift)
                post {
                    shopGiftSaving.remove(key)
                    item.gift = gift
                    setStatus(
                        if (gift) "\u201C${item.name}\u201D is on the Gift Registry."
                        else "\u201C${item.name}\u201D is off the Gift Registry.", "shopping")
                    if (currentType == "shopping") renderShopping()
                }
            } catch (e: Exception) {
                Diag.record(this, "shoppingGift", e)
                post {
                    shopGiftSaving.remove(key)
                    setStatus("Gift Registry update failed: ${e.message}", "shopping")
                    toast("Could not update the Gift Registry — \u201C${item.name}\u201D was not changed.")
                    if (currentType == "shopping") renderShopping()
                }
            }
        }
    }

    /**
     * The component-level gift toggle (v1.28, Luddy 2026-11-30:
     * "gift flags on the component level, as well") — toggleGift
     * one level down. The switch flips the POINT's own flag through
     * POST /shopping/gift with the point's index; the in-flight key
     * carries the index so a point's save never blocks its item's.
     * Same contract as the item toggle: success updates the flag in
     * place and re-renders; failure re-renders from the unchanged
     * flag, which reverts the switch.
     */
    private fun togglePointGift(row: ShopRow.PointEntry, gift: Boolean) {
        val point = row.point
        val letter = 'A' + row.index
        val key = "${row.person}|${row.section.id}|${row.item.name}#${row.index}"
        if (!shopGiftSaving.add(key)) return
        renderShopping()
        setStatus(
            if (gift) "Adding point $letter of \u201C${row.item.name}\u201D to the Gift Registry…"
            else "Removing point $letter of \u201C${row.item.name}\u201D from the Gift Registry…", "shopping")
        thread {
            try {
                Api.shoppingSetPointGift(this, row.person, row.section.id, row.item.name, row.index, gift)
                post {
                    shopGiftSaving.remove(key)
                    point.gift = gift
                    setStatus(
                        if (gift) "Point $letter of \u201C${row.item.name}\u201D is on the Gift Registry."
                        else "Point $letter of \u201C${row.item.name}\u201D is off the Gift Registry.", "shopping")
                    if (currentType == "shopping") renderShopping()
                }
            } catch (e: Exception) {
                Diag.record(this, "shoppingPointGift", e)
                post {
                    shopGiftSaving.remove(key)
                    setStatus("Gift Registry update failed: ${e.message}", "shopping")
                    toast("Could not update the Gift Registry — point $letter of \u201C${row.item.name}\u201D was not changed.")
                    if (currentType == "shopping") renderShopping()
                }
            }
        }
    }


    /**
     * Archive/Restore and Purchased (v1.35), the archive row's
     * actions. Each is one lean POST /shopping/items update —
     * the item's own fields at their current values, the
     * sources/points arrays omitted so the Worker preserves the
     * outline — carrying both flags explicitly: Restore
     * (archived=false) keeps Purchased as it stands, un-marking
     * Purchased leaves the item archived, and marking Purchased
     * archives it (server-side, and sent archived=true here so
     * the end state is the same either way). The checked-off
     * strikethrough is a separate mark and is never touched.
     * No confirmation: every one of these is reversible from
     * the archived view. The tab refetches the catalog whole,
     * so what shows is always the server's answer.
     */
    private fun setShopItemArchived(row: ShopRow.Entry, archived: Boolean) {
        val item = row.item
        setStatus(
            if (archived) "Archiving “${item.name}”…" else "Restoring “${item.name}”…",
            "shopping")
        thread {
            try {
                Api.shoppingSaveItem(this, "update", row.person, row.section.id, item.name,
                    null, item.name, item.quantity, item.notes,
                    item.gift, row.section.id, null, null,
                    archived = archived, purchased = item.purchased)
                post {
                    toast(if (archived) "Archived: ${item.name}" else "Restored: ${item.name}")
                    refreshShopping()
                }
            } catch (e: Exception) {
                Diag.record(this, "shoppingArchiveItem", e)
                post {
                    setStatus("Item not ${if (archived) "archived" else "restored"}: ${e.message}", "shopping")
                    toast("Item not changed — “${item.name}” was not ${if (archived) "archived" else "restored"}.")
                }
            }
        }
    }

    /** "I bought this" on an item (and its un-mark): purchased archives it; un-marking leaves it archived. */
    private fun setShopItemPurchased(row: ShopRow.Entry, purchased: Boolean) {
        val item = row.item
        setStatus(
            if (purchased) "Marking “${item.name}” purchased…" else "Un-marking “${item.name}” purchased…",
            "shopping")
        thread {
            try {
                Api.shoppingSaveItem(this, "update", row.person, row.section.id, item.name,
                    null, item.name, item.quantity, item.notes,
                    item.gift, row.section.id, null, null,
                    archived = if (purchased) true else item.archived,
                    purchased = purchased)
                post {
                    toast(if (purchased) "Purchased: ${item.name} — archived."
                          else "“${item.name}” is no longer marked purchased.")
                    refreshShopping()
                }
            } catch (e: Exception) {
                Diag.record(this, "shoppingPurchasedItem", e)
                post {
                    setStatus("Purchased mark not saved: ${e.message}", "shopping")
                    toast("Item not changed — “${item.name}” was not updated.")
                }
            }
        }
    }

    /**
     * "I bought this" on one lettered point: the item update
     * carries its full points array with only this point's
     * purchased flag changed (sources, gift flags, and the
     * item's own archived/purchased flags ride through as
     * loaded). A purchased point leaves the active list and
     * shows badged under Show Archived, where it can be
     * un-marked the same way.
     */
    private fun setShopPointPurchased(row: ShopRow.PointEntry, purchased: Boolean) {
        val item = row.item
        val letter = 'A' + row.index
        val newPoints = item.points.mapIndexed { i, pt ->
            if (i != row.index) pt
            else Api.ShopPoint(pt.text, pt.sources, pt.gift, purchased,
                archived = if (purchased) true else pt.archived)
        }
        setStatus(
            if (purchased) "Marking point $letter of “${item.name}” purchased…"
            else "Un-marking point $letter of “${item.name}” purchased…", "shopping")
        thread {
            try {
                Api.shoppingSaveItem(this, "update", row.person, row.section.id, item.name,
                    null, item.name, item.quantity, item.notes,
                    item.gift, row.section.id, null, newPoints,
                    archived = item.archived, purchased = item.purchased)
                post {
                    toast(if (purchased) "Purchased: point $letter of ${item.name} — archived."
                          else "Point $letter of “${item.name}” is no longer marked purchased.")
                    refreshShopping()
                }
            } catch (e: Exception) {
                Diag.record(this, "shoppingPurchasedPoint", e)
                post {
                    setStatus("Purchased mark not saved: ${e.message}", "shopping")
                    toast("Point not changed — “${item.name}” was not updated.")
                }
            }
        }
    }

    /** Archive/Restore one lettered point, mirroring the item action. */
    private fun setShopPointArchived(row: ShopRow.PointEntry, archived: Boolean) {
        val item = row.item
        val letter = 'A' + row.index
        val newPoints = item.points.mapIndexed { i, pt ->
            if (i != row.index) pt
            else Api.ShopPoint(pt.text, pt.sources, pt.gift, pt.purchased, archived)
        }
        setStatus(
            if (archived) "Archiving point $letter of “${item.name}”…"
            else "Restoring point $letter of “${item.name}”…", "shopping")
        thread {
            try {
                Api.shoppingSaveItem(this, "update", row.person, row.section.id, item.name,
                    null, item.name, item.quantity, item.notes,
                    item.gift, row.section.id, null, newPoints,
                    archived = item.archived, purchased = item.purchased)
                post {
                    toast(if (archived) "Archived: point $letter of ${item.name}"
                          else "Restored: point $letter of ${item.name}")
                    refreshShopping()
                }
            } catch (e: Exception) {
                Diag.record(this, "shoppingArchivePoint", e)
                post {
                    setStatus("Point not ${if (archived) "archived" else "restored"}: ${e.message}", "shopping")
                    toast("Point not changed — “${item.name}” was not updated.")
                }
            }
        }
    }

    // ------------------------------------------------------------ shopping item management (v1.26)
    // Add / Edit / Remove for catalog items (Luddy, 2026-11-30),
    // alongside the Gift Registry controls above — the Gift switch,
    // the "Gift Registry only" filter, and everything gift-related
    // stay exactly as v1.25 left them. Saves POST /shopping/items
    // behind the same media sign-in as the gift calls; the Worker
    // rewrites the R2 catalog and its items-state overlay, and the
    // tab then refetches the catalog whole, so what shows is always
    // the server's answer.
    // v1.27: the tab renders the Shopping page's outline — items
    // numbered within their person/section block, each item's
    // points lettered beneath it — and the header counts carry the
    // full enumeration, points included.
    // v1.28 (Luddy, 2026-11-30, later still): first every level of
    // the hierarchy carried the same options in place; then, the
    // same day, Luddy redirected the design to match the other
    // tabs — select-then-act. ONE action bar at the top of the
    // panel (Add Item, Add Point, Add Source, Edit, Remove) acts
    // on the selected node; rows carry no buttons except the Gift
    // switches at the right edge of item and point rows; the list
    // is lean (a source row is the retailer's name only) and the
    // forms carry no source editor — the item form is the item's
    // own fields, the point form its text, and a source is
    // stipulated one at a time through Add Source / Edit. Point
    // removal keeps the notes-rebuild rule (op "remove-point");
    // source removal uses op "remove-source".

    /** One editable purchase-source block (the single-source form). */
    private class ShopSourceFields(val box: LinearLayout, val retailer: EditText,
                                   val title: EditText, val price: EditText, val url: EditText)

    private fun shopSourceFields(src: Api.ShopSource?): ShopSourceFields {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val r = field("Retailer").apply { setText(src?.retailer ?: "") }
        val t = field("Title").apply { setText(src?.title ?: "") }
        val pr = field("Price").apply { setText(src?.price ?: "") }
        val u = field("Address (URL)").apply { setText(src?.url ?: "") }
        box.addView(r); box.addView(t); box.addView(pr); box.addView(u)
        return ShopSourceFields(box, r, t, pr, u)
    }

    /**
     * The Add Item form (editRow == null) and the Edit Item form
     * (v1.26; lean since the v1.28 select-then-act redesign). The
     * form carries the item's own fields only \u2014 name, quantity,
     * notes, and its person/section placement. Points and sources
     * are managed from the action bar on the selection, never
     * inside this form, and the save sends neither key, so the
     * Worker preserves the stored outline exactly; the gift flag
     * rides at its current value (the rows' Gift switches own it).
     * Add defaults its person/section from the selection when
     * there is one (defPerson / defSectionId). Validation keeps
     * the dialog open (the positive button is rewired on show, the
     * same care the page's modal takes); a server failure toasts
     * and leaves the loaded catalog untouched.
     */
    private fun showShopItemDialog(editRow: ShopRow.Entry?, defPerson: String? = null,
                                   defSectionId: String? = null) {
        val editing = editRow != null
        val item = editRow?.item
        val pointed = item?.points?.isNotEmpty() == true
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label(
            if (editing) "Change any part of this item and save it all at once. Picking a different section moves it there."
            else "The item goes on the Shopping page right away, under the person and section you choose.", 13f, SUB).apply {
            setPadding(0, 0, 0, dp(8))
        })
        var personSpinner: Spinner? = null
        if (!editing) {
            col.addView(label("Person", 13f, SUB))
            personSpinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                    shopPeople.map { it.name })
                val dpIx = shopPeople.indexOfFirst { it.name == defPerson }
                if (dpIx >= 0) setSelection(dpIx)
            }
            col.addView(personSpinner)
        }
        col.addView(label("Section", 13f, SUB))
        val sectionSpinner = Spinner(this)
        fun fillSections() {
            val pn = if (editing) editRow!!.person else shopPeople[personSpinner!!.selectedItemPosition].name
            val secs = shopPeople.firstOrNull { it.name == pn }?.sections ?: emptyList()
            sectionSpinner.adapter = ArrayAdapter(this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item, secs.map { it.name })
            val want = if (editing) editRow!!.section.id else defSectionId
            val ix = secs.indexOfFirst { it.id == want }
            if (ix >= 0) sectionSpinner.setSelection(ix)
        }
        col.addView(sectionSpinner)
        personSpinner?.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) { fillSections() }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        fillSections()
        val nameF = field("Name").apply { setText(item?.name ?: "") }
        val qtyF = field("Quantity").apply { setText(item?.quantity ?: "") }
        col.addView(nameF); col.addView(qtyF)
        // A pointed item's note is built from its points (the
        // Worker derives it), so the Notes field steps aside for
        // one \u2014 its points are edited from the list, not here.
        val notesF: EditText? = if (pointed) {
            col.addView(label("The note on the Shopping page is built from this item's points.", 12.5f, SUB).apply {
                setPadding(0, dp(6), 0, 0)
            })
            null
        } else {
            field("Notes").apply { setText(item?.notes ?: "") }.also { col.addView(it) }
        }
        val scroll = ScrollView(this).apply { addView(col) }
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (editing) "Edit Item" else "Add Item")
            .setView(scroll)
            .setPositiveButton(if (editing) "Save" else "Add Item", null)
            .setNegativeButton("Cancel", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val nm = nameF.text.toString().trim()
                if (nm.isEmpty()) { toast("A name is required."); return@setOnClickListener }
                val pn = if (editing) editRow!!.person else shopPeople[personSpinner!!.selectedItemPosition].name
                val secs = shopPeople.firstOrNull { it.name == pn }?.sections ?: emptyList()
                val dest = secs.getOrNull(sectionSpinner.selectedItemPosition)
                if (dest == null) { toast("Choose a section."); return@setOnClickListener }
                val notes = notesF?.text?.toString()?.trim() ?: (item?.notes ?: "")
                dlg.dismiss()
                setStatus("Saving\u2026", "shopping")
                thread {
                    try {
                        if (editing) {
                            Api.shoppingSaveItem(this, "update", pn, editRow!!.section.id, editRow.item.name,
                                if (nm != editRow.item.name) nm else null,
                                nm, qtyF.text.toString().trim(), notes,
                                editRow.item.gift, dest.id, null, null,
                                archived = editRow.item.archived,
                                purchased = editRow.item.purchased)
                        } else {
                            Api.shoppingSaveItem(this, "add", pn, dest.id, "",
                                null, nm, qtyF.text.toString().trim(), notes,
                                false, dest.id, null, null,
                                archived = false, purchased = false)
                        }
                        post {
                            toast(if (editing) "Saved: $nm" else "Added: $nm")
                            refreshShopping()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "shoppingSaveItem", e)
                        post {
                            setStatus("Item not saved: ${e.message}", "shopping")
                            toast("Item not saved \u2014 \u201c$nm\u201d was not changed.")
                        }
                    }
                }
            }
        }
        dlg.show()
    }

    /** Remove confirmation (v1.26), the confirmDeleteLink shape. */
    private fun confirmRemoveShopItem(row: ShopRow.Entry) {
        AlertDialog.Builder(this)
            .setTitle("Remove this item?")
            .setMessage("“${row.item.name}” will be removed from the Shopping list and from the Shopping page. This cannot be undone from the app.")
            .setPositiveButton("Remove") { _, _ ->
                setStatus("Removing…", "shopping")
                thread {
                    try {
                        Api.shoppingRemoveItem(this, row.person, row.section.id, row.item.name)
                        post {
                            toast("Removed: ${row.item.name}")
                            refreshShopping()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "shoppingRemoveItem", e)
                        post {
                            setStatus("Item not removed: ${e.message}", "shopping")
                            toast("Item not removed — “${row.item.name}” was not changed.")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Point removal confirmation (v1.27), the confirmRemoveShopItem
     * shape: one lettered component comes off its item — the item
     * and its other points stay — and the tab refetches the catalog
     * whole, so the letters re-flow from the server's answer.
     */
    private fun confirmRemoveShopPoint(row: ShopRow.PointEntry) {
        val letter = 'A' + row.index
        AlertDialog.Builder(this)
            .setTitle("Remove this point?")
            .setMessage("Point $letter of “${row.item.name}” — “${row.point.text}” — will be removed from the Shopping list. The item and its other points stay.")
            .setPositiveButton("Remove") { _, _ ->
                setStatus("Removing…", "shopping")
                thread {
                    try {
                        Api.shoppingRemovePoint(this, row.person, row.section.id, row.item.name, row.index)
                        post {
                            toast("Removed point $letter of ${row.item.name}")
                            refreshShopping()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "shoppingRemovePoint", e)
                        post {
                            setStatus("Point not removed: ${e.message}", "shopping")
                            toast("Point not removed — “${row.item.name}” was not changed.")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------ every level's options (v1.28)
    // Luddy, 2026-11-30 (1:05 PM ET): "where secondary or tertiary
    // items exist in the hierarchy, all of the same options should
    // remain available for those." A point now opens its own editor
    // from its list row (below), a source opens its own editor from
    // its bulleted row, Add Point / Add Source sit at their parents
    // in the list, and a source comes off with op "remove-source".
    // A point or source saved from its own editor POSTs the item's
    // update with the full points/sources arrays, only the target
    // changed — the same save Api.shoppingSaveItem already makes —
    // so nothing outside the target moves. The Gift switch and the
    // "Gift Registry only" filter stay exactly where they were.

    /**
     * One point's own editor (v1.28): the action bar's Edit on a
     * selected point, or its Add Point on a selected item (or a
     * point/source of that item; index == null). The form carries
     * the point's TEXT only \u2014 a point's sources are stipulated
     * through Add Source / Edit on the selection, never inside
     * this form. The save sends the item's full points array with
     * only this point's text changed (or the new point appended);
     * every point object \u2014 this one's sources and gift flag
     * included \u2014 rides through as loaded, and the item's own
     * sources key is omitted so the Worker preserves them.
     */
    private fun showShopPointDialog(person: String, section: Api.ShopSection, item: Api.ShopItem, index: Int?) {
        val adding = index == null
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label(
            if (adding) "A new point goes under \u201c${item.name}\u201d, lettered after its current points."
            else "Point ${'A' + index!!} of \u201c${item.name}\u201d \u2014 its text. Its sources stay as they are; change them from the list.",
            13f, SUB).apply { setPadding(0, 0, 0, dp(8)) })
        val textF = field("Point").apply { setText(if (adding) "" else item.points[index!!].text) }
        col.addView(textF)
        val scroll = ScrollView(this).apply { addView(col) }
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (adding) "Add Point" else "Edit Point")
            .setView(scroll)
            .setPositiveButton(if (adding) "Add Point" else "Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val txt = textF.text.toString().trim()
                if (txt.isEmpty()) { toast("A point needs its text."); return@setOnClickListener }
                val newPoints = item.points.toMutableList()
                if (adding) {
                    newPoints.add(Api.ShopPoint(txt))
                } else {
                    val old = newPoints[index!!]
                    newPoints[index] = Api.ShopPoint(txt, old.sources, old.gift, old.purchased, old.archived)
                }
                dlg.dismiss()
                setStatus("Saving\u2026", "shopping")
                thread {
                    try {
                        Api.shoppingSaveItem(this, "update", person, section.id, item.name,
                            null, item.name, item.quantity, item.notes,
                            item.gift, section.id, null, newPoints,
                            archived = item.archived, purchased = item.purchased)
                        post {
                            toast(if (adding) "Point added to ${item.name}" else "Point saved on ${item.name}")
                            refreshShopping()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "shoppingSavePoint", e)
                        post {
                            setStatus("Point not saved: ${e.message}", "shopping")
                            toast("Point not saved \u2014 \u201c${item.name}\u201d was not changed.")
                        }
                    }
                }
            }
        }
        dlg.show()
    }

    /**
     * One source's own editor (v1.28): the action bar's Edit on a
     * selected source, or its Add Source on a selected item or
     * point (sourceIndex == null) — under an item
     * (pointIndex -1) and under a point alike. The save sends the
     * parent's full array with only this source changed or
     * appended: the item's sources, or the item's points with only
     * the target point's sources touched.
     */
    private fun showShopSourceDialog(person: String, section: Api.ShopSection, item: Api.ShopItem,
                                     pointIndex: Int, sourceIndex: Int?) {
        val adding = sourceIndex == null
        val srcs = if (pointIndex >= 0) item.points[pointIndex].sources else item.sources
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label(
            (if (adding) "A new source for " else "The source on ") +
                (if (pointIndex >= 0) "point ${'A' + pointIndex} of \u201C${item.name}\u201D."
                 else "\u201C${item.name}\u201D."),
            13f, SUB).apply { setPadding(0, 0, 0, dp(8)) })
        val f = shopSourceFields(if (adding) null else srcs[sourceIndex!!])
        col.addView(f.box)
        val scroll = ScrollView(this).apply { addView(col) }
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (adding) "Add Source" else "Edit Source")
            .setView(scroll)
            .setPositiveButton(if (adding) "Add Source" else "Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val r = f.retailer.text.toString().trim()
                val t = f.title.text.toString().trim()
                val pr = f.price.text.toString().trim()
                val u = f.url.text.toString().trim()
                if (r.isEmpty() && t.isEmpty() && pr.isEmpty() && u.isEmpty()) {
                    toast("Fill in at least one field — or Cancel. Use Remove to take a source off.")
                    return@setOnClickListener
                }
                val src = Api.ShopSource(r, t, if (pr.isEmpty()) null else pr, u)
                // Only the array this save means to change is sent:
                // an item-level save sends the item's sources (the
                // points key omitted, preserved); a point-level
                // save sends the points (the sources key omitted,
                // preserved) — and the rebuilt point carries its
                // gift flag through, as loaded.
                val newSources: List<Api.ShopSource>? = if (pointIndex < 0) {
                    item.sources.toMutableList().also {
                        if (adding) it.add(src) else it[sourceIndex!!] = src
                    }
                } else null
                val newPoints: List<Api.ShopPoint>? = if (pointIndex >= 0) {
                    item.points.mapIndexed { i, p ->
                        if (i != pointIndex) p
                        else Api.ShopPoint(p.text, p.sources.toMutableList().also {
                            if (adding) it.add(src) else it[sourceIndex!!] = src
                        }, p.gift, p.purchased, p.archived)
                    }
                } else null
                dlg.dismiss()
                setStatus("Saving…", "shopping")
                thread {
                    try {
                        Api.shoppingSaveItem(this, "update", person, section.id, item.name,
                            null, item.name, item.quantity, item.notes,
                            item.gift, section.id, newSources, newPoints,
                            archived = item.archived, purchased = item.purchased)
                        post {
                            toast(if (adding) "Source added to ${item.name}" else "Source saved on ${item.name}")
                            refreshShopping()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "shoppingSaveSource", e)
                        post {
                            setStatus("Source not saved: ${e.message}", "shopping")
                            toast("Source not saved — \u201C${item.name}\u201D was not changed.")
                        }
                    }
                }
            }
        }
        dlg.show()
    }

    /**
     * Source removal confirmation (v1.28), the confirmRemoveShopPoint
     * shape: one store listing comes off its parent — the item or
     * point and its other sources stay — via op "remove-source",
     * and the tab refetches the catalog whole.
     */
    private fun confirmRemoveShopSource(row: ShopRow.SourceEntry) {
        val s = row.source
        val text = "${s.retailer} — ${s.title}" + (s.price?.let { " · $it" } ?: "")
        val where = if (row.pointIndex >= 0) "point ${'A' + row.pointIndex} of \u201C${row.item.name}\u201D"
                    else "\u201C${row.item.name}\u201D"
        AlertDialog.Builder(this)
            .setTitle("Remove this source?")
            .setMessage("The source \u201C$text\u201D will be removed from $where. The ${if (row.pointIndex >= 0) "point" else "item"} and its other sources stay.")
            .setPositiveButton("Remove") { _, _ ->
                setStatus("Removing…", "shopping")
                thread {
                    try {
                        Api.shoppingRemoveSource(this, row.person, row.section.id, row.item.name,
                            if (row.pointIndex >= 0) row.pointIndex else null, row.sourceIndex)
                        post {
                            toast("Source removed from ${row.item.name}")
                            refreshShopping()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "shoppingRemoveSource", e)
                        post {
                            setStatus("Source not removed: ${e.message}", "shopping")
                            toast("Source not removed — \u201C${row.item.name}\u201D was not changed.")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * The Shopping list adapter (v1.25), mirroring LinksAdapter:
     * person and section headers and message lines are plain rows;
     * an item row is the name (with "(Qty ##)" when a quantity is
     * set, struck through once the item is checked off — the
     * Shopping page's own marks), with the Gift switch at the
     * right edge. (v1.29: no notes line under the name — display
     * only; the note still lives in the catalog and Edit dialog.)
     * Row children use wrap-content
     * heights throughout — no MATCH_PARENT height inside the row.
     */
    inner class ShoppingAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var rows: MutableList<ShopRow> = ArrayList()

        inner class PersonHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        inner class SectionHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        inner class MessageHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        inner class EntryHolder(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(31)
            // v1.28: the Gift switch is the row's ONLY control —
            // Edit / Remove live on the tab's action bar now.
            val giftSwitch: Switch = v.findViewById(33)
        }

        inner class PointHolder(v: View) : RecyclerView.ViewHolder(v) {
            val letter: TextView = v.findViewById(36)
            val text: TextView = v.findViewById(37)
            // v1.28: the point's own Gift switch (id 40), the same
            // component the item rows carry, at the row's right edge.
            val giftSwitch: Switch = v.findViewById(40)
        }

        // v1.28: one bulleted source under its parent — a label
        // only (the retailer's name); no controls of its own.
        inner class SourceHolder(v: View) : RecyclerView.ViewHolder(v) {
            val bullet: TextView = v.findViewById(41)
            val text: TextView = v.findViewById(42)
        }

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is ShopRow.PersonHeader -> 0
            is ShopRow.SectionHeader -> 1
            is ShopRow.Entry -> 2
            is ShopRow.Message -> 3
            is ShopRow.PointEntry -> 4
            is ShopRow.SourceEntry -> 5
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return when (viewType) {
                0 -> PersonHolder(TextView(this@MainActivity).apply {
                    textSize = 15f; setTextColor(GOLD)
                    setPadding(0, dp(12), 0, dp(6))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                1 -> SectionHolder(TextView(this@MainActivity).apply {
                    textSize = 13f; setTextColor(TEXT)
                    setPadding(dp(2), dp(10), 0, dp(4))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                3 -> MessageHolder(TextView(this@MainActivity).apply {
                    textSize = 13.5f; setTextColor(SUB)
                    setPadding(0, dp(8), 0, dp(8))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                4 -> {
                    // v1.27: one lettered point beneath its item —
                    // indented, the letter in gold, the point's text,
                    // and a small Remove of its own. Wrap-content /
                    // explicit dp heights throughout, like the
                    // entry rows.
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(30), dp(3), dp(6), dp(3))
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    row.addView(TextView(this@MainActivity).apply {
                        id = 36; textSize = 13f; setTextColor(GOLD)
                        setPadding(0, 0, dp(7), 0)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    row.addView(TextView(this@MainActivity).apply {
                        id = 37; textSize = 13f; setTextColor(TEXT)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    // v1.28: the point's own Gift switch joins the
                    // row — components carry gift flags too. The
                    // same switch the item rows carry (id 33 there,
                    // 40 here), gold thumb when on.
                    val psw = Switch(this@MainActivity).apply {
                        id = 40
                        text = "Gift"
                        textSize = 12f
                        setTextColor(SUB)
                        val states = arrayOf(
                            intArrayOf(android.R.attr.state_checked),
                            intArrayOf(-android.R.attr.state_checked))
                        thumbTintList = ColorStateList(states, intArrayOf(GOLD, Color.rgb(125, 135, 145)))
                        trackTintList = ColorStateList(states, intArrayOf(Color.rgb(122, 102, 62), Color.rgb(62, 72, 82)))
                    }
                    row.addView(psw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    PointHolder(row)
                }
                5 -> {
                    // v1.28: one bulleted purchase source beneath
                    // its parent — the bullet, the source's line in
                    // the Shopping page's shape, and Edit / Remove
                    // of its own. The indent (item level vs point
                    // level) is set at bind time. Wrap-content /
                    // explicit dp heights throughout, like the
                    // entry and point rows.
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(34), dp(2), dp(6), dp(2))
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    row.addView(TextView(this@MainActivity).apply {
                        id = 41; textSize = 13f; setTextColor(SUB)
                        setPadding(0, 0, dp(7), 0)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    row.addView(TextView(this@MainActivity).apply {
                        id = 42; textSize = 13f; setTextColor(SUB)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    SourceHolder(row)
                }
                else -> {
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(8), dp(6), dp(8))
                        background = roundedBg(CARD)
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
                    }
                    val texts = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    texts.addView(TextView(this@MainActivity).apply { id = 31; textSize = 14.5f; setTextColor(TEXT) })
                    row.addView(texts)
                    val sw = Switch(this@MainActivity).apply {
                        id = 33
                        text = "Gift"
                        textSize = 12f
                        setTextColor(SUB)
                        val states = arrayOf(
                            intArrayOf(android.R.attr.state_checked),
                            intArrayOf(-android.R.attr.state_checked))
                        thumbTintList = ColorStateList(states, intArrayOf(GOLD, Color.rgb(125, 135, 145)))
                        trackTintList = ColorStateList(states, intArrayOf(Color.rgb(122, 102, 62), Color.rgb(62, 72, 82)))
                    }
                    row.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    EntryHolder(row)
                }
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is ShopRow.PersonHeader -> (holder as PersonHolder).text.text = row.name
                is ShopRow.SectionHeader -> (holder as SectionHolder).text.text = row.name
                is ShopRow.Message -> (holder as MessageHolder).text.text = row.text
                is ShopRow.Entry -> bindEntry(holder as EntryHolder, row)
                is ShopRow.PointEntry -> bindPoint(holder as PointHolder, row)
                is ShopRow.SourceEntry -> bindSource(holder as SourceHolder, row)
            }
        }

        private fun bindPoint(h: PointHolder, row: ShopRow.PointEntry) {
            h.letter.text = "${'A' + row.index}."
            // Purchased point (v1.35, shown under Show Archived):
            // badged and muted; reset on every bind. The checked
            // strikethrough below stays its own separate mark.
            val pointMuted = row.point.purchased || row.point.archived || row.item.archived
            h.itemView.alpha = if (pointMuted) 0.65f else 1f
            h.text.setTextColor(if (pointMuted) SUB else TEXT)
            h.text.text = row.point.text +
                (if (row.point.archived) " · Archived" else "") +
                (if (row.point.purchased) " · Purchased" else "")
            h.text.paintFlags = if (row.item.checked) {
                h.text.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            } else {
                h.text.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }
            // The point's own gift flag (v1.28): the switch shows
            // the POINT's flag (effective registry membership via
            // the item's flag is the Shopping page's marker, not
            // this control's state), wired exactly like the item
            // rows' switch \u2014 listener cleared before the state is
            // set, disabled while its save is in flight.
            val key = "${row.person}|${row.section.id}|${row.item.name}#${row.index}"
            h.giftSwitch.setOnCheckedChangeListener(null)
            h.giftSwitch.isChecked = row.point.gift
            h.giftSwitch.isEnabled = key !in shopGiftSaving
            h.giftSwitch.setOnCheckedChangeListener { _, checked -> togglePointGift(row, checked) }
            // Select-then-act (v1.28): tapping the row selects the
            // point for the action bar (tapping it again
            // deselects \u2014 the media rows' rule); the selected
            // row takes the gold-stroke background.
            val sel = ShopSel("point", row.person, row.section.id, row.item.name, row.index)
            h.itemView.background = if (shopSel == sel) selectedBg() else null
            h.itemView.setOnClickListener {
                shopSel = if (shopSel == sel) null else sel
                renderShopping()
            }
        }

        // v1.28: a source row is a lean label \u2014 the retailer's
        // name only (no title, no price; those live on the
        // Shopping page) \u2014 struck through with a checked item,
        // like its point. A point's sources indent past the point;
        // an item's sit at the point indent. Tapping selects the
        // source for the action bar.
        private fun bindSource(h: SourceHolder, row: ShopRow.SourceEntry) {
            val s = row.source
            h.bullet.text = "\u2022"
            // Muted with an archived item or a purchased point.
            val sourceMuted = row.item.archived ||
                (row.pointIndex >= 0 && row.item.points.getOrNull(row.pointIndex)?.let {
                    it.archived || it.purchased } == true)
            h.itemView.alpha = if (sourceMuted) 0.65f else 1f
            h.text.text = s.retailer.ifBlank { s.title.ifBlank { "Source" } }
            h.text.paintFlags = if (row.item.checked) {
                h.text.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            } else {
                h.text.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }
            (h.itemView as LinearLayout).setPadding(
                if (row.pointIndex >= 0) dp(58) else dp(34), dp(2), dp(6), dp(2))
            val sel = ShopSel("source", row.person, row.section.id, row.item.name, row.pointIndex, row.sourceIndex)
            h.itemView.background = if (shopSel == sel) selectedBg() else null
            h.itemView.setOnClickListener {
                shopSel = if (shopSel == sel) null else sel
                renderShopping()
            }
        }

        private fun bindEntry(h: EntryHolder, row: ShopRow.Entry) {
            val item = row.item
            // v1.27: the outline number leads the name, in gold —
            // the number the Shopping page prints for this block.
            val prefix = "${row.number}. "
            // Archived / Purchased badges (v1.35) ride after the
            // name (and quantity), in the muted color; an archived
            // or purchased item's whole row mutes. Both reset on
            // every bind. The checked strikethrough below is a
            // separate mark and is left exactly as it was.
            val badges = buildString {
                if (item.archived) append(" · Archived")
                if (item.purchased) append(" · Purchased")
            }
            val full = prefix + item.name +
                (if (item.quantity.isNotBlank()) " (Qty ${item.quantity})" else "") + badges
            val spanned = android.text.SpannableString(full)
            spanned.setSpan(android.text.style.ForegroundColorSpan(GOLD), 0, prefix.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (badges.isNotEmpty()) {
                spanned.setSpan(android.text.style.ForegroundColorSpan(SUB),
                    full.length - badges.length, full.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            h.name.text = spanned
            val entryMuted = item.archived || item.purchased
            h.itemView.alpha = if (entryMuted) 0.65f else 1f
            h.name.setTextColor(if (entryMuted) SUB else TEXT)
            // The Shopping page strikes a checked-off item through;
            // the app shows the same mark (display only — checking
            // items off stays the page's / list keeper's job).
            h.name.paintFlags = if (item.checked) {
                h.name.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            } else {
                h.name.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }
            // v1.29: no notes sub-line under the item name in this
            // list (Luddy, 2026-11-30) — display only; the note
            // still lives in the catalog and the Edit dialog.
            // Gift switch (the v1.17 rule): listener cleared before
            // isChecked is set, so a recycled holder never fires for
            // the previous item; the switch renders disabled while
            // this item's save is in flight.
            val key = "${row.person}|${row.section.id}|${item.name}"
            h.giftSwitch.setOnCheckedChangeListener(null)
            h.giftSwitch.isChecked = item.gift
            h.giftSwitch.isEnabled = key !in shopGiftSaving
            h.giftSwitch.setOnCheckedChangeListener { _, checked -> toggleGift(row, checked) }
            // Select-then-act (v1.28): tapping the row selects the
            // item for the action bar (tapping it again deselects
            // \u2014 the media rows' rule); the selected row takes
            // the gold-stroke background in place of the plain card.
            val sel = ShopSel("item", row.person, row.section.id, item.name)
            h.itemView.background = if (shopSel == sel) selectedBg() else roundedBg(CARD)
            h.itemView.setOnClickListener {
                shopSel = if (shopSel == sel) null else sel
                renderShopping()
            }
        }
    }

    // ------------------------------------------------------------ links catalog
    // The Links tab (v1.10). The catalog starts COMPLETELY empty and
    // there is no predefined category list anywhere: categories and
    // subcategories exist only because links were placed under them.
    // The pickers below therefore offer only what the loaded catalog
    // already uses, plus "New category…".
    // v1.12: the list is a RecyclerView (LinksAdapter) like the media
    // tabs, and link rows carry a ≡ drag handle — drag reorders
    // within the link's own group only and, like ▲/▼, is local until
    // Save Order.

    private fun refreshLinks() {
        setStatus("Loading links…", "links")
        thread {
            try {
                val (cats, items) = Api.linksList(this)
                post {
                    linksCategories = cats
                    linksItems.clear()
                    linksItems.addAll(items)
                    linksLoaded = true
                    // A reload replaces the local state wholesale: any
                    // unsaved local order no longer describes the list,
                    // and a selection may point at a link that is gone.
                    linksDirtyGroups.clear()
                    // Unsaved-order hold (v1.24): a live pending order
                    // is re-applied over the fresh catalog — a group
                    // is held only when its membership is exactly the
                    // held ids (a group changed elsewhere drops its
                    // hold) — and its dirty mark comes back with it,
                    // so Save Order can still commit it. The store is
                    // then rewritten from the surviving dirty groups.
                    val heldLinks = pendingLinkOrders()
                    if (heldLinks != null) {
                        for ((group, ids) in heldLinks) {
                            val current = linksItems.filter { it.cat == group.first && it.sub == group.second }.map { it.id }
                            if (current.size == ids.size && current.toSet() == ids.toSet()) {
                                applyGroupOrder(group.first, group.second, ids)
                                linksDirtyGroups.add(group)
                            }
                        }
                        persistPendingLinks()
                    }
                    if (selectedLinkId != null && items.none { it.id == selectedLinkId }) selectedLinkId = null
                    // v1.17: prune move-checkbox ids that no longer
                    // exist, for the same stale-key reason as media.
                    linkMoveSelection.retainAll(items.map { it.id }.toSet())
                    setStatus("${items.size} links in the catalog, grouped by category.", "links")
                    if (currentType == "links") {
                        renderLinks()
                        updateSaveOrder()
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "linksList", e)
                post { setStatus("Could not load links: ${e.message}", "links") }
            }
        }
    }

    /** Categories already in use, first-appearance order (server list first). */
    private fun existingCats(): List<String> {
        val out = ArrayList<String>()
        for (c in linksCategories) if (c.isNotEmpty() && c !in out) out.add(c)
        for (l in linksItems) if (l.cat.isNotEmpty() && l.cat !in out) out.add(l.cat)
        return out
    }

    /** Subcategories already in use under one category, first-appearance order. */
    private fun existingSubs(cat: String): List<String> {
        val out = ArrayList<String>()
        for (l in linksItems) if (l.cat == cat && l.sub.isNotEmpty() && l.sub !in out) out.add(l.sub)
        return out
    }

    /** (category, subcategory) groups in first-appearance order. */
    private fun linkGroups(): List<Triple<String, String, List<Api.LinkItem>>> {
        val map = LinkedHashMap<Pair<String, String>, MutableList<Api.LinkItem>>()
        for (l in linksItems) map.getOrPut(l.cat to l.sub) { ArrayList() }.add(l)
        return map.map { (k, v) -> Triple(k.first, k.second, v.toList()) }
    }

    /**
     * One row of the Links RecyclerView (v1.12): a group header, a
     * link entry (displayIdx/displaySize are the link's place within
     * the DISPLAYED group, which a search may have narrowed), or a
     * plain message line for the loading / empty / no-match states.
     */
    sealed class LinkRow {
        data class Header(val cat: String, val sub: String) : LinkRow()
        data class Entry(val item: Api.LinkItem, val displayIdx: Int, val displaySize: Int) : LinkRow()
        data class Message(val text: String) : LinkRow()
    }

    /**
     * The Links display rows for the current catalog + search. The
     * tab's search narrows the display only: a group shows just its
     * matching links, and a group with no matches is not shown at
     * all. The underlying catalog order is untouched.
     */
    private fun visibleLinkRows(): MutableList<LinkRow> {
        if (!linksLoaded) return mutableListOf(LinkRow.Message("Loading links\u2026"))
        if (linksItems.isEmpty()) return mutableListOf(LinkRow.Message("No links yet \u2014 tap Add Link to add the first one. Categories and subcategories are created as you place links under them."))
        val q = (searchQueries["links"] ?: "").trim().lowercase()
        val rows = ArrayList<LinkRow>()
        var shown = 0
        for ((cat, sub, group) in linkGroups()) {
            val visible = if (q.isEmpty()) group else group.filter { l ->
                l.name.lowercase().contains(q) || l.url.lowercase().contains(q) ||
                    l.cat.lowercase().contains(q) || l.sub.lowercase().contains(q)
            }
            if (visible.isEmpty()) continue
            shown += visible.size
            rows.add(LinkRow.Header(cat, sub))
            visible.forEachIndexed { idx, item -> rows.add(LinkRow.Entry(item, idx, visible.size)) }
        }
        if (shown == 0) {
            return mutableListOf(LinkRow.Message("No links match \u201C${searchQueries["links"]?.trim()}\u201D."))
        }
        return rows
    }

    private fun renderLinks() {
        if (::linksAdapter.isInitialized) {
            linksAdapter.rows = visibleLinkRows()
            linksAdapter.notifyDataSetChanged()
        }
        updateRename()
    }

    private fun smallButton(text: String): Button = Button(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(TEXT)
        background = roundedBg(BG)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(7), 0, dp(7), 0)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginStart = dp(4) }
    }

    /**
     * The Links list adapter (v1.12), mirroring MediaAdapter: group
     * headers and message lines are plain rows, link rows carry the
     * \u2261 drag handle at the left edge. The drag itself is driven by
     * the ItemTouchHelper attached in showLibrary \u2014 it starts from
     * the handle only (long-press drag is disabled), stays inside
     * the dragged link's own group, and is off while a search is
     * filtering. Everything else about a row is the v1.11 behavior:
     * tap selects (gold outline) for the Rename / Move buttons,
     * favicon + name + "N of M \u00B7 host", \u25B2/\u25BC local moves,
     * \u2197 opens, \u2715 deletes with confirm.
     */
    inner class LinksAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var touchHelper: ItemTouchHelper? = null
        var rows: MutableList<LinkRow> = ArrayList()

        inner class HeaderHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        inner class MessageHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        inner class EntryHolder(v: View) : RecyclerView.ViewHolder(v) {
            val moveCheck: CheckBox = v.findViewById(20)
            val handle: TextView = v.findViewById(11)
            val glyph: TextView = v.findViewById(12)
            val favicon: ImageView = v.findViewById(13)
            val name: TextView = v.findViewById(14)
            val sub: TextView = v.findViewById(15)
            val up: Button = v.findViewById(16)
            val dn: Button = v.findViewById(17)
            val open: Button = v.findViewById(18)
            val del: Button = v.findViewById(19)
        }

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is LinkRow.Header -> 0
            is LinkRow.Entry -> 1
            is LinkRow.Message -> 2
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return when (viewType) {
                0 -> HeaderHolder(TextView(this@MainActivity).apply {
                    textSize = 15f; setTextColor(GOLD)
                    setPadding(0, dp(12), 0, dp(6))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                2 -> MessageHolder(TextView(this@MainActivity).apply {
                    textSize = 13.5f; setTextColor(SUB)
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                else -> {
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(8), dp(6), dp(8))
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
                    }
                    val handle = TextView(this@MainActivity).apply {
                        id = 11; text = "\u2261"; textSize = 22f; setTextColor(SUB); gravity = Gravity.CENTER
                        setPadding(dp(2), dp(8), dp(8), dp(8))
                    }
                    row.addView(handle)
                    // Multi-select move checkbox (v1.17): a clickable
                    // child of the row, placed after the ≡ handle so
                    // the handle stays at the left edge. A tap on it is
                    // consumed by the checkbox, so it never fires the
                    // row's selection tap and never starts a drag
                    // (drag starts only from the handle's listener).
                    row.addView(CheckBox(this@MainActivity).apply { id = 20 })
                    val frame = FrameLayout(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
                        setBackgroundColor(BG)
                    }
                    val glyph = TextView(this@MainActivity).apply {
                        id = 12; text = "\uD83D\uDD17"; textSize = 15f; gravity = Gravity.CENTER
                    }
                    frame.addView(glyph, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    val img = ImageView(this@MainActivity).apply { id = 13; scaleType = ImageView.ScaleType.CENTER_INSIDE }
                    frame.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    row.addView(frame)
                    val texts = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    texts.addView(TextView(this@MainActivity).apply { id = 14; textSize = 14.5f; setTextColor(TEXT) })
                    texts.addView(TextView(this@MainActivity).apply {
                        id = 15; textSize = 12f; setTextColor(SUB)
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    })
                    row.addView(texts)
                    val up = smallButton("\u25B2"); up.id = 16; row.addView(up)
                    val dn = smallButton("\u25BC"); dn.id = 17; row.addView(dn)
                    val open = smallButton("\u2197"); open.id = 18; row.addView(open)
                    val del = Button(this@MainActivity).apply {
                        id = 19; text = "\u2715"; textSize = 14f; setTextColor(Color.rgb(255, 154, 138)); setBackgroundColor(Color.TRANSPARENT)
                    }
                    row.addView(del, LinearLayout.LayoutParams(dp(40), dp(44)))
                    EntryHolder(row)
                }
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is LinkRow.Header -> (holder as HeaderHolder).text.text =
                    if (row.sub.isEmpty()) row.cat else "${row.cat} \u203A ${row.sub}"
                is LinkRow.Message -> (holder as MessageHolder).text.text = row.text
                is LinkRow.Entry -> bindEntry(holder as EntryHolder, row)
            }
        }

        private fun bindEntry(h: EntryHolder, row: LinkRow.Entry) {
            val item = row.item
            // Move checkbox (v1.17): listener cleared before isChecked
            // is set so a recycled holder never fires for the previous
            // link; toggling touches ONLY the move set and the Move
            // button — never the row selection.
            h.moveCheck.setOnCheckedChangeListener(null)
            h.moveCheck.isChecked = linkMoveSelection.contains(item.id)
            h.moveCheck.setOnCheckedChangeListener { _, checked ->
                if (checked) linkMoveSelection.add(item.id) else linkMoveSelection.remove(item.id)
                updateMoveButton()
            }
            h.itemView.background = if (item.id == selectedLinkId) selectedBg() else roundedBg(CARD)
            // Tap selects (the media tabs' behavior) for the Rename /
            // Move buttons in the actions row; opening lives on the
            // \u2197 button below so the two never conflict.
            h.itemView.setOnClickListener {
                selectedLinkId = if (selectedLinkId == item.id) null else item.id
                notifyDataSetChanged()
                updateRename()
            }
            h.handle.setOnTouchListener { _, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) touchHelper?.startDrag(h)
                false
            }
            val host = try { URL(item.url).host ?: "" } catch (e: Exception) { "" }
            h.glyph.visibility = View.VISIBLE
            h.favicon.setImageBitmap(null)
            if (host.isNotEmpty()) loadFavicon(host, h.favicon, h.glyph)
            h.name.text = item.name
            // The Update page's sub-line: place within the group, then the host.
            h.sub.text = "${row.displayIdx + 1} of ${row.displaySize}" + if (host.isNotEmpty()) " \u00B7 $host" else ""
            // \u25B2/\u25BC bounds follow the FULL group, not the filtered
            // display: a move always swaps with the true neighbor in
            // the catalog.
            val fullGroup = linksItems.filter { it.cat == item.cat && it.sub == item.sub }
            val fullIdx = fullGroup.indexOfFirst { it.id == item.id }
            h.up.isEnabled = fullIdx > 0
            h.up.alpha = if (fullIdx > 0) 1f else 0.35f
            h.up.setOnClickListener { moveLinkWithinGroup(item, -1) }
            h.dn.isEnabled = fullIdx >= 0 && fullIdx < fullGroup.size - 1
            h.dn.alpha = if (h.dn.isEnabled) 1f else 0.35f
            h.dn.setOnClickListener { moveLinkWithinGroup(item, 1) }
            h.open.setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)))
                } catch (e: Exception) {
                    toast("Could not open that link.")
                }
            }
            h.del.setOnClickListener { confirmDeleteLink(item) }
        }
    }

    /**
     * One drag step (v1.12): swap two links of the SAME group in the
     * catalog's local order and mark the group dirty \u2014 the same
     * local-only trail as \u25B2/\u25BC, so nothing reaches the server
     * until Save Order. The helper refuses cross-group targets before
     * this is ever called; the group check here is a second lock.
     */
    private fun swapLinksForDrag(a: Api.LinkItem, b: Api.LinkItem) {
        if (a.cat != b.cat || a.sub != b.sub) return
        val group = linksItems.filter { it.cat == a.cat && it.sub == a.sub }
        val ids = group.map { it.id }.toMutableList()
        val ia = ids.indexOf(a.id)
        val ib = ids.indexOf(b.id)
        if (ia < 0 || ib < 0 || ia == ib) return
        Collections.swap(ids, ia, ib)
        applyGroupOrder(a.cat, a.sub, ids)
        linksDirtyGroups.add(a.cat to a.sub)
        persistPendingLinks()
        linksDragMoved = true
    }

    /** Google s2 favicon for the row, cached; the 🔗 glyph stays on any failure. */
    private fun loadFavicon(host: String, img: ImageView, glyph: TextView) {
        img.tag = host
        val cached = synchronized(faviconCache) { faviconCache[host] }
        if (cached != null) {
            img.setImageBitmap(cached)
            glyph.visibility = View.GONE
            return
        }
        synchronized(faviconLoading) { if (!faviconLoading.add(host)) return }
        faviconPool.execute {
            try {
                val conn = URL("https://www.google.com/s2/favicons?domain=$host&sz=64").openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                val bytes = conn.inputStream.use { it.readBytes() }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) {
                    synchronized(faviconCache) { faviconCache[host] = bmp }
                    post {
                        if (img.tag == host) {
                            img.setImageBitmap(bmp)
                            glyph.visibility = View.GONE
                        }
                    }
                }
            } catch (e: Exception) {
                // Decoration only — the glyph fallback stays.
            } finally {
                synchronized(faviconLoading) { faviconLoading.remove(host) }
            }
        }
    }

    /**
     * ▲/▼ on a link row (v1.11): the swap happens in the LOCAL list
     * only and the group is marked dirty — nothing reaches the server
     * until Save Order, exactly like the media tabs' drag reorder.
     * The swap is computed on the full group, never the filtered
     * display, so a search can never corrupt the saved order.
     */
    private fun moveLinkWithinGroup(item: Api.LinkItem, dir: Int) {
        val group = linksItems.filter { it.cat == item.cat && it.sub == item.sub }
        val idx = group.indexOfFirst { it.id == item.id }
        val swap = idx + dir
        if (idx < 0 || swap < 0 || swap >= group.size) return
        val ids = group.map { it.id }.toMutableList()
        Collections.swap(ids, idx, swap)
        applyGroupOrder(item.cat, item.sub, ids)
        linksDirtyGroups.add(item.cat to item.sub)
        persistPendingLinks()
        renderLinks()
        updateSaveOrder()
        setStatus("Order changed — tap Save Order to save it.", "links")
    }

    /**
     * Save Order on the Links tab: one /media-admin/links/reorder
     * call per dirty group, with that group's ids in their new local
     * order (the server requires the ids to be exactly the group's
     * membership). A failure keeps the dirty marks and names the
     * error in the tab's status, so nothing is silently half-saved
     * without saying so.
     */
    private fun saveLinksOrder() {
        if (linksDirtyGroups.isEmpty()) return
        val groups = linksDirtyGroups.toList()
        setStatus("Saving the new order…", "links")
        thread {
            try {
                for ((cat, sub) in groups) {
                    val ids = linksItems.filter { it.cat == cat && it.sub == sub }.map { it.id }
                    if (ids.isNotEmpty()) Api.linksReorder(this, cat, sub, ids)
                }
                post {
                    linksDirtyGroups.removeAll(groups.toSet())
                    // The saved groups' hold is committed (v1.24);
                    // persistPendingLinks rewrites the store from
                    // whatever groups remain dirty, if any.
                    persistPendingLinks()
                    renderLinks()
                    updateSaveOrder()
                    setStatus("Order saved.", "links")
                    toast("Order saved.")
                }
            } catch (e: Exception) {
                Diag.record(this, "linksSaveOrder", e)
                post { setStatus("Saving the order failed: ${e.message}", "links") }
            }
        }
    }

    private fun applyGroupOrder(cat: String, sub: String, ids: List<String>) {
        val byId = linksItems.associateBy { it.id }
        val groupItems = ids.mapNotNull { byId[it] }
        val firstIdx = linksItems.indexOfFirst { it.cat == cat && it.sub == sub }
        if (firstIdx < 0) return
        linksItems.removeAll { it.cat == cat && it.sub == sub }
        linksItems.addAll(firstIdx.coerceAtMost(linksItems.size), groupItems)
    }

    private data class PickerRefs(val spinner: Spinner, val newCat: EditText, val sub: AutoCompleteTextView)

    private fun darkSpinnerAdapter(items: List<String>): ArrayAdapter<String> {
        return object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(TEXT)
                v.textSize = 15f
                v.setPadding(dp(10), dp(8), dp(10), dp(8))
                return v
            }
            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getDropDownView(position, convertView, parent) as TextView
                v.setTextColor(TEXT)
                v.textSize = 15f
                v.setBackgroundColor(CARD)
                v.setPadding(dp(10), dp(10), dp(10), dp(10))
                return v
            }
        }
    }

    /**
     * Appends the Category + Subcategory fields to a dialog column.
     * The category spinner lists ONLY the categories already in the
     * catalog plus "New category…" (which reveals a text field) — with
     * an empty catalog that is the only entry. The subcategory field is
     * free text with suggestions drawn only from the subs already used
     * under the chosen category.
     */
    private fun addCatSubFields(col: LinearLayout, currentCat: String, currentSub: String): PickerRefs {
        val cats = existingCats()
        val entries = cats + NEW_CATEGORY_LABEL
        col.addView(label("Category", 13f, SUB).apply { setPadding(0, dp(10), 0, dp(2)) })
        val spinner = Spinner(this).apply {
            adapter = darkSpinnerAdapter(entries)
            background = roundedBg(CARD)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        col.addView(spinner)
        val newCat = field("New category name")
        col.addView(newCat)
        col.addView(label("Subcategory (optional)", 13f, SUB).apply { setPadding(0, dp(10), 0, dp(2)) })
        val sub = AutoCompleteTextView(this).apply {
            hint = "Subcategory"
            setTextColor(TEXT)
            setHintTextColor(SUB)
            textSize = 15f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            threshold = 1
            setText(currentSub)
        }
        col.addView(sub)
        fun refreshSubs() {
            val sel = spinner.selectedItem?.toString() ?: ""
            val subs = if (sel == NEW_CATEGORY_LABEL) emptyList() else existingSubs(sel)
            sub.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, subs))
        }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                newCat.visibility = if (entries[pos] == NEW_CATEGORY_LABEL) View.VISIBLE else View.GONE
                refreshSubs()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) { }
        }
        val selIdx = when {
            currentCat.isNotEmpty() && currentCat in cats -> cats.indexOf(currentCat)
            cats.isNotEmpty() && currentCat.isEmpty() -> 0
            else -> entries.size - 1
        }
        if (currentCat.isNotEmpty() && currentCat !in cats) newCat.setText(currentCat)
        spinner.setSelection(selIdx)
        newCat.visibility = if (entries[selIdx] == NEW_CATEGORY_LABEL) View.VISIBLE else View.GONE
        refreshSubs()
        return PickerRefs(spinner, newCat, sub)
    }

    private fun pickerCategory(p: PickerRefs): String {
        val sel = p.spinner.selectedItem?.toString() ?: ""
        return if (sel == NEW_CATEGORY_LABEL) p.newCat.text.toString().trim() else sel
    }

    private fun runLinksAdd(name: String, url: String, cat: String, sub: String, dupApproved: Boolean) {
        thread {
            try {
                val created = Api.linksAdd(this, name, url, cat, sub, dupApproved)
                post {
                    linksItems.add(created)
                    if (created.cat.isNotEmpty() && created.cat !in linksCategories) {
                        linksCategories = linksCategories + created.cat
                    }
                    linksLoaded = true
                    renderLinks()
                    setStatus("Added “${created.name}”.", "links")
                    toast("Added: ${created.name}")
                }
            } catch (e: DupException) {
                post {
                    confirmDuplicate(e.duplicates) { add ->
                        if (add) runLinksAdd(name, url, cat, sub, true)
                        else setStatus("Add cancelled.", "links")
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "linksAdd", e)
                post { setStatus("Add failed: ${e.message}", "links") }
            }
        }
    }

    private fun showAddLinkDialog() {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val nameF = field("Name")
        val urlF = field("Address (URL)").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        col.addView(nameF)
        col.addView(urlF)
        val picker = addCatSubFields(col, "", "")
        AlertDialog.Builder(this)
            .setTitle("Add Link")
            .setView(col)
            .setPositiveButton("Add") { _, _ ->
                val name = nameF.text.toString().trim()
                var url = urlF.text.toString().trim()
                val cat = pickerCategory(picker)
                val sub = picker.sub.text.toString().trim()
                if (name.isEmpty() || url.isEmpty() || cat.isEmpty()) {
                    toast("A name, an address, and a category are all needed.")
                    return@setPositiveButton
                }
                if (!url.contains("://")) url = "https://$url"
                setStatus("Adding link…", "links")
                runLinksAdd(name, url, cat, sub, false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Edit Link (v1.21, Luddy, 2026-11-24): every input parameter is
     * editable in one dialog — Name, Address, Category, and
     * Subcategory — prefilled with the link's current values, using
     * the same addCatSubFields construction as Add Link so add and
     * edit feel identical. One Save sends all four fields in a single
     * Api.linksUpdate call. A category/subcategory change re-files
     * the link at the end of its new group locally, matching the
     * server (which keeps catalog order; the group renders from the
     * same fields).
     */
    private fun runLinksUpdate(item: Api.LinkItem, name: String, url: String, cat: String, sub: String, dupApproved: Boolean) {
        thread {
            try {
                val saved = Api.linksUpdate(this, item.id, name, url, cat, sub, dupApproved)
                post {
                    val i = linksItems.indexOfFirst { it.id == item.id }
                    if (i >= 0) {
                        val groupChanged = saved.cat != item.cat || saved.sub != item.sub
                        linksItems.removeAt(i)
                        if (groupChanged) {
                            val lastIdx = linksItems.indexOfLast { it.cat == saved.cat && it.sub == saved.sub }
                            if (lastIdx >= 0) linksItems.add(lastIdx + 1, saved) else linksItems.add(saved)
                        } else {
                            linksItems.add(i, saved)
                        }
                    }
                    if (saved.cat.isNotEmpty() && saved.cat !in linksCategories) {
                        linksCategories = linksCategories + saved.cat
                    }
                    renderLinks()
                    setStatus("Saved “${saved.name}”.", "links")
                }
            } catch (e: DupException) {
                post {
                    confirmDuplicate(e.duplicates) { add ->
                        if (add) runLinksUpdate(item, name, url, cat, sub, true)
                        else setStatus("Save cancelled.", "links")
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "linksUpdate", e)
                post { setStatus("Save failed: ${e.message}", "links") }
            }
        }
    }

    private fun showEditLinkDialog(item: Api.LinkItem) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val nameF = field("Name").apply { setText(item.name); setSelection(text.length) }
        val urlF = field("Address (URL)").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(item.url)
        }
        col.addView(nameF)
        col.addView(urlF)
        val picker = addCatSubFields(col, item.cat, item.sub)
        AlertDialog.Builder(this)
            .setTitle("Edit Link")
            .setView(col)
            .setPositiveButton("Save") { _, _ ->
                val name = nameF.text.toString().trim()
                var url = urlF.text.toString().trim()
                val cat = pickerCategory(picker)
                val sub = picker.sub.text.toString().trim()
                if (name.isEmpty() || url.isEmpty() || cat.isEmpty()) {
                    toast("A name, an address, and a category are all needed.")
                    return@setPositiveButton
                }
                if (!url.contains("://")) url = "https://$url"
                if (name == item.name && url == item.url && cat == item.cat && sub == item.sub) return@setPositiveButton
                setStatus("Saving…", "links")
                runLinksUpdate(item, name, url, cat, sub, false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMoveLinkDialog(item: Api.LinkItem) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(TextView(this).apply {
            text = "“${item.name}” moves to the end of the chosen category / subcategory group."
            textSize = 13f; setTextColor(SUB)
        })
        val picker = addCatSubFields(col, item.cat, item.sub)
        AlertDialog.Builder(this)
            .setTitle("Move Link")
            .setView(col)
            .setPositiveButton("Move") { _, _ ->
                val cat = pickerCategory(picker)
                val sub = picker.sub.text.toString().trim()
                if (cat.isEmpty()) {
                    toast("A category is needed.")
                    return@setPositiveButton
                }
                if (cat == item.cat && sub == item.sub) return@setPositiveButton
                setStatus("Moving…", "links")
                thread {
                    try {
                        Api.linksMove(this, item.id, cat, sub)
                        post {
                            // The server places it at the END of the target group.
                            val moved = item.copy(cat = cat, sub = sub)
                            linksItems.removeAll { it.id == item.id }
                            val lastIdx = linksItems.indexOfLast { it.cat == cat && it.sub == sub }
                            if (lastIdx >= 0) linksItems.add(lastIdx + 1, moved) else linksItems.add(moved)
                            if (cat.isNotEmpty() && cat !in linksCategories) {
                                linksCategories = linksCategories + cat
                            }
                            renderLinks()
                            setStatus("Moved “${item.name}”.", "links")
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "linksMove", e)
                        post { setStatus("Move failed: ${e.message}", "links") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Bulk link move (v1.17): the single-link dialog's construction
     * (addCatSubFields — Category spinner incl. "New category…" plus
     * the Subcategory field) applied to the whole checkbox set. The
     * moves are server-side immediate: Api.linksMove once per selected
     * link, sequentially on a background thread, in catalog order.
     * On success the links are reloaded and the set cleared; on the
     * first failure the loop stops, the catalog is still reloaded (so
     * the display matches the server, including the links that DID
     * move), the set is cleared, and the status/toast say how many
     * moved and that the rest did not. No Save Order is involved.
     */
    private fun showBulkMoveLinksDialog() {
        // Catalog order, not check order, so the sequential moves (and
        // their end-of-group placements) are deterministic.
        val selected = linksItems.filter { it.id in linkMoveSelection }
        if (selected.isEmpty()) {
            linkMoveSelection.clear()
            updateMoveButton()
            return
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(TextView(this).apply {
            text = "${selected.size} links move to the end of the chosen category / subcategory group."
            textSize = 13f; setTextColor(SUB)
        })
        // Prefill the picker only when the whole set shares one
        // category/subcategory; a mixed set starts from the catalog's
        // first category, like an add.
        val sharedCat = if (selected.distinctBy { it.cat }.size == 1) selected.first().cat else ""
        val sharedSub = if (selected.distinctBy { it.sub }.size == 1) selected.first().sub else ""
        val picker = addCatSubFields(col, sharedCat, sharedSub)
        AlertDialog.Builder(this)
            .setTitle("Move ${selected.size} links")
            .setView(col)
            .setPositiveButton("Move") { _, _ ->
                val cat = pickerCategory(picker)
                val sub = picker.sub.text.toString().trim()
                if (cat.isEmpty()) {
                    toast("A category is needed.")
                    return@setPositiveButton
                }
                if (selected.all { it.cat == cat && it.sub == sub }) return@setPositiveButton
                val dest = if (sub.isEmpty()) cat else "$cat \u203A $sub"
                setStatus("Moving\u2026", "links")
                thread {
                    var moved = 0
                    var failure: Exception? = null
                    for (link in selected) {
                        try {
                            Api.linksMove(this, link.id, cat, sub)
                            moved++
                        } catch (e: Exception) {
                            Diag.record(this, "linksMove bulk", e)
                            failure = e
                            break
                        }
                    }
                    // Reload in this same thread (mirroring
                    // refreshLinks' apply block) so the final status
                    // below is the one that sticks — refreshLinks
                    // would overwrite it with its own load status.
                    val reloaded = try { Api.linksList(this) } catch (e: Exception) { null }
                    val err = failure
                    val movedCount = moved
                    post {
                        linkMoveSelection.clear()
                        if (reloaded != null) {
                            val (cats, items) = reloaded
                            linksCategories = cats
                            linksItems.clear()
                            linksItems.addAll(items)
                            linksLoaded = true
                            linksDirtyGroups.clear()
                            if (selectedLinkId != null && items.none { it.id == selectedLinkId }) selectedLinkId = null
                        }
                        if (currentType == "links") {
                            renderLinks()
                            updateSaveOrder()
                        }
                        updateMoveButton()
                        if (err == null) {
                            setStatus("Moved $movedCount links to $dest", "links")
                            toast("Moved $movedCount links to $dest")
                        } else {
                            setStatus("Moved $movedCount of ${selected.size} links to $dest \u2014 the rest did not move: ${err.message}", "links")
                            toast("Moved $movedCount of ${selected.size} links \u2014 the rest did not move.")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteLink(item: Api.LinkItem) {
        AlertDialog.Builder(this)
            .setTitle("Delete this link?")
            .setMessage("“${item.name}” will be removed from the links catalog. This cannot be undone from the app.")
            .setPositiveButton("Delete") { _, _ ->
                setStatus("Deleting…", "links")
                thread {
                    try {
                        Api.linksDelete(this, item.id)
                        post {
                            linksItems.removeAll { it.id == item.id }
                            if (selectedLinkId == item.id) selectedLinkId = null
                            linkMoveSelection.remove(item.id)
                            renderLinks()
                            setStatus("Deleted “${item.name}”.", "links")
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "linksDelete", e)
                        post { setStatus("Delete failed: ${e.message}", "links") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------ diagnostics
    /**
     * The full error log — every recorded error, previous and current
     * — scrollable, with Copy and Clear. Mirrors Approve Player's
     * Options → Diagnostics (v1.43), which mirrors the Daily app's
     * Settings → Diagnostics; the log itself is written by Diag.kt,
     * which this app has carried since v1.2 — this viewer is the
     * piece it was missing (Diag.logTail's own comment always called
     * it "the Settings Diagnostics view"). Clear wipes both the log
     * and the last-crash file. Plain scrolling dialog: no weighted
     * or pinned rows, so no parent-relative heights anywhere near it.
     */
    private fun showDiagnostics() {
        val text = Diag.logTail(this, 200_000)
        val view = TextView(this)
        view.text = text
        view.textSize = 11f
        view.setTextColor(SUB)
        view.setPadding(dp(20), dp(12), dp(20), dp(12))
        val scroll = ScrollView(this)
        scroll.addView(view)
        AlertDialog.Builder(this)
            .setTitle("Diagnostics")
            .setView(scroll)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("diagnostics", text))
                toast("Diagnostics copied.")
            }
            .setNeutralButton("Clear") { _, _ ->
                Diag.clearLog(this)
                Diag.clearCrash(this)
                toast("Diagnostics cleared.")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // ------------------------------------------------------------ self-update
    // The two-door pattern shared with the other estate apps (Luddy,
    // 2026-11-05): the ljm3.me door rides behind the saved dashboard
    // sign-in and goes first; the public software site is the fallback
    // door. Every door's failure is recorded separately so a failure
    // report shows the real cause, never just the last one.

    private fun checkForUpdate(manual: Boolean) {
        if (!manual) {
            val now = System.currentTimeMillis()
            if (now - lastUpdateCheckMs < 60_000) return
            lastUpdateCheckMs = now
        }
        val doorErrors = StringBuilder()
        thread {
            try {
                val basic = Credentials.authHeader(this)
                val doors = listOf(
                    VERSION_URL_LJM3 to basic,
                    VERSION_URL_SOFTWARE to null)
                var fetched: JSONObject? = null
                var lastError: Exception? = null
                for ((door, auth) in doors) {
                    try {
                        val conn = URL(door).openConnection() as HttpURLConnection
                        conn.useCaches = false
                        conn.setRequestProperty("Cache-Control", "no-cache")
                        conn.setRequestProperty("User-Agent", "MediaManager/" + BuildConfig.VERSION_NAME)
                        if (auth != null) conn.setRequestProperty("Authorization", auth)
                        conn.connectTimeout = 15_000
                        conn.readTimeout = 15_000
                        if (conn.responseCode != 200) {
                            throw IllegalStateException("The update server answered HTTP ${conn.responseCode}.")
                        }
                        fetched = JSONObject(conn.inputStream.bufferedReader().readText())
                        break
                    } catch (e: Exception) {
                        lastError = e
                        Diag.record(this, "checkForUpdate door: $door", e)
                        doorErrors.append(door).append(" — ")
                            .append(e.javaClass.simpleName).append(": ")
                            .append(e.message ?: "no detail").append("\n")
                    }
                }
                val info = fetched ?: throw lastError ?: IllegalStateException("Update check failed.")
                val latest = info.optLong("versionCode", 0)
                val latestName = info.optString("versionName", "")
                val apk = info.optString("apk", "media-manager.apk")
                val notes = info.optString("notes", "")
                val installed = packageManager.getPackageInfo(packageName, 0).longVersionCode
                if (latest > installed) {
                    if (manual || latest != lastPromptedVersionCode) {
                        lastPromptedVersionCode = latest
                        post { promptUpdate(latestName, apk, notes) }
                    }
                } else if (manual) {
                    post { toast("No update available — you have the latest version.") }
                }
            } catch (e: Exception) {
                Diag.record(this, "checkForUpdate", e)
                if (manual) {
                    val detail = if (doorErrors.isNotEmpty()) doorErrors.toString().trim()
                        else "${e.javaClass.simpleName}: ${e.message ?: "no detail"}"
                    post { showUpdateFailure(detail) }
                }
            }
        }
    }

    private fun showUpdateFailure(detail: String) {
        AlertDialog.Builder(this)
            .setTitle("Update check failed")
            .setMessage(detail + "\n\nCopy this and send it to JMan, and he will fix the real cause.")
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Media Manager update check failure", detail))
                toast("Copied — paste it to JMan.")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun promptUpdate(versionName: String, apk: String, notes: String) {
        AlertDialog.Builder(this)
            .setTitle("Update available")
            .setMessage("LJM3 Media Manager $versionName is available." +
                if (notes.isNotEmpty()) "\n\n$notes" else "")
            .setPositiveButton("Update") { _, _ -> downloadUpdate(apk) }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun downloadUpdate(apk: String) {
        toast("Downloading update…")
        thread {
            val basic = Credentials.authHeader(this)
            val doors = listOf(
                "$BASE/mediamanager/$apk" to basic,
                APK_BASE_SOFTWARE + apk to null)
            var lastError: Exception? = null
            var done = false
            for ((door, auth) in doors) {
                try {
                    val dir = File(cacheDir, "updates").apply { mkdirs() }
                    val out = File(dir, "update.apk")
                    val conn = URL(door).openConnection() as HttpURLConnection
                    conn.useCaches = false
                    conn.setRequestProperty("Cache-Control", "no-cache")
                    conn.setRequestProperty("User-Agent", "MediaManager/" + BuildConfig.VERSION_NAME)
                    if (auth != null) conn.setRequestProperty("Authorization", auth)
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 60_000
                    if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
                    conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
                    done = true
                    post { installUpdate(out) }
                    break
                } catch (e: Exception) {
                    lastError = e
                    Diag.record(this, "updateDownload door: $door", e)
                }
            }
            if (!done) {
                val detail = "${lastError?.javaClass?.simpleName ?: "Error"}: ${lastError?.message ?: "no detail"}"
                post { showUpdateFailure("The download failed on both routes. Last error: $detail") }
            }
        }
    }

    private fun installUpdate(apkFile: File) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            toast("Allow installs from this app to finish the update.")
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        try {
            File(filesDir, "relaunch-after-update").writeText("1")
        } catch (e: Exception) { /* restart net lost; install proceeds */ }
        Diag.phase(this, "installUpdate: opening installer")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }

    // ------------------------------------------------------------ LJM3 Files repository (v1.33)
    // Luddy, 2026-12-14: "we can wire the update page and app for
    // files, now, too." The seventh tab manages the LJM3 Files
    // repository (ljm3.me/files, private R2 bucket ljm3-files)
    // through the dashboard-gated /files/api/* routes — the same
    // dashboard sign-in the media tabs use, not the media sign-in.
    // The panel mirrors Shopping/Travel whole (own header, search,
    // and action rows; shared actions/search hidden), the listing
    // enumerates exactly what the API returns, the last browsed
    // folder is remembered for the session and up to 24 hours
    // (nav_state place memory), and the status footer is per-tab
    // like every other tab's. Uploads are multipart with per-part
    // retry and persisted resume (see startFilesUploads); playback
    // is a queue player with next/previous, auto-advance for
    // audio/video, and a 10/30/60-second slideshow dwell (default
    // 10) for images, with documents stepping manually unless
    // their optional dwell is switched on.

    private var filesPlaceFallbackTried = false

    /** Effective MIME type: the stored content type when it is
     *  specific, else inferred from the extension. */
    private fun filesMimeOf(name: String, contentType: String): String {
        val ct = contentType.substringBefore(';').trim().lowercase()
        if (ct.contains('/') && ct != "application/octet-stream") return ct
        return when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "bmp" -> "image/bmp"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "aac" -> "audio/aac"
            "pdf" -> "application/pdf"
            "txt", "md", "log" -> "text/plain"
            "html", "htm" -> "text/html"
            "json" -> "application/json"
            "zip" -> "application/zip"
            else -> if (ct.isNotEmpty()) ct else "application/octet-stream"
        }
    }

    /** Playable in the queue player: images (not SVG), video,
     *  audio, PDF, and text — the Files page's own set. */
    private fun filesPlayable(name: String, contentType: String): Boolean {
        val mime = filesMimeOf(name, contentType)
        return (mime.startsWith("image/") && mime != "image/svg+xml") ||
            mime.startsWith("video/") || mime.startsWith("audio/") ||
            mime == "application/pdf" || mime.startsWith("text/")
    }

    private fun filesGlyph(name: String, contentType: String, isFolder: Boolean): String {
        if (isFolder) return "📁"
        val mime = filesMimeOf(name, contentType)
        return when {
            mime.startsWith("image/") -> "🖼"
            mime.startsWith("video/") -> "🎬"
            mime.startsWith("audio/") -> "🎵"
            mime == "application/pdf" -> "📕"
            mime.startsWith("text/") -> "📄"
            mime == "application/zip" -> "🗜"
            else -> "📄"
        }
    }

    private fun filesFolderLabel(folder: String): String =
        if (folder.isEmpty()) "Files" else "Files / " + folder.replace("/", " / ")

    private fun refreshFiles() {
        if (!::filesSwipe.isInitialized) return
        if (filesMode == "playlists" || filesMode == "playlistItems") {
            refreshFilesPlaylists()
            return
        }
        if (!filesLoaded && filesFolder.isEmpty() && filesQuery.isEmpty()) {
            // Place memory: resume the last browsed folder (24h).
            filesFolder = navRememberedPath("files")
        }
        val folder = filesFolder
        val q = filesQuery
        val sort = filesSort
        val showArchived = filesShowArchived
        setStatus(if (q.isEmpty()) "Loading ${filesFolderLabel(folder)}…" else "Searching for “$q”…", "files")
        thread {
            try {
                val list = Api.filesList(this, folder, q, sort, showArchived)
                post {
                    filesFolders = list.folders
                    filesFiles = list.files
                    if (list.allFolders.isNotEmpty() || q.isEmpty()) filesAllFolders = list.allFolders
                    filesTotalFiles = list.totalFiles
                    filesTotalFolders = list.totalFolders
                    filesTotalBytes = list.totalBytes
                    filesArchivedFiles = list.archivedFiles
                    filesArchivedFolders = list.archivedFolders
                    filesLoaded = true
                    filesSwipe.isRefreshing = false
                    val msg = if (q.isNotEmpty()) {
                        val n = list.folders.size + list.files.size
                        "$n ${if (n == 1) "match" else "matches"} for “$q” across the repository."
                    } else {
                        val bits = ArrayList<String>()
                        bits.add("${list.folders.size} ${if (list.folders.size == 1) "folder" else "folders"}")
                        bits.add("${list.files.size} ${if (list.files.size == 1) "file" else "files"}")
                        if (list.totalFiles >= 0) {
                            bits.add("repository: ${list.totalFiles} files · ${list.totalFolders} folders" +
                                if (list.totalBytes >= 0) " · ${fmtSize(list.totalBytes)}" else "")
                        }
                        // Archived totals (v1.35) are named
                        // separately; the repository totals above
                        // exclude them.
                        if (list.archivedFiles > 0 || list.archivedFolders > 0) {
                            bits.add("archived: ${list.archivedFiles} files · ${list.archivedFolders} folders")
                        }
                        bits.joinToString(" · ") + "."
                    }
                    setStatus(msg, "files")
                    if (currentType == "files") renderFiles()
                }
            } catch (e: Exception) {
                Diag.record(this, "filesList", e)
                post {
                    filesSwipe.isRefreshing = false
                    // A remembered folder that no longer exists (or
                    // any first-load failure inside one) falls back
                    // to the repository root instead of stranding
                    // the tab — the Dropbox place-memory rule.
                    if (!filesLoaded && folder.isNotEmpty() && q.isEmpty() && !filesPlaceFallbackTried) {
                        filesPlaceFallbackTried = true
                        filesFolder = ""
                        navSavePath("files", "")
                        refreshFiles()
                    } else {
                        setStatus("Could not load the files: ${e.message}", "files")
                        if (currentType == "files") renderFiles()
                    }
                }
            }
        }
    }

    /** One row of the Files RecyclerView. */
    sealed class FilesRow {
        data class Up(val label: String) : FilesRow()
        data class FolderEntry(val entry: Api.FilesEntry) : FilesRow()
        data class FileEntry(val entry: Api.FilesEntry) : FilesRow()
        data class PlaylistEntry(val playlist: Api.Playlist) : FilesRow()
        data class PlaylistItemEntry(val playlist: Api.Playlist, val item: Api.PlaylistItem, val index: Int) : FilesRow()
        data class Message(val text: String) : FilesRow()
    }

    private fun visibleFilesRows(): MutableList<FilesRow> {
        val rows = ArrayList<FilesRow>()
        when (filesMode) {
            "playlists" -> {
                if (!filesPlaylistsLoaded) {
                    rows.add(FilesRow.Message("Loading the saved playlists…"))
                } else if (filesPlaylists.isEmpty()) {
                    rows.add(FilesRow.Message("No saved playlists yet. Play a folder, then use Save Queue in the player — or add a file to a new playlist from its ⋯ menu."))
                } else {
                    for (pl in filesPlaylists) rows.add(FilesRow.PlaylistEntry(pl))
                }
            }
            "playlistItems" -> {
                val pl = filesOpenPlaylist
                rows.add(FilesRow.Up("⬆  Saved playlists"))
                if (pl == null || pl.items.isEmpty()) {
                    rows.add(FilesRow.Message("This playlist is empty."))
                } else {
                    pl.items.forEachIndexed { i, item -> rows.add(FilesRow.PlaylistItemEntry(pl, item, i)) }
                }
            }
            else -> {
                if (!filesLoaded) {
                    rows.add(FilesRow.Message("Loading the files…"))
                    return rows
                }
                if (filesQuery.isEmpty() && filesFolder.isNotEmpty()) {
                    val parent = filesFolder.substringBeforeLast('/', "")
                    rows.add(FilesRow.Up("⬆  " + if (parent.isEmpty()) "Files" else parent.substringAfterLast('/')))
                }
                // Exactly the API's enumeration and order: folders,
                // then files, in the chosen sort.
                for (f in filesFolders) rows.add(FilesRow.FolderEntry(f))
                for (f in filesFiles) rows.add(FilesRow.FileEntry(f))
                if (filesFolders.isEmpty() && filesFiles.isEmpty()) {
                    rows.add(FilesRow.Message(
                        if (filesQuery.isNotEmpty()) "Nothing in the repository matches “$filesQuery”."
                        else "This folder is empty. Upload files or create a folder."))
                }
            }
        }
        return rows
    }

    private fun renderFiles() {
        if (!::filesAdapter.isInitialized) return
        filesPathLabel.text = when (filesMode) {
            "playlists" -> "Saved playlists"
            "playlistItems" -> "Playlist: ${filesOpenPlaylist?.name ?: ""}"
            else -> if (filesQuery.isNotEmpty()) "Search: “$filesQuery”" else filesFolderLabel(filesFolder)
        }
        filesPlaylistsBtn.text = if (filesMode == "browse") "Playlists" else "Browse"
        val browse = filesMode == "browse"
        for (b in listOf(filesUploadBtn, filesNewFolderBtn, filesPlayFolderBtn)) {
            b.isEnabled = browse
            b.alpha = if (browse) 1f else 0.45f
        }
        // Show Archived belongs to the browse/search listing; in
        // the playlist views archived items are always labeled
        // and skipped, so the toggle rests there.
        if (::filesShowArchivedBox.isInitialized) {
            filesShowArchivedBox.isEnabled = browse
            filesShowArchivedBox.alpha = if (browse) 1f else 0.45f
        }
        filesAdapter.rows = visibleFilesRows()
        filesAdapter.notifyDataSetChanged()
    }

    /** Back within the Files tab; true when the press was consumed. */
    private fun filesBack(): Boolean {
        return when {
            filesMode == "playlistItems" -> {
                filesMode = "playlists"; filesOpenPlaylist = null; renderFiles(); true
            }
            filesMode == "playlists" -> {
                filesMode = "browse"; renderFiles(); true
            }
            filesQuery.isNotEmpty() -> {
                filesQuery = ""; filesSearchField.setText(""); refreshFiles(); true
            }
            filesFolder.isNotEmpty() -> {
                navigateFilesFolder(filesFolder.substringBeforeLast('/', "")); true
            }
            else -> false
        }
    }

    private fun navigateFilesFolder(path: String) {
        filesMode = "browse"
        filesQuery = ""
        if (::filesSearchField.isInitialized) filesSearchField.setText("")
        filesFolder = path
        navSavePath("files", path)
        refreshFiles()
    }

    private fun toggleFilesPlaylists() {
        if (filesMode == "browse") {
            filesMode = "playlists"
            if (filesPlaylistsLoaded) renderFiles() else refreshFilesPlaylists()
        } else {
            filesMode = "browse"
            filesOpenPlaylist = null
            renderFiles()
        }
    }

    // ---- folder / file actions (the row ⋯ menu)

    private fun filesEntryActions(entry: Api.FilesEntry) {
        // Label/action pairs, so the Archive/Restore entry
        // (v1.35) can sit before Delete without index arithmetic.
        // Archive shows on an active entry; Restore only on one
        // archived in its own right (archivedOwn) — an entry
        // archived through an ancestor folder comes back with
        // that folder, so it is offered neither.
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (entry.isFolder) {
            items.add("Open" to { navigateFilesFolder(entry.path) })
        } else {
            items.add("Preview / Play" to { previewFilesEntry(entry) })
            items.add("Download" to { downloadFilesEntry(entry) })
            items.add("Open With…" to { openFilesEntry(entry) })
            items.add("Share" to { shareFilesEntry(entry) })
            items.add("Add to Playlist" to { showAddToPlaylistDialog(entry.path, entry.name) })
        }
        items.add("Rename" to { showRenameFilesEntry(entry) })
        items.add("Move" to { showMoveFilesEntry(entry) })
        if (!entry.archived) {
            items.add("Archive" to { setFilesEntryArchived(entry, true) })
        } else if (entry.archivedOwn) {
            items.add("Restore" to { setFilesEntryArchived(entry, false) })
        }
        items.add("Delete" to { confirmDeleteFilesEntry(entry) })
        AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setItems(items.map { it.first }.toTypedArray()) { _, which ->
                items[which].second()
            }
            .show()
    }

    /**
     * Archive/Restore one file or folder (v1.35), from its ⋯
     * menu: POST /files/api/archive under the dashboard sign-in,
     * then the listing refetches (with Show Archived as it
     * stands, so an entry archived with the toggle off leaves
     * the list and one restored stays in view). No confirmation
     * — nothing is deleted, and Restore brings it back.
     */
    private fun setFilesEntryArchived(entry: Api.FilesEntry, archived: Boolean) {
        setStatus(
            if (archived) "Archiving “${entry.name}”…" else "Restoring “${entry.name}”…",
            "files")
        thread {
            try {
                Api.filesArchive(this, entry.path,
                    if (entry.isFolder) "folder" else "file", archived)
                post {
                    toast(if (archived) "Archived: ${entry.name}" else "Restored: ${entry.name}")
                    refreshFiles()
                }
            } catch (e: Exception) {
                Diag.record(this, "filesArchive", e)
                post {
                    setStatus("${if (archived) "Archive" else "Restore"} failed: ${e.message}", "files")
                    toast("${if (archived) "Archive" else "Restore"} failed — ${e.message}")
                }
            }
        }
    }

    private fun showNewFilesFolderDialog() {
        val nameF = field("Folder name")
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label("The new folder is created in ${filesFolderLabel(filesFolder)}.", 13f, SUB).apply {
            setPadding(0, 0, 0, dp(8))
        })
        col.addView(nameF)
        AlertDialog.Builder(this)
            .setTitle("New Folder")
            .setView(col)
            .setPositiveButton("Create") { _, _ ->
                val name = nameF.text.toString().trim()
                if (name.isEmpty()) { toast("Enter a folder name."); return@setPositiveButton }
                setStatus("Creating folder “$name”…", "files")
                thread {
                    try {
                        Api.filesCreateFolder(this, filesFolder, name)
                        post { toast("Folder created: $name"); refreshFiles() }
                    } catch (e: Exception) {
                        Diag.record(this, "filesCreateFolder", e)
                        post {
                            setStatus("Folder not created: ${e.message}", "files")
                            toast("Folder not created — ${e.message}")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenameFilesEntry(entry: Api.FilesEntry) {
        val nameF = field(if (entry.isFolder) "Folder name" else "File name").apply { setText(entry.name) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(nameF)
        AlertDialog.Builder(this)
            .setTitle(if (entry.isFolder) "Rename Folder" else "Rename File")
            .setView(col)
            .setPositiveButton("Rename") { _, _ ->
                val name = nameF.text.toString().trim()
                if (name.isEmpty() || name == entry.name) return@setPositiveButton
                setStatus("Renaming “${entry.name}”…", "files")
                thread {
                    try {
                        Api.filesRename(this, entry.path, if (entry.isFolder) "folder" else "file", name)
                        post { toast("Renamed to: $name"); refreshFiles() }
                    } catch (e: Exception) {
                        Diag.record(this, "filesRename", e)
                        post {
                            setStatus("Rename failed: ${e.message}", "files")
                            toast("Rename failed — ${e.message}")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMoveFilesEntry(entry: Api.FilesEntry) {
        // Destination picker from allFolders, exactly as the API
        // enumerates them, with the repository root first. A folder
        // cannot move into itself or its own subtree, and moving
        // into the folder it already sits in is not offered.
        val dests = ArrayList<String>()
        dests.add("")
        for (f in filesAllFolders) {
            if (entry.isFolder && (f == entry.path || f.startsWith(entry.path + "/"))) continue
            dests.add(f)
        }
        val labels = dests.map { if (it.isEmpty()) "Files (repository root)" else it }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Move “${entry.name}” to…")
            .setItems(labels) { _, which ->
                val dest = dests[which]
                if (dest == entry.folder) {
                    toast("“${entry.name}” is already there.")
                    return@setItems
                }
                setStatus("Moving “${entry.name}”…", "files")
                thread {
                    try {
                        Api.filesMove(this, entry.path, if (entry.isFolder) "folder" else "file", dest)
                        post {
                            toast("Moved to " + if (dest.isEmpty()) "Files (repository root)" else dest)
                            refreshFiles()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "filesMove", e)
                        post {
                            setStatus("Move failed: ${e.message}", "files")
                            toast("Move failed — ${e.message}")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteFilesEntry(entry: Api.FilesEntry) {
        val what = if (entry.isFolder) "folder" else "file"
        val extra = if (entry.isFolder) " Everything inside it goes too." else ""
        AlertDialog.Builder(this)
            .setTitle("Delete this $what?")
            .setMessage("“${entry.name}” will be removed from the LJM3 Files repository for good.$extra This cannot be undone from the app.")
            .setPositiveButton("Delete") { _, _ ->
                setStatus("Deleting “${entry.name}”…", "files")
                thread {
                    try {
                        Api.filesDelete(this, entry.path, if (entry.isFolder) "folder" else "file")
                        post { toast("Deleted: ${entry.name}"); refreshFiles() }
                    } catch (e: Exception) {
                        Diag.record(this, "filesDelete", e)
                        post {
                            setStatus("Delete failed: ${e.message}", "files")
                            toast("Delete failed — ${e.message}")
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- download / open / share
    // Download lands in the phone's user-visible Downloads folder
    // (Download/LJM3 Files, via MediaStore on Android 10+; the
    // app's external Downloads folder on older Android), then
    // offers Open / Share. Open With and Share stream the file to
    // the app cache first and hand it out through the FileProvider.

    private fun downloadFilesEntry(entry: Api.FilesEntry) {
        setStatus("Downloading “${entry.name}”…", "files")
        thread {
            try {
                val where: String
                val openUri: Uri
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, entry.name)
                        put(MediaStore.Downloads.MIME_TYPE, filesMimeOf(entry.name, entry.contentType))
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/LJM3 Files")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Could not create the download.")
                    try {
                        val out = contentResolver.openOutputStream(uri)
                            ?: throw IllegalStateException("Could not open the download for writing.")
                        out.use { Api.filesDownloadToStream(this, entry.path, it) { _, _ -> } }
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                    } catch (e: Exception) {
                        try { contentResolver.delete(uri, null, null) } catch (ignored: Exception) { }
                        throw e
                    }
                    where = "Downloads/LJM3 Files"
                    openUri = uri
                } else {
                    val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "LJM3 Files").apply { mkdirs() }
                    val dest = File(dir, entry.name)
                    Api.filesDownloadToFile(this, entry.path, dest) { _, _ -> }
                    where = dest.absolutePath
                    openUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", dest)
                }
                post {
                    setStatus("Downloaded “${entry.name}” to $where.", "files")
                    AlertDialog.Builder(this)
                        .setTitle("Downloaded")
                        .setMessage("“${entry.name}” is in $where.")
                        .setPositiveButton("Open") { _, _ -> openUriWithChooser(openUri, entry) }
                        .setNeutralButton("Share") { _, _ -> shareUri(openUri, entry) }
                        .setNegativeButton("Done", null)
                        .show()
                }
            } catch (e: Exception) {
                Diag.record(this, "filesDownload", e)
                post {
                    setStatus("Download failed: ${e.message}", "files")
                    toast("Download failed — ${e.message}")
                }
            }
        }
    }

    /** Streams the file into the app cache and returns its FileProvider uri. */
    private fun cacheFilesEntry(entry: Api.FilesEntry): Uri {
        val dir = File(cacheDir, "files").apply { mkdirs() }
        val dest = File(dir, entry.name.replace(Regex("[/\\\\]"), "_"))
        Api.filesDownloadToFile(this, entry.path, dest) { _, _ -> }
        return FileProvider.getUriForFile(this, "$packageName.fileprovider", dest)
    }

    private fun openUriWithChooser(uri: Uri, entry: Api.FilesEntry) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, filesMimeOf(entry.name, entry.contentType))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Open “${entry.name}”"))
        } catch (e: Exception) {
            toast("No app on this phone can open “${entry.name}”.")
        }
    }

    private fun shareUri(uri: Uri, entry: Api.FilesEntry) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = filesMimeOf(entry.name, entry.contentType)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share “${entry.name}”"))
        } catch (e: Exception) {
            toast("Could not share “${entry.name}”.")
        }
    }

    private fun openFilesEntry(entry: Api.FilesEntry) {
        setStatus("Preparing “${entry.name}”…", "files")
        thread {
            try {
                val uri = cacheFilesEntry(entry)
                post { setStatus("Opening “${entry.name}”.", "files"); openUriWithChooser(uri, entry) }
            } catch (e: Exception) {
                Diag.record(this, "filesOpen", e)
                post {
                    setStatus("Could not prepare “${entry.name}”: ${e.message}", "files")
                    toast("Could not open — ${e.message}")
                }
            }
        }
    }

    private fun shareFilesEntry(entry: Api.FilesEntry) {
        setStatus("Preparing “${entry.name}”…", "files")
        thread {
            try {
                val uri = cacheFilesEntry(entry)
                post { shareUri(uri, entry) }
            } catch (e: Exception) {
                Diag.record(this, "filesShare", e)
                post {
                    setStatus("Could not prepare “${entry.name}”: ${e.message}", "files")
                    toast("Could not share — ${e.message}")
                }
            }
        }
    }

    // ---- upload: multipart with per-part retry and persisted resume
    // The large-file mechanism (Luddy, 2026-12-13): parts of
    // 16 MiB (grown only if a file would need more than ~9,000
    // parts), each part retried up to 5 attempts with backoff, and
    // the session state — key, uploadId, name, size, folder, part
    // size, and every stored part's etag — persisted in
    // SharedPreferences ("files_upload_resume") after init and
    // after every part. Re-picking the same file (same name, size,
    // and destination folder) reconciles against the server via
    // upload-parts and sends only the missing parts. A failure
    // names the part and KEEPS the resume state; nothing ever
    // auto-aborts. Only the explicit Cancel / Discard discards
    // (server abort + state cleared).

    private var filesProgressDialog: AlertDialog? = null
    private var filesProgressBar: ProgressBar? = null
    private var filesProgressText: TextView? = null

    private fun launchFilesUploadPicker() {
        if (filesUploadActive) { toast("An upload is already running."); return }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            navDeviceInitialUri()?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
        startActivityForResult(intent, REQ_FILES_UPLOAD)
    }

    private fun showFilesProgress(title: String) {
        hideFilesProgress()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        filesProgressText = label("Preparing…", 13.5f, SUB)
        col.addView(filesProgressText)
        filesProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        col.addView(filesProgressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)).apply { topMargin = dp(10) })
        filesProgressDialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(col)
            .setNegativeButton("Cancel Upload") { _, _ ->
                // Explicit cancel discards: the running upload
                // aborts its server session and clears its resume
                // state at the next part boundary.
                filesUploadCancel = true
                setStatus("Cancelling the upload…", "files")
            }
            .setCancelable(false)
            .show()
    }

    private fun updateFilesProgress(percent: Int, message: String) {
        filesProgressBar?.isIndeterminate = false
        filesProgressBar?.progress = percent
        filesProgressText?.text = message
    }

    private fun hideFilesProgress() {
        try { filesProgressDialog?.dismiss() } catch (e: Exception) { }
        filesProgressDialog = null
        filesProgressBar = null
        filesProgressText = null
    }

    private data class FilesResume(val key: String, val uploadId: String, val name: String,
                                   val size: Long, val folder: String, val partBytes: Long,
                                   val parts: MutableMap<Int, String>)

    private fun filesResumeId(folder: String, name: String, size: Long): String = "$folder\n$name\n$size"

    private fun loadFilesResume(id: String): FilesResume? {
        return try {
            val raw = getSharedPreferences("files_upload_resume", MODE_PRIVATE).getString(id, null) ?: return null
            val o = JSONObject(raw)
            val parts = HashMap<Int, String>()
            val pa = o.optJSONObject("parts")
            if (pa != null) {
                val keys = pa.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    parts[k.toInt()] = pa.optString(k, "")
                }
            }
            FilesResume(o.optString("key", ""), o.optString("uploadId", ""),
                o.optString("name", ""), o.optLong("size", -1), o.optString("folder", ""),
                o.optLong("partBytes", 16L * 1024 * 1024), parts)
        } catch (e: Exception) { null }
    }

    private fun saveFilesResume(id: String, r: FilesResume) {
        try {
            val pa = JSONObject()
            for ((n, etag) in r.parts) pa.put(n.toString(), etag)
            val o = JSONObject()
                .put("key", r.key).put("uploadId", r.uploadId).put("name", r.name)
                .put("size", r.size).put("folder", r.folder).put("partBytes", r.partBytes)
                .put("parts", pa).put("updated", System.currentTimeMillis())
            getSharedPreferences("files_upload_resume", MODE_PRIVATE).edit().putString(id, o.toString()).apply()
        } catch (e: Exception) {
            Diag.record(this, "filesResumeSave", e)
        }
    }

    private fun clearFilesResume(id: String) {
        getSharedPreferences("files_upload_resume", MODE_PRIVATE).edit().remove(id).apply()
    }

    private fun uriSize(uri: Uri): Long {
        return try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) c.getLong(idx) else -1L
            } ?: -1L
        } catch (e: Exception) { -1L }
    }

    /** Reads [len] bytes at [offset] from a picked document,
     *  seeking through its file descriptor when the provider
     *  allows it (the large-file path), else skipping. */
    private fun readUriPart(uri: Uri, offset: Long, len: Int): ByteArray {
        val buf = ByteArray(len)
        if (len == 0) return buf
        val pfd = contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("Could not open the picked file.")
        pfd.use { fd ->
            FileInputStream(fd.fileDescriptor).use { input ->
                var positioned = false
                try {
                    input.channel.position(offset)
                    positioned = true
                } catch (e: Exception) { /* fall through to skipping */ }
                if (!positioned) {
                    var skipped = 0L
                    while (skipped < offset) {
                        val n = input.skip(offset - skipped)
                        if (n <= 0) {
                            if (input.read() < 0) break
                            skipped++
                        } else skipped += n
                    }
                }
                var got = 0
                while (got < len) {
                    val n = input.read(buf, got, len - got)
                    if (n < 0) break
                    got += n
                }
                if (got < len) throw IllegalStateException("The picked file ended early (${got} of $len bytes read).")
            }
        }
        return buf
    }

    private fun startFilesUploads(uris: List<Uri>) {
        if (filesUploadActive) { toast("An upload is already running."); return }
        filesUploadActive = true
        filesUploadCancel = false
        val folder = filesFolder
        showFilesProgress(if (uris.size == 1) "Uploading to ${filesFolderLabel(folder)}"
                          else "Uploading ${uris.size} files to ${filesFolderLabel(folder)}")
        thread {
            var doneCount = 0
            var failure: String? = null
            for ((i, uri) in uris.withIndex()) {
                if (filesUploadCancel) break
                val ok = try {
                    uploadOneFilesUri(uri, folder, i + 1, uris.size)
                } catch (e: Exception) {
                    Diag.record(this, "filesUpload", e)
                    post {
                        hideFilesProgress()
                        showFilesUploadFailure(uri, folder, e, uris.size - i - 1)
                    }
                    failure = e.message
                    false
                }
                if (!ok) break
                doneCount++
            }
            val cancelled = filesUploadCancel
            post {
                filesUploadActive = false
                if (failure == null) {
                    hideFilesProgress()
                    when {
                        cancelled -> {
                            setStatus("Upload cancelled and discarded.", "files")
                            toast("Upload cancelled.")
                        }
                        doneCount > 0 -> {
                            setStatus("Uploaded $doneCount ${if (doneCount == 1) "file" else "files"} to ${filesFolderLabel(folder)}.", "files")
                            toast("Upload complete.")
                        }
                    }
                    refreshFiles()
                }
            }
        }
    }

    /**
     * Uploads one picked file; returns false only when the user
     * cancelled (session discarded). Throws on failure with the
     * resume state kept and the failing part named.
     */
    private fun uploadOneFilesUri(uri: Uri, folder: String, index: Int, total: Int): Boolean {
        var name = displayName(uri) ?: "upload"
        name = name.substringAfterLast('/').substringAfterLast('\\')
        if (name.isBlank()) name = "upload"
        var size = uriSize(uri)
        val mime = contentResolver.getType(uri) ?: filesMimeOf(name, "")
        var staged: File? = null
        if (size < 0) {
            // No size from the provider: stage a copy to learn it
            // (multipart needs the size up front and for resume).
            post { updateFilesProgress(0, "Preparing “$name”…") }
            val dir = File(cacheDir, "stage").apply { mkdirs() }
            val f = File(dir, "files-" + name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            contentResolver.openInputStream(uri)?.use { input ->
                f.outputStream().use { input.copyTo(it) }
            } ?: throw IllegalStateException("Could not open “$name”.")
            staged = f
            size = f.length()
        }
        try {
            val readPart: (Long, Int) -> ByteArray = if (staged != null) {
                { offset, len ->
                    val buf = ByteArray(len)
                    java.io.RandomAccessFile(staged, "r").use { raf ->
                        raf.seek(offset)
                        if (len > 0) raf.readFully(buf)
                    }
                    buf
                }
            } else {
                { offset, len -> readUriPart(uri, offset, len) }
            }
            return uploadFilesStream(name, size, mime, folder, index, total, readPart)
        } finally {
            staged?.delete()
        }
    }

    private fun uploadFilesStream(name: String, size: Long, mime: String, folder: String,
                                  index: Int, total: Int,
                                  readPart: (Long, Int) -> ByteArray): Boolean {
        val id = filesResumeId(folder, name, size)
        var resume = loadFilesResume(id)
        if (resume != null && (resume.key.isEmpty() || resume.uploadId.isEmpty())) {
            clearFilesResume(id)
            resume = null
        }
        if (resume != null) {
            // Reconcile with the server: its part list is the
            // truth. A session it no longer holds starts over.
            val (exists, serverParts) = Api.filesUploadParts(this, resume.key, resume.uploadId)
            if (!exists) {
                clearFilesResume(id)
                resume = null
            } else {
                resume.parts.clear()
                for (p in serverParts) if (p.etag.isNotEmpty()) resume.parts[p.partNumber] = p.etag
                saveFilesResume(id, resume)
            }
        }
        if (resume == null) {
            var partBytes = 16L * 1024 * 1024
            while (size > partBytes * 9000L) partBytes *= 2
            val init = Api.filesUploadInit(this, folder, name, size, mime)
            resume = FilesResume(init.key, init.uploadId, name, size, folder, partBytes, HashMap())
            saveFilesResume(id, resume)
        }
        val r = resume
        val partBytes = r.partBytes
        val partCount = if (size == 0L) 1 else ((size + partBytes - 1) / partBytes).toInt()
        fun partLen(n: Int): Int {
            if (size == 0L) return 0
            val offset = (n - 1) * partBytes
            return minOf(partBytes, size - offset).toInt()
        }
        fun bytesDone(): Long {
            var sum = 0L
            for (n in r.parts.keys) if (n in 1..partCount) sum += partLen(n)
            return sum
        }
        val resumedParts = r.parts.size
        if (resumedParts > 0) {
            post {
                updateFilesProgress(
                    if (size > 0) (bytesDone() * 100 / size).toInt() else 0,
                    "Resuming “$name” — $resumedParts of $partCount parts already stored.")
                setStatus("Resuming upload of “$name” ($resumedParts of $partCount parts already stored).", "files")
            }
        }
        for (n in 1..partCount) {
            if (r.parts.containsKey(n)) continue
            if (filesUploadCancel) {
                discardFilesUpload(id, r)
                return false
            }
            val offset = (n - 1) * partBytes
            val len = partLen(n)
            var attempt = 0
            var lastError: Exception? = null
            var stored: Api.UploadPart? = null
            while (attempt < 5 && stored == null) {
                attempt++
                try {
                    val bytes = readPart(offset, len)
                    stored = Api.filesUploadPart(this, r.key, r.uploadId, n, bytes, len)
                } catch (e: Exception) {
                    lastError = e
                    Diag.record(this, "filesUploadPart $n attempt $attempt", e)
                    val code = (e as? Api.ApiException)?.code ?: -1
                    // A definitive refusal (auth, bad request) will
                    // not heal by retrying; transient failures will.
                    if (code in 400..499 && code != 408 && code != 429) break
                    if (attempt < 5) {
                        if (filesUploadCancel) break
                        post {
                            updateFilesProgress(
                                if (size > 0) (bytesDone() * 100 / size).toInt() else 0,
                                "Part $n of $partCount hit a problem — retrying (attempt ${attempt + 1} of 5)…")
                        }
                        Thread.sleep(minOf(2000L shl (attempt - 1), 30000L))
                    }
                }
            }
            if (filesUploadCancel) {
                discardFilesUpload(id, r)
                return false
            }
            if (stored == null) {
                // Failure: name the part, keep the resume state,
                // never auto-abort.
                throw IllegalStateException(
                    "Upload of “$name” failed at part $n of $partCount after $attempt " +
                    "${if (attempt == 1) "attempt" else "attempts"}: ${lastError?.message ?: "unknown error"}")
            }
            r.parts[n] = stored.etag
            saveFilesResume(id, r)
            val done = bytesDone()
            post {
                updateFilesProgress(
                    if (size > 0) (done * 100 / size).toInt() else 100,
                    "File $index of $total: “$name” — part $n of $partCount · ${fmtSize(done)} of ${fmtSize(size)}")
                setStatus("Uploading “$name” — part $n of $partCount (${fmtSize(done)} of ${fmtSize(size)}).", "files")
            }
        }
        if (filesUploadCancel) {
            discardFilesUpload(id, r)
            return false
        }
        val parts = (1..partCount).map { Api.UploadPart(it, r.parts[it] ?: "") }
        var completeError: Exception? = null
        var completed = false
        for (attempt in 1..3) {
            try {
                Api.filesUploadComplete(this, r.key, r.uploadId, parts)
                completed = true
                break
            } catch (e: Exception) {
                completeError = e
                Diag.record(this, "filesUploadComplete attempt $attempt", e)
                if (attempt < 3) Thread.sleep(2000L shl (attempt - 1))
            }
        }
        if (!completed) {
            throw IllegalStateException(
                "All $partCount parts of “$name” are stored, but finishing the upload failed: " +
                "${completeError?.message ?: "unknown error"}")
        }
        clearFilesResume(id)
        return true
    }

    /** Explicit discard: server abort (best effort) + resume cleared. */
    private fun discardFilesUpload(id: String, r: FilesResume) {
        try {
            Api.filesUploadAbort(this, r.key, r.uploadId)
        } catch (e: Exception) {
            Diag.record(this, "filesUploadAbort", e)
        }
        clearFilesResume(id)
    }

    private fun showFilesUploadFailure(uri: Uri, folder: String, e: Exception, remaining: Int) {
        val name = displayName(uri) ?: "the file"
        val size = uriSize(uri)
        setStatus("${e.message} Resume is kept — pick the same file again to continue where it stopped.", "files")
        val remainingNote = if (remaining > 0)
            " The other $remaining ${if (remaining == 1) "file was" else "files were"} not attempted." else ""
        AlertDialog.Builder(this)
            .setTitle("Upload failed")
            .setMessage("${e.message}\n\nThe parts already stored are kept on the server. Resume now, pick “$name” again later to continue, or discard the partial upload.$remainingNote")
            .setPositiveButton("Resume Now") { _, _ -> startFilesUploads(listOf(uri)) }
            .setNeutralButton("Discard Upload") { _, _ ->
                thread {
                    if (size >= 0) {
                        val id = filesResumeId(folder, name.substringAfterLast('/'), size)
                        loadFilesResume(id)?.let { discardFilesUpload(id, it) }
                    }
                    post {
                        setStatus("Partial upload of “$name” discarded.", "files")
                        toast("Partial upload discarded.")
                        refreshFiles()
                    }
                }
            }
            .setNegativeButton("Later") { _, _ -> refreshFiles() }
            .show()
    }

    // ---- saved playlists

    private fun refreshFilesPlaylists() {
        setStatus("Loading the saved playlists…", "files")
        thread {
            try {
                val playlists = Api.playlistsList(this)
                post {
                    filesPlaylists = playlists
                    filesPlaylistsLoaded = true
                    filesSwipe.isRefreshing = false
                    if (filesMode == "playlistItems") {
                        filesOpenPlaylist = playlists.firstOrNull { it.id == filesOpenPlaylist?.id }
                        if (filesOpenPlaylist == null) filesMode = "playlists"
                    }
                    setStatus("${playlists.size} saved ${if (playlists.size == 1) "playlist" else "playlists"}.", "files")
                    if (currentType == "files") renderFiles()
                }
            } catch (e: Exception) {
                Diag.record(this, "playlistsList", e)
                post {
                    filesSwipe.isRefreshing = false
                    setStatus("Could not load the playlists: ${e.message}", "files")
                    if (currentType == "files") renderFiles()
                }
            }
        }
    }

    private data class QueueItem(val path: String, val name: String, val contentType: String)

    /** The playable queue: missing and archived items are skipped (v1.35). */
    private fun playlistQueue(pl: Api.Playlist): List<QueueItem> =
        pl.items.filter { !it.missing && !it.archived }
            .map { QueueItem(it.path, it.name, it.contentType) }

    private fun playPlaylist(pl: Api.Playlist, startIndex: Int = 0) {
        val queue = playlistQueue(pl)
        if (queue.isEmpty()) {
            toast("“${pl.name}” has nothing playable — its items are missing or archived.")
            return
        }
        openPlayer(queue, startIndex.coerceIn(0, queue.size - 1), pl.name)
    }

    private fun playlistActions(pl: Api.Playlist) {
        val options = arrayOf("Play", "View Items", "Rename", "Delete")
        AlertDialog.Builder(this)
            .setTitle(pl.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> playPlaylist(pl)
                    1 -> {
                        filesOpenPlaylist = pl
                        filesMode = "playlistItems"
                        renderFiles()
                    }
                    2 -> showRenamePlaylist(pl)
                    3 -> confirmDeletePlaylist(pl)
                }
            }
            .show()
    }

    private fun showRenamePlaylist(pl: Api.Playlist) {
        val nameF = field("Playlist name").apply { setText(pl.name) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(nameF)
        AlertDialog.Builder(this)
            .setTitle("Rename Playlist")
            .setView(col)
            .setPositiveButton("Rename") { _, _ ->
                val name = nameF.text.toString().trim()
                if (name.isEmpty() || name == pl.name) return@setPositiveButton
                thread {
                    try {
                        Api.playlistRename(this, pl.id, name)
                        post { toast("Playlist renamed to: $name"); refreshFilesPlaylists() }
                    } catch (e: Exception) {
                        Diag.record(this, "playlistRename", e)
                        post { toast("Rename failed — ${e.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeletePlaylist(pl: Api.Playlist) {
        AlertDialog.Builder(this)
            .setTitle("Delete this playlist?")
            .setMessage("“${pl.name}” (${pl.items.size} ${if (pl.items.size == 1) "item" else "items"}) will be deleted. The files themselves stay in the repository.")
            .setPositiveButton("Delete") { _, _ ->
                thread {
                    try {
                        Api.playlistDelete(this, pl.id)
                        post {
                            if (filesOpenPlaylist?.id == pl.id) {
                                filesOpenPlaylist = null
                                filesMode = "playlists"
                            }
                            toast("Playlist deleted: ${pl.name}")
                            refreshFilesPlaylists()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "playlistDelete", e)
                        post { toast("Delete failed — ${e.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun playlistItemActions(pl: Api.Playlist, item: Api.PlaylistItem, index: Int) {
        val options = arrayOf("Play From Here", "Download", "Remove From Playlist")
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val queue = playlistQueue(pl)
                        val start = queue.indexOfFirst { it.path == item.path }
                        when {
                            start >= 0 -> openPlayer(queue, start, pl.name)
                            item.archived ->
                                toast("That item is archived — restore it from Files to play it.")
                            else -> toast("That item is missing from the repository.")
                        }
                    }
                    1 -> downloadFilesEntry(Api.FilesEntry(item.path, item.name,
                        item.path.substringBeforeLast('/', ""), -1, "", item.contentType, false))
                    2 -> confirmRemovePlaylistItem(pl, item, index)
                }
            }
            .show()
    }

    private fun confirmRemovePlaylistItem(pl: Api.Playlist, item: Api.PlaylistItem, index: Int) {
        AlertDialog.Builder(this)
            .setTitle("Remove from playlist?")
            .setMessage("“${item.name}” will be removed from “${pl.name}”. The file itself stays in the repository.")
            .setPositiveButton("Remove") { _, _ ->
                thread {
                    try {
                        Api.playlistRemoveItem(this, pl.id, item.path, index)
                        post { toast("Removed: ${item.name}"); refreshFilesPlaylists() }
                    } catch (e: Exception) {
                        Diag.record(this, "playlistRemoveItem", e)
                        post { toast("Remove failed — ${e.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Add one file to a saved playlist, or to a new one. */
    private fun showAddToPlaylistDialog(path: String, name: String) {
        thread {
            val playlists = try {
                Api.playlistsList(this)
            } catch (e: Exception) {
                Diag.record(this, "playlistsListForAdd", e)
                post { toast("Could not load the playlists — ${e.message}") }
                return@thread
            }
            post {
                filesPlaylists = playlists
                filesPlaylistsLoaded = true
                val labels = (playlists.map { it.name } + "New playlist…").toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Add “$name” to…")
                    .setItems(labels) { _, which ->
                        if (which < playlists.size) {
                            val pl = playlists[which]
                            thread {
                                try {
                                    Api.playlistAddItem(this, pl.id, path)
                                    post {
                                        toast("Added to “${pl.name}”.")
                                        setStatus("Added “$name” to playlist “${pl.name}”.", "files")
                                        refreshFilesPlaylistsIfShown()
                                    }
                                } catch (e: Exception) {
                                    Diag.record(this, "playlistAddItem", e)
                                    post { toast("Add failed — ${e.message}") }
                                }
                            }
                        } else {
                            showSavePlaylistDialog(listOf(path), name.substringBeforeLast('.', name))
                        }
                    }
                    .show()
            }
        }
    }

    private fun refreshFilesPlaylistsIfShown() {
        if (filesMode == "playlists" || filesMode == "playlistItems") refreshFilesPlaylists()
        else filesPlaylistsLoaded = false
    }

    /** Save a set of paths as a new named playlist. */
    private fun showSavePlaylistDialog(paths: List<String>, suggestedName: String) {
        val nameF = field("Playlist name").apply { setText(suggestedName) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        col.addView(label("${paths.size} ${if (paths.size == 1) "item" else "items"} will be saved as a playlist.", 13f, SUB).apply {
            setPadding(0, 0, 0, dp(8))
        })
        col.addView(nameF)
        AlertDialog.Builder(this)
            .setTitle("Save Playlist")
            .setView(col)
            .setPositiveButton("Save") { _, _ ->
                val name = nameF.text.toString().trim()
                if (name.isEmpty()) { toast("Enter a playlist name."); return@setPositiveButton }
                thread {
                    try {
                        Api.playlistCreate(this, name, paths)
                        post {
                            toast("Playlist saved: $name")
                            setStatus("Saved playlist “$name” (${paths.size} items).", "files")
                            refreshFilesPlaylistsIfShown()
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "playlistCreate", e)
                        post { toast("Save failed — ${e.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- preview / play-current-folder

    /** Play Folder's queue: archived files are skipped (v1.35),
     *  even while Show Archived is revealing them. Tapping an
     *  archived file itself still previews it on its own
     *  (previewFilesEntry's single-item fallback). */
    private fun folderQueue(): List<QueueItem> =
        filesFiles.filter { !it.archived && filesPlayable(it.name, it.contentType) }
            .map { QueueItem(it.path, it.name, it.contentType) }

    private fun previewFilesEntry(entry: Api.FilesEntry) {
        if (!filesPlayable(entry.name, entry.contentType)) {
            // Not playable in the player: download + open via intent.
            openFilesEntry(entry)
            return
        }
        val queue = folderQueue()
        val start = queue.indexOfFirst { it.path == entry.path }
        if (start >= 0) {
            openPlayer(queue, start, if (filesQuery.isNotEmpty()) "Search results" else filesFolderLabel(filesFolder))
        } else {
            openPlayer(listOf(QueueItem(entry.path, entry.name, entry.contentType)), 0, entry.name)
        }
    }

    private fun playCurrentFilesFolder() {
        val queue = folderQueue()
        if (queue.isEmpty()) {
            toast("Nothing playable in this folder.")
            setStatus("Nothing playable in ${filesFolderLabel(filesFolder)}.", "files")
            return
        }
        openPlayer(queue, 0, if (filesQuery.isNotEmpty()) "Search results" else filesFolderLabel(filesFolder))
    }

    // ---- queue player
    // A full-screen overlay on the root frame: title + counter,
    // the content area (image / VideoView / audio / document),
    // transport controls, and playlist actions. Video and audio
    // stream from /files/api/preview with the dashboard sign-in
    // header and auto-advance on completion; images advance after
    // the dwell (10/30/60 seconds, default 10 — Luddy's
    // correction); PDF/text documents step manually, with the
    // same dwell available as an opt-in Auto toggle.

    private var playerView: View? = null
    private var playerQueue: List<QueueItem> = emptyList()
    private var playerIndex = 0
    private var playerTitleText = ""
    private var playerDwellSec = 10
    private var playerDocAuto = false
    private var playerPlaying = true
    private var playerGeneration = 0
    private lateinit var playerTitleLabel: TextView
    private lateinit var playerCounterLabel: TextView
    private lateinit var playerContent: FrameLayout
    private lateinit var playerPlayBtn: Button
    private lateinit var playerDwellBtn: Button
    private lateinit var playerAutoBtn: Button
    private lateinit var playerPosLabel: TextView
    private var playerMedia: MediaPlayer? = null
    private var playerVideo: VideoView? = null
    private val playerDwellRunnable = Runnable { advancePlayer(1, auto = true) }
    private val playerPosRunnable = object : Runnable {
        override fun run() {
            if (playerView == null) return
            updatePlayerPos()
            ui.postDelayed(this, 500)
        }
    }

    private fun openPlayer(queue: List<QueueItem>, startIndex: Int, title: String) {
        if (queue.isEmpty()) return
        closePlayer()
        playerQueue = queue
        playerIndex = startIndex.coerceIn(0, queue.size - 1)
        playerTitleText = title
        playerPlaying = true
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        playerTitleLabel = label(title, 16f, GOLD).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(playerTitleLabel)
        playerCounterLabel = label("", 12.5f, SUB).apply { setPadding(0, dp(2), 0, dp(8)) }
        col.addView(playerCounterLabel)
        playerContent = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        col.addView(playerContent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        playerPosLabel = label("", 12.5f, SUB).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        col.addView(playerPosLabel)
        val transport = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val prevBtn = darkButton("⏮ Prev")
        prevBtn.setOnClickListener { advancePlayer(-1, auto = false) }
        playerPlayBtn = goldButton("⏸ Pause")
        playerPlayBtn.setOnClickListener { togglePlayerPlay() }
        val nextBtn = darkButton("Next ⏭")
        nextBtn.setOnClickListener { advancePlayer(1, auto = false) }
        playerDwellBtn = darkButton("Dwell: ${playerDwellSec}s")
        playerDwellBtn.setOnClickListener {
            playerDwellSec = when (playerDwellSec) { 10 -> 30; 30 -> 60; else -> 10 }
            playerDwellBtn.text = "Dwell: ${playerDwellSec}s"
            schedulePlayerDwell()
        }
        for (b in listOf(prevBtn, playerPlayBtn, nextBtn, playerDwellBtn)) {
            styleActionBtnCompact(b)
            transport.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        col.addView(transport)
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        playerAutoBtn = darkButton("Doc Auto: Off")
        playerAutoBtn.setOnClickListener {
            playerDocAuto = !playerDocAuto
            playerAutoBtn.text = "Doc Auto: " + if (playerDocAuto) "On" else "Off"
            schedulePlayerDwell()
        }
        val addBtn = darkButton("Add to Playlist")
        addBtn.setOnClickListener {
            playerQueue.getOrNull(playerIndex)?.let { showAddToPlaylistDialog(it.path, it.name) }
        }
        val saveBtn = darkButton("Save Queue")
        saveBtn.setOnClickListener {
            showSavePlaylistDialog(playerQueue.map { it.path }, playerTitleText)
        }
        val closeBtn = darkButton("Close")
        closeBtn.setOnClickListener { closePlayer() }
        for (b in listOf(playerAutoBtn, addBtn, saveBtn, closeBtn)) {
            styleActionBtnCompact(b)
            actions.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        col.addView(actions)
        playerView = col
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ui.post(playerPosRunnable)
        showPlayerItem()
    }

    private fun closePlayer() {
        val view = playerView ?: return
        playerGeneration++
        ui.removeCallbacks(playerDwellRunnable)
        ui.removeCallbacks(playerPosRunnable)
        releasePlayerMedia()
        root.removeView(view)
        playerView = null
        playerQueue = emptyList()
    }

    private fun releasePlayerMedia() {
        try { playerVideo?.stopPlayback() } catch (e: Exception) { }
        playerVideo = null
        try { playerMedia?.release() } catch (e: Exception) { }
        playerMedia = null
    }

    private fun playerIsDoc(item: QueueItem): Boolean {
        val mime = filesMimeOf(item.name, item.contentType)
        return mime == "application/pdf" || mime.startsWith("text/")
    }

    private fun showPlayerItem() {
        val item = playerQueue.getOrNull(playerIndex) ?: run { closePlayer(); return }
        val gen = ++playerGeneration
        ui.removeCallbacks(playerDwellRunnable)
        releasePlayerMedia()
        playerContent.removeAllViews()
        playerTitleLabel.text = item.name
        playerCounterLabel.text = "${playerIndex + 1} of ${playerQueue.size} · $playerTitleText"
        playerPosLabel.text = ""
        playerPlaying = true
        playerPlayBtn.text = "⏸ Pause"
        playerAutoBtn.visibility = if (playerIsDoc(item)) View.VISIBLE else View.INVISIBLE
        val mime = filesMimeOf(item.name, item.contentType)
        val headers = HashMap<String, String>()
        Credentials.authHeader(this)?.let { headers["Authorization"] = it }
        when {
            mime.startsWith("image/") -> {
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                playerContent.addView(iv)
                playerPosLabel.text = "Loading image…"
                thread {
                    try {
                        val bytes = Api.filesFetchBytes(this, item.path, 128L * 1024 * 1024)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        var sample = 1
                        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2048) sample *= 2
                        val bmp = decodeOriented(bytes, sample)
                        post {
                            if (gen != playerGeneration || playerView == null) return@post
                            if (bmp != null) {
                                iv.setImageBitmap(bmp)
                                playerPosLabel.text = ""
                            } else {
                                playerPosLabel.text = "Could not display this image."
                            }
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "playerImage", e)
                        post {
                            if (gen == playerGeneration && playerView != null) {
                                playerPosLabel.text = "Could not load the image: ${e.message}"
                            }
                        }
                    }
                }
                schedulePlayerDwell()
            }
            mime.startsWith("video/") -> {
                val vv = VideoView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
                }
                playerVideo = vv
                playerContent.addView(vv)
                playerPosLabel.text = "Loading video…"
                vv.setOnPreparedListener { mp ->
                    if (gen != playerGeneration) return@setOnPreparedListener
                    playerPosLabel.text = ""
                    if (playerPlaying) vv.start()
                }
                vv.setOnCompletionListener {
                    if (gen == playerGeneration) advancePlayer(1, auto = true)
                }
                vv.setOnErrorListener { _, what, extra ->
                    if (gen == playerGeneration) {
                        playerPosLabel.text = "Video playback failed ($what/$extra). Use Next, or download the file."
                    }
                    true
                }
                vv.setVideoURI(Uri.parse(Api.filesPreviewUrl(item.path)), headers)
            }
            mime.startsWith("audio/") -> {
                val labelView = label("🎵\n${item.name}", 18f, TEXT).apply {
                    gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                playerContent.addView(labelView)
                playerPosLabel.text = "Loading audio…"
                val mp = MediaPlayer()
                playerMedia = mp
                try {
                    mp.setDataSource(this, Uri.parse(Api.filesPreviewUrl(item.path)), headers)
                    mp.setOnPreparedListener {
                        if (gen != playerGeneration) return@setOnPreparedListener
                        playerPosLabel.text = ""
                        if (playerPlaying) mp.start()
                    }
                    mp.setOnCompletionListener {
                        if (gen == playerGeneration) advancePlayer(1, auto = true)
                    }
                    mp.setOnErrorListener { _, what, extra ->
                        if (gen == playerGeneration) {
                            playerPosLabel.text = "Audio playback failed ($what/$extra). Use Next, or download the file."
                        }
                        true
                    }
                    mp.prepareAsync()
                } catch (e: Exception) {
                    Diag.record(this, "playerAudio", e)
                    playerPosLabel.text = "Could not play the audio: ${e.message}"
                }
            }
            mime.startsWith("text/") -> {
                val scroll = ScrollView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(CARD)
                }
                val tv = label("Loading…", 14f, TEXT).apply { setPadding(dp(14), dp(12), dp(14), dp(12)) }
                scroll.addView(tv)
                playerContent.addView(scroll)
                thread {
                    try {
                        val bytes = Api.filesFetchBytes(this, item.path, 2L * 1024 * 1024)
                        val text = String(bytes, Charsets.UTF_8)
                        post {
                            if (gen == playerGeneration && playerView != null) tv.text = text
                        }
                    } catch (e: Exception) {
                        Diag.record(this, "playerText", e)
                        post {
                            if (gen == playerGeneration && playerView != null) {
                                tv.text = "Could not load this document: ${e.message}\n\nUse Open in the file's ⋯ menu to download and open it."
                            }
                        }
                    }
                }
                schedulePlayerDwell()
            }
            else -> {
                // PDF and anything else: a document step. Open
                // downloads it and hands it to a viewer app.
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                col.addView(label("${filesGlyph(item.name, item.contentType, false)}\n${item.name}", 18f, TEXT).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(16), 0, dp(16), dp(16))
                })
                val openBtn = goldButton("Open Document")
                openBtn.setOnClickListener {
                    openFilesEntry(Api.FilesEntry(item.path, item.name,
                        item.path.substringBeforeLast('/', ""), -1, "", item.contentType, false))
                }
                col.addView(openBtn, LinearLayout.LayoutParams(dp(200), dp(46)).apply { gravity = Gravity.CENTER_HORIZONTAL })
                playerContent.addView(col)
                schedulePlayerDwell()
            }
        }
    }

    /** Images dwell; documents dwell only with Doc Auto on. */
    private fun schedulePlayerDwell() {
        ui.removeCallbacks(playerDwellRunnable)
        if (playerView == null || !playerPlaying) return
        val item = playerQueue.getOrNull(playerIndex) ?: return
        val mime = filesMimeOf(item.name, item.contentType)
        val dwells = mime.startsWith("image/") || (playerIsDoc(item) && playerDocAuto)
        if (dwells) ui.postDelayed(playerDwellRunnable, playerDwellSec * 1000L)
    }

    private fun advancePlayer(step: Int, auto: Boolean) {
        if (playerView == null) return
        val next = playerIndex + step
        if (next < 0) {
            toast("Start of the queue.")
            return
        }
        if (next >= playerQueue.size) {
            setStatus("Finished playing “$playerTitleText” (${playerQueue.size} items).", "files")
            toast("Finished: $playerTitleText")
            closePlayer()
            return
        }
        playerIndex = next
        showPlayerItem()
    }

    private fun togglePlayerPlay() {
        playerPlaying = !playerPlaying
        playerPlayBtn.text = if (playerPlaying) "⏸ Pause" else "▶ Play"
        try {
            playerVideo?.let { if (playerPlaying) it.start() else it.pause() }
        } catch (e: Exception) { }
        try {
            playerMedia?.let { if (playerPlaying) it.start() else it.pause() }
        } catch (e: Exception) { }
        schedulePlayerDwell()
    }

    private fun fmtClock(ms: Int): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
    }

    private fun updatePlayerPos() {
        if (!::playerPosLabel.isInitialized) return
        try {
            val vv = playerVideo
            val mp = playerMedia
            when {
                vv != null && vv.duration > 0 ->
                    playerPosLabel.text = "${fmtClock(vv.currentPosition)} / ${fmtClock(vv.duration)}"
                mp != null && mp.duration > 0 ->
                    playerPosLabel.text = "${fmtClock(mp.currentPosition)} / ${fmtClock(mp.duration)}"
            }
        } catch (e: Exception) { /* player mid-release */ }
    }

    // ---- Files list adapter (the TravelAdapter shape)

    inner class FilesAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var rows: MutableList<FilesRow> = ArrayList()

        inner class EntryHolder(v: View) : RecyclerView.ViewHolder(v) {
            val glyph: TextView = v.findViewById(61)
            val name: TextView = v.findViewById(62)
            val sub: TextView = v.findViewById(63)
            val menuBtn: Button = v.findViewById(64)
        }

        inner class SimpleHolder(v: View) : RecyclerView.ViewHolder(v) {
            val text: TextView = v as TextView
        }

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is FilesRow.Up, is FilesRow.Message -> 0
            else -> 1
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return if (viewType == 0) {
                SimpleHolder(TextView(this@MainActivity).apply {
                    textSize = 14f; setTextColor(SUB)
                    setPadding(dp(4), dp(10), dp(4), dp(10))
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                })
            } else {
                // Glyph, name + sub-line, ⋯ menu — explicit dp
                // heights in the weighted row, never MATCH_PARENT.
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    background = roundedBg(CARD)
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { bottomMargin = dp(6) }
                }
                row.addView(TextView(this@MainActivity).apply {
                    id = 61; textSize = 20f; gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(dp(42), dp(42)))
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                }
                texts.addView(TextView(this@MainActivity).apply {
                    id = 62; textSize = 14.5f; setTextColor(TEXT)
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                texts.addView(TextView(this@MainActivity).apply {
                    id = 63; textSize = 12.5f; setTextColor(SUB)
                    setPadding(0, dp(2), 0, 0)
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val menu = darkButton("⋯").apply { id = 64; textSize = 16f }
                row.addView(menu, LinearLayout.LayoutParams(dp(46), dp(38)))
                EntryHolder(row)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is FilesRow.Up -> {
                    val h = holder as SimpleHolder
                    h.text.text = row.label
                    h.text.setTextColor(GOLD)
                    h.itemView.setOnClickListener { filesBack() }
                }
                is FilesRow.Message -> {
                    val h = holder as SimpleHolder
                    h.text.text = row.text
                    h.text.setTextColor(SUB)
                    h.itemView.setOnClickListener(null)
                }
                is FilesRow.FolderEntry -> {
                    val h = holder as EntryHolder
                    h.glyph.text = "📁"
                    // Archived (v1.35): badged and muted; reset
                    // on every bind for recycled holders.
                    h.itemView.alpha = if (row.entry.archived) 0.65f else 1f
                    h.name.setTextColor(if (row.entry.archived) SUB else TEXT)
                    h.name.text = row.entry.name +
                        if (row.entry.archived) " · Archived" else ""
                    h.sub.text = (if (row.entry.archived) "Archived · " else "") +
                        if (filesQuery.isNotEmpty() && row.entry.folder.isNotEmpty())
                            "Folder · ${row.entry.folder}" else "Folder"
                    h.itemView.setOnClickListener { navigateFilesFolder(row.entry.path) }
                    h.menuBtn.setOnClickListener { filesEntryActions(row.entry) }
                }
                is FilesRow.FileEntry -> {
                    val h = holder as EntryHolder
                    h.glyph.text = filesGlyph(row.entry.name, row.entry.contentType, false)
                    h.itemView.alpha = if (row.entry.archived) 0.65f else 1f
                    h.name.setTextColor(if (row.entry.archived) SUB else TEXT)
                    h.name.text = row.entry.name +
                        if (row.entry.archived) " · Archived" else ""
                    val bits = ArrayList<String>()
                    if (row.entry.archived) bits.add("Archived")
                    if (row.entry.size >= 0) bits.add(fmtSize(row.entry.size))
                    if (row.entry.uploaded.isNotEmpty()) bits.add(row.entry.uploaded.substringBefore('T'))
                    if (filesQuery.isNotEmpty()) {
                        bits.add(if (row.entry.folder.isEmpty()) "Files" else row.entry.folder)
                    }
                    h.sub.text = bits.joinToString(" · ")
                    h.itemView.setOnClickListener { previewFilesEntry(row.entry) }
                    h.menuBtn.setOnClickListener { filesEntryActions(row.entry) }
                }
                is FilesRow.PlaylistEntry -> {
                    val h = holder as EntryHolder
                    h.glyph.text = "🎞"
                    h.itemView.alpha = 1f
                    h.name.setTextColor(TEXT)
                    h.name.text = row.playlist.name
                    val missing = row.playlist.items.count { it.missing }
                    val archivedN = row.playlist.items.count { it.archived && !it.missing }
                    h.sub.text = "${row.playlist.items.size} ${if (row.playlist.items.size == 1) "item" else "items"}" +
                        (if (missing > 0) " · $missing missing" else "") +
                        if (archivedN > 0) " · $archivedN archived" else ""
                    h.itemView.setOnClickListener { playPlaylist(row.playlist) }
                    h.menuBtn.setOnClickListener { playlistActions(row.playlist) }
                }
                is FilesRow.PlaylistItemEntry -> {
                    val h = holder as EntryHolder
                    h.glyph.text = filesGlyph(row.item.name, row.item.contentType, false)
                    // Archived playlist items (v1.35) are labeled
                    // and muted, and playback skips them.
                    val itemMuted = row.item.archived || row.item.missing
                    h.itemView.alpha = if (itemMuted) 0.65f else 1f
                    h.name.setTextColor(if (itemMuted) SUB else TEXT)
                    h.name.text = "${row.index + 1}. ${row.item.name}" +
                        if (row.item.archived) " · Archived" else ""
                    h.sub.text = when {
                        row.item.missing -> "Missing from the repository"
                        row.item.archived -> "Archived · ${row.item.path}"
                        else -> row.item.path
                    }
                    h.itemView.setOnClickListener {
                        if (row.item.missing) {
                            toast("That item is missing from the repository.")
                        } else if (row.item.archived) {
                            toast("That item is archived — restore it from Files to play it.")
                        } else {
                            val queue = playlistQueue(row.playlist)
                            val start = queue.indexOfFirst { it.path == row.item.path }
                            if (start >= 0) openPlayer(queue, start, row.playlist.name)
                        }
                    }
                    h.menuBtn.setOnClickListener { playlistItemActions(row.playlist, row.item, row.index) }
                }
            }
        }
    }
}
