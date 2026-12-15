package com.skimgh20.kkamangcamera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/** 제품 모드용 격자선 + 정사각형 가이드 오버레이. 터치는 통과시킨다. */
class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var showGuide: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 255, 255, 255)
        strokeWidth = 1f
        style = Paint.Style.STROKE
    }

    private val squarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 255, 214, 64)
        strokeWidth = 3f * resources.displayMetrics.density
        style = Paint.Style.STROKE
    }

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showGuide) return
        val w = width.toFloat()
        val h = height.toFloat()
        // 3x3 격자선
        for (i in 1..2) {
            val x = w * i / 3f
            val y = h * i / 3f
            canvas.drawLine(x, 0f, x, h, gridPaint)
            canvas.drawLine(0f, y, w, y, gridPaint)
        }
        // 정사각형 가이드 (화면 너비 92% 또는 높이 52% 중 작은 쪽, 세로 46% 지점 중심)
        val side = min(w * 0.92f, h * 0.52f)
        val cx = w / 2f
        val cy = h * 0.46f
        val radius = 8f * resources.displayMetrics.density
        canvas.drawRoundRect(
            cx - side / 2f, cy - side / 2f,
            cx + side / 2f, cy + side / 2f,
            radius, radius, squarePaint
        )
    }
}
