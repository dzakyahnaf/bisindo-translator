package com.example.bisindotranslator.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

data class DetBox(
    val label: String,
    val confidence: Float,
    val bbox: RectF,  // x1,y1,x2,y2 pada ukuran frame asli
    val color: Int = Color.parseColor("#2D6AE3")
)

class BboxOverlay @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val pBox = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#2D6AE3")
    }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
        textSize = 32f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val pLabelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#2D6AE3")
        alpha = 200
    }

    private var boxes: List<DetBox> = emptyList()
    private var frameW = 1
    private var frameH = 1

    fun setFrameSize(w: Int, h: Int) {
        frameW = max(1, w)
        frameH = max(1, h)
        invalidate()
    }

    fun setBoxes(list: List<DetBox>) {
        boxes = list
        invalidate()
    }

    fun clear() {
        boxes = emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sx = width / frameW.toFloat()
        val sy = height / frameH.toFloat()

        for (b in boxes) {
            val r = RectF(
                b.bbox.left * sx,
                b.bbox.top * sy,
                b.bbox.right * sx,
                b.bbox.bottom * sy
            )
            pBox.color = b.color
            pLabelBg.color = b.color

            canvas.drawRoundRect(r, 14f, 14f, pBox)

            val label = "${b.label} ${(b.confidence * 100).toInt()}%"
            val pad = 8f
            val tw = pText.measureText(label) + pad * 2
            val th = max(pText.textSize, 32f) + pad * 2
            val bg = RectF(r.left, r.top - th, r.left + tw, r.top)
            canvas.drawRoundRect(bg, 8f, 8f, pLabelBg)
            canvas.drawText(label, bg.left + pad, bg.bottom - pad, pText)
        }
    }
}