package com.sleepdiary.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

enum class DiaryTab(val label: String) { Today("今天"), Records("记录"), Settings("设置") }

@Composable
fun DiaryNavigation(current: DiaryTab, onSelect: (DiaryTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .5f))
    NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
        DiaryTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = tab == current, onClick = { onSelect(tab) },
                icon = { TabIcon(tab) }, label = { Text(tab.label) },
                colors = NavigationBarItemDefaults.colors(
                    indicatorColor = colors.primaryContainer,
                    selectedIconColor = colors.primary, selectedTextColor = colors.primary,
                ),
            )
        }
    }
}

@Composable
private fun TabIcon(tab: DiaryTab) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24f
        val pen = Stroke(1.8f*u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x: Float, y: Float, a: Float, b: Float) =
            drawLine(ink, Offset(x*u,y*u), Offset(a*u,b*u), pen.width, StrokeCap.Round)
        when (tab) {
            DiaryTab.Today -> drawPath(Path().apply {
                moveTo(3*u,10*u); lineTo(12*u,2.7f*u); lineTo(21*u,10*u)
                lineTo(21*u,20*u); lineTo(15*u,20*u); lineTo(15*u,14*u)
                lineTo(9*u,14*u); lineTo(9*u,20*u); lineTo(3*u,20*u); close()
            }, ink, style = pen)
            DiaryTab.Records -> {
                drawRoundRect(ink, Offset(3*u,5*u), Size(18*u,16*u), CornerRadius(3*u), style = pen)
                line(3f,10f,21f,10f); line(8f,3f,8f,7f); line(16f,3f,16f,7f)
                line(8f,15f,10f,15f); line(14f,15f,16f,15f)
            }
            DiaryTab.Settings -> listOf(5f,12f,19f).forEachIndexed { index, y ->
                val x = if (index == 1) 15f else 9f
                line(3f,y,x-2.6f,y); line(x+2.6f,y,21f,y)
                drawCircle(ink, 2.6f*u, Offset(x*u,y*u), style = pen)
            }
        }
    }
}

private fun DrawScope.moon(c: Offset, r: Float, ink: Color) {
    val x = c.x
    val y = c.y
    drawPath(Path().apply {
        moveTo(x+.22f*r,y-.97f*r)
        cubicTo(x-1.12f*r,y-1.16f*r,x-1.39f*r,y+.68f*r,x-.21f*r,y+.96f*r)
        cubicTo(x+.48f*r,y+1.13f*r,x+.94f*r,y+.55f*r,x+.98f*r,y+.14f*r)
        cubicTo(x+.18f*r,y+.47f*r,x-.35f*r,y-.47f*r,x+.22f*r,y-.97f*r)
    }, ink)
}

private fun DrawScope.star(c: Offset, r: Float, ink: Color) {
    drawPath(Path().apply {
        moveTo(c.x, c.y-r)
        for (i in 1..7) {
            val a = (i-2) * Math.PI / 4
            val d = if (i%2 == 0) r else r*.32f
            lineTo(c.x+cos(a).toFloat()*d, c.y+sin(a).toFloat()*d)
        }
        close()
    }, ink)
}

@Composable
fun ActionIcon(bedtime: Boolean) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(26.dp)) {
        val r = size.width / 2
        if (bedtime) {
            moon(Offset(.93f*r,1.07f*r), .88f*r, ink)
            star(Offset(1.53f*r,.47f*r), .34f*r, ink)
        } else {
            drawCircle(ink, r*.46f, style = Stroke(2.dp.toPx()))
            repeat(8) {
                val a = it * Math.PI / 4
                val d = Offset(cos(a).toFloat(), sin(a).toFloat())
                drawLine(ink, center+d*(r*.73f), center+d*(r*.94f), 2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

// All artwork scales to the card. Keep the left half clear for the clock.
@Composable
fun NightSky(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.linearGradient(listOf(Color(0xFF22234C),Color(0xFF46448A),Color(0xFFA69BD8)),
            end = Offset(w, h*1.28f)))
        val c = Offset(.785f*w,.355f*h)
        val radius = minOf(h*.15f,w*.081f)
        val glow = Color(0xFFFFE8BA)
        drawCircle(Brush.radialGradient(listOf(glow.copy(alpha=.24f), Color.Transparent), c, radius*2.5f),
            radius*2.5f, c)
        moon(c, radius, Color(0xFFFFEDC9))
        repeat(29) { i ->
            val x = (.44f + .54f * ((i*37)%53)/53f)*w
            val y = (.07f + .58f * ((i*7)%31)/31f)*h
            if ((Offset(x,y)-c).getDistance() > radius*1.25f)
                drawCircle(Color.White.copy(alpha=.56f), (.48f + i%3*.24f).dp.toPx(), Offset(x,y))
        }
        star(Offset(.635f*w,.28f*h),4.dp.toPx(),glow)
        star(Offset(.90f*w,.19f*h),3.dp.toPx(),Color.White)
        star(Offset(.87f*w,.50f*h),5.dp.toPx(),glow)
        fun ridge(color: Color, start: Float, middle: Float, end: Float) {
            drawPath(Path().apply {
                moveTo(0f,h); lineTo(0f,h*start)
                cubicTo(w*.32f,h*(start-.16f),w*.39f,h*(middle+.12f),w*.59f,h*middle)
                cubicTo(w*.77f,h*(middle-.10f),w*.84f,h*(end-.12f),w,h*end)
                lineTo(w,h); close()
            }, color)
        }
        ridge(Color(0xFF7370B2),1.09f,.85f,.61f)
        ridge(Color(0xFF514E95),.94f,.87f,.75f)
        ridge(Color(0xFF323263),.93f,1.01f,.79f)
    }
}
