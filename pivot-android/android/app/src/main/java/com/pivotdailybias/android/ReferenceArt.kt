package com.pivotdailybias.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.unit.DpSize
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pixel-positioned Android Canvas port of the supplied Claude/iOS widget reference.
 * Design canvases come from the three screenshot footprints:
 * small 286x286, medium 610x288, large 610x640.
 * Labels are drawn from the cached on-device MarketEngine snapshot.
 * No image screenshots and no invented market data are embedded.
 */
internal object ReferenceArt {
    enum class Mode { SMALL, MEDIUM, LARGE }
    private val BG = Color.rgb(11, 13, 17)
    private val WELL = Color.rgb(29, 33, 42)
    private val FG = Color.rgb(242, 242, 246)
    private val MUTED = Color.rgb(165, 168, 179)
    private val SOFT = Color.rgb(191, 193, 203)
    private val GREEN = Color.rgb(57, 211, 123)
    private val RED = Color.rgb(250, 110, 132)
    private val GOLD = Color.rgb(217, 179, 57)
    private val PALE = Color.rgb(220, 222, 228)
    private val SHADE = Color.rgb(38, 40, 48)

    fun mode(size: DpSize): Mode {
        val width = size.width.value
        val height = size.height.value
        return if (width < 220f) Mode.SMALL
            else if (height < width * 0.72f) Mode.MEDIUM
            else Mode.LARGE
    }
    private fun num(s: JSONObject?, key: String): Double = s?.optDouble(key, Double.NaN) ?: Double.NaN
    private fun obj(s: JSONObject?, key: String): JSONObject? = s?.optJSONObject(key)
    private fun int(s: JSONObject?, key: String): Int = s?.optInt(key, 0) ?: 0
    private fun fmt(n: Double, places: Int): String =
        if (n.isFinite()) String.format(Locale.US, "%,." + places + "f", n) else "—"
    private fun delta(n: Double, places: Int): String =
        if (n.isFinite()) String.format(Locale.US, "%+,." + places + "f", n) else "—"
    private fun colour(direction: Int): Int =
        if (direction > 0) GREEN else if (direction < 0) RED else SOFT
    private fun trend(direction: Int): String =
        if (direction > 0) "▲" else if (direction < 0) "▼" else "—"
    private fun verdictColor(verdict: String): Int =
        when (verdict) {"Buys" -> GREEN; "Sells" -> RED; else -> GOLD}
    private fun decimals(s: JSONObject?): Int = if (s?.optString("symbol") == "GC=F") 2 else 0
    private fun staleMinutes(s: JSONObject?): Long {
        val at = s?.optLong("marketTime", 0L) ?: 0L
        return if (at > 0L) ((System.currentTimeMillis() - at) / 60000L).coerceAtLeast(0) else 0
    }

    fun render(root: JSONObject, s: JSONObject?, size: DpSize): Bitmap {
        val mode = mode(size)
        val designW = if (mode == Mode.SMALL) 286f else 610f
        val designH = when (mode) { Mode.SMALL -> 286f; Mode.MEDIUM -> 288f; Mode.LARGE -> 640f }
        val ratio = (size.height.value / size.width.value.coerceAtLeast(1f)).coerceIn(0.3f, 2.6f)
        // Keep the RemoteViews bitmap below the Android binder budget.
        var pixelW = (size.width.value * 1.15f).toInt().coerceIn(170, 435)
        var pixelH = (pixelW * ratio).toInt().coerceAtLeast(100)
        if (pixelH > 470) {
            pixelW = (pixelW.toFloat() * 470 / pixelH).toInt().coerceAtLeast(150)
            pixelH = 470
        }
        val bitmap = Bitmap.createBitmap(pixelW, pixelH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(pixelW / designW, pixelH / designH)
        val d = Draw(canvas)
        d.background(designW, designH, mode)
        when (mode) {
            Mode.SMALL -> drawSmall(d, root, s)
            Mode.MEDIUM -> medium(d, root, s)
            Mode.LARGE -> drawLarge(d, root, s)
        }
        return bitmap
    }

    private class Draw(private val c: Canvas) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fun background(w: Float, h: Float, mode: Mode) {
            p.shader = LinearGradient(0f, 0f, w, h,
                intArrayOf(Color.rgb(22, 24, 29), BG, Color.rgb(11, 13, 17)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            p.style = Paint.Style.FILL
            c.drawRoundRect(RectF(1.5f, 1.5f, w - 1.5f, h - 1.5f), if (mode == Mode.SMALL) 42f else 43f, if (mode == Mode.SMALL) 42f else 43f, p)
            p.shader = null
            p.color = Color.rgb(54, 55, 62)
            p.strokeWidth = 1.2f
            p.style = Paint.Style.STROKE
            c.drawRoundRect(RectF(1f, 1f, w - 1f, h - 1f), 42f, 42f, p)
            p.style = Paint.Style.FILL
        }
        fun rect(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) {
            p.shader = null; p.pathEffect = null
            p.style = Paint.Style.FILL; p.color = color
            c.drawRoundRect(RectF(x, y, x + w, y + h), radius, radius, p)
        }
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float = 1.5f, dashed: Boolean = false) {
            p.shader = null; p.color = color; p.style = Paint.Style.STROKE
            p.strokeWidth = width
            p.pathEffect = if (dashed) DashPathEffect(floatArrayOf(5f, 6f), 0f) else null
            c.drawLine(x1, y1, x2, y2, p)
            p.pathEffect = null; p.style = Paint.Style.FILL
        }
        fun dot(x: Float, y: Float, radius: Float, color: Int) {
            p.shader = null; p.color = color; p.style = Paint.Style.FILL
            c.drawCircle(x, y, radius, p)
        }
        fun txt(value: String, x: Float, baseline: Float, size: Float, color: Int = FG,
                bold: Boolean = false, maxWidth: Float = Float.POSITIVE_INFINITY,
                right: Boolean = false) {
            p.shader = null; p.pathEffect = null
            p.style = Paint.Style.FILL; p.color = color
            p.textSize = size
            p.typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            p.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
            val measured = p.measureText(value)
            if (measured > maxWidth && maxWidth > 0f) {
                p.textSize = (size * maxWidth / measured).coerceAtLeast(size * 0.68f)
            }
            c.drawText(value, x, baseline, p)
        }
    }

    private fun header(d: Draw, root: JSONObject, small: Boolean, mode: Mode) {
        val (inst, pair) = State.selection(root)
        if (small) {
            d.rect(35f, 37f, 191f, 55f, 27f, WELL)
            d.txt(inst.name.substringBefore(" ("), 56f, 73f, 25f)
            d.txt("⌄", 196f, 70f, 28f, SOFT)
            return
        }
        d.rect(34f, 35f, 101f, 53f, 27f, WELL)
        d.rect(147f, 35f, 141f, 53f, 27f, WELL)
        d.txt(inst.short, 57f, 69f, 23f)
        d.txt(pair.ltf + "/" + pair.htf, 177f, 69f, 23f)
        d.txt(if (root.optBoolean("ha", false)) "◉" else "◯", 361f, 70f, 29f, if (root.optBoolean("ha", false)) GOLD else MUTED)
        d.txt("HA", 399f, 70f, 22f, FG, true)
        if (mode == Mode.LARGE) d.txt("✦", 468f, 72f, 30f, GOLD)
        d.txt("⟳", 541f, 72f, 37f, PALE)
    }

    private fun candle(d: Draw, x: Float, y: Float, w: Float, h: Float, s: JSONObject?) {
        val prior = obj(s, "prior")
        val o = num(prior, "o")
        val cl = num(prior, "c")
        val hi = num(prior, "h")
        val lo = num(prior, "l")
        val price = num(s, "price")
        val isUp = !o.isFinite() || !cl.isFinite() || cl >= o
        val bodyColour = if (isUp) GREEN else RED
        val midX = x + w * 0.5f
        val top = y + 6f
        val bottom = y + h - 7f
        d.line(x, y + 8f, x + w, y + 8f, Color.rgb(73, 76, 83), 1.5f, true)
        d.line(x, y + h - 8f, x + w, y + h - 8f, Color.rgb(73, 76, 83), 1.5f, true)
        d.line(midX, top + 8f, midX, bottom - 6f, SOFT, 3f)
        val a = if (hi.isFinite() && lo.isFinite() && hi > lo) {
            (1.0 - (max(o, cl) - lo) / (hi - lo)).toFloat().coerceIn(0.12f, 0.70f)
        } else 0.30f
        val b = if (hi.isFinite() && lo.isFinite() && hi > lo) {
            (1.0 - (min(o, cl) - lo) / (hi - lo)).toFloat().coerceIn(0.28f, 0.90f)
        } else 0.79f
        val y1 = y + h * min(a, b)
        val y2 = y + h * max(a, b)
        d.rect(midX - 12f, y1, 24f, max(13f, y2-y1), 3f, bodyColour)
        val level = if (price.isFinite() && hi.isFinite() && lo.isFinite() && hi > lo) {
            (1f - ((price - lo)/(hi-lo)).toFloat()).coerceIn(0.18f,0.81f)
        } else 0.49f
        val railY = y + level * h
        d.line(x + 1f, railY, x + w - 6f, railY, GOLD, 6f)
        d.dot(x + w - 7f, railY, 5f, GOLD)
    }

    private fun signal(d: Draw, s: JSONObject?, mode: Mode) {
        val ff = obj(s, "firstFvg")
        val ci = obj(s, "cisd")
        val liquidity = s?.optJSONArray("liquidity")
        var pdh = 0
        if (liquidity != null) {
            for (i in 0 until liquidity.length()) {
                val z = liquidity.optJSONObject(i)
                if (z?.optString("name") == "PDH") {
                    pdh = int(z, "side") * if (z.optString("state") == "swept") -1 else 1
                    break
                }
            }
        }
        val y = if (mode == Mode.MEDIUM) 179f else 202f
        val first = if (mode == Mode.MEDIUM) 109f else 139f
        val textSize = if (mode == Mode.MEDIUM) 20f else 21f
        val label2x = first + 108f
        val label3x = first + 243f
        d.txt("Trend", first, y, textSize, MUTED)
        d.txt(trend(int(s,"trend")), first+63f, y, textSize, colour(int(s,"trend")), true)
        d.txt(if (ff?.optBoolean("inverted") == true) "1st iFVG" else "1st FVG", label2x, y, textSize, MUTED)
        d.txt(trend(int(ff,"effectiveDir")), label2x+100f, y, textSize, colour(int(ff,"effectiveDir")), true)
        d.txt("CISD", label3x, y, textSize, MUTED)
        d.txt(trend(int(ci,"dir")), label3x+62f, y, textSize, colour(int(ci,"dir")), true)
        if (mode == Mode.MEDIUM) {
            d.txt("PDH", 456f, y, 20f, MUTED)
            d.txt(trend(pdh), 505f, y, 20f, colour(pdh), true)
        }
    }

    private fun sessions(d: Draw, s: JSONObject?, y: Float, mode: Mode) {
        val array = obj(s, "vwap")?.optJSONArray("sessions")
        val price = num(s,"price")
        val x = if(mode == Mode.MEDIUM) floatArrayOf(109f, 255f, 399f) else floatArrayOf(34f, 218f, 399f)
        val size = if(mode == Mode.MEDIUM) 19f else 20f
        val dp = if(decimals(s)==2) 1 else 0
        val labels = arrayOf("Asia", "LDN", "NY")
        for(i in 0..2) {
            val entry=array?.optJSONObject(i)
            val level=num(entry,"value")
            val gap=price-level
            d.txt(labels[i],x[i],y,size,MUTED)
            val nX=x[i]+if(i==0) 55f else if(i==1) 49f else 38f
            d.txt(delta(gap,dp),nX,y,size,if(gap >= 0) GREEN else RED,true,75f)
            d.txt(trend(int(entry,"slope")),nX+83f,y,size,colour(int(entry,"slope")))
        }
    }

    private fun medium(d: Draw, root:JSONObject,s:JSONObject?) {
        header(d,root,false,Mode.MEDIUM)
        candle(d,34f,72f,68f,119f,s)
        val verdict=s?.optString("verdict","Waiting")?:"Waiting"
        d.txt(verdict,108f,139f,45f,verdictColor(verdict),true,320f)
        d.txt(fmt(num(s,"price"),decimals(s)),575f,118f,27f,GOLD,true,154f,true)
        val day=num(obj(s,"vwap"),"day")
        val gap=num(s,"price")-day
        d.txt("VWAP",438f,148f,18f,MUTED)
        d.txt(delta(gap,if(decimals(s)==2)1 else 0),510f,148f,18f,if(gap>=0)GREEN else RED,true,65f)
        d.txt("—",590f,148f,18f,MUTED)
        signal(d,s,Mode.MEDIUM)
        sessions(d,s,216f,Mode.MEDIUM)
        miniPivots(d,s)
        error(d,root,s,Mode.MEDIUM)
    }

    private fun miniPivots(d:Draw,s:JSONObject?) {
        val arr=s?.optJSONArray("levels")
        val objs=(0 until (arr?.length()?:0)).mapNotNull{arr?.optJSONObject(it)}
        val nearest=objs.sortedBy{abs(num(it,"distance"))}.take(3)
        val x=floatArrayOf(140f, 295f, 455f)
        val gp=if(decimals(s)==2)1 else 0
        for(i in nearest.indices){
            val v=nearest[i];val dist=num(v,"distance")
            d.txt(v.optString("name"),x[i],251f,21f,MUTED)
            d.txt(delta(dist,gp),x[i]+38f,251f,20f,if(dist>=0)GREEN else RED,true,85f)
            val tags=v.optJSONArray("tags")
            if((tags?.length()?:0)>0)d.dot(x[i]+120f,243f,5f,if(i==1)GOLD else MUTED)
        }
    }

    private fun drawSmall(d:Draw,root:JSONObject,s:JSONObject?) {
        header(d,root,true,Mode.SMALL)
        val verdict=s?.optString("verdict","Waiting")?:"Waiting"
        d.txt(verdict,35f,155f,43f,verdictColor(verdict),true,230f)
        candle(d,35f,188f,56f,67f,s)
        d.txt(fmt(num(s,"price"),decimals(s)),96f,219f,23f,GOLD,true,164f)
        val arr=s?.optJSONArray("levels")
        val all=(0 until (arr?.length()?:0)).mapNotNull{arr?.optJSONObject(it)}
        val nearest=all.minByOrNull{abs(num(it,"distance"))}
        val descriptor=(s?.optString("htf")?:"1H")+" "+
            (nearest?.optString("name")?:"P")+" "+
            delta(num(nearest,"distance"),if(decimals(s)==2)1 else 0)
        d.txt(descriptor,96f,250f,19f,MUTED,false,168f)
        error(d,root,s,Mode.SMALL)
    }

    private fun vwapGrid(d:Draw,s:JSONObject?) {
        val price=num(s,"price")
        val v=obj(s,"vwap")
        val array=v?.optJSONArray("sessions")
        val cols=floatArrayOf(35f,169f,305f,441f)
        val names=arrayOf("VWAP","Asia","LDN","NY")
        val dp=if(decimals(s)==2)1 else 0
        for(i in 0..3) {
            val entry=if(i==0)null else array?.optJSONObject(i-1)
            val level=if(i==0)num(v,"day")else num(entry,"value")
            val dir=if(i==0)int(v,"daySlope")else int(entry,"slope")
            val gap=price-level
            d.txt(names[i],cols[i],254f,19f,MUTED)
            d.txt(delta(gap,dp),cols[i],281f,22f,if(gap>=0)GREEN else RED,true,88f)
            d.txt(trend(dir),cols[i]+99f,281f,19f,colour(dir))
        }
    }

    private fun plan(d:Draw,s:JSONObject?) {
        val p=obj(s,"plan")
        val dir=int(p,"direction")
        val ht=s?.optString("htf")?:"1H"
        d.txt("ATR plan",35f,322f,21f,FG,true)
        d.txt("·  "+ht+" "+(if(dir>0)"long"else if(dir<0)"short"else"neutral")+
            "  ·  flip "+fmt(num(p,"flip"),decimals(s)),125f,322f,19f,MUTED,false,367f)
        val names=arrayOf("SL","TP1","TP2","TP3")
        val x=floatArrayOf(35f,169f,305f,441f)
        for(i in 0..3) {
            d.txt(names[i],x[i],351f,19f,MUTED)
            val key=names[i].lowercase(Locale.US)
            val color=if(i==0){if(dir>0)RED else GREEN}else{if(dir>0)GREEN else RED}
            d.txt(fmt(num(p,key),decimals(s)),x[i],379f,22f,color,true,131f)
        }
    }

    private fun liquidity(d:Draw,s:JSONObject?) {
        val arr=s?.optJSONArray("liquidity")
        if(arr==null||arr.length()==0)return
        val x=arr.optJSONObject(0)?:return
        val state=x.optString("state")
        val value=x.optString("name")+" "+fmt(num(x,"level"),decimals(s))+
            (if(state=="resting")"" else " "+state)
        d.txt(value,35f,415f,19f,MUTED,false,440f)
        val whenTime=x.optLong("at",0L)
        if(whenTime>0L) {
            val time=Instant.ofEpochMilli(whenTime).atZone(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("HH:mm"))
            d.txt(time,480f,415f,19f,MUTED)
        }
        val side=int(x,"side")*(if(state=="swept")-1 else 1)
        d.txt(trend(side),554f,415f,20f,colour(side))
    }

    private fun ladder(d:Draw,s:JSONObject?) {
        val arr=s?.optJSONArray("levels")
        val all=(0 until (arr?.length()?:0)).mapNotNull{arr?.optJSONObject(it)}
        val order=listOf("R3","R2","R1","P","S1","S2","S3")
        val nearest=all.sortedBy{abs(num(it,"distance"))}.take(3).sortedBy{order.indexOf(it.optString("name"))}
        val ys=floatArrayOf(476f,542f,608f)
        val dp=decimals(s)
        val gp=if(dp==2)1 else 0
        for(i in nearest.indices) {
            val item=nearest[i]
            val y=ys[i]
            val name=if(item.optString("name")=="P")"Pivot"else item.optString("name")
            d.txt(name,35f,y,25f,FG,true)
            d.txt(fmt(num(item,"value"),dp),159f,y,23f,MUTED,false,130f)
            val tags=item.optJSONArray("tags")
            val tagStrings=(0 until min(3,tags?.length()?:0)).mapNotNull{tags?.optJSONObject(it)?.optString("name")}
            val tagDir=(0 until (tags?.length()?:0)).mapNotNull{tags?.optJSONObject(it)}.firstOrNull()?.optInt("dir",0)?:0
            d.txt(tagStrings.joinToString(" "),291f,y,21f,if(tagDir<0)RED else if(tagDir>0)GREEN else GOLD,true,210f)
            val distance=num(item,"distance")
            d.txt(delta(distance,gp),575f,y,23f,if(distance>=0)GREEN else RED,true,84f,true)
        }
    }

    private fun drawLarge(d:Draw,root:JSONObject,s:JSONObject?) {
        header(d,root,false,Mode.LARGE)
        candle(d,35f,113f,75f,101f,s)
        val verdict=s?.optString("verdict","Waiting")?:"Waiting"
        d.txt(verdict,138f,166f,45f,verdictColor(verdict),true,285f)
        d.txt("Entry",575f,125f,18f,MUTED,false,105f,true)
        d.txt(fmt(num(s,"price"),decimals(s)),575f,165f,30f,GOLD,true,165f,true)
        val age=staleMinutes(s)
        if(age>30L)d.txt("● "+age+" min old",575f,190f,15f,GOLD,false,165f,true)
        signal(d,s,Mode.LARGE)
        vwapGrid(d,s)
        plan(d,s)
        liquidity(d,s)
        ladder(d,s)
        error(d,root,s,Mode.LARGE)
    }

    private fun error(d:Draw,root:JSONObject,s:JSONObject?,mode:Mode) {
        val (inst,pair)=State.selection(root)
        val issue=root.optJSONObject("errors")?.optString(MarketEngine.key(inst,pair),"")?:""
        if(issue.isBlank())return
        val y=when(mode){Mode.SMALL->277f;Mode.MEDIUM->277f;Mode.LARGE->628f}
        d.txt("⚠ Yahoo: "+issue.take(54),if(mode==Mode.SMALL)35f else 34f,y,
            if(mode==Mode.SMALL)10f else 12f,GOLD,false,if(mode==Mode.SMALL)220f else 540f)
    }
}
