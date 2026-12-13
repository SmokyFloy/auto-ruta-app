package com.smokylabs.macro

import android.accessibilityservice.AccessibilityService
import android.graphics.*
import android.view.*
import android.widget.*
import androidx.compose.runtime.mutableStateOf

internal object CoordinatePointer {
    private var manager: WindowManager? = null
    private val windows = mutableListOf<View>()
    val visible = mutableStateOf(false)

    fun connect(service: AccessibilityService) {
        manager = service.getSystemService(WindowManager::class.java)
    }

    fun disconnect() {
        close()
        manager = null
    }

    private fun close() {
        windows.asReversed().forEach { manager?.removeViewImmediate(it) }
        windows.clear()
        visible.value = false
    }

    fun toggle(context: android.content.Context) {
        if (windows.isNotEmpty()) return close()
        val wm = manager
        if (wm == null) {
            Toast.makeText(context, "Activa el servicio de AutoRuta", Toast.LENGTH_SHORT).show()
            return
        }
        val app = context.applicationContext
        val d = app.resources.displayMetrics.density
        val radius = (26*d).toInt()
        fun params(w: Int, h: Int) = WindowManager.LayoutParams(w,h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.LEFT }
        val box = params(radius*2,radius*2)
        val button = params(-2,-2).apply { x=(8*d).toInt(); y=x }
        val exit = Button(app).apply {
            text = "Cerrar mira"
            setOnClickListener { close() }
        }
        val handle = View(app).apply { contentDescription = "Arrastra la mira" }
        val target = object : View(app) {
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 17*d
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            var px = 0f
            var py = 0f
            val origin = IntArray(2)

            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                if (w <= 0 || h <= 0) return
                place(if (oldw > 0) px*w/oldw else w/2f, if (oldh > 0) py*h/oldh else h/2f)
            }

            fun place(x: Float, y: Float) {
                px = x.coerceIn(0f, width-1f)
                py = y.coerceIn(0f, height-1f)
                box.x = (px.toInt()-radius).coerceIn(0,maxOf(0,width-2*radius))
                box.y = (py.toInt()-radius).coerceIn(0,maxOf(0,height-2*radius))
                button.gravity = Gravity.TOP or (if (px < width/2f) Gravity.RIGHT else Gravity.LEFT)
                if (handle in windows) wm.updateViewLayout(handle,box)
                if (exit in windows) wm.updateViewLayout(exit,button)
                invalidate()
            }
            override fun onDraw(c: Canvas) {
                getLocationOnScreen(origin)
                pen.style = Paint.Style.STROKE
                for (outline in listOf(true, false)) {
                    pen.color = if (outline) Color.BLACK else Color.CYAN
                    pen.strokeWidth = if (outline) 4*d else 2*d
                    c.drawCircle(px, py, 13*d, pen)
                    c.drawLine(px-24*d, py, px+24*d, py, pen)
                    c.drawLine(px, py-24*d, px, py+24*d, pen)
                }
                val label = "X ${origin[0]+px.toInt()}    Y ${origin[1]+py.toInt()} px"
                val half = pen.measureText(label)/2+14*d
                val x = px.coerceIn(half, maxOf(half,width-half))
                val y = if (py < 125*d) py+78*d else py-86*d
                pen.style = Paint.Style.FILL
                pen.color = 0xEE102033.toInt()
                c.drawRoundRect(x-half,y-20*d,x+half,y+20*d,12*d,12*d,pen)
                pen.color = Color.WHITE
                c.drawText(label,x,y+6*d,pen)
            }
        }
        var dx = 0f
        var dy = 0f
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = target.px - e.rawX
                    dy = target.py - e.rawY
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP ->
                    if (target.width > 0 && target.height > 0) target.place(e.rawX+dx,e.rawY+dy)
            }
            true
        }
        fun add(v: View, p: WindowManager.LayoutParams) {
            wm.addView(v,p)
            windows.add(v)
        }
        try {
            add(target,params(-1,-1).apply { flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE })
            add(handle,box)
            add(exit,button)
            visible.value = true
        } catch (e: WindowManager.BadTokenException) {
            close()
            Toast.makeText(context, "Reactiva el servicio de AutoRuta", Toast.LENGTH_SHORT).show()
        }
    }
}
