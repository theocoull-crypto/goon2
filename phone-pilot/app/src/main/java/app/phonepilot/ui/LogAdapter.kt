package app.phonepilot.ui

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.phonepilot.LogLine
import app.phonepilot.databinding.ItemLogBinding
import com.google.android.material.color.MaterialColors
import java.time.format.DateTimeFormatter

class LogAdapter : ListAdapter<LogLine, LogAdapter.Row>(SameLine) {

    class Row(val views: ItemLogBinding) : RecyclerView.ViewHolder(views.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Row(ItemLogBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(row: Row, position: Int) {
        val line = getItem(position)
        row.views.time.text = line.time.format(TIME)
        row.views.text.apply {
            text = line.text
            setTypeface(Typeface.DEFAULT, if (line.kind == LogLine.Kind.USER) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(
                MaterialColors.getColor(
                    this,
                    when (line.kind) {
                        LogLine.Kind.USER, LogLine.Kind.CLAUDE -> com.google.android.material.R.attr.colorOnSurface
                        LogLine.Kind.ACTION -> com.google.android.material.R.attr.colorOnSurfaceVariant
                        LogLine.Kind.PROBLEM -> androidx.appcompat.R.attr.colorError
                    },
                ),
            )
        }
    }

    private object SameLine : DiffUtil.ItemCallback<LogLine>() {
        override fun areItemsTheSame(old: LogLine, new: LogLine) = old === new

        override fun areContentsTheSame(old: LogLine, new: LogLine) = old == new
    }

    companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
