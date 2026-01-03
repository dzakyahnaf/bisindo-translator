// app/src/main/java/com/example/bisindotranslator/ui/ResultAdapter.kt
package com.example.bisindotranslator.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.bisindotranslator.R

data class ResultItem(val label: String, val confidence: Float)

class ResultAdapter : ListAdapter<ResultItem, ResultAdapter.VH>(DIFF) {
    companion object {
        val DIFF = object : DiffUtil.ItemCallback<ResultItem>() {
            override fun areItemsTheSame(o: ResultItem, n: ResultItem) = o.label == n.label && o.confidence == n.confidence
            override fun areContentsTheSame(o: ResultItem, n: ResultItem) = o == n
        }
    }
    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvLabel: TextView = v.findViewById(R.id.tvLabel)
        val tvConf: TextView = v.findViewById(R.id.tvConf)
    }
    override fun onCreateViewHolder(p: ViewGroup, vt: Int): VH {
        return VH(LayoutInflater.from(p.context).inflate(R.layout.item_result, p, false))
    }
    override fun onBindViewHolder(h: VH, pos: Int) {
        val it = getItem(pos)
        h.tvLabel.text = it.label
        h.tvConf.text = "${(it.confidence * 100).toInt()}%"
    }
}