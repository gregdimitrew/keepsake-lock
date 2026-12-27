package com.keepsakelock.app.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.keepsakelock.app.R
import com.keepsakelock.app.databinding.ItemBoxCardBinding
import com.keepsakelock.app.model.BoxProfile

class BoxAdapter(
    private val onUnlock: (BoxProfile) -> Unit,
    private val onSync: (BoxProfile) -> Unit,
    private val onResetBat: (BoxProfile) -> Unit,
    private val onEdit: (BoxProfile) -> Unit,
    private val onMarkReturned: (BoxProfile) -> Unit
) : RecyclerView.Adapter<BoxAdapter.VH>() {

    private var items: List<BoxProfile> = emptyList()
    private var warnPct: Int = 75
    private var busyUid: String? = null
    private var busyStatus: String = ""

    fun submit(boxes: List<BoxProfile>, warnThreshold: Int, busyBoxUid: String?, busyText: String) {
        items = boxes
        warnPct = warnThreshold
        busyUid = busyBoxUid
        busyStatus = busyText
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemBoxCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    inner class VH(private val b: ItemBoxCardBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(box: BoxProfile) {
            val ctx = b.root.context
            b.tvBoxName.text = box.name
            b.tvBoxBle.text = "${box.bleName} · ${box.unlockCount} unlocks"

            try {
                b.viewColorStripe.setBackgroundColor(Color.parseColor(box.colorHex))
            } catch (_: Exception) {
                b.viewColorStripe.setBackgroundColor(ContextCompat.getColor(ctx, R.color.brass))
            }

            val pct = box.effectiveBatteryPct()
            val mvText = box.lastBatteryMv?.let { String.format(" · %.2fV", it / 1000.0) } ?: ""
            b.tvBatteryPill.text = if (box.isRealAdc()) "$pct%$mvText" else "Est. $pct%"
            val batColor = when {
                pct <= 35 -> R.color.status_danger
                pct <= warnPct -> R.color.status_warn
                else -> R.color.status_ok
            }
            b.tvBatteryPill.setTextColor(ContextCompat.getColor(ctx, batColor))

            b.tvMeta.text = "Last opened: ${relTime(box.lastUnlockAt)}  •  Synced: ${relTime(box.lastSyncAt)}"

            if (box.remotesOut) {
                b.layoutRemotesOut.visibility = View.VISIBLE
                b.tvRemotesOutText.text = "Opened ${relTime(box.lastUnlockAt)} — remotes out"
            } else {
                b.layoutRemotesOut.visibility = View.GONE
            }

            if (pct <= warnPct) {
                b.tvLowBatteryAlert.visibility = View.VISIBLE
                b.tvLowBatteryAlert.text = "Battery at $pct% — plug in USB-C to recharge soon"
            } else {
                b.tvLowBatteryAlert.visibility = View.GONE
            }

            val isThisBusy = busyUid == box.uid
            val anyBusy = busyUid != null
            b.btnUnlock.isEnabled = !anyBusy
            b.btnSync.isEnabled = !anyBusy
            b.btnResetBat.isEnabled = !anyBusy
            b.btnUnlock.text = if (isThisBusy) busyStatus else ctx.getString(R.string.tap_to_unlock)

            b.btnUnlock.setOnClickListener { onUnlock(box) }
            b.btnSync.setOnClickListener { onSync(box) }
            b.btnResetBat.setOnClickListener { onResetBat(box) }
            b.btnEdit.setOnClickListener { onEdit(box) }
            b.btnMarkReturned.setOnClickListener { onMarkReturned(box) }
        }

        private fun relTime(ts: Long?): String {
            if (ts == null) return "Never"
            val mins = ((System.currentTimeMillis() - ts).coerceAtLeast(0L)) / 60_000L
            return when {
                mins < 1 -> "Just now"
                mins < 60 -> "${mins}m ago"
                mins < 1440 -> "${mins / 60}h ago"
                else -> "${mins / 1440}d ago"
            }
        }
    }
}
