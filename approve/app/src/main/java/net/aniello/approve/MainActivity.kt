package net.aniello.approve

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Approve — the phone companion to the Approve page (ljm3.me/approve).
 *
 * Everything the site can do, in the app: review episode drafts and
 * Wednesday Content Pre-Approval entries, play the audio (and, when
 * entries carry it, video), read text-only entries (newsletters),
 * read scripts, sources, and artifacts, decide Thursday/Friday
 * placeholders (Include / Leave out), and run the same actions —
 * Adjust / Edit / Approve for episodes, Pre-Adjust / Pre-Edit /
 * Pre-Approve for content — against the same Worker endpoints the
 * page uses, behind the same dashboard sign-in.
 *
 * Built on the Daily Reports Player's lessons: credentials live in
 * the guarded encrypted store with its plain-store fallback; every
 * list load refetches and replaces state wholesale (no stale-queue
 * class of bug); self-update rides ljm3.me behind the sign-in first
 * and software.aniello.net second; failures are recorded by Diag and
 * shown, never swallowed.
 */
class MainActivity : Activity() {

    companion object {
        private const val BASE = "https://ljm3.me"
        private const val ENTRIES_URL = "$BASE/approve/api/entries"
        private const val MEDIA_BASE = "$BASE/approve/media/"
        private const val VERSION_URL_LJM3 = "$BASE/approve/app-version.json"
        private const val VERSION_URL_SOFTWARE = "https://software.aniello.net/apps/approve-version.json"
        private const val APK_BASE_SOFTWARE = "https://software.aniello.net/apps/"
        private const val PREFS_UI = "approve_ui"
        private const val KEY_SCRIPT_MODE = "script_view_mode"
        private const val KEY_SORT_MODE = "sort_mode"
        private const val KEY_ROLLUP_MARKERS = "rollup_markers"
        private const val KEY_ROLLUP_DESCRIPTION = "rollup_description"
        private const val KEY_ROLLUP_SCRIPT = "rollup_script"
        private const val KEY_ROLLUP_SOURCES = "rollup_sources"
        private const val KEY_ROLLUP_ARTIFACTS = "rollup_artifacts"
        private const val KEY_ROLLUP_ADJUSTMENT = "rollup_adjustment"
        private const val KEY_PLAYBACK_SPEED = "playback_speed"
        private const val KEY_RESUME_PREFIX = "resume_pos_"
        private const val SCRIPT_MODE_FULL = "full"
        private const val SCRIPT_MODE_SUCCINCT = "succinct"

        private val BG = Color.rgb(11, 15, 22)
        private val CARD = Color.rgb(20, 33, 47)
        private val GOLD = Color.rgb(201, 168, 106)
        private val TEXT = Color.rgb(232, 237, 242)
        private val SUB = Color.rgb(159, 179, 200)
        private val LINE = Color.rgb(42, 59, 77)
        private val DANGER = Color.rgb(255, 154, 138)
    }

    // ------------------------------------------------------------ model

    data class Entry(
        val slug: String,
        val kind: String,
        val category: String,
        // Sort control (Luddy, 2026-12-20): the series identity
        // (already carried by /approve/api/entries) and this
        // entry's position in the API array — the manifest order
        // the Show and Stage sorts use as their final tiebreak.
        val seriesId: String?,
        val apiIndex: Int,
        val title: String,
        val date: String,
        val season: Int?,
        val episode: Int?,
        val durationSecs: Double,
        val filename: String,
        val mediaType: String,
        val description: String,
        val script: String,
        val turnTimes: List<Double>,
        val turnTimesDur: Double,
        val sources: JSONArray,
        val artifacts: JSONArray,
        val status: String,
        val stage: String?,
        val adjustment: String,
        val approvedAt: String?,
        val preApprovedAt: String?,
        val placeholder: JSONObject?,
        val markers: JSONArray,
        val addedAt: String?,
        val correctedAt: String?,
        val awaitingCorrectionApproval: Boolean
    )

    private fun parseEntry(o: JSONObject, apiIndex: Int = 0): Entry = Entry(
        slug = o.optString("slug"),
        kind = o.optString("kind", "episode"),
        category = o.optString("category"),
        seriesId = if (o.isNull("series_id")) null else o.optString("series_id"),
        apiIndex = apiIndex,
        title = o.optString("title"),
        date = o.optString("date"),
        season = if (o.isNull("season")) null else o.optInt("season"),
        episode = if (o.isNull("episode")) null else o.optInt("episode"),
        durationSecs = o.optDouble("duration_secs", 0.0),
        filename = o.optString("filename"),
        mediaType = o.optString("media_type", "text"),
        description = o.optString("description"),
        script = o.optString("script"),
        turnTimes = o.optJSONArray("turn_times")?.let { a ->
            (0 until a.length()).map { a.optDouble(it, 0.0) }
        } ?: emptyList(),
        turnTimesDur = o.optDouble("turn_times_dur", 0.0),
        sources = o.optJSONArray("sources") ?: JSONArray(),
        artifacts = o.optJSONArray("artifacts") ?: JSONArray(),
        status = o.optString("status", "pending"),
        stage = if (o.isNull("stage")) null else o.optString("stage"),
        adjustment = o.optString("adjustment"),
        approvedAt = if (o.isNull("approved_at")) null else o.optString("approved_at"),
        preApprovedAt = if (o.isNull("pre_approved_at")) null else o.optString("pre_approved_at"),
        placeholder = if (o.isNull("placeholder")) null else o.optJSONObject("placeholder"),
        markers = o.optJSONArray("markers") ?: JSONArray(),
        addedAt = if (o.isNull("added_at")) null else o.optString("added_at"),
        correctedAt = if (o.isNull("corrected_at")) null else o.optString("corrected_at"),
        awaitingCorrectionApproval = o.optBoolean("awaiting_correction_approval", false)
    )

    /** Stage filter (Luddy, 2026-12-19): the effective stage an
     * entry sits in, matching the Approve website's builder — an
     * explicit stage wins; a content entry without one is stage 1
     * preliminary proposed content; an episode entry is stage 3
     * production content awaiting stage 4 approval. */
    private fun effectiveStage(e: Entry): String =
        if (!e.stage.isNullOrEmpty()) e.stage
        else if (e.kind == "content") "1-preliminary-proposed-content"
        else "3-production-content"

    /** The stage filter's options, in order: label to stage value
     * ("" = All stages, the default view). */
    private val stageFilterOptions = listOf(
        "All stages" to "",
        "Stage 1 — Preliminary Proposed Content" to "1-preliminary-proposed-content",
        "Stage 3 — Production Content" to "3-production-content"
    )

    /** Sort control (Luddy, 2026-12-20): the list's Sort options,
     * mirroring the Approve website. Date is the current display
     * order (the load-time show/build sort) and stays the default;
     * Show order groups entries by show in Luddy's production
     * order for this feature; Stage-then-substage groups by
     * effective stage, then by status in workflow order. Sorting
     * is display-only and composes with the stage filter (the
     * filter narrows first, the sort orders what remains). The
     * selection persists in SharedPreferences across restarts. */
    private val sortOptions = listOf(
        "Date (publish order)" to "date",
        "Show order" to "show",
        "Stage, then substage" to "stage"
    )

    /** Show ranks for the Show sort: series_id decides, the
     * category is the fallback, anything unmapped ranks last.
     * Muse News Weekly and its newsletter companion are the
     * same show; the two M&A Newsletter editions are one show. */
    private val sortShowRankSeries = mapOf(
        "ai-weekly" to 0,
        "data-centers-weekly" to 1,
        "ai-law-weekly" to 2,
        "data-center-law-weekly" to 3,
        "treasury-weekly" to 4,
        "banking-weekly" to 5,
        "mergers-and-acquisitions-newsletter-financial" to 6,
        "mergers-and-acquisitions-newsletter-retail" to 6,
        "muse-news-weekly" to 7,
        "muse-news-weekly-newsletter" to 7,
        "zero-day-concepts" to 8,
        "zero-day-concepts-newsletter" to 8
    )
    private val sortShowRankCategory = mapOf(
        "AI Weekly PopTop" to 0,
        "Data Center Weekly PopTop" to 1,
        "AI Law Weekly PopTop" to 2,
        "Data Center Law Weekly PopTop" to 3,
        "Treasury Weekly PopTop" to 4,
        "Banking Weekly PopTop" to 5,
        "Mergers and Acquisitions Newsletter — Financial Edition" to 6,
        "Mergers and Acquisitions Newsletter — Retail Edition" to 6,
        "Muse News Weekly" to 7,
        "Muse News Weekly Newsletter" to 7,
        "Zero Day Concepts" to 8,
        "Zero Day Concepts Newsletter" to 8
    )

    private fun sortShowRank(e: Entry): Int =
        sortShowRankSeries[e.seriesId] ?: sortShowRankCategory[e.category] ?: 99

    /** Substage ranking within a stage, in workflow order: items
     * still awaiting Luddy's action first (pending), then items
     * he has already acted on (adjustment requested, pre-approved,
     * approved). Unknown statuses rank last. */
    private fun sortStatusRank(status: String): Int = when (status) {
        "pending" -> 0
        "adjustment-requested" -> 1
        "pre-approved" -> 2
        "approved" -> 3
        else -> 4
    }

    private fun sortStageRank(e: Entry): Int =
        if (effectiveStage(e).startsWith("1-")) 1 else 3

    // Sort selection, loaded lazily from SharedPreferences (the
    // Activity context is not ready at construction time).
    private var sortMode: String = "date"
    private var sortModeLoaded = false
    private fun loadSortMode(): String {
        if (!sortModeLoaded) {
            val v = uiPrefs().getString(KEY_SORT_MODE, "date") ?: "date"
            sortMode = if (v in listOf("date", "show", "stage")) v else "date"
            sortModeLoaded = true
        }
        return sortMode
    }
    private fun saveSortMode(v: String) {
        sortMode = v
        sortModeLoaded = true
        uiPrefs().edit().putString(KEY_SORT_MODE, v).apply()
    }

    /** Specials (Treasury/Banking special productions) — the same
     * test the Approve website's builder applies. */
    private fun isSpecial(e: Entry): Boolean =
        e.slug.contains("-special-") || e.title.trimEnd().endsWith("(Special)")

    /** The order the shows are created each week — the Approve
     * website's group order (build_approve.py SHOW_ORDER). */
    private val showOrder = listOf(
        "AI Weekly PopTop",
        "Data Center Weekly PopTop",
        "AI Law Weekly PopTop",
        "Data Center Law Weekly PopTop",
        "Treasury Weekly PopTop",
        "Banking Weekly PopTop"
    )

    private fun showIndex(category: String): Int {
        val i = showOrder.indexOf(category)
        return if (i >= 0) i else showOrder.size
    }

    // ------------------------------------------------------------ state

    private lateinit var root: FrameLayout
    private var entries: List<Entry> = emptyList()
    private var detailSlug: String? = null
    // Stage filter selection ("" = All stages). A view-only
    // mechanism: it never changes an entry's stage, status, or
    // the list's publish order.
    private var stageFilter: String = ""

    // Script follow-along (Luddy, 2026-11-14; turn unit since
    // v1.22, carried on v1.21's detail assembly verbatim in
    // v1.25): while the open entry plays, the speaker turn being
    // spoken is styled gold + bold + wash in the script window,
    // mirroring the Approve page, so the spot in the script is
    // identifiable at a glance. Through v1.21 the unit was the
    // sentence; Luddy found it "rarely highlighting the correct
    // sentence," so the unit is now the whole speaker turn, timed
    // by the pause-weighted model (words + 0.30s per internal
    // sentence boundary + 0.25s per turn break). The script sits
    // in a window of its own inside the scrolling column; the
    // follow-along scrolls the window's text alone and never the
    // screen. v1.22-v1.24 lifted the header, player, and strip
    // out of the column into a pinned head band above the
    // scroller, and the detail screen rendered broken on Luddy's
    // phone in all three; v1.25 removes the band - header,
    // player, strip, and every section scroll in the one column
    // again, with only the position + Mark footer pinned below.
    private var scriptView: TextView? = null
    private var scriptSuccinct: TextView? = null
    private var scriptTurns: List<ScriptTurn> = emptyList()
    private var scriptText: android.text.SpannableStringBuilder? = null
    private var scriptLiveIdx = -1
    private var scriptColorSpan: ForegroundColorSpan? = null
    private var scriptBoldSpan: StyleSpan? = null
    private var scriptBgSpan: BackgroundColorSpan? = null
    private var scriptFullBtn: Button? = null
    private var scriptSuccinctBtn: Button? = null
    private var scriptMode = SCRIPT_MODE_FULL

    // Artifacts follow-along (Luddy, 2026-11-21): the Artifacts
    // list gets the same treatment as the script — while the open
    // entry plays, the artifact whose story segment is being
    // spoken is styled gold + bold + wash and the artifacts
    // window scrolls its own list to keep it in sight (the screen
    // itself never scrolls, exactly as with the script window).
    // Activation times ride the SAME pause-weighted turn map as
    // the script highlight: each artifact is matched to a speaker
    // turn by word overlap with its item summary (artifacts are
    // recorded in story order, so matching never moves backward),
    // and an artifact stays live from its turn's start until the
    // next artifact's. Unmatched artifacts are interpolated in
    // turn space between their matched neighbours.
    // v1.42 (Luddy, 2026-11-27): matching takes the earliest turn
    // reaching 60% of the best forward score (recap turns were
    // stealing late artifacts), shared turns spread over their
    // full span, starts are end-guarded at 0.98, and the window
    // scrolls the live row to its TOP on every live change —
    // see artifactStarts / guardArtStarts / scrollArtRowIntoView.
    private var artScroll: ScrollView? = null
    private var artRows: List<TextView> = emptyList()
    private var artRowBase: List<Int> = emptyList()
    private var artStarts: List<Double> = emptyList()
    private var artLiveIdx = -1

    private data class ScriptTurn(val start: Int, val end: Int, val cumEnd: Double)

    private fun clearScriptRefs() {
        scriptView = null
        scriptSuccinct = null
        scriptText = null
        scriptTurns = emptyList()
        scriptLiveIdx = -1
        scriptColorSpan = null
        scriptBoldSpan = null
        scriptBgSpan = null
        scriptFullBtn = null
        scriptSuccinctBtn = null
        artScroll = null
        artRows = emptyList()
        artRowBase = emptyList()
        artStarts = emptyList()
        artLiveIdx = -1
        liveMarkerRows = emptyList()
        liveMarkerPos = -1.0
    }

    // ------------------------------------------------------------
    // Playback speed + per-entry resume (v1.27, mirroring the
    // Approve page's player-centered build). The speed choice and
    // each entry's last position persist in the same approve_ui
    // store as the script mode and roll-up states.

    private fun uiPrefs() = getSharedPreferences(PREFS_UI, MODE_PRIVATE)

    private val speedSteps = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

    private fun savedSpeed(): Float = uiPrefs().getFloat(KEY_PLAYBACK_SPEED, 1f)

    private fun rateLabel(speed: Float): String {
        val s = if (speed == speed.toInt().toFloat())
            speed.toInt().toString() else speed.toString()
        return "$s×"
    }

    /** Apply a chosen rate: persist it and set it on the session
     * player immediately. Fresh loads re-apply the persisted
     * rate in loadMediaFor — exactly the v1.27 behavior; only
     * the control surface moved (v1.30). */
    private fun setSpeed(rate: Float) {
        uiPrefs().edit().putFloat(KEY_PLAYBACK_SPEED, rate).apply()
        controller?.setPlaybackSpeed(rate)
        footSpeedButton?.text = rateLabel(rate)
    }

    /**
     * The transport row's three-dots menu (v1.30, Luddy's
     * direction): the five speed rates as an anchored popup,
     * the active rate checked. The v1.27 speed pill cycled the
     * rates from a pill in the strip's time row; the pill is
     * gone and the choice lives here — same rates, same
     * persistence, same apply-on-load.
     */
    private fun showSpeedMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        speedSteps.forEachIndexed { i, rate ->
            popup.menu.add(0, i, i, rateLabel(rate))
        }
        popup.menu.setGroupCheckable(0, true, true)
        val cur = speedSteps.indexOfFirst { it == savedSpeed() }
        if (cur >= 0) popup.menu.getItem(cur).isChecked = true
        popup.setOnMenuItemClickListener { item ->
            setSpeed(speedSteps[item.itemId])
            true
        }
        popup.show()
    }

    private fun resumeKey(slug: String) = KEY_RESUME_PREFIX + slug

    /**
     * The position to restore for an entry, or 0 for none: a saved
     * spot counts only when it is more than five seconds in and
     * more than ten seconds from the end (the entry's own duration
     * from the list stands in until the player reports one).
     */
    private fun savedResumeMs(e: Entry): Long {
        val ms = uiPrefs().getLong(resumeKey(e.slug), 0L)
        if (ms <= 5_000L) return 0L
        val durMs = (e.durationSecs * 1000).toLong()
        if (durMs > 0 && durMs - ms <= 10_000L) return 0L
        return ms
    }

    /** Record the open entry's current position for later resume.
     * Only the entry actually loaded in the player is recorded. */
    private fun saveResumePosition() {
        val slug = detailSlug ?: return
        val c = controller ?: return
        val e = entries.firstOrNull { it.slug == slug } ?: return
        if (e.filename.isEmpty()) return
        val uri = c.currentMediaItem?.localConfiguration?.uri?.toString() ?: return
        if (uri != MEDIA_BASE + e.filename) return
        val pos = c.currentPosition
        if (pos > 5_000L) uiPrefs().edit().putLong(resumeKey(slug), pos).apply()
    }

    private fun clearResumePosition(slug: String) {
        uiPrefs().edit().remove(resumeKey(slug)).apply()
    }

    /**
     * Live marker tracking (v1.27): the latest marker at or behind
     * the playhead wears the same gold wash as the live script
     * turn, so the issue being heard is the one lit in the Markers
     * section. Runs off updatePositionLabel (the half-second
     * ticker and the player events); the rows are the open detail
     * screen's own marker rows, rebuilt with every detail screen.
     */
    private fun updateLiveMarker(posSecs: Double) {
        if (liveMarkerRows.isEmpty()) return
        var target = -1.0
        for ((pos, _) in liveMarkerRows) {
            if (pos <= posSecs + 0.25) target = pos else break
        }
        if (target == liveMarkerPos) return
        liveMarkerPos = target
        for ((pos, row) in liveMarkerRows) {
            row.setBackgroundColor(
                if (pos == target) Color.argb(55, 242, 205, 126)
                else Color.TRANSPARENT)
        }
    }

    private fun savedScriptMode(): String =
        getSharedPreferences(PREFS_UI, MODE_PRIVATE)
            .getString(KEY_SCRIPT_MODE, SCRIPT_MODE_FULL) ?: SCRIPT_MODE_FULL
    private var resumeRefreshArmed = false
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var playerView: PlayerView? = null
    private var seekBar: SeekBar? = null
    private var playButton: Button? = null
    private var stripTime: TextView? = null
    // Footer play status bar (v1.37): the pinned bar above the
    // Mark row carries its own play/pause button, status text,
    // and speed button, refreshed by updatePositionLabel/setSpeed.
    private var footPlayButton: Button? = null
    private var footStatus: TextView? = null
    private var footSpeedButton: Button? = null
    private var footSeekBar: SeekBar? = null
    // Defect kinds (Luddy, 2026-11-26): the Mark flow's dropdown
    // list, served with the entries from defect_kinds.json via
    // the manifest; the bundled names are the fallback when the
    // server has not supplied the list yet.
    private var defectKinds: List<String> = listOf(
        "Mispronunciation", "Dropped Word", "Word Substitution",
        "Silence Gap", "Pause Cadence", "Speech Cadence",
        "Word Stress", "Audio Artifact", "Other")
    private var seeking = false
    private var positionLabel: TextView? = null
    // Player-centered additions (v1.27, mirroring the Approve
    // page): the Markers section's rows for live marker
    // tracking, and the resume save throttle. (The speed pill
    // that also arrived in v1.27 moved into the transport
    // row's three-dots menu in v1.30 and needs no field.)
    private var liveMarkerRows: List<Pair<Double, View>> = emptyList()
    private var liveMarkerPos = -1.0
    private var lastResumeSaveMs = 0L
    private val artworkMem = mutableMapOf<String, ByteArray>()
    private val tickerHandler = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null
    private var lastUpdateCheckMs = 0L
    private var lastPromptedVersionCode = 0L

    private val ui get() = window.decorView

    private fun post(block: () -> Unit) = runOnUiThread(block)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        Diag.install(this)
        super.onCreate(savedInstanceState)
        try {
            root = FrameLayout(this).apply { setBackgroundColor(BG) }
            setContentView(root)
            // Luddy (2026-11-08): the status bar stays visible at all
            // times — he identifies the time marker of any issue from
            // the screen (the always-on position readout under the
            // player carries that marker; the system bar stays up too).
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            window.statusBarColor = BG
            // Light icons on the dark bar, set explicitly (Luddy,
            // 2026-11-08: the bar "appears odd" when its appearance is
            // left to the deprecated visibility flag). The bar itself
            // is never hidden by the app — it goes away only with the
            // phone's lock screen, screen saver, or true full screen.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.insetsController?.setSystemBarsAppearance(
                    0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility =
                    window.decorView.systemUiVisibility and
                        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            }
            Diag.phase(this, "app starting, version " + BuildConfig.VERSION_NAME)
            showCrashIfAny()
            connectController()
            if (Credentials.hasCredentials(this)) {
                showLoading("Loading what awaits your approval…")
                refreshEntries { ok ->
                    if (ok) showList() else showSignIn("Your saved sign-in was not accepted. Please sign in again.")
                }
            } else {
                showSignIn(null)
            }
            checkForUpdate(manual = false)
            resumeRefreshArmed = true
        } catch (e: Exception) {
            Diag.record(this, "MainActivity.onCreate", e)
            throw e
        }
    }

    override fun onResume() {
        super.onResume()
        // v1.17: automatic update check on return to the foreground
        // too, mirroring the Daily Reports Player — at launch alone,
        // the prompt never reached Luddy (the player's own v1.4
        // lesson, 2026-11-05): this app's process lives across uses,
        // so onCreate's check effectively never re-ran and the
        // v1.14–v1.16 updates never offered themselves. The existing
        // 60-second throttle and once-per-version prompt rule keep
        // it from nagging.
        checkForUpdate(manual = false)
        // v1.13: returning to the app re-fetches the entries, so a
        // state change that landed while the app was in the background
        // (corrected audio re-listed, an approval recorded) shows
        // without a manual Refresh. The list re-renders only when it
        // is the screen showing; an open entry keeps its screen and
        // picks up the fresh data when it is reopened.
        if (!resumeRefreshArmed || !Credentials.hasCredentials(this)) return
        refreshEntries { ok ->
            if (ok && detailSlug == null) showList()
        }
    }

    override fun onDestroy() {
        saveResumePosition()
        stopPositionTicker()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        super.onDestroy()
    }

    private fun connectController() {
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val c = future.get()
                controller = c
                playerView?.player = c
                // Keep the readout honest on playback events as well
                // as on the ticker (v1.4 fix — Luddy, 2026-11-08: "no
                // time elapsing"). Playback errors are surfaced, not
                // silent (v1.7): through v1.6 an error left every
                // visual frozen with no explanation on screen.
                c.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) =
                        updatePositionLabel()
                    override fun onPlaybackStateChanged(state: Int) {
                        // A finished entry starts fresh next time
                        // (v1.27): its resume spot is spent.
                        if (state == Player.STATE_ENDED)
                            detailSlug?.let { clearResumePosition(it) }
                        updatePositionLabel()
                    }
                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo, reason: Int) =
                        updatePositionLabel()
                    override fun onPlayerError(error: PlaybackException) {
                        val msg = error.message ?: error.errorCodeName
                        positionLabel?.text = "Playback problem: $msg"
                        toast("Playback problem: $msg")
                        Diag.record(this@MainActivity, "playerError", error)
                    }
                })
                // If an entry was opened before the controller
                // connected, its media was never loaded — load it now
                // and start the readout ticker.
                val slug = detailSlug
                if (slug != null) {
                    entries.firstOrNull { it.slug == slug }?.let { e ->
                        if (e.mediaType != "text" && e.filename.isNotEmpty()) {
                            loadMediaFor(e, c)
                            if (positionLabel != null) startPositionTicker()
                        }
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "connectController", e)
            }
        }, MoreExecutors.directExecutor())
    }

    private val logoBytes: ByteArray by lazy {
        resources.openRawResource(R.drawable.ae_logo).use { it.readBytes() }
    }

    /** Point the session player at an entry's media (idempotent). */
    private fun loadMediaFor(e: Entry, c: MediaController) {
        val url = MEDIA_BASE + e.filename
        val currentUri = c.currentMediaItem?.localConfiguration?.uri?.toString()
        if (currentUri == url) return
        // The show's own cover art when it is already fetched,
        // otherwise the AE logo (Luddy, 2026-11-08: "It should show
        // the show logo").
        val art = coverUrlFor(e.category)?.let { artworkMem[it] } ?: logoBytes
        val item = MediaItem.Builder()
            .setUri(url)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(e.title)
                    .setArtist(e.category)
                    .setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    .build())
            .build()
        c.setMediaItem(item)
        c.prepare()
        // v1.27: a fresh load wears the persisted speed, and an
        // entry with a saved resume spot picks up where it left
        // off (the seek lands once the player is prepared).
        c.setPlaybackSpeed(savedSpeed())
        val resumeMs = savedResumeMs(e)
        if (resumeMs > 0) c.seekTo(resumeMs)
    }

    /** Canonical show cover art (the feeds' images) by category. */
    private fun coverUrlFor(category: String): String? = when (category) {
        "AI Weekly PopTop" ->
            "https://podcasts.aniello.net/covers/ai-weekly-cover.png"
        "Data Center Weekly PopTop" ->
            "https://podcasts.aniello.net/covers/data-center-weekly-cover.png"
        "AI Law Weekly PopTop" ->
            "https://podcasts.aniello.net/covers/ai-law-weekly-cover.png"
        "Data Center Law Weekly PopTop" ->
            "https://podcasts.aniello.net/covers/data-center-law-weekly-cover.png"
        "Treasury Weekly PopTop" ->
            "https://podcasts.aniello.net/covers/treasury-weekly-cover.png"
        "Banking Weekly PopTop" ->
            "https://podcasts.aniello.net/covers/banking-weekly-cover.png"
        else -> null
    }

    /**
     * Fetch an entry's show cover (public, no sign-in), downscaled to
     * 512px and cached in memory and on disk. Calls back on the UI
     * thread with the PNG bytes, or null when the show has no cover
     * or the fetch failed (callers fall back to the AE logo).
     */
    private fun fetchArtwork(e: Entry, onReady: (ByteArray?) -> Unit) {
        val url = coverUrlFor(e.category)
        if (url == null) { onReady(null); return }
        artworkMem[url]?.let { onReady(it); return }
        val disk = File(cacheDir, "art-" + url.substringAfterLast('/'))
        if (disk.exists()) {
            try {
                val b = disk.readBytes()
                artworkMem[url] = b
                onReady(b)
                return
            } catch (_: Exception) { /* fall through to the network */ }
        }
        thread {
            var out: ByteArray? = null
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                val raw = conn.inputStream.use { it.readBytes() }
                val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size)
                if (bmp != null) {
                    val scale = 512f / maxOf(bmp.width, bmp.height)
                    val scaled = if (scale < 1f)
                        Bitmap.createScaledBitmap(bmp,
                            (bmp.width * scale).toInt().coerceAtLeast(1),
                            (bmp.height * scale).toInt().coerceAtLeast(1), true)
                    else bmp
                    val baos = java.io.ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, baos)
                    out = baos.toByteArray()
                    try { disk.writeBytes(out) } catch (_: Exception) { }
                }
            } catch (_: Exception) { out = null }
            val result = out
            if (result != null) artworkMem[url] = result
            post { onReady(result) }
        }
    }

    /**
     * Refresh the position displays from the controller: the pinned
     * Mark bar's label, the control strip's own time text, and the
     * strip's progress bar. Mirrors the Daily Reports Player's
     * refreshProgress (Luddy, 2026-11-08: "Controls should be the
     * same as on the daily player") — the bar runs on a fixed
     * 0–1000 scale with the position scaled into it, and durations
     * fall back to the entry's own duration from the list when the
     * player has not reported one.
     */
    private fun updatePositionLabel() {
        val c = controller ?: return
        val posMs = c.currentPosition
        var durMs = if (c.duration > 0) c.duration else 0L
        if (durMs <= 0) {
            val slug = detailSlug
            val e = if (slug != null) entries.firstOrNull { it.slug == slug } else null
            if (e != null && e.durationSecs > 0)
                durMs = (e.durationSecs * 1000).toLong()
        }
        val timeText = if (durMs > 0)
            "${fmtDuration(posMs / 1000.0)} / ${fmtDuration(durMs / 1000.0)}"
        else fmtDuration(posMs / 1000.0)
        // The pinned footer readout IS the full-width Mark bar
        // (v1.28): its label carries the live position, so the
        // button always names the spot a tap would mark.
        positionLabel?.text = "⚑ Mark issue at $timeText"
        stripTime?.text = timeText
        footStatus?.text = timeText
        if (!seeking) seekBar?.let { bar ->
            bar.progress = if (durMs > 0) (posMs * 1000 / durMs).toInt() else 0
        }
        if (!seeking) footSeekBar?.let { bar ->
            bar.progress = if (durMs > 0) (posMs * 1000 / durMs).toInt() else 0
        }
        playButton?.text = if (c.isPlaying) "⏸" else "▶"
        footPlayButton?.text = if (c.isPlaying) "⏸" else "▶"
        updateScriptFollow(posMs, durMs, c.isPlaying)
        updateArtifactsFollow(posMs, durMs, c.isPlaying)
        updateLiveMarker(posMs / 1000.0)
        // Resume bookkeeping (v1.27): record the open entry's
        // position at most once every five seconds while it plays.
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastResumeSaveMs >= 5_000L) {
            lastResumeSaveMs = nowMs
            saveResumePosition()
        }
    }

    /**
     * Speaker-turn boundaries + cumulative pause-weighted share for
     * a script. A turn is one "Name: ..." block; a new turn opens at
     * a line that starts with a speaker name and a colon. The
     * weighting is the pause-weighted model measured 2026-11-14
     * (about 0.30s at sentence boundaries, about 0.25s at turn
     * breaks), aggregated from sentences to whole turns: each turn
     * weighs its words plus its share of those pauses. Pure
     * word-share timing ignores the pauses and races ahead of the
     * voice; sentence-level tracking (through v1.21) also landed on
     * the wrong sentence too often — the turn is the unit a
     * listener can actually verify at a glance. Since v1.32 the
     * model is only the fallback: an entry carrying measured
     * turn_times (whisper-aligned against the real audio) uses
     * those boundaries instead — see the measured branch below.
     */
    private fun turnMap(
        script: String,
        durSecs: Double,
        times: List<Double> = emptyList(),
        timesDur: Double = 0.0
    ): List<ScriptTurn> {
        val turnStart = Regex("(?m)^[A-Za-z][A-Za-z .'-]{0,30}: ")
        val starts = ArrayList<Int>()
        for (m in turnStart.findAll(script)) starts.add(m.range.first)
        val ranges = ArrayList<Pair<Int, Int>>()
        if (starts.isEmpty()) {
            if (script.isNotBlank()) ranges.add(0 to script.length)
        } else {
            if (starts[0] > 0 && script.substring(0, starts[0]).isNotBlank()) {
                ranges.add(0 to starts[0])
            }
            for (k in starts.indices) {
                val a = starts[k]
                val b = if (k + 1 < starts.size) starts[k + 1] else script.length
                if (script.substring(a, b).isNotBlank()) ranges.add(a to b)
            }
        }
        if (ranges.isEmpty()) return emptyList()
        // Measured timings (Phase 2, v1.32): when the entry
        // carries whisper-aligned turn starts (turn_times on the
        // manifest entry, measured by measure_turn_times.py) and
        // their count matches this split, boundaries come from
        // the real audio instead of the model — cumEnd of turn k
        // is the measured start of turn k+1. The artifacts
        // follow-along derives its starts from these same
        // cumEnds, so measured timing lifts both highlights.
        if (times.size == ranges.size && timesDur > 0.0) {
            return ranges.mapIndexed { k, (a, b) ->
                val endSecs = if (k + 1 < times.size) times[k + 1] else timesDur
                ScriptTurn(a, b, (endSecs / timesDur).coerceIn(0.0, 1.0))
            }
        }
        val words = ranges.map { (a, b) ->
            script.substring(a, b).trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        }
        val sents = ranges.map { (a, b) -> countSentences(script.substring(a, b)) }
        val totalWords = words.sum()
        val pauseTotal = 0.30 * sents.sum() + 0.25 * ranges.size
        val weights: List<Double> =
            if (durSecs > pauseTotal + 10.0 && totalWords > 0) {
                val rate = totalWords.toDouble() / (durSecs - pauseTotal)
                ranges.indices.map { k ->
                    words[k].toDouble() + rate * (0.30 * sents[k] + 0.25)
                }
            } else {
                words.map { it.toDouble() }
            }
        val totalW = weights.sum()
        var cum = 0.0
        return ranges.mapIndexed { k, (a, b) ->
            cum += weights[k]
            ScriptTurn(a, b, if (totalW > 0) cum / totalW else 1.0)
        }
    }

    /** Sentence count inside one turn, on the boundary rule the
     * sentence-level timing used through v1.21. */
    private fun countSentences(text: String): Int {
        var count = 0
        var segStart = 0
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            if (ch == '.' || ch == '!' || ch == '?') {
                var j = i + 1
                while (j < n && (text[j] == '"' || text[j] == '\'' || text[j] == ')' || text[j] == ']')) j++
                if (j >= n || text[j] == ' ' || text[j] == '\n') {
                    if (text.substring(segStart, j).isNotBlank()) count++
                    segStart = j
                    i = j
                    continue
                }
            }
            i++
        }
        if (text.substring(segStart, n).isNotBlank()) count++
        return count.coerceAtLeast(1)
    }

    /**
     * Move the follow-along to the speaker turn at the current
     * playback fraction. Runs off the same half-second ticker as the
     * position readout. Full mode paints the gold + bold + wash
     * spans on the live turn and, while playing, scrolls the
     * window's text so the turn stays in sight — the screen itself
     * never scrolls. Succinct mode swaps the window's content to
     * the live turn alone. While paused the follow-along still
     * tracks (seeks included) without scrolling, as before.
     */
    private fun updateScriptFollow(posMs: Long, durMs: Long, playing: Boolean) {
        if (scriptTurns.isEmpty() || durMs <= 0) return
        val frac = posMs.toDouble() / durMs.toDouble()
        var idx = scriptTurns.indexOfFirst { frac < it.cumEnd }
        if (idx < 0) idx = scriptTurns.size - 1
        if (idx == scriptLiveIdx) return
        scriptLiveIdx = idx
        val turn = scriptTurns[idx]
        if (scriptMode == SCRIPT_MODE_SUCCINCT) {
            showSuccinctTurn(idx)
            return
        }
        val sv = scriptView ?: return
        val text = sv.text as? android.text.Spannable ?: return
        scriptColorSpan?.let { text.removeSpan(it) }
        scriptBoldSpan?.let { text.removeSpan(it) }
        scriptBgSpan?.let { text.removeSpan(it) }
        val cs = ForegroundColorSpan(Color.rgb(242, 205, 126))
        val bs = StyleSpan(Typeface.BOLD)
        val bg = BackgroundColorSpan(Color.argb(55, 242, 205, 126))
        text.setSpan(cs, turn.start, turn.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(bs, turn.start, turn.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(bg, turn.start, turn.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        scriptColorSpan = cs
        scriptBoldSpan = bs
        scriptBgSpan = bg
        sv.invalidate()
        if (playing) {
            // Scroll the window's own text: the live turn's line
            // top in the TextView's Layout, clamped to the text's
            // real scroll range (v1.23 — the view itself scrolls
            // now; there is no window ScrollView).
            val layout = sv.layout
            if (layout != null) {
                val line = layout.getLineForOffset(turn.start)
                val maxY = (layout.height + sv.compoundPaddingTop +
                    sv.compoundPaddingBottom - sv.height).coerceAtLeast(0)
                val y = (layout.getLineTop(line) - dp(24)).coerceIn(0, maxY)
                sv.scrollTo(0, y)
            }
        }
    }

    /** Succinct mode: the window shows only the live turn — the
     * speaker's name line and the turn's text — wearing the same
     * gold + bold + wash styling as the Full mode highlight. */
    private fun showSuccinctTurn(idx: Int) {
        val tv = scriptSuccinct ?: return
        val full = scriptText ?: return
        if (idx < 0 || idx >= scriptTurns.size) return
        val turn = scriptTurns[idx]
        val body = full.substring(turn.start, turn.end).trim()
        val styled = android.text.SpannableStringBuilder(body)
        val len = styled.length
        if (len > 0) {
            styled.setSpan(ForegroundColorSpan(Color.rgb(242, 205, 126)),
                0, len, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            styled.setSpan(StyleSpan(Typeface.BOLD),
                0, len, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            styled.setSpan(BackgroundColorSpan(Color.argb(55, 242, 205, 126)),
                0, len, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        tv.setText(styled, android.widget.TextView.BufferType.SPANNABLE)
    }

    /** Distinct content words of a text for artifact-to-turn
     * matching: lowercase alphanumerics of length >= 3, minus a
     * small stopword set. */
    private fun matchTokens(text: String): Set<String> {
        val stop = setOf("the", "and", "for", "with", "from", "that",
            "this", "into", "over", "under", "after", "before",
            "about", "per", "via", "are", "was", "were", "its",
            "has", "have", "had", "not", "but", "all", "can",
            "will", "would", "than", "then", "them", "they",
            "their", "there", "where", "when", "what", "who",
            "how", "why", "one", "two", "new", "now", "out",
            "off", "his", "her", "she", "him", "you", "our")
        return text.lowercase().split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in stop }.toSet()
    }

    /**
     * Activation fraction (of total playback) for each artifact,
     * in display order, derived from the script's pause-weighted
     * turn map — the same timing the script highlight rides.
     * Each artifact's item summary is matched to a speaker turn
     * by word overlap, searching only forward from the previous
     * artifact's turn (artifacts are recorded in story order).
     * Since v1.42 (Luddy, 2026-11-27) the match is the EARLIEST
     * turn in the forward range whose overlap reaches 60% of the
     * range's best score, not the single best turn: closing
     * recap turns repeat every story's key terms and were
     * vacuuming up late artifacts, which then lit in a pile at
     * the end of the audio (or, past 0.99, effectively never).
     * Artifacts with no overlap anywhere ahead are interpolated
     * in turn space between their matched neighbours; if nothing
     * matches at all, the artifacts spread evenly across the
     * turns. An artifact is live from its activation until the
     * next artifact's, so the returned fractions are strictly
     * increasing: artifacts that land on the same turn are
     * spread across that turn's full span, and an end guard
     * keeps every start at or below 0.98.
     */
    private fun artifactStarts(items: List<String>, script: String): List<Double> {
        val n = items.size
        if (n == 0) return emptyList()
        val turns = scriptTurns
        if (turns.isEmpty() || script.isEmpty()) {
            // No turn map (no script): spread evenly over playback.
            return guardArtStarts(DoubleArray(n) { (it + 0.5) / n })
        }
        fun turnStartFrac(k: Int): Double =
            if (k <= 0) 0.0 else turns[k - 1].cumEnd
        val turnToks = turns.map { t ->
            val body = script.substring(t.start, t.end)
                .replace(Regex("^[A-Za-z][A-Za-z .'-]{0,30}:\\s+"), "")
            matchTokens(body)
        }
        val assigned = IntArray(n) { -1 }
        var from = 0
        for (i in 0 until n) {
            val toks = matchTokens(items[i])
            if (toks.isEmpty()) continue
            // v1.42: BEST is the highest overlap in the forward
            // range; the artifact takes the EARLIEST turn reaching
            // 60% of BEST, so a closing recap turn that mentions
            // every story cannot steal artifacts from the turns
            // where their stories are actually told.
            var bestScore = 0
            for (k in from until turns.size) {
                val score = toks.count { it in turnToks[k] }
                if (score > bestScore) bestScore = score
            }
            if (bestScore == 0) continue
            val threshold = 0.6 * bestScore
            var best = -1
            for (k in from until turns.size) {
                val score = toks.count { it in turnToks[k] }
                if (score >= threshold) { best = k; break }
            }
            if (best >= 0) { assigned[i] = best; from = best }
        }
        // Interpolate the unmatched in turn space.
        for (i in 0 until n) {
            if (assigned[i] >= 0) continue
            var prev = -1
            for (j in i - 1 downTo 0) if (assigned[j] >= 0) { prev = assigned[j]; break }
            var next = turns.size - 1
            for (j in i + 1 until n) if (assigned[j] >= 0) { next = assigned[j]; break }
            if (prev < 0 && next == turns.size - 1 &&
                (0 until n).all { assigned[it] < 0 }) {
                assigned[i] = (i * turns.size / n).coerceIn(0, turns.size - 1)
            } else {
                val lo = if (prev < 0) 0 else prev
                var runLen = 1
                for (j in i + 1 until n) {
                    if (assigned[j] < 0) runLen++ else break
                }
                var posInRun = 1
                for (j in i - 1 downTo 0) {
                    if (assigned[j] < 0) posInRun++ else break
                }
                assigned[i] = lo + ((next - lo) * posInRun / (runLen + 1))
                    .coerceIn(0, turns.size - 1)
            }
        }
        // Fractions, spread within a shared turn's span so every
        // artifact gets a visible turn at the front. v1.42: the
        // spread covers the turn's FULL span (the old code used
        // only the first half, bunching shared-turn artifacts a
        // few seconds apart).
        val starts = DoubleArray(n)
        var i = 0
        while (i < n) {
            var j = i
            while (j + 1 < n && assigned[j + 1] == assigned[i]) j++
            val t = assigned[i]
            val base = turnStartFrac(t)
            val span = turns[t].cumEnd - base
            val m = j - i + 1
            for (k in i..j) {
                starts[k] = base + if (m > 1)
                    span * (k - i).toDouble() / m else 0.0
            }
            i = j + 1
        }
        return guardArtStarts(starts)
    }

    /**
     * End guard + strict increase for artifact starts (v1.42):
     * clamp every start to at most 0.98 (a start in the last 2%
     * of playback effectively never lights during normal
     * listening), walk backward from the last artifact so each
     * start sits at least 0.001 ahead of the previous one, then
     * forward-check once more.
     */
    private fun guardArtStarts(starts: DoubleArray): List<Double> {
        val n = starts.size
        for (k in 0 until n) if (starts[k] > 0.98) starts[k] = 0.98
        for (k in n - 2 downTo 0)
            starts[k] = minOf(starts[k], starts[k + 1] - 0.001)
        for (k in 1 until n) {
            if (starts[k] <= starts[k - 1])
                starts[k] = starts[k - 1] + 0.001
        }
        return starts.toList()
    }

    /**
     * Move the artifacts follow-along to the artifact whose
     * segment is being spoken at the current playback fraction.
     * Runs off the same half-second ticker as the script
     * follow-along and mirrors its behaviour: the live row wears
     * the same gold + bold + wash, tracking continues while
     * paused (seeks included), and the artifacts window scrolls
     * its own list on EVERY live change — playing or paused —
     * so the live row is always brought to the top of its
     * window (v1.42, Luddy, 2026-11-27); the screen itself
     * never scrolls. (The playing flag remains in the signature
     * for the established call shape; the scroll no longer
     * depends on it.)
     */
    private fun updateArtifactsFollow(posMs: Long, durMs: Long, playing: Boolean) {
        if (artRows.isEmpty() || artStarts.size != artRows.size || durMs <= 0) return
        val frac = posMs.toDouble() / durMs.toDouble()
        var idx = -1
        for (i in artStarts.indices) {
            if (frac >= artStarts[i]) idx = i else break
        }
        if (idx == artLiveIdx) return
        if (artLiveIdx in artRows.indices) styleArtRow(artLiveIdx, false)
        artLiveIdx = idx
        if (idx in artRows.indices) {
            styleArtRow(idx, true)
            scrollArtRowIntoView(idx)
        }
    }

    private fun styleArtRow(i: Int, live: Boolean) {
        val tv = artRows[i]
        if (live) {
            tv.setTextColor(Color.rgb(242, 205, 126))
            tv.setTypeface(tv.typeface, Typeface.BOLD)
            tv.setBackgroundColor(Color.argb(55, 242, 205, 126))
        } else {
            tv.setTextColor(artRowBase.getOrElse(i) { TEXT })
            tv.setTypeface(tv.typeface, Typeface.NORMAL)
            tv.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    /** Scroll the artifacts window's own list so the live row
     * sits at the TOP of the window (v1.42, Luddy, 2026-11-27:
     * the old minimal reveal-scroll left the highlighted row at
     * the window's bottom edge; he wants it at the top). */
    private fun scrollArtRowIntoView(idx: Int) {
        val sc = artScroll ?: return
        val row = artRows[idx]
        if (row.height == 0 || sc.height == 0) return
        sc.scrollTo(0, (row.top - dp(8)).coerceAtLeast(0))
    }

    /**
     * One mode's text inside the script window (since v1.23): a
     * fixed-height (320dp) TextView that scrolls its own text
     * natively (ScrollingMovementMethod + vertical scrollbar),
     * with explicit layout params. v1.22 put a whole ScrollView
     * in the window and the succinct text in with NO params (it
     * took FrameLayout's MATCH_PARENT defaults); the nested
     * same-axis scrollers plus a touch listener latching
     * requestDisallowInterceptTouchEvent on every event broke
     * the display and froze scrolling on Luddy's phone. Here the
     * gesture claim is scoped to the drag itself and released
     * when the gesture ends, so the page scroller stays live
     * for every other touch.
     */
    private fun scriptWindowText(): TextView {
        val tv = textView("", 14f, TEXT).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            movementMethod =
                android.text.method.ScrollingMovementMethod.getInstance()
            isVerticalScrollBarEnabled = true
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
        tv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(320))
        return tv
    }

    /** The Full / Succinct toggle on the script window's header. */
    private fun scriptModeButton(label: String, mode: String): Button {
        val b = Button(this)
        b.text = label
        b.textSize = 12.5f
        b.isAllCaps = false
        b.minWidth = 0
        b.minimumWidth = 0
        b.minHeight = 0
        b.minimumHeight = 0
        b.setPadding(dp(14), dp(5), dp(14), dp(5))
        b.setOnClickListener { applyScriptMode(mode) }
        return b
    }

    private fun styleScriptModeButtons() {
        scriptFullBtn?.let { styleModeButton(it, scriptMode == SCRIPT_MODE_FULL) }
        scriptSuccinctBtn?.let { styleModeButton(it, scriptMode == SCRIPT_MODE_SUCCINCT) }
    }

    private fun styleModeButton(b: Button, selected: Boolean) {
        val bg = GradientDrawable()
        bg.cornerRadius = dp(999).toFloat()
        if (selected) {
            bg.setColor(GOLD)
            b.setTextColor(BG)
        } else {
            bg.setColor(CARD)
            bg.setStroke(dp(1), LINE)
            b.setTextColor(TEXT)
        }
        b.background = bg
    }

    /** Switch the script window between Full and Succinct, persist
     * the choice, and refresh the follow-along where it stands. */
    private fun applyScriptMode(mode: String) {
        if (mode == scriptMode && scriptView != null) {
            styleScriptModeButtons()
            return
        }
        scriptMode = mode
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
            .putString(KEY_SCRIPT_MODE, mode).apply()
        scriptView?.visibility =
            if (mode == SCRIPT_MODE_FULL) View.VISIBLE else View.GONE
        scriptSuccinct?.visibility =
            if (mode == SCRIPT_MODE_SUCCINCT) View.VISIBLE else View.GONE
        styleScriptModeButtons()
        val cur = if (scriptLiveIdx in scriptTurns.indices) scriptLiveIdx else 0
        scriptLiveIdx = -1
        if (mode == SCRIPT_MODE_SUCCINCT) showSuccinctTurn(cur)
        updatePositionLabel()
    }

    private fun showCrashIfAny() {
        val summary = Diag.lastCrashSummary(this) ?: return
        val full = Diag.lastCrashFull(this) ?: summary
        AlertDialog.Builder(this)
            .setTitle("The app hit a problem last time")
            .setMessage(summary + "\n\nCopy this and send it to JMan, and he will fix the real cause.")
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Approve crash", full))
                Diag.clearCrash(this)
                toast("Copied — paste it to JMan.")
            }
            .setNegativeButton("Dismiss") { _, _ -> Diag.clearCrash(this) }
            .show()
    }

    // ------------------------------------------------------------ HTTP

    private data class HttpResult(val code: Int, val body: String, val retried: Boolean = false)

    /**
     * One HTTP attempt on a fresh connection. "Connection: close" keeps
     * HttpURLConnection from ever reusing a pooled socket — the
     * 2026-12-03 marker-delete failure was an "unexpected end of
     * stream" raised on a pooled connection Cloudflare had already
     * closed.
     */
    private fun httpAttempt(method: String, url: String, json: JSONObject?): HttpResult {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.useCaches = false
        conn.setRequestProperty("Cache-Control", "no-cache")
        conn.setRequestProperty("Connection", "close")
        conn.setRequestProperty("User-Agent", "Approve/" + BuildConfig.VERSION_NAME)
        Credentials.authHeader(this)?.let { conn.setRequestProperty("Authorization", it) }
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        if (json != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = try { stream?.bufferedReader()?.readText() ?: "" } catch (e: Exception) { "" }
        return HttpResult(code, body)
    }

    /**
     * httpAttempt with exactly one retry: if the transport dies
     * (IOException, e.g. EOFException "unexpected end of stream")
     * before any HTTP response code arrives, try once more on a fresh
     * connection and flag the result as retried. A received HTTP
     * status — success or error — is never retried.
     */
    private fun http(method: String, url: String, json: JSONObject?): HttpResult {
        return try {
            httpAttempt(method, url, json)
        } catch (e: java.io.IOException) {
            val r = httpAttempt(method, url, json)
            HttpResult(r.code, r.body, retried = true)
        }
    }

    /** Fetch the full entry list; replaces local state wholesale. */
    private fun refreshEntries(done: (Boolean) -> Unit) {
        thread {
            try {
                val r = http("GET", ENTRIES_URL, null)
                if (r.code == 401) { post { done(false) }; return@thread }
                if (r.code != 200) throw IllegalStateException("Entries answered HTTP ${r.code}")
                val rootObj = JSONObject(r.body)
                val arr = rootObj.optJSONArray("entries") ?: JSONArray()
                val kindsArr = rootObj.optJSONArray("defect_kinds")
                if (kindsArr != null && kindsArr.length() > 0) {
                    val ks = ArrayList<String>()
                    for (j in 0 until kindsArr.length()) {
                        val k = kindsArr.optString(j).trim()
                        if (k.isNotEmpty()) ks.add(k)
                    }
                    if (ks.isNotEmpty()) defectKinds = ks
                }
                val list = ArrayList<Entry>()
                for (i in 0 until arr.length()) list.add(parseEntry(arr.getJSONObject(i), i))
                // Show order, then build order (Luddy, 2026-11-26):
                // shows sit in the order they are created each week
                // (showOrder — the Approve website's group order);
                // within a show, entries sit in the order they were
                // built, oldest first, and keep that place
                // regardless of state until published. Specials stay
                // at the bottom of their show, in build order among
                // themselves. added_at is the original listing time
                // (publish_draft.py preserves it across re-lists),
                // so a correction pass never moves an entry.
                list.sortWith(compareBy<Entry> { showIndex(it.category) }
                    .thenBy { if (isSpecial(it)) 1 else 0 }
                    .thenBy { it.addedAt ?: it.date }
                    .thenBy { it.slug })
                entries = list
                // Warm the show-cover cache in the background so an
                // entry's artwork (badge + notification) is ready the
                // moment it is opened.
                for (en in list) {
                    if (en.mediaType != "text" && coverUrlFor(en.category) != null) {
                        fetchArtwork(en) { }
                    }
                }
                post { done(true) }
            } catch (e: Exception) {
                Diag.record(this, "refreshEntries", e)
                post {
                    toast("Could not load the list: ${e.message ?: "network error"}")
                    done(entries.isNotEmpty())
                }
            }
        }
    }

    private fun postAction(path: String, payload: JSONObject, what: String) {
        thread {
            try {
                val r = http("POST", BASE + path, payload)
                val obj = try { JSONObject(r.body) } catch (e: Exception) { JSONObject() }
                if (r.code == 401) {
                    post { showSignIn("Your sign-in was not accepted. Please sign in again.") }
                    return@thread
                }
                // Marker-delete after a transport retry: a 404 "unknown
                // marker" means the first attempt deleted the marker
                // before the connection died — the delete succeeded, so
                // fall through to the success path below.
                val alreadyDeleted = r.retried && path == "/approve/api/marker-delete" &&
                    r.code == 404 && obj.optString("error") == "unknown marker"
                if (!alreadyDeleted && (r.code != 200 || !obj.optBoolean("ok", false))) {
                    val err = obj.optString("error", "HTTP ${r.code}")
                    throw IllegalStateException("$what failed: $err")
                }
                post {
                    toast("$what recorded.")
                    refreshEntries { ok ->
                        if (ok) {
                            val slug = detailSlug
                            if (slug != null && entries.any { it.slug == slug }) showDetail(slug) else showList()
                        }
                    }
                }
            } catch (e: Exception) {
                Diag.record(this, "postAction $path", e)
                post { toast(e.message ?: "$what failed.") }
            }
        }
    }

    // ------------------------------------------------------------ shared views

    private fun textView(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    /**
     * Transport button in the Daily Reports Player's control style
     * (13.5sp, 43dp minimum height, rounded filled background) —
     * the player's blue primary becomes this app's gold.
     */
    private fun controlButton(text: String, primary: Boolean = false): Button {
        val b = Button(this)
        b.text = text
        b.textSize = 13.5f
        b.minHeight = dp(43)
        b.minimumHeight = dp(43)
        b.isAllCaps = false
        b.setTextColor(if (primary) BG else Color.WHITE)
        val bg = android.graphics.drawable.GradientDrawable()
        bg.setColor(if (primary) GOLD else Color.parseColor("#1b2637"))
        bg.setStroke(dp(1), if (primary) GOLD else Color.rgb(52, 68, 88))
        bg.cornerRadius = dp(10).toFloat()
        b.background = bg
        b.minWidth = 0
        b.minimumWidth = 0
        return b
    }

    /**
     * Transport skip button (v1.28): the same filled, rounded
     * ground as the transport row's other buttons, carrying the
     * wrap-around-number skip icon (SkipIconView) instead of a
     * text label — matching the Approve page's rounded skip
     * icons. Taps land on the whole ground, exactly like the
     * text buttons it replaces.
     */
    private fun skipButton(forward: Boolean): View {
        val wrap = FrameLayout(this)
        val bg = android.graphics.drawable.GradientDrawable()
        bg.setColor(Color.parseColor("#1b2637"))
        bg.setStroke(dp(1), Color.rgb(52, 68, 88))
        bg.cornerRadius = dp(10).toFloat()
        wrap.background = bg
        wrap.minimumHeight = dp(43)
        wrap.isClickable = true
        wrap.isFocusable = true
        wrap.contentDescription =
            if (forward) "Forward 15 seconds" else "Back 15 seconds"
        wrap.addView(SkipIconView(this, forward), FrameLayout.LayoutParams(
            dp(30), dp(30), Gravity.CENTER))
        return wrap
    }

    private fun actionButton(label: String, primary: Boolean, rounded: Boolean = false): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            if (primary) {
                if (rounded) {
                    background = GradientDrawable().apply {
                        setColor(GOLD)
                        cornerRadius = dp(10).toFloat()
                    }
                } else {
                    setBackgroundColor(GOLD)
                }
                setTextColor(Color.rgb(11, 15, 22))
            } else {
                if (rounded) {
                    background = GradientDrawable().apply {
                        setColor(CARD)
                        cornerRadius = dp(10).toFloat()
                    }
                } else {
                    setBackgroundColor(CARD)
                }
                setTextColor(TEXT)
            }
        }

    /**
     * Pill-shaped button with a border — the Daily Reports Player's
     * Settings-button format (Luddy, 2026-11-08): fully rounded, thin
     * border in the normal state; the highlight shows only at the
     * tap — while pressed, the border thickens and turns gold, the
     * fill warms, and the text turns gold. Nothing stays highlighted.
     */
    private fun pillButton(text: String): Button {
        fun shape(fill: Int, strokeColor: Int, strokeWidth: Int): GradientDrawable {
            val g = GradientDrawable()
            g.shape = GradientDrawable.RECTANGLE
            g.cornerRadius = dp(999).toFloat()
            g.setColor(fill)
            g.setStroke(dp(strokeWidth), strokeColor)
            return g
        }
        val bg = StateListDrawable()
        bg.addState(intArrayOf(android.R.attr.state_pressed), shape(Color.parseColor("#2a2118"), GOLD, 2))
        bg.addState(intArrayOf(), shape(CARD, LINE, 1))
        val b = Button(this)
        b.text = text
        b.textSize = 14f
        b.isAllCaps = false
        b.background = bg
        b.setTextColor(
            ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_pressed),
                    intArrayOf()
                ),
                intArrayOf(GOLD, TEXT)
            )
        )
        b.setPadding(dp(16), dp(7), dp(16), dp(7))
        b.minWidth = 0
        b.minimumWidth = 0
        return b
    }

    /** Installed version line — the Daily app's format, read from the
     * package so it can never drift from the build on the phone. */
    private fun versionLine(): TextView {
        val versionText = try {
            "Version:  " + (packageManager.getPackageInfo(packageName, 0).versionName ?: "")
        } catch (e: Exception) { "" }
        val v = textView(versionText, 12f, SUB)
        v.includeFontPadding = false
        v.setPadding(0, 0, 0, 0)
        return v
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(LINE)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(10); bottomMargin = dp(10)
        }
    }

    // ------------------------------------------------------------ section roll-up

    // Per-section roll-up on the detail screen (Luddy, 2026-11-14:
    // "be able to roll up all sections individually"). Every
    // section's header row is the toggle: tapping it rolls the
    // section's body up (gone) or unrolls it (visible), with a
    // chevron at the right end of the row — ▾ while the section
    // is open, ▸ while it is rolled up. Each section's state is
    // remembered per section (approve_ui, default open) and
    // applied whenever a detail screen opens.

    private fun sectionRolled(key: String): Boolean =
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).getBoolean(key, false)

    private fun setSectionRolled(key: String, rolled: Boolean) {
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
            .putBoolean(key, rolled).apply()
    }

    /**
     * Header row for a roll-up section: the gold section label at
     * the left (same styling as the static headers it replaces),
     * the chevron at the right, and a click listener on the WHOLE
     * row that toggles [body] between VISIBLE and GONE, swaps the
     * glyph, and persists the state under [key]. Set the body's
     * visibility from the saved state BEFORE calling this — the
     * chevron's initial glyph is read from it.
     */
    private fun rollupHeader(label: String, key: String, body: View): LinearLayout {
        val chev = textView(
            if (body.visibility == View.GONE) "▸" else "▾", 13f, SUB, bold = true)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(textView(label, 13f, GOLD, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(chev)
        row.setOnClickListener {
            val rolled = body.visibility != View.GONE
            body.visibility = if (rolled) View.GONE else View.VISIBLE
            chev.text = if (rolled) "▸" else "▾"
            setSectionRolled(key, rolled)
        }
        return row
    }

    /** Vertical container for a roll-up section's body lines —
     * same plain column the lines used to join directly. */
    private fun sectionBody(): LinearLayout =
        LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    // The always-on playback position readout (Luddy, 2026-11-08):
    // a half-second ticker mirrors the controller's position into the
    // detail screen's readout, which never auto-hides the way the
    // player controller does.
    private fun startPositionTicker() {
        // NOTE: do NOT route this through stopPositionTicker() — that
        // method nulls positionLabel for teardown, and doing it here
        // killed the readout in v1.1–v1.3: the ticker ran, but the
        // label it was supposed to update had just been nulled, so no
        // time ever elapsed on screen (Luddy, 2026-11-08).
        ticker?.let { tickerHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (positionLabel != null) updatePositionLabel()
                tickerHandler.postDelayed(this, 500)
            }
        }
        ticker = r
        tickerHandler.post(r)
    }

    private fun stopPositionTicker() {
        ticker?.let { tickerHandler.removeCallbacks(it) }
        ticker = null
        positionLabel = null
    }

    private fun showLoading(msg: String) {
        stopPositionTicker()
        root.removeAllViews()
        val tv = textView(msg, 16f, SUB)
        tv.gravity = Gravity.CENTER
        root.addView(tv, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun fmtDate(iso: String): String {
        if (iso.isEmpty()) return ""
        return try {
            val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val outFmt = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US)
            outFmt.format(inFmt.parse(iso)!!)
        } catch (e: Exception) { iso }
    }

    private fun fmtDuration(secs: Double): String {
        val total = secs.toInt()
        return "%d:%02d".format(total / 60, total % 60)
    }

    private fun kindLabel(e: Entry): String = when (e.kind) {
        "content" -> "Content Pre-Approval"
        "newsletter" -> "Newsletter"
        else -> if (e.mediaType == "text") "Text" else "Episode"
    }

    // Correction state (Luddy, 2026-11-09): corrected audio re-listed
    // after a markers adjustment is "Awaiting Correction Approval"
    // while the entry is still pending; the state clears server-side
    // on approval or on a fresh adjustment. v1.13: the status label
    // itself carries this state — before, the label kept reading
    // "Adjustment requested" alongside a separate badge, so the app
    // still showed the adjustment as outstanding after the corrected
    // audio had been delivered.
    private fun awaitingCorrection(e: Entry): Boolean =
        e.awaitingCorrectionApproval && e.status != "approved" && e.status != "pre-approved"

    private fun statusLabel(e: Entry): String {
        if (awaitingCorrection(e)) return "Awaiting Correction Approval"
        return when (e.status) {
            "approved" -> "Approved — Publish Commenced"
            "pre-approved" -> "Pre-Approved"
            "adjustment-requested" -> if (e.kind == "content") "Pre-Adjustment Requested" else "Adjustment Requested"
            else -> if (e.kind == "content") "Awaiting Pre-Approval" else "Awaiting Your Approval"
        }
    }

    private fun metaLine(e: Entry): String {
        val bits = ArrayList<String>()
        if (e.season != null && e.episode != null) bits.add("Season ${e.season}, Episode ${e.episode}")
        else if (e.episode != null) bits.add("Episode ${e.episode}")
        if (e.date.isNotEmpty()) bits.add(fmtDate(e.date))
        if (e.mediaType != "text" && e.durationSecs > 0) bits.add(fmtDuration(e.durationSecs))
        return bits.joinToString(" · ")
    }

    // ------------------------------------------------------------ sign-in

    private fun showSignIn(error: String?) {
        stopPositionTicker()
        clearScriptRefs()
        detailSlug = null
        root.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(24))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ae_logo)
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(64))
        }
        col.addView(logo)
        col.addView(textView("Approve Player", 26f, TEXT, bold = true).apply {
            setPadding(0, dp(12), 0, dp(4))
        })
        col.addView(versionLine())
        col.addView(textView(
            "Everything awaiting your approval — the same list as ljm3.me/approve, " +
                "behind the same dashboard sign-in.", 15f, SUB))
        if (error != null) {
            col.addView(textView(error, 15f, DANGER).apply { setPadding(0, dp(14), 0, 0) })
        }
        val user = EditText(this).apply {
            hint = "Username"
            setText(Credentials.username(this@MainActivity) ?: "luddy")
            setTextColor(TEXT); setHintTextColor(SUB)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val pass = EditText(this).apply {
            hint = "Password"
            setText(Credentials.password(this@MainActivity) ?: "")
            setTextColor(TEXT); setHintTextColor(SUB)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        col.addView(user, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(20)
        })
        col.addView(pass, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
        val signIn = actionButton("Sign In", primary = true)
        signIn.setOnClickListener {
            val u = user.text.toString().trim()
            val p = pass.text.toString()
            if (u.isEmpty() || p.isEmpty()) { toast("Enter both the username and the password."); return@setOnClickListener }
            Credentials.save(this, u, p)
            showLoading("Signing in…")
            refreshEntries { ok ->
                if (ok) showList() else showSignIn("That sign-in was not accepted. Check the password and try again.")
            }
        }
        col.addView(signIn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(18)
        })
        val scroll = ScrollView(this).apply { addView(col) }
        root.addView(scroll)
    }

    // ------------------------------------------------------------ list

    private fun showList() {
        saveResumePosition()
        stopPositionTicker()
        clearScriptRefs()
        detailSlug = null
        root.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        // Header — the Daily Reports Player's layout (Luddy,
        // 2026-11-08): the AE logo at the left; the title + version
        // form a tight two-line stack in their own full-height column
        // with center gravity, so the pair's center sits on the
        // logo's center; the Options pill rides at the right end of
        // the header row, formatted like the Daily app's Settings
        // button, and opens the menu holding the button options.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ae_logo)
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
        }
        header.addView(logo)
        val headerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                leftMargin = dp(10)
            }
        }
        headerCol.addView(textView("Approve Player", 20f, GOLD, bold = true).apply {
            includeFontPadding = false
        })
        headerCol.addView(versionLine().apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(1)
            }
        })
        header.addView(headerCol)
        val optionsBtn = pillButton("Options")
        optionsBtn.setOnClickListener { showOptionsMenu() }
        header.addView(optionsBtn)
        col.addView(header)
        col.addView(textView(
            if (entries.isEmpty()) "Nothing is awaiting approval right now."
            else "${entries.size} item${if (entries.size == 1) "" else "s"} awaiting your review.",
            14f, SUB).apply { setPadding(0, dp(8), 0, dp(6)) })

        // Stage filter (Luddy, 2026-12-19): a Stage label + spinner
        // under the count line, narrowing the list to one stage
        // across every show. Plain wrap-content row — no weighted
        // or pinned row and no parent-relative heights. Selecting
        // a stage re-renders the list from the same ordered
        // entries, so filtered items keep their publish order.
        // v1.47 (Luddy, 2026-12-20): the Sort control sits on its
        // OWN row directly under this Stage row — in v1.46 the two
        // spinners shared one row and the Stage spinner's long
        // labels pushed Sort to the far right edge, partly
        // off-screen and effectively untappable.
        val visible = (if (stageFilter.isEmpty()) entries
            else entries.filter { effectiveStage(it) == stageFilter }).let { base ->
            // Sort control (Luddy, 2026-12-20): orders what the
            // stage filter left visible. Date keeps the load-time
            // order untouched; Show groups by show (entry date,
            // then manifest order within a show); Stage groups by
            // effective stage, then substage in workflow order,
            // then manifest order.
            when (loadSortMode()) {
                "show" -> base.sortedWith(compareBy<Entry> { sortShowRank(it) }
                    .thenBy { it.date }.thenBy { it.apiIndex })
                "stage" -> base.sortedWith(compareBy<Entry> { sortStageRank(it) }
                    .thenBy { sortStatusRank(it.status) }.thenBy { it.apiIndex })
                else -> base
            }
        }
        if (entries.isNotEmpty()) {
            val stageRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            stageRow.addView(textView("Stage:", 14f, SUB).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(10)
                }
            })
            val stageSpinner = Spinner(this)
            val stageAdapter = object : ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item,
                stageFilterOptions.map { it.first }) {
                override fun getView(position: Int, convertView: View?,
                                     parent: ViewGroup): View {
                    val v = super.getView(position, convertView, parent) as TextView
                    v.setTextColor(TEXT)
                    v.textSize = 14f
                    return v
                }
                override fun getDropDownView(position: Int, convertView: View?,
                                             parent: ViewGroup): View {
                    val v = super.getDropDownView(position, convertView, parent) as TextView
                    v.setTextColor(TEXT)
                    v.setBackgroundColor(CARD)
                    v.textSize = 14f
                    return v
                }
            }
            stageAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item)
            stageSpinner.adapter = stageAdapter
            stageSpinner.setSelection(
                stageFilterOptions.indexOfFirst { it.second == stageFilter }
                    .coerceAtLeast(0))
            stageSpinner.onItemSelectedListener =
                object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?,
                                                view: View?, position: Int, id: Long) {
                        val v = stageFilterOptions[position].second
                        if (v != stageFilter) {
                            stageFilter = v
                            showList()
                        }
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            stageRow.addView(stageSpinner, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            col.addView(stageRow)
            // Sort row (v1.47): its own plain horizontal row directly
            // under the Stage row, left-aligned the same way. All
            // views WRAP_CONTENT — no weighted or pinned row and no
            // MATCH_PARENT heights anywhere in either row (the
            // v1.40 layout rule).
            val sortRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            // Sort control (Luddy, 2026-12-20; own row since
            // v1.47, 2026-12-20): a Sort label + spinner on the
            // sort row, left-aligned exactly like the Stage label
            // above it.
            sortRow.addView(textView("Sort:", 14f, SUB).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(10)
                }
            })
            val sortSpinner = Spinner(this)
            val sortAdapter = object : ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item,
                sortOptions.map { it.first }) {
                override fun getView(position: Int, convertView: View?,
                                     parent: ViewGroup): View {
                    val v = super.getView(position, convertView, parent) as TextView
                    v.setTextColor(TEXT)
                    v.textSize = 14f
                    return v
                }
                override fun getDropDownView(position: Int, convertView: View?,
                                             parent: ViewGroup): View {
                    val v = super.getDropDownView(position, convertView, parent) as TextView
                    v.setTextColor(TEXT)
                    v.setBackgroundColor(CARD)
                    v.textSize = 14f
                    return v
                }
            }
            sortAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item)
            sortSpinner.adapter = sortAdapter
            sortSpinner.setSelection(
                sortOptions.indexOfFirst { it.second == loadSortMode() }
                    .coerceAtLeast(0))
            sortSpinner.onItemSelectedListener =
                object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?,
                                                view: View?, position: Int, id: Long) {
                        val v = sortOptions[position].second
                        if (v != loadSortMode()) {
                            saveSortMode(v)
                            showList()
                        }
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            sortRow.addView(sortSpinner, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            col.addView(sortRow)
            if (stageFilter.isNotEmpty()) {
                col.addView(textView(
                    "Showing ${visible.size} of ${entries.size} items.",
                    13f, SUB).apply { setPadding(0, dp(2), 0, 0) })
            }
        }
        if (visible.isEmpty() && entries.isNotEmpty()) {
            col.addView(textView("No items are in this stage right now.",
                14f, SUB).apply { setPadding(0, dp(8), 0, 0) })
        }

        for (e in visible) {
            col.addView(entryCard(e))
        }

        val scroll = ScrollView(this).apply { addView(col) }
        root.addView(scroll)
    }

    /**
     * Options is a button menu (Luddy, 2026-11-08), mirroring the
     * Daily app's Settings menu: User first (the sign-in screen,
     * renamed from Account — Change Sign-In and moved to the top at
     * Luddy's direction), then Diagnostics (v1.43, mirroring the
     * Daily app's Settings → Diagnostics), Refresh and Check for
     * Updates; Close in the dialog footer.
     */
    private fun showOptionsMenu() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        var dialog: AlertDialog? = null
        fun menuButton(text: String, first: Boolean, action: () -> Unit): Button {
            val b = Button(this)
            b.text = text
            b.isAllCaps = false
            b.setOnClickListener {
                dialog?.dismiss()
                action()
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (!first) lp.topMargin = dp(8)
            b.layoutParams = lp
            return b
        }
        box.addView(menuButton("User", true) { showSignIn(null) })
        box.addView(menuButton("Diagnostics", false) { showDiagnostics() })
        box.addView(menuButton("Refresh", false) {
            showLoading("Refreshing…")
            refreshEntries { showList() }
        })
        box.addView(menuButton("Check for Updates", false) { checkForUpdate(manual = true) })
        dialog = AlertDialog.Builder(this)
            .setTitle("Options")
            .setView(box)
            .setNegativeButton("Close", null)
            .show()
    }

    /**
     * The full error log — every recorded error, previous and current
     * — scrollable, with Copy and Clear. Mirrors the Daily app's
     * Settings → Diagnostics (v1.43); the log itself is written by
     * Diag.kt, which this app has carried since v1.2 — this viewer
     * is the piece it was missing. Clear wipes both the log and the
     * last-crash file. Plain scrolling dialog: no weighted or pinned
     * rows, so no parent-relative heights anywhere near it.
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

    private fun entryCard(e: Entry): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CARD)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
            isClickable = true
            setOnClickListener { showDetail(e.slug) }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(textView(kindLabel(e), 12f, GOLD, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val corr = awaitingCorrection(e)
        top.addView(textView(statusLabel(e), 12f, if (corr) GOLD else SUB, bold = corr))
        // Marker count (v1.36, Luddy 2026-11-26): the Approve
        // website's list rows carry a flag + count when an entry
        // has markers; the app's cards carried the runtime but no
        // marker count. Both now show in both places.
        val nmark = e.markers.length()
        if (nmark > 0) {
            top.addView(textView("\u2691 $nmark", 12f, SUB).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(8)
                }
            })
        }
        card.addView(top)
        if (e.kind == "content") {
            card.addView(textView(e.category, 13f, SUB).apply { setPadding(0, dp(6), 0, 0) })
            card.addView(textView("“${e.title}”", 17f, TEXT, bold = true).apply {
                setPadding(0, dp(2), 0, 0)
            })
        } else {
            card.addView(textView(e.title, 17f, TEXT, bold = true).apply {
                setPadding(0, dp(6), 0, 0)
            })
            if (e.category.isNotEmpty()) {
                card.addView(textView(e.category, 13f, SUB).apply { setPadding(0, dp(2), 0, 0) })
            }
        }
        val meta = metaLine(e)
        if (meta.isNotEmpty()) {
            card.addView(textView(meta, 13f, SUB).apply { setPadding(0, dp(4), 0, 0) })
        }
        val ph = e.placeholder
        if (ph != null && ph.optString("headline").isNotEmpty() && !ph.has("decision")) {
            card.addView(textView("A Thursday/Friday story awaits your decision.", 13f, GOLD).apply {
                setPadding(0, dp(6), 0, 0)
            })
        }
        return card
    }

    // ------------------------------------------------------------ detail

    private fun showDetail(slug: String) {
        val e = entries.firstOrNull { it.slug == slug } ?: run { showList(); return }
        saveResumePosition()
        detailSlug = slug
        artScroll = null
        artRows = emptyList()
        artRowBase = emptyList()
        artStarts = emptyList()
        artLiveIdx = -1
        stopPositionTicker()
        root.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val back = pillButton("‹ Back to the List")
        back.setOnClickListener { showList() }
        col.addView(back, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
        }
        headRow.addView(textView(kindLabel(e), 12f, GOLD, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        col.addView(headRow)
        if (e.kind == "content") {
            col.addView(textView("Content Pre-Approval - ${e.category}", 20f, TEXT, bold = true).apply {
                setPadding(0, dp(4), 0, 0)
            })
            col.addView(textView("“${e.title}”", 17f, TEXT).apply { setPadding(0, dp(2), 0, 0) })
        } else {
            col.addView(textView(e.title, 20f, TEXT, bold = true).apply {
                setPadding(0, dp(4), 0, 0)
            })
            if (e.category.isNotEmpty()) {
                col.addView(textView(e.category, 14f, SUB).apply { setPadding(0, dp(2), 0, 0) })
            }
        }
        val meta = metaLine(e)
        if (meta.isNotEmpty()) {
            col.addView(textView(meta, 13f, SUB).apply { setPadding(0, dp(4), 0, 0) })
        }
        col.addView(textView(statusLabel(e), 14f, GOLD, bold = true).apply {
            setPadding(0, dp(8), 0, 0)
        })

        // Media — audio and video share one player; text entries have none.
        stopPositionTicker()
        playerView = null
        seekBar = null
        playButton = null
        stripTime = null
        footPlayButton = null
        footStatus = null
        footSpeedButton = null
        footSeekBar = null
        liveMarkerRows = emptyList()
        liveMarkerPos = -1.0
        var detailFooter: LinearLayout? = null
        var actionsPlacedInHeader = false
        if (e.mediaType != "text" && e.filename.isNotEmpty()) {
            // The window itself holds ONLY the visual (Luddy,
            // 2026-11-08): no controls and no status bar inside it.
            // The transport controls and the progress bar live in a
            // separate control view directly BELOW the window.
            val pv = PlayerView(this).apply {
                setBackgroundColor(Color.BLACK)
                useController = false
                // Fallback visual until the show cover lands: the AE
                // logo (Luddy, 2026-11-08).
                defaultArtwork =
                    androidx.core.content.ContextCompat.getDrawable(
                        this@MainActivity, R.drawable.ae_logo)
            }
            pv.player = controller
            playerView = pv
            if (e.mediaType == "video") {
                pv.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(240)).apply {
                    topMargin = dp(12)
                }
                col.addView(pv)
            } else {
                // Audio window: just the show's logo image in the
                // window, plain (Luddy, 2026-11-08 — a spinning
                // shield was tried and dropped the same day). The
                // player's artwork IS the image: the show cover
                // replaces the AE logo placeholder as soon as it is
                // fetched.
                pv.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(200)).apply {
                    topMargin = dp(12)
                }
                col.addView(pv)
                fetchArtwork(e) { bytes ->
                    if (bytes != null && detailSlug == e.slug) {
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) {
                            pv.defaultArtwork = BitmapDrawable(resources, bmp)
                        }
                    }
                }
            }
            // Controls below the window, mirroring the Daily
            // Reports Player's Now Playing panel (Luddy,
            // 2026-11-08: "Controls should be the same as on the
            // daily player"): a time line at the right, the
            // progress bar on a fixed 0–1000 scale, and the
            // five-button row (previous, −15s, play/pause, +15s,
            // next) — same glyphs, sizes, and behavior as the
            // player; the strip's time text counts with playback
            // right where the bar is. v1.27 flanks the 15-second
            // pair with −30s / +30s buttons in the same row and
            // style, mirroring the Approve page's player build.
            // v1.28 removes the −15s / +15s pair at Luddy's
            // direction and restyles the ±30s pair as
            // wrap-around-number icons (SkipIconView), matching
            // the Approve page's rounded skip icons. v1.31 makes
            // the pair ±15s and redraws SkipIconView in the
            // page's own rotate-cw / rotate-ccw geometry (the
            // v1.28 freehand arc-and-triangle glyphs read as
            // near-identical up-arrows and appeared reversed to
            // Luddy). v1.30
            // removes the time row's speed pill and puts the
            // rates in a three-dots menu at this row's right
            // end. The library control view
            // (v1.6) and the first app-built bar (v1.7) did not
            // move on Luddy's phone; this is the player's proven
            // arrangement, driven by updatePositionLabel.
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(CARD)
                setPadding(dp(10), dp(8), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val timeRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            // The strip's time text sits at the right of the
            // time row. (Playback speed lived at the left here
            // as a cycling pill in v1.27; v1.30 removes the
            // pill and moves the rates into the transport
            // row's three-dots menu.)
            val timeSpacer = View(this)
            timeRow.addView(timeSpacer, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val st = textView("0:00 / 0:00", 13f, SUB)
            stripTime = st
            timeRow.addView(st)
            strip.addView(timeRow)
            val bar = SeekBar(this).apply {
                max = 1000
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        sb: SeekBar?, progress: Int, fromUser: Boolean) { }
                    override fun onStartTrackingTouch(sb: SeekBar?) {
                        seeking = true
                    }
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        seeking = false
                        val cc = controller ?: return
                        var durMs = if (cc.duration > 0) cc.duration else 0L
                        if (durMs <= 0 && e.durationSecs > 0)
                            durMs = (e.durationSecs * 1000).toLong()
                        if (durMs > 0)
                            cc.seekTo((sb?.progress ?: 0).toLong() * durMs / 1000)
                        updatePositionLabel()
                    }
                })
            }
            seekBar = bar
            // Marker ticks (v1.27): one gold dot per marker rides
            // on the seek bar at the marker's position, in a
            // transparent overlay aligned to the bar's own track
            // padding. Tapping a dot starts playback ten seconds
            // before the marker (the established pre-roll, same as
            // a marker row's time chip); touches that miss every
            // dot fall through to the bar, so seeking is unchanged.
            // The bar itself keeps its exact place in the strip —
            // it simply gains a frame so the overlay can sit on it.
            val barFrame = FrameLayout(this)
            barFrame.addView(bar, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL))
            val tickPositions = (0 until e.markers.length()).mapNotNull {
                e.markers.optJSONObject(it)?.optDouble("position_secs", -1.0)
            }.filter { it >= 0.0 }.sorted()
            if (tickPositions.isNotEmpty() && e.durationSecs > 0) {
                val ticks = MarkerTickView(
                    this, bar, tickPositions, e.durationSecs) { posSecs ->
                    controller?.let { cc ->
                        cc.seekTo(((posSecs - 10.0).coerceAtLeast(0.0) * 1000).toLong())
                        cc.play()
                        updatePositionLabel()
                    }
                }
                barFrame.addView(ticks, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT))
            }
            strip.addView(barFrame, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
            val controls = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                }
            }
            val back15B = skipButton(forward = false)
            val playB = controlButton("▶", primary = true)
            val fwd15B = skipButton(forward = true)
            val menuB = controlButton("⋮")
            playButton = playB
            for (b in listOf(back15B, playB, fwd15B, menuB)) {
                val blp = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                blp.leftMargin = dp(3)
                blp.rightMargin = dp(3)
                b.layoutParams = blp
                controls.addView(b)
            }
            back15B.setOnClickListener {
                controller?.let {
                    it.seekTo(maxOf(0, it.currentPosition - 15_000))
                }
                updatePositionLabel()
            }
            fwd15B.setOnClickListener {
                controller?.let { it.seekTo(it.currentPosition + 15_000) }
                updatePositionLabel()
            }
            // Three-dots menu (v1.30): playback speed, at the
            // right end of the transport row — the rates the
            // v1.27 time-row pill used to cycle.
            menuB.setOnClickListener { showSpeedMenu(it) }
            playB.setOnClickListener {
                val cc = controller ?: return@setOnClickListener
                if (cc.playbackState == Player.STATE_IDLE ||
                    cc.playbackState == Player.STATE_ENDED) {
                    loadMediaFor(e, cc)
                    cc.prepare()
                    cc.play()
                } else if (cc.isPlaying) cc.pause() else cc.play()
                updatePositionLabel()
            }
            strip.addView(controls)
            col.addView(strip)
            // Action row directly under the player strip (v1.28,
            // mirroring the Approve page's action bar under its
            // player): Adjust / Edit / Approve on the left and
            // Mark issue at the far right. The buttons invoke the
            // same flows as the detail's own action buttons, with
            // the same labels (Pre- forms on content entries) and
            // the same disabled state once an entry is decided;
            // for media entries the actions live here only — the
            // in-flow row further down is not added (see below).
            val decidedHdr = e.status == "approved" || e.status == "pre-approved"
            val hdrRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                }
            }
            val hdrAdj = actionButton(
                if (e.kind == "content") "Pre-Adjust" else "Adjust",
                primary = false, rounded = true)
            val hdrEdit = actionButton(
                if (e.kind == "content") "Pre-Edit" else "Edit",
                primary = false, rounded = true)
            val hdrAppr = actionButton(
                if (e.kind == "content") "Pre-Approve" else "Approve",
                primary = true, rounded = true)
            val hdrMark = actionButton(
                "⚑ Mark issue", primary = false, rounded = true)
            for (b in listOf(hdrAdj, hdrEdit, hdrAppr, hdrMark)) {
                b.textSize = 13.5f
                b.minWidth = 0
                b.minimumWidth = 0
                b.isEnabled = !decidedHdr
            }
            for (b in listOf(hdrAdj, hdrEdit, hdrAppr)) {
                hdrRow.addView(b, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                })
            }
            hdrRow.addView(hdrMark, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            hdrAdj.setOnClickListener { showAdjustDialog(e) }
            hdrEdit.setOnClickListener { showEditor(e) }
            hdrAppr.setOnClickListener { showApproveConfirm(e) }
            hdrMark.setOnClickListener { showMarkerDialog(e) }
            col.addView(hdrRow)
            actionsPlacedInHeader = true
            controller?.let { loadMediaFor(e, it) }
            val dl = textView("Download the file", 13f, GOLD).apply {
                setPadding(0, dp(8), 0, 0)
                isClickable = true
                setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW,
                        Uri.parse(MEDIA_BASE + e.filename + "?download=1")))
                }
            }
            col.addView(dl)

            // Mark bar — pinned at the BOTTOM of the content view
            // (Luddy, 2026-11-08; v1.28 form): the bar's Mark
            // button carries the live position in its label
            // ("⚑ Mark issue at 3:42 / 22:13"), so the time
            // marker of any issue is always on screen without
            // scrolling — it leaves only with the phone's lock
            // screen, screen saver, or true full screen, like the
            // status bar. The button doubles as the position
            // readout (positionLabel): updatePositionLabel keeps
            // its text current, and a tap invokes the same marker
            // flow, disabled under the same condition as before.
            // (Through v1.27 the footer paired a separate position
            // readout with a "Mark issue at this position" button.
            // Through v1.32 the Mark button was the bar's single
            // full-width button; v1.33 flanks it with ±15s skip
            // buttons — see the bottom row below.)
            val decidedEarly = e.status == "approved" || e.status == "pre-approved"
            val footer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(BG)
                setPadding(dp(16), dp(10), dp(16), dp(12))
            }
            footer.addView(View(this).apply {
                setBackgroundColor(LINE)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            })
            val markBtn = actionButton("⚑ Mark issue at 0:00", primary = false, rounded = true).apply {
                isEnabled = !decidedEarly
                setOnClickListener { showMarkerDialog(e) }
            }
            positionLabel = markBtn
            // Bottom row (v1.33, Luddy 2026-11-24): the Mark
            // button gains a −15s rewind at its left and a +15s
            // forward at its right, in this same bottom bar —
            // additional buttons only; the transport row's own
            // ±15s pair above is unchanged. Same SkipIconView
            // buttons (skipButton) and the same 15-second seek
            // handlers as the transport row.
            val footBack15B = skipButton(forward = false)
            val footFwd15B = skipButton(forward = true)
            footBack15B.setOnClickListener {
                controller?.let {
                    it.seekTo(maxOf(0, it.currentPosition - 15_000))
                }
                updatePositionLabel()
            }
            footFwd15B.setOnClickListener {
                controller?.let { it.seekTo(it.currentPosition + 15_000) }
                updatePositionLabel()
            }
            // Seek bar (v1.38, Luddy 2026-11-26): the bar part
            // of the player sits INLINE in the status row below,
            // in the transport strip's own arrangement and
            // styling — the same 0-1000 SeekBar, in a frame with
            // the same gold marker-tick overlay (tap a tick to
            // jump with the 10-second pre-roll), driven by
            // updatePositionLabel alongside the strip's bar and
            // seeking through the same duration fallback. The
            // row runs play, seek bar, status, speed — the top
            // strip's order minus its +-15s pair, which already
            // flanks the Mark button in the bottom row.
            val footBar = SeekBar(this).apply {
                max = 1000
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        sb: SeekBar?, progress: Int, fromUser: Boolean) { }
                    override fun onStartTrackingTouch(sb: SeekBar?) {
                        seeking = true
                    }
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        seeking = false
                        val cc = controller ?: return
                        var durMs = if (cc.duration > 0) cc.duration else 0L
                        if (durMs <= 0 && e.durationSecs > 0)
                            durMs = (e.durationSecs * 1000).toLong()
                        if (durMs > 0)
                            cc.seekTo((sb?.progress ?: 0).toLong() * durMs / 1000)
                        updatePositionLabel()
                    }
                })
            }
            footSeekBar = footBar
            val footBarFrame = FrameLayout(this)
            footBarFrame.addView(footBar, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT))
            if (tickPositions.isNotEmpty() && e.durationSecs > 0) {
                val footTicks = MarkerTickView(
                    this, footBar, tickPositions, e.durationSecs) { posSecs ->
                    controller?.let { cc ->
                        cc.seekTo(((posSecs - 10.0).coerceAtLeast(0.0) * 1000).toLong())
                        cc.play()
                        updatePositionLabel()
                    }
                }
                footBarFrame.addView(footTicks, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(36)))
            }
            // Play status bar (v1.37, Luddy 2026-11-26): pinned
            // in this footer directly above the Mark row —
            // play/pause, the position status, and playback
            // speed only. Forward and back are not repeated
            // here; the +-15s pair already flanks the Mark
            // button in the bottom row below. The controls are
            // live: the play button runs the same toggle as the
            // transport strip's, the status text is refreshed by
            // updatePositionLabel alongside the strip's own time
            // text, and the speed button opens the same speed
            // menu as the strip's three-dots button.
            val footPlay = controlButton("▶", primary = true)
            footPlayButton = footPlay
            footPlay.setOnClickListener {
                val cc = controller ?: return@setOnClickListener
                if (cc.playbackState == Player.STATE_IDLE ||
                    cc.playbackState == Player.STATE_ENDED) {
                    loadMediaFor(e, cc)
                    cc.prepare()
                    cc.play()
                } else if (cc.isPlaying) cc.pause() else cc.play()
                updatePositionLabel()
            }
            val footStatusTv = textView("0:00 / 0:00", 13f, SUB)
            footStatus = footStatusTv
            val footSpeed = controlButton(rateLabel(savedSpeed()))
            footSpeedButton = footSpeed
            footSpeed.setOnClickListener { showSpeedMenu(it) }
            val statusRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            statusRow.addView(footPlay, LinearLayout.LayoutParams(
                dp(56), ViewGroup.LayoutParams.WRAP_CONTENT))
            statusRow.addView(footBarFrame, LinearLayout.LayoutParams(
                0, dp(36), 1f).apply {
                leftMargin = dp(10)
                rightMargin = dp(10)
            })
            statusRow.addView(footStatusTv, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            statusRow.addView(footSpeed, LinearLayout.LayoutParams(
                dp(56), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(10)
            })
            footer.addView(statusRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
            val bottomRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            bottomRow.addView(footBack15B, LinearLayout.LayoutParams(
                dp(56), ViewGroup.LayoutParams.WRAP_CONTENT))
            bottomRow.addView(markBtn, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(6)
                rightMargin = dp(6)
            })
            bottomRow.addView(footFwd15B, LinearLayout.LayoutParams(
                dp(56), ViewGroup.LayoutParams.WRAP_CONTENT))
            footer.addView(bottomRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
            detailFooter = footer
            if (e.markers.length() > 0) {
                val markersBody = sectionBody()
                val trackRows = ArrayList<Pair<Double, View>>()
                for (i in 0 until e.markers.length()) {
                    val m = e.markers.optJSONObject(i) ?: continue
                    val rowView = markerRow(e, m, decidedEarly)
                    markersBody.addView(rowView)
                    trackRows.add(m.optDouble("position_secs", 0.0) to rowView)
                    // Found/Done resolutions (Luddy, 2026-11-09): one
                    // line per correction pass under the marker,
                    // oldest first — mirrors the Approve page.
                    val res = m.optJSONArray("resolutions")
                    if (res != null) {
                        for (j in 0 until res.length()) {
                            val r = res.optJSONObject(j) ?: continue
                            markersBody.addView(textView(
                                "Pass " + r.optInt("pass") + " — Found: " +
                                    r.optString("found") + " Done: " +
                                    r.optString("done"),
                                12.5f, SUB).apply {
                                setPadding(dp(40), dp(1), 0, dp(1))
                            })
                        }
                    }
                }
                // Live marker tracking (v1.27): these rows are
                // what updateLiveMarker lights as playback passes
                // each marker.
                liveMarkerRows = trackRows.sortedBy { it.first }
                liveMarkerPos = -1.0
                markersBody.visibility =
                    if (sectionRolled(KEY_ROLLUP_MARKERS)) View.GONE else View.VISIBLE
                col.addView(rollupHeader("Markers", KEY_ROLLUP_MARKERS, markersBody).apply {
                    setPadding(0, dp(12), 0, 0)
                })
                col.addView(markersBody)
            }
            startPositionTicker()
        }

        // Placeholder (Thursday/Friday breaker) block.
        e.placeholder?.let { ph ->
            if (ph.optString("headline").isNotEmpty()) {
                col.addView(divider())
                col.addView(placeholderBlock(e, ph))
            }
        }

        // Description — the publish text for episodes; the body for
        // text-only entries. Content entries carry their text as the
        // script instead (mirrors the site).
        if (e.kind != "content" && e.description.isNotEmpty()) {
            col.addView(divider())
            val descBody = textView(e.description, 15f, TEXT).apply {
                setPadding(0, dp(6), 0, 0)
            }
            descBody.visibility =
                if (sectionRolled(KEY_ROLLUP_DESCRIPTION)) View.GONE else View.VISIBLE
            col.addView(rollupHeader(
                if (e.mediaType == "text") "Text" else "Description",
                KEY_ROLLUP_DESCRIPTION, descBody))
            col.addView(descBody)
        }

        // Script — full text for content entries; the pre-approved
        // script rides along on Saturday episode entries. The
        // script lives in a framed window of its own, with the
        // Full / Succinct toggle on its header row. Full shows the
        // whole script in the window (the follow-along scrolls the
        // window's text, never the screen); Succinct shows only
        // the live speaker turn. The choice persists
        // (SharedPreferences, default Full).
        if (e.script.isNotEmpty()) {
            col.addView(divider())
            val scriptHead = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            scriptHead.addView(textView(
                if (e.kind == "content") "Script" else "Pre-Approved Script",
                13f, GOLD, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val fullBtn = scriptModeButton("Full", SCRIPT_MODE_FULL)
            val succBtn = scriptModeButton("Succinct", SCRIPT_MODE_SUCCINCT)
            scriptFullBtn = fullBtn
            scriptSuccinctBtn = succBtn
            scriptHead.addView(fullBtn, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            scriptHead.addView(succBtn, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6)
            })
            // Roll-up chevron at the row's right end — the row
            // itself is the tap target (wired once the window
            // exists, below); the pills consume their own taps and
            // never trigger the roll-up.
            val scriptChev = textView("▾", 13f, SUB, bold = true)
            scriptHead.addView(scriptChev, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(10)
            })
            col.addView(scriptHead)

            scriptMode = savedScriptMode()
            val spanText = android.text.SpannableStringBuilder(e.script)
            scriptText = spanText
            scriptTurns = turnMap(e.script, e.durationSecs.toDouble(),
                e.turnTimes, e.turnTimesDur)
            scriptLiveIdx = -1

            // The window is a plain framed box holding the two
            // mode texts (see scriptWindowText) — no nested
            // ScrollView, and both texts carry explicit
            // fixed-height params.
            val window = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(CARD)
                    setStroke(dp(1), LINE)
                    cornerRadius = dp(10).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            }
            val fullText = scriptWindowText()
            fullText.setText(spanText, android.widget.TextView.BufferType.SPANNABLE)
            scriptView = fullText
            val succText = scriptWindowText()
            scriptSuccinct = succText
            window.addView(fullText)
            window.addView(succText)
            col.addView(window)
            fullText.visibility =
                if (scriptMode == SCRIPT_MODE_FULL) View.VISIBLE else View.GONE
            succText.visibility =
                if (scriptMode == SCRIPT_MODE_SUCCINCT) View.VISIBLE else View.GONE
            styleScriptModeButtons()
            if (scriptMode == SCRIPT_MODE_SUCCINCT) showSuccinctTurn(0)

            // Roll-up for the whole script section: tapping the
            // header row rolls the window (frame and all) up or
            // unrolls it, and the state persists like the other
            // sections. If the section is rolled up during
            // playback, the follow-along keeps tracking but has
            // nothing on screen to draw — it never forces the
            // window open.
            val scriptRolled = sectionRolled(KEY_ROLLUP_SCRIPT)
            window.visibility = if (scriptRolled) View.GONE else View.VISIBLE
            scriptChev.text = if (scriptRolled) "▸" else "▾"
            scriptHead.setOnClickListener {
                val rolled = window.visibility != View.GONE
                window.visibility = if (rolled) View.GONE else View.VISIBLE
                scriptChev.text = if (rolled) "▸" else "▾"
                setSectionRolled(KEY_ROLLUP_SCRIPT, rolled)
            }
        }

        // Section order (Luddy, 2026-11-21): Artifacts first,
        // Sources at the bottom of the list, below Artifacts —
        // the same order as the Approve page.
        if (e.artifacts.length() > 0) {
            col.addView(divider())
            val artifactsBody = sectionBody()
            // The rows sit in their own window (Luddy, 2026-11-21),
            // like the script window: fixed height once the list
            // is long, scrolling its own list for the follow-along
            // while the screen itself never scrolls. The gesture
            // claim is scoped to the drag, as in scriptWindowText,
            // so the page scroller stays live for other touches.
            // v1.32 fix (Luddy's live test of 1.31: "Artifacts
            // don't scroll" — manual scrolling dead too): in 1.31
            // the claim sat on the ScrollView alone, but a drag
            // starts on a ROW — the rows are clickable link
            // TextViews and consume the DOWN themselves, so the
            // window's listener never ran, no claim was ever
            // made, and the outer page scroller intercepted every
            // drag on the list. The claim therefore lives on each
            // row (below), aimed at the window's parent chain:
            // everything ABOVE the window is disallowed, while
            // the window itself keeps its intercept right and
            // takes the drag over from the row to scroll.
            val rowsCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val rows = ArrayList<TextView>()
            val bases = ArrayList<Int>()
            val shownItems = ArrayList<String>()
            for (i in 0 until e.artifacts.length()) {
                val a = e.artifacts.optJSONObject(i) ?: continue
                val item = a.optString("item")
                val source = a.optString("source")
                val url = a.optString("url")
                val label = when {
                    item.isNotEmpty() && source.isNotEmpty() -> "$item — $source"
                    item.isNotEmpty() -> item
                    else -> source
                }
                if (label.isEmpty() && url.isEmpty()) continue
                val row = linkLine(label.ifEmpty { url }, url) as TextView
                // The gesture claim lives HERE, on the row the
                // drag actually starts on (see the v1.32 note
                // above): aimed at the window's parent chain, so
                // everything above the window is disallowed while
                // the window itself keeps its intercept right and
                // takes the drag over from the row to scroll.
                // artScroll is read at event time (it is assigned
                // just below, before any touch can occur).
                // Returning false keeps taps working as link taps.
                // ACTION_CANCEL is deliberately NOT a release:
                // a CANCEL reaches the row precisely when the
                // window intercepts — the takeover this claim
                // exists to enable — and releasing there would
                // hand the rest of the same drag to the page
                // scroller (verified in the Robolectric harness:
                // with the CANCEL release, the page stole the
                // drag on its second move). The window's own
                // listener releases when the gesture ends, and
                // every ancestor's claim resets on the next DOWN
                // in any case.
                row.setOnTouchListener { _, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                            (artScroll?.parent as? ViewGroup)
                                ?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP ->
                            (artScroll?.parent as? ViewGroup)
                                ?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                rows.add(row)
                bases.add(row.currentTextColor)
                shownItems.add(item.ifEmpty { label })
                rowsCol.addView(row)
            }
            val artWin = ScrollView(this).apply {
                addView(rowsCol)
                isVerticalScrollBarEnabled = true
                setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
            }
            artWin.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (rows.size > 4) dp(300)
                else ViewGroup.LayoutParams.WRAP_CONTENT)
            artifactsBody.addView(artWin)
            artScroll = artWin
            artRows = rows
            artRowBase = bases
            artStarts = artifactStarts(shownItems, e.script)
            artLiveIdx = -1
            artifactsBody.visibility =
                if (sectionRolled(KEY_ROLLUP_ARTIFACTS)) View.GONE else View.VISIBLE
            col.addView(rollupHeader("Artifacts", KEY_ROLLUP_ARTIFACTS, artifactsBody))
            col.addView(artifactsBody)
        }

        if (e.sources.length() > 0) {
            col.addView(divider())
            val sourcesBody = sectionBody()
            for (i in 0 until e.sources.length()) {
                val s = e.sources.optJSONObject(i) ?: continue
                val name = s.optString("name").ifEmpty { s.optString("source") }
                val url = s.optString("url")
                if (name.isEmpty() && url.isEmpty()) continue
                sourcesBody.addView(linkLine(name.ifEmpty { url }, url))
            }
            sourcesBody.visibility =
                if (sectionRolled(KEY_ROLLUP_SOURCES)) View.GONE else View.VISIBLE
            col.addView(rollupHeader("Sources", KEY_ROLLUP_SOURCES, sourcesBody))
            col.addView(sourcesBody)
        }

        if (e.adjustment.isNotEmpty()) {
            col.addView(divider())
            val adjBody = textView(e.adjustment, 15f, TEXT).apply {
                setPadding(0, dp(6), 0, 0)
            }
            adjBody.visibility =
                if (sectionRolled(KEY_ROLLUP_ADJUSTMENT)) View.GONE else View.VISIBLE
            col.addView(rollupHeader(
                "Your adjustment note", KEY_ROLLUP_ADJUSTMENT, adjBody))
            col.addView(adjBody)
        }

        // Actions — the site's three buttons, in the site's order.
        // For media entries they already live in the action row
        // under the player strip (v1.28), so this in-flow row is
        // added only for text entries, which have no strip.
        val decided = e.status == "approved" || e.status == "pre-approved"
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val isContent = e.kind == "content"
        val adjBtn = actionButton(if (isContent) "Pre-Adjust" else "Adjust", primary = false, rounded = true)
        val editBtn = actionButton(if (isContent) "Pre-Edit" else "Edit", primary = false, rounded = true)
        val apprBtn = actionButton(if (isContent) "Pre-Approve" else "Approve", primary = true, rounded = true)
        for (b in listOf(adjBtn, editBtn, apprBtn)) {
            b.isEnabled = !decided
            row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })
        }
        adjBtn.setOnClickListener { showAdjustDialog(e) }
        editBtn.setOnClickListener { showEditor(e) }
        apprBtn.setOnClickListener { showApproveConfirm(e) }
        if (!actionsPlacedInHeader) {
            col.addView(divider())
            col.addView(row)
        }

        val scroll = ScrollView(this).apply { addView(col) }
        val footer = detailFooter
        if (footer == null) {
            root.addView(scroll)
        } else {
            // Scrolling content above, the Mark footer pinned at
            // the bottom of the screen.
            val outer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            outer.addView(scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            outer.addView(footer, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            root.addView(outer)
        }
    }

    private fun markerRow(e: Entry, m: JSONObject, decided: Boolean): View {
        val pos = m.optDouble("position_secs", 0.0)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        // Small square marker controls (Luddy, 2026-11-09): slim
        // time chip, pencil-icon Edit at 30dp, × close at 24dp —
        // the freed width goes to the note text.
        val timeBtn = actionButton(fmtDuration(pos), primary = false).apply {
            textSize = 12f
            minWidth = 0
            minHeight = 0
            setPadding(dp(7), dp(3), dp(7), dp(3))
            setOnClickListener {
                val c = controller ?: return@setOnClickListener
                // 10-second pre-roll (Luddy, 2026-11-09): by the
                // time he taps a marker he has just heard the issue,
                // so playback starts ten seconds before it.
                c.seekTo((((pos - 10.0).coerceAtLeast(0.0)) * 1000).toLong())
                c.play()
            }
        }
        row.addView(timeBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val noteText = m.optString("note")
        val kindLabel = m.optString("defect_kind").trim()
        val note = textView(noteText, 14f, TEXT).apply {
            setPadding(dp(8), 0, 0, 0)
        }
        if (kindLabel.isNotEmpty()) {
            val full = "[$kindLabel] $noteText"
            val spanned = SpannableString(full)
            spanned.setSpan(ForegroundColorSpan(GOLD), 0, kindLabel.length + 2,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            note.text = spanned
        }
        row.addView(note, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!decided) {
            // Note edit (Luddy, 2026-11-09): the note text can be
            // revised after the marker is dropped — the position
            // never moves.
            val edit = actionButton("✎", primary = false).apply {
                textSize = 15f
                minWidth = 0
                minHeight = 0
                setPadding(0, 0, 0, 0)
                setOnClickListener { showMarkerEditDialog(e, m) }
            }
            row.addView(edit, LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                marginStart = dp(6)
            })
            val del = actionButton("✕", primary = false).apply {
                textSize = 12f
                minWidth = 0
                minHeight = 0
                setPadding(0, 0, 0, 0)
                setOnClickListener {
                    postAction("/approve/api/marker-delete",
                        JSONObject().put("slug", e.slug).put("id", m.optString("id")),
                        "Marker deletion")
                }
            }
            row.addView(del, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginStart = dp(6)
            })
        }
        return row
    }

    private fun linkLine(label: String, url: String): View {
        val tv = textView(label, 14f, if (url.startsWith("http")) GOLD else TEXT)
        tv.setPadding(0, dp(5), 0, 0)
        if (url.startsWith("http")) {
            tv.isClickable = true
            tv.setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }
        return tv
    }

    private fun placeholderBlock(e: Entry, ph: JSONObject): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CARD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(textView("Worthy Thursday/Friday Story — Awaiting Your Decision",
            12f, GOLD, bold = true))
        box.addView(textView(ph.optString("headline"), 16f, TEXT, bold = true).apply {
            setPadding(0, dp(6), 0, 0)
        })
        val summary = ph.optString("summary")
        if (summary.isNotEmpty()) {
            box.addView(textView(summary, 14f, TEXT).apply { setPadding(0, dp(4), 0, 0) })
        }
        val srcUrl = ph.optString("source_url")
        val srcName = ph.optString("source_name")
        if (srcUrl.startsWith("http")) {
            box.addView(linkLine("Source: ${srcName.ifEmpty { "link" }}", srcUrl))
        }
        val decision = ph.optString("decision")
        if (decision == "include") {
            box.addView(textView(
                "Included" + if (ph.has("folded_at")) " — folded into the script" else "",
                14f, GOLD, bold = true).apply { setPadding(0, dp(8), 0, 0) })
        } else if (decision == "skip") {
            box.addView(textView("Left Out", 14f, SUB, bold = true).apply {
                setPadding(0, dp(8), 0, 0)
            })
        } else {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            val inc = actionButton("Include", primary = true)
            val skip = actionButton("Leave out", primary = false)
            inc.setOnClickListener {
                postAction("/approve/api/placeholder",
                    JSONObject().put("slug", e.slug).put("decision", "include"),
                    "Include decision")
            }
            skip.setOnClickListener {
                postAction("/approve/api/placeholder",
                    JSONObject().put("slug", e.slug).put("decision", "skip"),
                    "Leave-out decision")
            }
            row.addView(inc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })
            row.addView(skip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            box.addView(row)
        }
        return box
    }

    // ------------------------------------------------------------ actions

    private fun showAdjustDialog(e: Entry) {
        val input = EditText(this).apply {
            hint = "What should be corrected?"
            setText(e.adjustment)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(input)
        // "Correct Markers" (Luddy, 2026-11-09): a button on the
        // LEFT of the note area that fills the note with exactly that
        // text when the markers on the entry are the problem set to
        // solve; the note stays editable and Send works as before.
        val cpRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cpBtn = actionButton("Correct Markers", primary = false)
        cpBtn.setOnClickListener {
            input.setText("Correct Markers")
            input.setSelection(input.text.length)
        }
        cpRow.addView(cpBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(cpRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        AlertDialog.Builder(this)
            .setTitle(if (e.kind == "content") "Pre-Adjust" else "Adjust")
            .setView(box)
            .setPositiveButton("Send") { _, _ ->
                val note = input.text.toString().trim()
                if (note.isEmpty()) { toast("Write the adjustment note first."); return@setPositiveButton }
                postAction("/approve/api/adjustment",
                    JSONObject().put("slug", e.slug).put("adjustment", note),
                    "Adjustment")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // Defect-kind picker (Luddy, 2026-11-26): a dropdown of the
    // living defect-kind list plus a free-form field — a typed
    // kind wins over the dropdown, so he can pick one, type his
    // own instead, or do both. The note field stays separate.
    private inner class KindPicker(current: String) {
        val spinner = Spinner(this@MainActivity)
        val custom = EditText(this@MainActivity)
        val view: LinearLayout

        init {
            val options = ArrayList<String>()
            options.add("Issue kind (optional)")
            options.addAll(defectKinds)
            spinner.adapter = ArrayAdapter(this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item, options)
            custom.hint = "or type your own"
            custom.inputType = InputType.TYPE_CLASS_TEXT
            val cur = current.trim()
            if (cur.isNotEmpty()) {
                val idx = defectKinds.indexOf(cur)
                if (idx >= 0) spinner.setSelection(idx + 1) else custom.setText(cur)
            }
            view = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), 0)
            }
            view.addView(spinner, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            view.addView(custom, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun value(): String {
            val typed = custom.text.toString().trim()
            if (typed.isNotEmpty()) return typed
            val sel = spinner.selectedItemPosition
            return if (sel > 0) defectKinds.getOrNull(sel - 1) ?: "" else ""
        }
    }

    private fun showMarkerDialog(e: Entry) {
        val posSecs = ((controller?.currentPosition ?: 0L) / 1000).toInt()
        val picker = KindPicker("")
        val input = EditText(this).apply {
            hint = "Describe the issue at this point"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        val container = picker.view
        container.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle("Mark issue at ${fmtDuration(posSecs.toDouble())}")
            .setView(container)
            .setPositiveButton("Save marker") { _, _ ->
                val note = input.text.toString().trim()
                if (note.isEmpty()) { toast("Describe the issue first."); return@setPositiveButton }
                val payload = JSONObject().put("slug", e.slug)
                    .put("position_secs", posSecs)
                    .put("note", note)
                val kind = picker.value()
                if (kind.isNotEmpty()) payload.put("defect_kind", kind)
                postAction("/approve/api/marker", payload, "Marker")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // Marker note edit (Luddy, 2026-11-09): after dropping a
    // marker he may pin down the word he meant and want the note
    // to say it. Only the note text changes — the position never
    // moves. The Worker stamps edited_at on the marker, and the
    // actions watch re-hands that one marker to the parent once
    // with the updated text.
    private fun showMarkerEditDialog(e: Entry, m: JSONObject) {
        val posSecs = m.optDouble("position_secs", 0.0)
        val picker = KindPicker(m.optString("defect_kind"))
        val input = EditText(this).apply {
            hint = "Describe the issue at this point"
            setText(m.optString("note"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            setSelection(text.length)
        }
        val container = picker.view
        container.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle("Edit marker at ${fmtDuration(posSecs)}")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val note = input.text.toString().trim()
                if (note.isEmpty()) { toast("Write the note first."); return@setPositiveButton }
                postAction("/approve/api/marker-edit",
                    JSONObject().put("slug", e.slug)
                        .put("id", m.optString("id"))
                        .put("note", note)
                        .put("defect_kind", picker.value()),
                    "Marker edit")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showApproveConfirm(e: Entry) {
        val isContent = e.kind == "content"
        AlertDialog.Builder(this)
            .setTitle(if (isContent) "Pre-Approve" else "Approve")
            .setMessage(
                if (isContent) "Pre-Approve this content for Saturday production?"
                else "Commence Publish Activity?")
            .setPositiveButton(if (isContent) "Pre-Approve" else "Approve") { _, _ ->
                postAction("/approve/api/approve",
                    JSONObject().put("slug", e.slug),
                    if (isContent) "Pre-approval" else "Approval")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditor(e: Entry) {
        stopPositionTicker()
        val isContent = e.kind == "content"
        val current = if (isContent) e.script else e.description
        detailSlug = e.slug
        root.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        col.addView(textView(
            if (isContent) "Pre-Edit — Script" else "Edit — Description",
            20f, TEXT, bold = true))
        col.addView(textView("“${e.title}” — ${e.category}", 13f, SUB).apply {
            setPadding(0, dp(4), 0, 0)
        })
        val edit = EditText(this).apply {
            setText(current)
            setSelection(current.length)
            setTextColor(TEXT); setHintTextColor(SUB)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.TOP or Gravity.START
            minLines = 12
        }
        col.addView(edit, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        val save = actionButton("Save", primary = true)
        val cancel = actionButton("Cancel", primary = false)
        save.setOnClickListener {
            val value = edit.text.toString()
            if (isContent) {
                if (value.isEmpty()) { toast("The script cannot be empty."); return@setOnClickListener }
                postAction("/approve/api/script",
                    JSONObject().put("slug", e.slug).put("script", value), "Script edit")
            } else {
                postAction("/approve/api/description",
                    JSONObject().put("slug", e.slug).put("description", value), "Description edit")
            }
        }
        cancel.setOnClickListener { showDetail(e.slug) }
        row.addView(save, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        row.addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(row)
        root.addView(col)
    }

    // ------------------------------------------------------------ self-update
    // The Daily Reports Player's two-door pattern (Luddy, 2026-11-05):
    // the ljm3.me door rides behind the saved dashboard sign-in and
    // goes first (the software.aniello.net request has come back with
    // garbled TLS on Luddy's network before); the public software site
    // is the fallback door. Every door's failure is recorded separately
    // so a failure report shows the real cause, never just the last one.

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
                        conn.setRequestProperty("User-Agent", "Approve/" + BuildConfig.VERSION_NAME)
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
                val apk = info.optString("apk", "approve.apk")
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
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Approve update check failure", detail))
                toast("Copied — paste it to JMan.")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun promptUpdate(versionName: String, apk: String, notes: String) {
        AlertDialog.Builder(this)
            .setTitle("Update available")
            .setMessage("Approve Player $versionName is available." +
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
                "$BASE/approve/$apk" to basic,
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
                    conn.setRequestProperty("User-Agent", "Approve/" + BuildConfig.VERSION_NAME)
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            toast("Allow installs from this app to finish the update.")
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        // Auto-restart after the update, as in the player: arm the
        // UpdateRestartReceiver's marker BEFORE installing; the
        // install itself goes through the classic installer screen.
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
}

/**
 * Transparent overlay drawing one gold dot per marker on the
 * detail screen's seek bar (v1.27). Dot centers follow the bar's
 * own track geometry — the span between its left and right
 * padding, which is where the thumb's center travels — so a dot
 * sits where the thumb rests at the marker's position. A touch
 * landing on a dot reports it (the caller seeks with the
 * ten-second pre-roll and plays); any other touch returns false
 * unconsumed, so the bar underneath keeps it and seeking works
 * exactly as before.
 */
private class MarkerTickView(
    context: Context,
    private val bar: SeekBar,
    private val positionsSecs: List<Double>,
    private val durationSecs: Double,
    private val onTick: (Double) -> Unit
) : View(context) {

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(201, 168, 106)
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(11, 15, 22)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
    }

    private fun dotX(posSecs: Double): Float {
        val trackWidth =
            (bar.width - bar.paddingLeft - bar.paddingRight).coerceAtLeast(0)
        return bar.paddingLeft +
            (posSecs / durationSecs).toFloat() * trackWidth.toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bar.width == 0 || durationSecs <= 0) return
        val cy = height / 2f
        val r = 4.5f * resources.displayMetrics.density
        for (pos in positionsSecs) {
            val x = dotX(pos)
            canvas.drawCircle(x, cy, r, dotPaint)
            canvas.drawCircle(x, cy, r, ringPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            durationSecs > 0 && bar.width > 0) {
            val threshold = 22f * resources.displayMetrics.density
            var best: Double? = null
            var bestDist = Float.MAX_VALUE
            for (pos in positionsSecs) {
                val d = kotlin.math.abs(event.x - dotX(pos))
                if (d < bestDist) { bestDist = d; best = pos }
            }
            val hit = best
            if (hit != null && bestDist <= threshold) {
                onTick(hit)
                return true
            }
        }
        return false
    }
}

/**
 * Skip icon (v1.28; redrawn v1.31): the Approve page's own
 * rotate-cw / rotate-ccw glyph geometry, drawn in the same
 * 24-unit space the page's SVGs use — a 9-unit-radius arc
 * covering all but a gap at the top, a short connector into the
 * corner, and a stroked right-angle arrowhead: at the top right
 * curving clockwise for forward, at the top left curving
 * counter-clockwise for back, with a centered bold "15" (the
 * pair skips 15 seconds since v1.31). The v1.28 freehand
 * version — a near-full arc with a large filled triangle at
 * its end — rendered both directions as near-identical
 * up-arrows at the top and appeared reversed to Luddy; the
 * page's geometry reads unmistakably, so the app now draws
 * exactly it. White on the transport row's dark ground.
 */
private class SkipIconView(
    context: Context,
    private val forward: Boolean
) : View(context) {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val arcRect = android.graphics.RectF()
    private val headPath = android.graphics.Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // One unit of the page glyphs' 24-unit viewBox.
        val u = kotlin.math.min(w, h) / 24f
        val cx = w / 2f
        val cy = h / 2f
        strokePaint.strokeWidth = 2f * u
        val r = 9f * u
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        headPath.reset()
        if (forward) {
            // Page rotate-cw: the arc's covered span runs from
            // the top-right diagonal clockwise through the right,
            // bottom, and left to the right side; the connector
            // and head sit at the top right — (23,4) -> (23,10)
            // -> (17,10) in viewBox units, center-relative
            // (11,-8) -> (11,-2) -> (5,-2).
            canvas.drawArc(arcRect, 19.5f, 295.5f, false, strokePaint)
            headPath.moveTo(cx + 6.37f * u, cy - 6.36f * u)
            headPath.lineTo(cx + 11f * u, cy - 2f * u)
            headPath.moveTo(cx + 11f * u, cy - 8f * u)
            headPath.lineTo(cx + 11f * u, cy - 2f * u)
            headPath.lineTo(cx + 5f * u, cy - 2f * u)
        } else {
            // Page rotate-ccw: the covered span runs from the
            // top-left diagonal through the top, right, and
            // bottom to the left side; the connector and head
            // sit at the top left — (3,2) -> (3,8) -> (9,8) in
            // viewBox units, center-relative (-9,-10) -> (-9,-4)
            // -> (-3,-4).
            canvas.drawArc(arcRect, -135f, 295.5f, false, strokePaint)
            headPath.moveTo(cx - 6.36f * u, cy - 6.36f * u)
            headPath.lineTo(cx - 9f * u, cy - 4f * u)
            headPath.moveTo(cx - 9f * u, cy - 10f * u)
            headPath.lineTo(cx - 9f * u, cy - 4f * u)
            headPath.lineTo(cx - 3f * u, cy - 4f * u)
        }
        canvas.drawPath(headPath, strokePaint)
        textPaint.textSize = w * 0.33f
        val fm = textPaint.fontMetrics
        canvas.drawText("15", cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }
}
