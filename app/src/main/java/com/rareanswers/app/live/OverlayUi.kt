package com.rareanswers.app.live

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rareanswers.app.R
import com.rareanswers.app.core.PanelSize
import com.rareanswers.app.ui.AppTheme

@Composable
fun BubbleUi(c: OverlayController) = AppTheme {
    Box(
        Modifier.fillMaxSize().padding(2.dp).background(Color(0xFF3B2A6B), CircleShape)
            .border(2.dp, Color.White, CircleShape)
            .pointerInput(Unit) { detectTapGestures { c.openPanel() } }
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = c::dropBubble) { change, d ->
                    change.consume()
                    c.dragBubble(d.x, d.y)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.ic_foreground), contentDescription = "פתיחת תשובה נדירה")
    }
}

fun statusText(r: Reading): String = when (r.status) {
    ReadStatus.WAITING -> "ממתין לשאלה..."
    ReadStatus.OTHER_APP -> "עברו לדפדפן שבחרתם"
    ReadStatus.OTHER_SITE -> "הדף הפתוח הוא לא אתר המשחק"
    ReadStatus.NO_QUESTION -> "לא מזהה שאלה על המסך"
    ReadStatus.SCREENSHOT_BLOCKED -> "הדפדפן חוסם צילום מסך (גלישה בסתר?)"
    ReadStatus.OK -> when (r.source) {
        Source.PAGE_TEXT -> "נקרא מטקסט הדף, ${r.millis} אלפיות שנייה"
        Source.SCREENSHOT -> "נקרא מצילום מסך, ${r.millis} אלפיות שנייה"
        Source.MANUAL -> "הוקלד ידנית"
    }
}

@Composable
fun PanelUi(c: OverlayController) = AppTheme {
    val reading by LiveHub.reading.collectAsState()
    val size by c.size.collectAsState()
    Surface(
        Modifier.fillMaxSize(), shape = RoundedCornerShape(16.dp), shadowElevation = 4.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(
                Modifier.fillMaxWidth().pointerInput(Unit) {
                    detectVerticalDragGestures(onDragStart = { c.startPanelDrag() }) { change, dy ->
                        change.consume()
                        c.dragPanel(dy)
                    }
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    reading.question ?: statusText(reading), Modifier.weight(1f),
                    fontWeight = FontWeight.Bold, fontSize = if (size == PanelSize.MINI) 16.sp else 20.sp,
                    maxLines = if (size == PanelSize.FULL) 3 else 1, overflow = TextOverflow.Ellipsis,
                )
                SmallAction("קרא שוב", c::reread)
                SmallAction("✕", c::closePanel)
            }
            if (size != PanelSize.MINI) {
                Text(statusText(reading), fontSize = 13.sp, color = Color(0xFF666666))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallAction("סימון אזור השאלה", c::pickRegion)
                    SmallAction("כיבוי הבועה", c::turnOff)
                }
            }
        }
    }
}

@Composable
fun SmallAction(label: String, onClick: () -> Unit) {
    Text(
        label,
        Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1,
    )
}

/** Full-screen layer on which the user drags a rectangle around the question, once. */
@Composable
fun RegionPickerUi(
    onDone: (com.rareanswers.app.core.Box) -> Unit, onClear: () -> Unit, onCancel: () -> Unit,
) = AppTheme {
    var start by remember { mutableStateOf(Offset.Zero) }
    var end by remember { mutableStateOf(Offset.Zero) }
    val rect = Rect(minOf(start.x, end.x), minOf(start.y, end.y), maxOf(start.x, end.x), maxOf(start.y, end.y))
    val ready = rect.width > 60 && rect.height > 30
    Box(Modifier.fillMaxSize().background(Color(0x66000000))) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectDragGestures(onDragStart = { start = it; end = it }) { change, _ -> end = change.position }
            },
        ) {
            if (ready) {
                drawRect(Color(0x55FFD54F), rect.topLeft, rect.size)
                drawRect(Color(0xFFFFD54F), rect.topLeft, rect.size, style = Stroke(6f))
            }
        }
        Surface(
            Modifier.align(Alignment.BottomCenter).padding(16.dp).padding(bottom = 40.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("גררו מלבן סביב המקום שבו מופיעה השאלה", textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = ready,
                        onClick = {
                            onDone(
                                com.rareanswers.app.core.Box(
                                    rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt(),
                                ),
                            )
                        },
                    ) { Text("אישור") }
                    OutlinedButton(onClear) { Text("בלי אזור") }
                    OutlinedButton(onCancel) { Text("ביטול") }
                }
            }
        }
    }
}
