package com.rudnam.samfran

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.target
import com.rudnam.samfran.core.designsystem.theme.DarkSamFranColors
import com.rudnam.samfran.core.designsystem.theme.LightSamFranColors
import com.rudnam.samfran.core.model.Tone
import com.rudnam.samfran.core.model.WatchDid
import com.rudnam.samfran.core.model.WatchNote
import com.rudnam.samfran.core.model.WatchWait
import com.rudnam.samfran.core.model.YouTube
import com.rudnam.samfran.core.model.formatPlayTime
import kotlin.math.abs
import com.rudnam.samfran.core.designsystem.R as DesignR

/** What the pop-up says, in the app's language. */
fun WatchNote.text(c: Context): String = when (this) {
    is WatchNote.Waiting -> c.getString(
        when (why) {
            WatchWait.Ad -> R.string.watch_note_ad
            WatchWait.Loading -> R.string.watch_note_loading
            WatchWait.Elsewhere -> R.string.watch_note_elsewhere
        },
        who,
    )
    is WatchNote.Did -> when (did.what) {
        WatchDid.What.Paused -> c.getString(R.string.watch_note_paused, who)
        WatchDid.What.Moved -> c.getString(R.string.watch_note_moved, who, formatPlayTime(did.positionMs))
        WatchDid.What.Skipped -> c.getString(R.string.watch_note_skipped, who)
        WatchDid.What.Started -> c.getString(R.string.watch_note_started, who)
        WatchDid.What.Joined -> c.getString(R.string.watch_note_joined, who)
        WatchDid.What.Left -> c.getString(R.string.watch_note_left, who)
        WatchDid.What.Queued -> c.getString(R.string.watch_queued, who)
        null -> ""
    }
}

/**
 * The small pop-up at the bottom of the screen, over YouTube, while watching
 * together ([com.rudnam.samfran.core.model.WatchNotes] decides what it says and
 * for how long): a line in a pill, or a queued video with its picture and
 * Queue. One at a time, with no sound; a swipe takes it away. It's a window of
 * plain views, which "display over other apps" allows.
 */
class WatchPopup(
    private val context: Context,
    /** Whose colour a pill's dot is, by name; null for no dot. */
    private val toneOf: (String) -> Tone?,
    private val onDismiss: (WatchNote) -> Unit,
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var shown: WatchNote? = null
    private var view: View? = null

    /** Shows [note] in place of what's there; null takes it away. */
    fun show(note: WatchNote?) {
        if (note == shown) return
        shown = note
        remove(animated = note == null)
        if (note == null) return
        val v = content(note)
        val card = note is WatchNote.Did && note.did.what == WatchDid.What.Queued
        val width = if (card) minOf(context.resources.displayMetrics.widthPixels - dp(24), dp(420)) else WindowManager.LayoutParams.WRAP_CONTENT
        val params = WindowManager.LayoutParams(
            width, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(20)
            title = "SamFran"
        }
        // The permission may be taken back at any moment.
        if (runCatching { windows.addView(v, params) }.isFailure) return
        view = v
        v.alpha = 0f
        v.translationY = dp(12).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    fun close() {
        shown = null
        remove(animated = false)
    }

    private fun remove(animated: Boolean) {
        val v = view ?: return
        view = null
        v.animate().cancel()
        if (animated) v.animate().alpha(0f).setDuration(150).withEndAction { detach(v) }.start() else detach(v)
    }

    private fun detach(v: View) {
        runCatching { windows.removeViewImmediate(v) }
    }

    private fun dismiss(note: WatchNote) {
        onDismiss(note)
        show(null)
    }

    /** The pop-up's view, for [note]. */
    internal fun content(note: WatchNote): View {
        val did = (note as? WatchNote.Did)?.did
        val body = if (did?.what == WatchDid.What.Queued) queued(did, note) else pill(note)
        swipeable(body, note)
        // Room around it for its shadow.
        return LinearLayout(context).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(body, LinearLayout.LayoutParams(if (did?.what == WatchDid.What.Queued) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun pill(note: WatchNote): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        toneOf(note.who)?.let { tone ->
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(solid(tone))
                }
            }
            addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
        }
        addView(text(note.text(context), 14f, R.color.widget_text, DesignR.font.jakarta_semibold))
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = ground(24f)
        elevation = dp(6).toFloat()
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private fun queued(did: WatchDid, note: WatchNote): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(10), dp(6), dp(10))
        background = ground(18f)
        elevation = dp(6).toFloat()
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        val picture = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(context.getColor(R.color.paper))
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
            }
        }
        if (did.videoId.isNotEmpty()) {
            SingletonImageLoader.get(context).enqueue(ImageRequest.Builder(context).data(YouTube.thumbnail(did.videoId)).target(picture).build())
        }
        addView(picture, LinearLayout.LayoutParams(dp(72), dp(41)))
        val words = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(note.text(context), 14f, R.color.widget_text, DesignR.font.jakarta_bold))
            addView(text(did.title.ifEmpty { context.getString(R.string.watch_youtube_video) }, 13f, R.color.widget_muted, DesignR.font.jakarta_regular))
        }
        addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        val open = text(context.getString(R.string.watch_queue), 14f, R.color.widget_accent_ink, DesignR.font.jakarta_bold).apply {
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                runCatching { ShiftPrompt.open(context, 61, "watch").send() }
                dismiss(note)
            }
        }
        addView(open)
    }

    private fun text(s: String, sp: Float, color: Int, font: Int) = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(context.getColor(color))
        typeface = context.resources.getFont(font)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun solid(tone: Tone): Int {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val colors = if (night) DarkSamFranColors else LightSamFranColors
        return (if (tone == Tone.B) colors.b else colors.a).solid.toArgb()
    }

    private fun ground(radius: Float) = GradientDrawable().apply {
        setColor(context.getColor(R.color.widget_surface))
        cornerRadius = radius * context.resources.displayMetrics.density
    }

    /** A swipe down or sideways takes it away. */
    @SuppressLint("ClickableViewAccessibility")
    private fun swipeable(v: View, note: WatchNote) {
        val detector = GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true

                override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                    if (abs(velocityX) < abs(velocityY) && velocityY < 0) return false
                    dismiss(note)
                    return true
                }
            },
        )
        v.setOnTouchListener { _, e -> detector.onTouchEvent(e) }
    }

    private fun dp(n: Int): Int = (n * context.resources.displayMetrics.density).toInt()
}
