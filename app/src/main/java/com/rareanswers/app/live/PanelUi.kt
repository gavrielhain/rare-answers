package com.rareanswers.app.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rareanswers.app.App
import com.rareanswers.app.core.PanelSize
import com.rareanswers.app.engine.Answer
import com.rareanswers.app.engine.Confidence
import com.rareanswers.app.ui.AppTheme
import com.rareanswers.app.ui.belts
import kotlinx.coroutines.delay

fun confidenceMark(c: Confidence) = when (c) {
    Confidence.HIGH -> "●"
    Confidence.MEDIUM -> "◐"
    Confidence.LOW -> "○"
}

fun confidenceText(c: Confidence) = when (c) {
    Confidence.HIGH -> "ביטחון גבוה"
    Confidence.MEDIUM -> "ביטחון בינוני"
    Confidence.LOW -> "ביטחון נמוך"
}

private val muted = Color(0xFF5F5B66)

@Composable
fun PanelUi(c: OverlayController) = AppTheme {
    val reading by LiveHub.reading.collectAsState()
    val size by c.size.collectAsState()
    val typing by c.typing.collectAsState()
    val st by App.session.state.collectAsState()
    val rarity by App.prefs.rarity.collectAsState()
    var more by remember { mutableStateOf(false) }
    var copied by remember(st.main) { mutableStateOf(false) }
    // The page no longer shows the question of this answer: keep it for marking, but clearly faded.
    val old = st.main != null && reading.status != ReadStatus.OK && reading.source != Source.MANUAL
    val fade = Modifier.alpha(if (old) 0.45f else 1f)
    val copy: () -> Unit = { st.main?.let { c.copy(it.name); copied = true } }

    Surface(
        Modifier.fillMaxSize(), shape = RoundedCornerShape(16.dp), shadowElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.SpaceBetween) {
            if (typing) {
                Typing(c, reading.question.orEmpty())
                return@Column
            }
            when (size) {
                PanelSize.MINI -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Main(st, reading, old, copied, 20, fade, copy, small = true)
                        if (st.understanding?.title.isNullOrEmpty()) QuestionLine(c, reading, 16) else UnderstoodLine(st)
                    }
                    if (st.main != null) {
                        SmallAction("העתקה", copy)
                        SmallAction("אחרת") { App.session.another() }
                    } else {
                        SmallAction("קרא שוב", c::reread)
                    }
                    SmallAction("✕", c::closePanel)
                }

                PanelSize.COMPACT -> {
                    Row(Modifier.height(50.dp), verticalAlignment = Alignment.CenterVertically) {
                        Main(st, reading, old, copied, 24, fade.weight(1f), copy)
                        SmallAction("קרא שוב", c::reread)
                        SmallAction("✕", c::closePanel)
                    }
                    QuestionLine(c, reading, 26)
                    UnderstoodLine(st)
                    if (st.main != null) {
                        if (st.buttons.isEmpty()) Others(st.others) else Suggestions(c, st)
                        Actions(copy)
                    } else {
                        Suggestions(c, st)
                    }
                }

                PanelSize.SMALL -> {
                    Row(Modifier.height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                        Main(st, reading, old, copied, 22, fade.weight(1f), copy)
                        if (st.main != null) SmallAction("אחרת") { App.session.another() } else SmallAction("קרא שוב", c::reread)
                        SmallAction("✕", c::closePanel)
                    }
                    QuestionLine(c, reading, 26)
                    UnderstoodLine(st)
                    if (st.main != null && st.buttons.isEmpty()) Others(st.others) else Suggestions(c, st)
                }

                PanelSize.FULL -> {
                    Header(c, reading, st) { more = !more }
                    if (more) {
                        More(c, reading) { more = false }
                        return@Column
                    }
                    QuestionLine(c, reading, 28)
                    UnderstoodLine(st)
                    Row(Modifier.height(58.dp), verticalAlignment = Alignment.CenterVertically) {
                        Main(st, reading, old, copied, 28, fade.weight(1f), copy)
                    }
                    // An unclear question shows its possible meanings until one is picked.
                    if (st.main != null && st.buttons.isEmpty()) Others(st.others) else Suggestions(c, st)
                    RaritySelector(rarity) { App.session.setLevel(it) }
                    if (st.main != null) {
                        Actions(copy)
                        Feedback(st)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(c: OverlayController, reading: Reading, st: PanelState, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(34.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            statusText(reading),
            Modifier.weight(1f), fontSize = 13.sp, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp,
        )
        SmallAction("קרא שוב", c::reread)
        SmallAction("עוד", onMore)
        SmallAction("✕", c::closePanel)
    }
}

/** The question as it was read. A tap opens it for correction. */
@Composable
private fun QuestionLine(c: OverlayController, reading: Reading, height: Int) {
    val q = reading.question
    val tight = height < 20
    Row(
        Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(6.dp))
            .background(if (reading.sure || q == null) Color.Transparent else Color(0xFFFFE9B8)).clickable { c.setTyping(true) }.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            when {
                q == null -> "עוד לא נקראה שאלה. אפשר להקליד כאן"
                reading.sure -> "השאלה: $q"
                else -> "כדאי לבדוק: $q"
            },
            Modifier.weight(1f), fontSize = (if (tight) 12 else 14).sp, lineHeight = (if (tight) 14 else 16).sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = if (reading.sure) muted else Color(0xFF5A3E00),
        )
        Text("✎", fontSize = (if (tight) 12 else 16).sp, color = muted)
    }
}

/** What was understood and what was not. A tap offers other categories. */
@Composable
private fun UnderstoodLine(st: PanelState) {
    val u = st.understanding
    Row(
        Modifier.fillMaxWidth().height(20.dp).clickable(enabled = u != null) { App.session.reconsider() }.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (u == null) return@Row
        val unknown = u.unknown.joinToString(" ")
        val known = u.category != null || u.base != null
        if (known) Text(u.title, Modifier.weight(1f, fill = false), fontSize = 12.sp, lineHeight = 14.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (unknown.isNotEmpty()) {
            Text(
                "לא הבנתי: $unknown", Modifier.weight(1f, fill = false), fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
                color = Color(0xFFB3261E), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (known && st.options.isEmpty()) Text("זו לא הקטגוריה?", fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }
}

/** The level of the answer and the chosen one, always both. */
fun levelText(answer: Int, chosen: Int) =
    if (answer == chosen) "רמה $answer מתוך 7, כמו שבחרת" else "רמה $answer מתוך 7 (בחרת $chosen)"

/** The one big answer, or an honest line saying why there is none. */
@Composable
private fun Main(st: PanelState, reading: Reading, old: Boolean, copied: Boolean, size: Int, modifier: Modifier, onCopy: () -> Unit, small: Boolean = false) {
    val chosen by App.prefs.rarity.collectAsState()
    val main = st.main
    if (main == null) {
        val text = when {
            st.searching && st.understanding != null -> "אין תשובה במאגר. מחפש באינטרנט..."
            st.searching -> "מחפש..."
            st.question == null -> statusText(reading)
            st.understanding == null -> statusText(reading)
            st.exhausted -> "כל התשובות המתאימות כבר היו במשחק הזה"
            st.understanding.missing -> "הקטגוריה הזאת חסרה במאגר. השאלה נשמרה ברשימה"
            st.understanding.category == null && st.buttons.isNotEmpty() -> "לא בטוח מה השאלה. בחרו:"
            st.understanding.unknown.isNotEmpty() -> "חלק מהשאלה לא הובן. לחיצה על הקטגוריה תציג תשובות בלי החלק הזה"
            else -> "אין תשובה מאומתת"
        }
        Text(text, modifier.padding(horizontal = 4.dp), fontWeight = FontWeight.SemiBold, fontSize = (if (small) 15 else 17).sp, maxLines = if (small) 1 else 2, overflow = TextOverflow.Ellipsis)
        return
    }
    val belt = belts[main.level - 1]
    Row(modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onCopy), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(horizontal = 6.dp).size(22.dp).background(belt.color, CircleShape).border(1.dp, Color(0xFF777777), CircleShape))
        Column {
            Text(
                main.name, fontWeight = FontWeight.Bold, fontSize = (if (main.name.length > 18) size - 7 else size).sp,
                lineHeight = size.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (small) levelText(main.level, chosen) else listOfNotNull(
                    if (old) "מהשאלה הקודמת" else null, if (copied) "הועתק" else null,
                    levelText(main.level, chosen), confidenceMark(main.confidence) + " " + confidenceText(main.confidence),
                    if (main.live) "מהאינטרנט" else null,
                ).joinToString(" · "),
                fontSize = 12.sp, lineHeight = 14.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Others(list: List<Answer>) {
    Row(Modifier.fillMaxWidth().height(38.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEach { a ->
            val belt = belts[a.level - 1]
            Row(
                Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { App.session.use(a) }.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(12.dp).background(belt.color, CircleShape).border(1.dp, Color(0xFF777777), CircleShape))
                Text(
                    a.name, Modifier.weight(1f).padding(horizontal = 4.dp), fontSize = 13.sp, lineHeight = 15.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(confidenceMark(a.confidence), fontSize = 12.sp, color = muted)
            }
        }
    }
}

@Composable
private fun Suggestions(c: OverlayController, st: PanelState) {
    val list = st.buttons
    Row(Modifier.fillMaxWidth().height(38.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (list.isEmpty()) {
            if (st.question != null && !st.searching) Pill("הקלדת השאלה") { c.setTyping(true) }
        } else {
            list.forEach { cat -> Pill(cat.name, small = true) { App.session.choose(cat) } }
        }
    }
}

@Composable
private fun RowScope.Pill(label: String, small: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = (if (small) 13 else 14).sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Actions(onCopy: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(38.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill("אחרת") { App.session.another() }
        Pill("נדיר יותר") { App.session.rarer() }
        Pill("בטוח יותר") { App.session.safer() }
        Pill("העתקה", onClick = onCopy)
    }
}

/** Seven belts; the chosen one is remembered. */
@Composable
fun RaritySelector(selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        belts.forEachIndexed { i, belt ->
            val on = selected == i + 1
            Box(
                Modifier.weight(if (on) 1.8f else 1f).height(36.dp).padding(vertical = if (on) 0.dp else 4.dp)
                    .clip(RoundedCornerShape(8.dp)).background(belt.color)
                    .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else Color(0xFF999999), RoundedCornerShape(8.dp))
                    .clickable { onSelect(i + 1) },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (on) belt.name else "${i + 1}", color = belt.onColor, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Feedback(st: PanelState) {
    val mark = st.mark
    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (mark == null) {
            Text("איך היה?", fontSize = 13.sp, color = muted)
            Pill("✓ התקבלה") { App.session.mark(true, null) }
            Pill("✗ נדחתה") { App.session.mark(false, null) }
        } else {
            Text(if (mark.belt == null) "איזו חגורה?" else "נשמר", fontSize = 13.sp, color = muted)
            BeltPicker(mark.belt) { App.session.mark(true, it) }
        }
    }
}

@Composable
fun RowScope.BeltPicker(selected: Int?, onPick: (Int) -> Unit) {
    belts.forEachIndexed { i, belt ->
        Box(
            Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp)).background(belt.color)
                .border(if (selected == i + 1) 3.dp else 1.dp, if (selected == i + 1) Color(0xFF4A3580) else Color(0xFF999999), RoundedCornerShape(8.dp))
                .clickable { onPick(i + 1) },
            contentAlignment = Alignment.Center,
        ) { Text("${i + 1}", color = belt.onColor, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun More(c: OverlayController, reading: Reading, onDone: () -> Unit) {
    Text(statusText(reading), fontSize = 13.sp, color = muted)
    reading.question?.let { Text("השאלה שנקראה: $it", fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill("סימון אזור השאלה") { onDone(); c.pickRegion() }
        Pill("משחק חדש") { App.session.newMatch(); onDone() }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill("כיבוי הבועה", onClick = c::turnOff)
        Pill("חזרה", onClick = onDone)
    }
}

@Composable
private fun Typing(c: OverlayController, read: String) {
    // Starts with what was read, so that usually only a letter or two has to be fixed.
    var text by remember { mutableStateOf(TextFieldValue(read, TextRange(read.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80) // The window has to become focusable first.
        runCatching { focus.requestFocus() }
    }
    OutlinedTextField(
        text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
        placeholder = { Text("למשל: נהר באירופה") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { c.submitTyped(text.text) }),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button({ c.submitTyped(text.text) }) { Text("חיפוש") }
        SmallAction("ניקוי") { text = TextFieldValue("") }
        SmallAction("ביטול") { c.setTyping(false) }
    }
}
