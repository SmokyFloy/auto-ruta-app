package com.smokylabs.macro

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

@RequiresApi(30)
internal class PencilRunner(
    private val service: AccessibilityService,
    private val live: () -> Boolean,
    private val tap: suspend (Int,Int) -> Boolean
) {
    private val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var lastShot = 0L
    private suspend fun screen(): Bitmap? {
        delay((430L - (android.os.SystemClock.elapsedRealtime()-lastShot)).coerceAtLeast(0))
        if (!live()) return null
        lastShot = android.os.SystemClock.elapsedRealtime()
        return suspendCancellableCoroutine { c ->
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor,
                object: AccessibilityService.TakeScreenshotCallback {
                    override fun onFailure(errorCode: Int) { if (c.isActive) c.resume(null) }
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val bitmap = result.hardwareBuffer.use { buffer ->
                            if (buffer.width != 1080 || buffer.height != 2340) null
                            else Bitmap.wrapHardwareBuffer(buffer,result.colorSpace)?.copy(Bitmap.Config.ARGB_8888,false)
                        }
                        if (c.isActive) c.resume(bitmap) else bitmap?.recycle()
                    }
                })
        }
    }

    private suspend fun text(b: Bitmap,x:Int,y:Int,w:Int,h:Int): String {
        val crop = Bitmap.createBitmap(b,x,y,w,h)
        return suspendCancellableCoroutine { c ->
            reader.process(InputImage.fromBitmap(crop,0)).addOnCompleteListener { task ->
                crop.recycle()
                if (c.isActive) c.resume(if (task.isSuccessful) task.result.text.trim() else "")
            }
        }
    }

    private fun orange(b:Bitmap,y:Int):Boolean = listOf(115,962).all { x ->
        val p = b.getPixel(x,y)
        Color.red(p)>155 && Color.green(p) in 52..155 && Color.blue(p)<105
    }

    // Each row is recognised in the same pass. Keep coordinates separate to avoid price swaps.
    private suspend fun rows(b:Bitmap, boxes:List<Rect>):List<String> {
        val sheet = Bitmap.createBitmap(680,boxes.size*144,Bitmap.Config.ARGB_8888)
        val canvas=android.graphics.Canvas(sheet)
        canvas.drawColor(Color.BLACK)
        val paint=android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        boxes.forEachIndexed { index,box ->
            val w=minOf(680,box.width())
            val h=w*box.height()/box.width()
            val x=(680-w)/2
            val y=index*144+(144-h)/2
            canvas.drawBitmap(b,box,Rect(x,y,x+w,y+h),paint)
        }
        return suspendCancellableCoroutine { c ->
            reader.process(InputImage.fromBitmap(sheet,0)).addOnCompleteListener { task ->
                sheet.recycle()
                val lines=if(task.isSuccessful) task.result.textBlocks.flatMap { it.lines } else emptyList()
                val fields=boxes.indices.map { row ->
                    lines.filter { it.boundingBox?.centerY()?.div(144)==row }
                        .sortedBy { it.boundingBox?.left }.joinToString(" ") { it.text }
                }
                if(c.isActive) c.resume(fields)
            }
        }
    }

    private suspend fun sameCard(b:Bitmap, prices:List<Double>):Boolean {
        if (!PencilRules.pencil { x,y -> Color.green(b.getPixel(x,y))>190 } || !orange(b,1870)) return false
        val labels = rows(b,listOf(Rect(105,1800,975,1938)) + listOf(74,334,593).map { Rect(it,1983,it+235,2095) })
        if (labels[0].contains("Aceptar",true) && labels.indices.all { i ->
                PencilRules.value(labels[i].substringAfterLast("$")) == prices[i]
            }) return live()
        val base = text(b,105,1800,870,138).substringAfterLast("$")
        if (PencilRules.value(base) != prices.first()) return false
        for ((i,x) in listOf(74,334,593).withIndex()) {
            if (PencilRules.value(text(b,x,1983,235,112)) != prices[i+1]) return false
        }
        return live()
    }

    private fun field(y:Int):AccessibilityNodeInfo? {
        val q = java.util.ArrayDeque<AccessibilityNodeInfo>()
        q.add(service.rootInActiveWindow ?: return null)
        repeat(250) {
            val node = q.poll() ?: return null
            if (node.isVisibleToUser && node.isEditable && node.isEnabled && !node.isPassword &&
                Rect().also { node.getBoundsInScreen(it) }.contains(540,y)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(q::add)
        }
        return null
    }

    // The empty editor can have a disabled (grey) confirmation button.
    // This path is only for typing. Submission always requires the enabled dialog.
    private suspend fun inputReady(frame:Bitmap):Boolean {
        val header = text(frame,12,435,1056,490).lowercase().filter(Char::isLetter)
        if ("tupropuesta" !in header || !live()) return false
        return field(924) != null || keyboard(frame) || digitsVisible(frame)
    }

    private suspend fun dialog(b:Bitmap):Int? {
        val y = when {
            orange(b,1169) -> 1169
            orange(b,2042) -> 2042
            else -> return null
        }
        val fields = rows(b,listOf(Rect(22,y-620,552,y-497),Rect(130,y-65,950,y+65)))
        if (fields[0].lowercase().filter(Char::isLetter).contains("tupropuesta") &&
            fields[1].lowercase().filter(Char::isLetter) == "confirmarpropuesta" && live()) return y
        val button = text(b,130,y-65,820,130).lowercase().filter(Char::isLetter)
        if (button != "confirmarpropuesta") return null
        val title = text(b,22,y-620,530,123).lowercase().filter(Char::isLetter)
        return y.takeIf { title.contains("tupropuesta") && live() }
    }

    private suspend fun digitsVisible(b:Bitmap):Boolean {
        val digits = "1234567890"
        val detected = rows(b,digits.map { val (x,y)=PencilRules.key(it); Rect(x-47,y-52,x+47,y+52) })
        return detected.map { it.filter(Char::isDigit) } == digits.map { it.toString() }
    }

    private fun keyboard(b:Bitmap):Boolean {
        for (key in '0'..'9') {
            val (x,y) = PencilRules.key(key)
            if (Color.green(b.getPixel(x-78,y)) !in 40..85 ||
                Color.green(b.getPixel(x-126,y)) > 29) return false
        }
        return true
    }

    private suspend fun hit(x:Int,y:Int):Boolean = live() && tap(x,y)

    private suspend fun verifyResponse(direct:Boolean): Boolean {
        repeat(2) {
            delay(480L)
            val b = screen() ?: return false
            val scaled=Bitmap.createScaledBitmap(b,648,1404,true)
            b.recycle()
            val observed = try { text(scaled,0,75,648,1260) } finally { scaled.recycle() }
            if (OfferResponse.confirmed(observed,direct)) return true
        }
        return false
    }

    suspend fun fixed(s:MacroSequence, step:MacroStep, beforeTap:()->Unit):String? {
        try {
            val b = screen() ?: return "screen_unavailable"
            val direct = s.action == "SR_ACEPTAR"
            val expected = s.offerPrice ?: return "price_missing"
            val valid = try {
                if (direct) {
                    val label = text(b,100,1950,880,135).trim()
                    val body = text(b,30,420,1020,1510)
                    val amounts = Regex("[$]\\s*([0-9,]+[.][0-9]{2})").findAll(body)
                        .map { PencilRules.value(it.groupValues[1]) }
                    orange(b,2019) && label.equals("Aceptar",true) && expected in amounts &&
                        !body.contains("Pon Tu Precio",true)
                } else {
                    val index = s.targetIndex ?: return "missing_price_index"
                    if (index !in 0..3 || s.action != "PON_TU_PRECIO_P"+(index+1)) return "wrong_price_index"
                    val base = text(b,105,1800,870,138)
                    val value = if (index == 0) base.substringAfterLast("$") else
                        text(b,listOf(74,334,593)[index-1],1983,235,112)
                    orange(b,1870) && base.contains("Aceptar",true) && PencilRules.value(value) == expected
                }
            } finally { b.recycle() }
            if (!valid || !live()) return "button_or_amount_mismatch"
            beforeTap()
            if (!hit(step.x.toInt(),step.y.toInt())) return "gesture_cancelled"
            return if (verifyResponse(direct || s.targetIndex == 0)) null else "didi_unconfirmed"
        } finally { reader.close() }
    }

    suspend fun run(prices:List<Double>,amount:Int,transition:()->Unit,lock:()->Unit):String? {
        try {
            val card = screen() ?: return "captura no disponible"
            val verified = try { sameCard(card,prices) } finally { card.recycle() }
            if (!verified) return "revisa precios y lápiz"
            val pencil = FixedDidiOfferTargets.customOfferPencil
            if (!hit(pencil.x.toInt(),pencil.y.toInt())) return "lápiz no disponible"
            transition()
            delay(340)
            suspend fun awaitPanel(open:Boolean): Bitmap? {
                repeat(3) {
                    val frame = screen() ?: return@repeat
                    val y = if (inputReady(frame)) 1169 else dialog(frame)
                    if (y == 1169 || (!open && y == 2042)) return frame
                    frame.recycle()
                }
                return null
            }
            var panel = awaitPanel(false) ?: return "revisa la propuesta"
            if (orange(panel,2042) && !inputReady(panel)) {
                panel.recycle()
                if (!hit(697,1796)) return "campo no disponible"
                delay(340)
                panel = awaitPanel(true) ?: return "sin teclado"
            }
            lock()
            if (!live()) return "panel cambiado"
            val edit = field(924)
            val written = edit?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,amount.toString())
            }) == true
            if (written) delay(180)
            if (!written || PencilRules.value(field(924)?.text?.toString().orEmpty()) != amount.toDouble()) {
                if (!keyboard(panel) && !digitsVisible(panel)) return "teclado no reconocido"
                if (!hit(695,924)) return "sin cursor"
                repeat(7) { if (!hit(934,1562)) return "error al borrar" }
                for (digit in amount.toString()) {
                    val (x,ky) = PencilRules.key(digit)
                    if (!hit(x,ky)) return "error al escribir"
                }
            }
            panel.recycle()
            delay(210)
            val check = screen() ?: return "sin verificación"
            val finalY = dialog(check) ?: return "cambió la pantalla"
            val cy = if (finalY == 1169) 924 else 1796
            val shown = PencilRules.value(text(check,326,cy-61,428,122))
            check.recycle()
            val node = field(cy)
            if (shown != amount.toDouble() || (node != null &&
                PencilRules.value(node.text?.toString().orEmpty()) != shown)) return "importe sin verificar"
            if (!hit(540,finalY)) return "confirmación no ejecutada"
            return if (verifyResponse(false)) null else "sin confirmación de DiDi"
        } finally { reader.close() }
    }
}
