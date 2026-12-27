package com.keepsakelock.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.keepsakelock.app.R
import com.keepsakelock.app.databinding.ItemLogRowBinding
import com.keepsakelock.app.model.UnlockEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogAdapter : RecyclerView.Adapter<LogAdapter.VH>() {

    private var items: List<UnlockEvent> = emptyList()
    private val fmt = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())

    fun submit(list: List<UnlockEvent>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemLogRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ev = items[position]
        val ctx = holder.b.root.context
        holder.b.tvLogTitle.text = "${ev.boxName} · ${ev.action}"
        holder.b.tvLogTime.text = "${fmt.format(Date(ev.timestampMs))} · ${ev.source}"
        holder.b.tvLogStatus.text = ev.status

        val col = when {
            ev.status == "OK" || ev.status.endsWith("_OK") || ev.status == "RETURNED" -> R.color.status_ok
            ev.status == "COOLDOWN" -> R.color.status_warn
            ev.status == "DENIED" || ev.status.contains("ERR") || ev.status == "TIMEOUT" -> R.color.status_danger
            else -> R.color.muted_text
        }
        holder.b.tvLogStatus.setTextColor(ContextCompat.getColor(ctx, col))
    }

    class VH(val b: ItemLogRowBinding) : RecyclerView.ViewHolder(b.root)
}
