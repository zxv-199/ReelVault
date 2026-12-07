package com.github.avbox.osc.ui.tv

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.leanback.widget.DiffCallback
import androidx.leanback.widget.Presenter
import com.github.avbox.osc.bean.Movie
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class TvCommand(val title: String, val run: () -> Unit)

/**
 * Quality tag for a poster corner. Most VOD lists only leak the definition through the title or
 * the remarks line, so both are scanned and the strongest match wins.
 */
internal fun qualityTag(video: Movie.Video): String? {
    val text = listOfNotNull(video.name, video.note, video.state).joinToString(" ").uppercase()
    return when {
        text.contains("4K") || text.contains("2160") || text.contains("UHD") -> "4K"
        text.contains("蓝光") || text.contains("BLURAY") || text.contains("BD") -> "蓝光"
        text.contains("1080") || text.contains("高清") || text.contains("HD") -> "HD"
        text.contains("原画") -> "原画"
        else -> null
    }
}

/**
 * Grid geometry for a 1920x1080 panel. Six columns are sized to consume the full content width
 * (no dead space on the right) and the poster height is tuned so exactly two rows fill the
 * viewport - a third row never peeks in from the bottom.
 */
internal const val TV_GRID_COLUMNS = 6
private const val CARD_WIDTH_DP = 180
private const val CARD_IMAGE_HEIGHT_DP = 224

internal object TvItemDiff : DiffCallback<Any>() {
    override fun areItemsTheSame(oldItem: Any, newItem: Any): Boolean = when {
        oldItem is Movie.Video && newItem is Movie.Video ->
            oldItem.id == newItem.id && oldItem.sourceKey == newItem.sourceKey
        oldItem is TvCommand && newItem is TvCommand -> oldItem.title == newItem.title
        else -> false
    }
    override fun areContentsTheSame(oldItem: Any, newItem: Any): Boolean = oldItem === newItem
}

internal fun tvFocusBackground(radius: Int, stroke: Int = Color.WHITE) = StateListDrawable().apply {
    fun shape(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(Color.TRANSPARENT)
        setStroke(if (focused) 5 else 0, stroke)
    }
    addState(intArrayOf(android.R.attr.state_focused), shape(true))
    addState(intArrayOf(), shape(false))
}

internal class TvCardPresenter(
    private val scope: CoroutineScope,
    private val dp: (Int) -> Int,
    private val onLongClick: (Movie.Video) -> Unit,
) : Presenter() {
    private class Card(
        val root: LinearLayout,
        val image: ImageView,
        val title: TextView,
        val badge: TextView,
    ) : ViewHolder(root) {
        var job: Job? = null
    }
    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val root = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isFocusableInTouchMode = true
            // 8dp on each side doubles as the gap between cards, so six slots plus the 16dp wall
            // padding add up to exactly 1280 design units - no card ever gets clipped at the edge.
            setPadding(dp(8), dp(3), dp(8), dp(3))
            layoutParams = ViewGroup.LayoutParams(dp(CARD_WIDTH_DP + 16), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val image = ImageView(parent.context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(Color.TRANSPARENT) }
            clipToOutline = true
            isDuplicateParentStateEnabled = true
            foreground = tvFocusBackground(dp(6), 0xFFE50914.toInt())
        }
        val title = TextView(parent.context).apply {
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(18).toFloat())
            gravity = Gravity.CENTER
            maxLines = 1
            minLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(4), dp(7), dp(4), dp(4))
        }
        val badge = TextView(parent.context).apply {
            setTextColor(Color.WHITE)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(12).toFloat())
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(0xFFE50914.toInt())
            }
            visibility = android.view.View.GONE
        }
        val imageBox = android.widget.FrameLayout(parent.context)
        imageBox.addView(image, android.widget.FrameLayout.LayoutParams(-1, -1))
        imageBox.addView(badge, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(6)
            leftMargin = dp(6)
        })
        // Focus is the only cursor on a TV: lift, enlarge and glow so the current card is obvious.
        // Focus is the only cursor on a TV. A thin edge is unreadable from the sofa, so the selected
        // card gets a thick red ring around the whole card, a real lift and a brightened title.
        root.background = android.graphics.drawable.StateListDrawable().apply {
            fun ring(on: Boolean) = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(if (on) dp(3) else 0, 0xFFE50914.toInt())
            }
            addState(intArrayOf(android.R.attr.state_focused), ring(true))
            addState(intArrayOf(), ring(false))
        }
        root.setOnFocusChangeListener { view, focused ->
            view.animate()
                .scaleX(if (focused) 1.03f else 1f)
                .scaleY(if (focused) 1.03f else 1f)
                .setDuration(140)
                .start()
            view.elevation = if (focused) dp(20).toFloat() else 0f
            title.setTextColor(if (focused) Color.WHITE else 0xCCFFFFFF.toInt())
            title.setTypeface(null, if (focused) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        root.addView(imageBox, LinearLayout.LayoutParams(-1, dp(CARD_IMAGE_HEIGHT_DP)))
        root.addView(title, LinearLayout.LayoutParams(-1, -2))
        return Card(root, image, title, badge)
    }
    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
        val card = viewHolder as Card
        card.job?.cancel()
        card.image.setImageDrawable(null)
        card.image.visibility = if (item is Movie.Video) android.view.View.VISIBLE else android.view.View.GONE
        card.title.text = when (item) {
            is Movie.Video -> item.name.orEmpty()
            is TvCommand -> item.title
            else -> ""
        }
        val tag = (item as? Movie.Video)?.let(::qualityTag)
        card.badge.visibility = if (tag == null) android.view.View.GONE else android.view.View.VISIBLE
        card.badge.text = tag.orEmpty()
        if (item is Movie.Video) card.job = scope.launch {
            TvArtworkRepository.poster(item)?.let(card.image::setImageBitmap)
        }
        card.root.setOnLongClickListener {
            if (item is Movie.Video) { onLongClick(item); true } else false
        }
    }
    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val card = viewHolder as Card
        card.job?.cancel()
        card.image.setImageDrawable(null)
        card.root.setOnLongClickListener(null)
    }
}
