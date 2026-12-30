package dev.bloodstudio.ide.ui

import android.content.Context
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import dev.bloodstudio.ide.R

class FileAdapter(context: Context) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private val selectedBg = ContextCompat.getDrawable(context, R.drawable.bg_file_selected)
    private val selectedText = ContextCompat.getColor(context, R.color.accent)
    private val normalText = ContextCompat.getColor(context, R.color.on_surface)
    private var items: List<String> = emptyList()
    private var selected: String? = null

    fun submit(newItems: List<String>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun setSelected(name: String?) {
        if (selected != name) {
            selected = name
            notifyDataSetChanged()
        }
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): String = items[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView ?: inflater.inflate(R.layout.item_file, parent, false)
        val name = items[position]
        val isSelected = name == selected
        view.setBackground(if (isSelected) selectedBg else null)
        val label = view.findViewById<TextView>(R.id.fileName)
        label.text = name
        label.setTextColor(if (isSelected) selectedText else normalText)
        label.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
        val icon = view.findViewById<ImageView>(R.id.fileIcon)
        icon.setImageResource(
            when {
                name.endsWith(".blood") -> R.drawable.ic_file
                name.endsWith(".md") || name == "package.blood" || name == "workspace.blood" -> R.drawable.ic_folder
                else -> R.drawable.ic_file
            },
        )
        return view
    }
}
