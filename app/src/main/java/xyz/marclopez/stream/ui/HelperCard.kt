package xyz.marclopez.stream.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.paint
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*

private val Lens = Color(0xFF22C7FF)
private val Dark = Color(0xFF07131A)

@Composable
fun Ball(size: Dp, modifier: Modifier = Modifier, tilt: Float = 0f) = Image(painterResource(R.drawable.ball), null, modifier.size(size).rotate(tilt))

/** Tells the ball where this button is, but only while it wants to know. */
fun Modifier.pointedAt(key: String, held: Boolean): Modifier = composed {
    val helper = LocalHelper.current ?: return@composed this
    val wanted by remember(helper, key, held) { derivedStateOf { helper.wants(key, held) } }
    if (!wanted) return@composed this
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) { if (helper.step?.key != FIRST) view.bringIntoView() }
    DisposableEffect(Unit) { onDispose { helper.gone(key) } }
    bringIntoViewRequester(view).onGloballyPositioned { helper.report(key, it.boundsInRoot()) }
}

/** The ball beside the menu. [tab] is where the viewer is: its topic comes first. */
@Composable
fun MenuBall(tab: Tab, modifier: Modifier, onFocus: (Boolean) -> Unit = {}) {
    val app = LocalApp.current; val helper = LocalHelper.current ?: return; val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    val lit = animateFloatAsState(if (focused) 1f else 0f, Follow, label = "ball")
    val name = stringResource(R.string.help)
    // Painted, not an Image: that one would make the bar as tall as the picture.
    Box(
        modifier.semantics { contentDescription = name }.graphicsLayer { scaleX = 1 + .14f * lit.value; scaleY = scaleX }
            .onFocusChanged { if (it.isFocused != focused) { focused = it.isFocused; onFocus(focused) } }
            .drawBehind { if (lit.value > .01f) drawCircle(Ink.hi, size.minDimension / 2 + 3.dp.toPx(), alpha = lit.value.coerceIn(0f, 1f), style = Stroke(2.dp.toPx())) }
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) {
                scope.launch { helper.menu(app.repo.dao.has(p, System.currentTimeMillis()), when (tab) { Tab.LIVE -> "live"; Tab.SEARCH -> "find"; else -> null }) }
            }
            .paint(painterResource(R.drawable.ball), sizeToIntrinsics = false),
    )
}

private fun topicName(id: String) = when (id) {
    "start" -> R.string.topic_start; "live" -> R.string.topic_live; "player" -> R.string.topic_player; "multi" -> R.string.topic_multi; "find" -> R.string.topic_find
    "yours" -> R.string.topic_yours; "viewers" -> R.string.viewers; "files" -> R.string.topic_files; "devices" -> R.string.topic_devices; "private" -> R.string.topic_private; else -> R.string.topic_trouble
}

/** The ball with what it has to say, over whatever is on screen. [held]: something has the focus, without which no key arrives. */
@Composable
fun HelperCard(helper: Helper, held: Boolean, p: Profile?) {
    val app = LocalApp.current; val nav = LocalNav.current
    val s = helper.now ?: return
    val step = helper.step
    // Again for each screen, so that it comes before that screen's own.
    key(nav.top, helper.ready) { BackHandler { helper.out() } }
    LaunchedEffect(helper) { snapshotFlow { nav.stack.lastOrNull() }.collect { helper.moved() } }
    // The channels it shows are not the viewer's last ones.
    DisposableEffect(Unit) { val were = app.lastTwo; onDispose { app.lastTwo = were } }
    // To where it is, and on if it is not there.
    LaunchedEffect(s) {
        if (s !is Shown.Walk) return@LaunchedEffect
        val at = step?.at ?: return@LaunchedEffect
        if (p == null || helper.plain) return@LaunchedEffect helper.fail()
        val to = app.repo.dao.routeTo(at, s.help, p, System.currentTimeMillis()) { runCatching { withTimeoutOrNull(LOST_PLAYING) { app.repo.detail(p, it) } } } ?: return@LaunchedEffect helper.fail()
        // Something to jump back to, for whoever has not changed channel yet.
        if (to is Route.Channel && app.lastChannel(to.channel) == null) to.list.firstOrNull { it.key != to.channel.key }?.let { app.watched(Route.Channel(it, to.list)) }
        val first = p.tabs.first()
        helper.visit(to, if (to == Route.Main) at.tab ?: first else null, first)
        launch { delay(helper.patience + 50); helper.lost() }
        // Whatever else the viewer opened there, they have tried it.
        snapshotFlow { nav.stack.lastOrNull() }.first { it !== helper.place }
        step.act.let(helper::did)
    }
    LaunchedEffect(helper.done) { if (helper.done) { delay(1300); if (helper.done) helper.next() } }
    val self = remember { FocusRequester() }
    if (!Hand.touch) LaunchedEffect(s, held) { delay(60); if (!held) { runCatching { self.requestFocus() } } }
    val spot = helper.spot
    val ready = helper.ready
    val lit by animateFloatAsState(if (ready && !helper.done) 1f else 0f, label = "lit")
    val free = Hand.touch && ready && !helper.plain && helper.step?.act.let { it != null && it != Try.NONE }
    Box(
        Modifier.fillMaxSize().then(if (free) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { } }).drawBehind {
            // Nothing to look at, so nothing is seen.
            if (helper.plain) return@drawBehind drawRect(Ink.ground)
            val hole = spot?.inflate(4.dp.toPx())?.let { RoundRect(it, CornerRadius(minOf(16.dp.toPx(), it.height / 2))) }
            val all = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(0f, 0f, size.width, size.height)); if (hole != null) addRoundRect(hole) }
            drawPath(all, Color.Black.copy(alpha = (if (s == Shown.Bye || s is Shown.Tip || s is Shown.Walk && step?.key == null) .35f else .72f) * lit))
            if (hole != null) drawPath(Path().apply { addRoundRect(hole) }, Lens, alpha = lit, style = Stroke(2.dp.toPx()))
        },
    ) {
        if (!Hand.touch) Box(Modifier.focusRequester(self).focusable())
        if (ready && !helper.done) Beside(spot, s, helper.plain) { Appear(s, dy = 8.dp, millis = 200) { Card(helper, s) } }
    }
}

/** Next to [spot], on the side with room for it; without one in the middle, or on a phone near the thumb. Held sideways, both its sides stay free: that is where to slide and tap. */
@Composable
private fun Beside(spot: Rect?, s: Shown, plain: Boolean, content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxSize().then(if (Hand.touch) Modifier.safeDrawingPadding() else Modifier)) { all, c ->
    val edge = (if (Hand.phone) 14.dp else 34.dp).roundToPx(); val gap = 26.dp.roundToPx()
    val card = all.first().measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = if (Hand.phone) minOf(c.maxWidth - 2 * edge, 400.dp.roundToPx()) else 360.dp.roundToPx(), maxHeight = c.maxHeight - 2 * edge))
    layout(c.maxWidth, c.maxHeight) {
        val o = coordinates?.boundsInRoot()?.topLeft ?: androidx.compose.ui.geometry.Offset.Zero
        val r = spot?.translate(-o.x, -o.y)
        fun inX(x: Float) = x.toInt().coerceIn(edge, maxOf(edge, c.maxWidth - edge - card.width))
        fun inY(y: Float) = y.toInt().coerceIn(edge, maxOf(edge, c.maxHeight - edge - card.height))
        when {
            r == null && plain -> card.place((c.maxWidth - card.width) / 2, (c.maxHeight - card.height) / 2)
            r == null -> card.place((c.maxWidth - card.width) / 2, if (Hand.phone) c.maxHeight - card.height - 74.dp.roundToPx() else if (s is Shown.Walk || s is Shown.Tip) c.maxHeight - card.height - edge else (c.maxHeight - card.height) / 2)
            r.bottom + gap + card.height + edge <= c.maxHeight -> card.place(inX(r.center.x - card.width / 2), (r.bottom + gap).toInt())
            r.top - gap - card.height >= edge -> card.place(inX(r.center.x - card.width / 2), (r.top - gap - card.height).toInt())
            r.right + gap + card.width + edge <= c.maxWidth -> card.place((r.right + gap).toInt(), inY(r.center.y - card.height / 2))
            r.left - gap - card.width >= edge -> card.place((r.left - gap - card.width).toInt(), inY(r.center.y - card.height / 2))
            else -> card.place(inX(c.maxWidth / 2f - card.width / 2), c.maxHeight - edge - card.height)
        }
    }
}

@Composable
private fun Card(helper: Helper, s: Shown) {
    val step = helper.step
    val big = s == Shown.Greet
    Box(Modifier.padding(start = 20.dp, top = 18.dp)) {
        Column(
            Modifier.then(if (Hand.phone) Modifier.fillMaxWidth() else Modifier.widthIn(min = 250.dp)).clip(corner(18.dp)).background(Lens).pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState()).padding(start = if (big) 66.dp else 38.dp, end = 18.dp, top = 15.dp, bottom = 15.dp),
        ) {
            val (title, text) = when (s) {
                Shown.Greet -> stringResource(R.string.hi_title) to stringResource(if (Hand.touch) R.string.hi_text_ph else R.string.hi_text_tv)
                Shown.Bye -> stringResource(R.string.bye_title) to stringResource(R.string.bye_text)
                Shown.Menu -> stringResource(R.string.ball_menu) to null
                is Shown.Topic -> stringResource(topicName(s.id)) to null
                is Shown.Walk -> stringResource(s.help.title) to helper.words?.let { stringResource(it) }
                is Shown.Tip -> stringResource(s.help.title) to (if (Hand.touch) s.help.phone else s.help.tv)?.let { stringResource(it.text) }
            }
            if (s is Shown.Walk && s.list.size > 1) Text(stringResource(R.string.step_of, s.at + 1, s.list.size), style = Type.small, color = Dark)
            Text(title, Modifier.padding(end = if (helper.cross) 26.dp else 0.dp), style = Type.row, color = Dark)
            if (text != null) Text(text, Modifier.padding(top = 3.dp), style = Type.body, color = Dark)
            if (helper.waiting) Text(stringResource(R.string.your_turn), Modifier.padding(top = 6.dp), style = Type.label, color = Dark)
            Spacer(Modifier.height(11.dp))
            when (s) {
                Shown.Menu -> Rows(helper, helper.rows.map { stringResource(if (it == "tour") R.string.show_me else if (it == "news") R.string.whats_new else topicName(it)) })
                is Shown.Topic -> Rows(helper, helper.helps(s.id).map { stringResource(it.title) })
                else -> {
                    val names: List<Int> = when (s) {
                        Shown.Greet -> listOf(R.string.show_me, R.string.not_now)
                        is Shown.Walk -> helper.buttons.map { if (it == "prev") R.string.back else if (it == "close") R.string.step_close else if (s.last) R.string.step_done else R.string.step_next }
                        is Shown.Tip -> listOf(R.string.show_this, R.string.got_it)
                        else -> listOf(R.string.got_it)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { names.forEachIndexed { n, t -> Button(helper, n, stringResource(t), Modifier) } }
                }
            }
        }
        if (helper.cross) Cross(helper, Modifier.align(Alignment.TopEnd))
        Ball(if (big) 76.dp else 46.dp, Modifier.offset(x = (-20).dp, y = (-18).dp), if (rtl()) 9f else -9f)
    }
}

/** Closes the card. The place to touch is larger than what is seen. */
@Composable
private fun Cross(helper: Helper, modifier: Modifier) {
    val on = helper.chosen == CROSS
    val name = stringResource(R.string.step_close)
    Box(modifier.size(46.dp).semantics { contentDescription = name; role = Role.Button }.pointerInput(helper.now) { detectTapGestures { helper.press(CROSS) } }, Alignment.Center) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(if (on) Dark else Color(0x73FFFFFF)), Alignment.Center) { Sign(Ph.Close, null, 14.dp, if (on) Color.White else Dark) }
    }
}

@Composable
private fun Rows(helper: Helper, names: List<String>) = Column(verticalArrangement = Arrangement.spacedBy(if (Hand.touch) 5.dp else 4.dp)) {
    names.forEachIndexed { n, t -> Button(helper, n, t, Modifier.fillMaxWidth(), true) }
}

/** On a TV [Helper.key] knows which one is chosen, and the focus stays below. */
@Composable
private fun Button(helper: Helper, n: Int, text: String, modifier: Modifier, tight: Boolean = false) {
    val on = helper.chosen == n
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(on) { if (on && !Hand.touch) view.bringIntoView() }
    Box(
        modifier.bringIntoViewRequester(view).clip(CircleShape).background(if (on) Dark else Color(0x73FFFFFF)).pointerInput(n, helper.now) { detectTapGestures { helper.press(n) } }
            .padding(horizontal = 16.dp, vertical = if (Hand.touch) 12.dp else if (tight) 3.5.dp else 7.dp),
    ) { Text(text, style = Type.label, color = if (on) Color.White else Dark) }
}
