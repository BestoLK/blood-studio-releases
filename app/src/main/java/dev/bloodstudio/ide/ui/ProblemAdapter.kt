package dev.bloodstudio.ide.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import dev.bloodstudio.ide.R
import dev.bloodstudio.ide.compiler.BloodDiagnostic

class ProblemAdapter(context: Context) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private val errorColor = ContextCompat.getColor(context, R.color.error)
    private val warningColor = ContextCompat.getColor(context, R.color.warning)
    private val infoColor = ContextCompat.getColor(context, R.color.secondary)
    private var items: List<BloodDiagnostic> = emptyList()

    fun submit(newItems: List<BloodDiagnostic>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): BloodDiagnostic = items[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView ?: inflater.inflate(R.layout.item_problem, parent, false)
        val d = items[position]
        val icon = view.findViewById<ImageView>(R.id.problemIcon)
        val title = view.findViewById<TextView>(R.id.problemTitle)
        val detail = view.findViewById<TextView>(R.id.problemDetail)
        val (tag, color, iconRes) = when (d.severity) {
            BloodDiagnostic.Severity.ERROR -> Triple("error", errorColor, R.drawable.ic_error)
            BloodDiagnostic.Severity.WARNING -> Triple("warning", warningColor, R.drawable.ic_warning)
            BloodDiagnostic.Severity.INFO -> Triple("note", infoColor, R.drawable.ic_error)
        }
        icon.setImageResource(iconRes)
        icon.setColorFilter(color)
        title.text = d.message.lineSequence().firstOrNull()?.trim().orEmpty()
        detail.text = buildString {
            append(tag)
            if (d.file != null) append(" · ").append(d.file).append(':').append(d.line).append(':').append(d.column)
            else append(" · line ").append(d.line)
        }
        return view
    }
}
