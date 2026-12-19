package dev.grumb13.hinter.adapters

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import dev.grumb13.hinter.R
import dev.grumb13.hinter.lib.Logging.Level

class LogAdapter(
    initialLogs: Map<String, String> = emptyMap(),
    private val onEntryClick: ((LogEntry) -> Unit)? = null
) : RecyclerView.Adapter<LogAdapter.LogViewHolder>() {

    private val items = mutableListOf<LogEntry>()

    init {
        setLogs(initialLogs)
    }

    data class LogEntry(val time: String, val level: Level, val message: String)

    @SuppressLint("NotifyDataSetChanged")
    fun setLogs(logs: Map<String, String>) {
        items.clear()
        // Convert map to list of LogEntry. Keep insertion order of the map.
        logs.forEach { (key, value) ->
            val parts = key.split("|")
            val timePart = parts.getOrNull(0) ?: key
            val levelKey = parts.getOrNull(1)
            val level = Level.fromKey(levelKey) ?: Level.INFO
            items.add(LogEntry(timePart, level, value))
        }
        // The whole list is replaced, so there is no narrower change event to send.
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LogViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.layout_item_log, parent, false)
        return LogViewHolder(v)
    }

    override fun onBindViewHolder(holder: LogViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class LogViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val container: LinearLayout? = itemView.findViewById(R.id.container)
        private val timeTv: TextView = itemView.findViewById(R.id.time)
        private val levelTv: TextView = itemView.findViewById(R.id.level)
        private val contentTv: TextView = itemView.findViewById(R.id.content)

        fun bind(entry: LogEntry) {
            timeTv.text = entry.time
            levelTv.text = itemView.context.getString(R.string.log_level_label, entry.level.name, LEVEL_EMOJI[entry.level].orEmpty())
            contentTv.text = entry.message
            container?.setBackgroundColor(LEVEL_BG_COLOR[entry.level] ?: DEFAULT_BG_COLOR)
            itemView.setOnClickListener { onEntryClick?.invoke(entry) }
        }
    }

    private companion object {
        // Precomputed 20% alpha (0x33) Material-ish ARGB colours.
        val LEVEL_BG_COLOR = mapOf(
            Level.INFO to 0x332196F3,
            Level.ERROR to 0x33F44336,
            Level.DEBUG to 0x334CAF50,
            Level.NOTIFICATION to 0x339C27B0
        )
        const val DEFAULT_BG_COLOR = 0x33CCCCCC

        val LEVEL_EMOJI = mapOf(
            Level.INFO to "\u2139\uFE0F",
            Level.ERROR to "\u26D4\uFE0F",
            Level.DEBUG to "\uD83D\uDD27",
            Level.NOTIFICATION to "\uD83D\uDD14"
        )
    }
}
