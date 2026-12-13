package com.lightdialer.phone

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView

/** Minimal recycling adapter for the contacts / recents list. */
class RowAdapter(private val inflater: LayoutInflater) : BaseAdapter() {

    private class Holder(v: View) {
        val avatar: TextView = v.findViewById(R.id.rowAvatar)
        val title: TextView = v.findViewById(R.id.rowTitle)
        val subtitle: TextView = v.findViewById(R.id.rowSubtitle)
    }

    private var rows: List<Row> = emptyList()

    fun submit(newRows: List<Row>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getCount(): Int = rows.size

    override fun getItem(position: Int): Row = rows[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view: View
        val holder: Holder
        if (convertView == null) {
            view = inflater.inflate(R.layout.item_contact, parent, false)
            holder = Holder(view)
            view.tag = holder
        } else {
            view = convertView
            holder = view.tag as Holder
        }
        val row = rows[position]
        holder.avatar.text = row.initial
        holder.title.text = row.title
        holder.title.setTextColor(
            parent.context.getColor(if (row.missed) R.color.danger else R.color.text_primary)
        )
        holder.subtitle.text = row.subtitle
        return view
    }
}
