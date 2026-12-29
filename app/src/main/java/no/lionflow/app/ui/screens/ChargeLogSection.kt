package no.lionflow.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import no.lionflow.app.ui.l10n.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import no.lionflow.app.data.AppSettings
import no.lionflow.app.model.ChargeLog
import no.lionflow.app.model.ChargePlace
import no.lionflow.app.model.ChargeSession
import no.lionflow.app.model.PlacesConfig
import no.lionflow.app.ui.UiState
import no.lionflow.app.ui.components.Divider
import no.lionflow.app.ui.components.LfCard
import no.lionflow.app.ui.components.LfIcon
import no.lionflow.app.ui.components.LfIcons
import no.lionflow.app.ui.components.ProgressBar
import no.lionflow.app.ui.components.SecondaryButton
import no.lionflow.app.ui.components.SectionTitle
import no.lionflow.app.ui.theme.LocalLf
import no.lionflow.app.ui.theme.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun f1(v: Double) = String.format(Locale.US, if (v < 10) "%.1f" else "%.0f", v)
private fun kwh(v: Double) = String.format(Locale.US, if (v < 100) "%.1f kWh" else "%.0f kWh", v)
private fun money(v: Double, cur: String) = String.format(Locale.US, if (v < 10) "%.1f" else "%.0f", v) + " " + cur
/** EV Remote: a cost filled in by hand is shown to the cent, without "≈". */
private fun cost(s: ChargeSession, price: Double, cur: String) =
    if (s.paid != null) String.format(Locale.US, "%.2f", s.paid) + " " + cur else "≈ " + money(s.kwh * price, cur)
private fun nSessions(n: Int) = if (n == 1) "1 session" else "$n sessions"
private fun dur(h: Double): String { val m = (h * 60).toInt(); return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" }

/** Charging log + home/away totals + cost estimates, shown at the bottom of the Charging tab. */
@Composable
fun ChargeLogSection(ui: UiState, s: AppSettings) {
    val c = LocalLf.current
    val sessions by ChargeLog.sessions.collectAsState()
    val active by ChargeLog.active.collectAsState()
    val cfg by ChargeLog.places.collectAsState()
    var showAll by remember { mutableStateOf(false) }
    var editPlaces by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<ChargeSession?>(null) }

    // EV Remote: "Charging this month" on Home opens the Charging tab here, at the log, not at the top.
    val scroll = no.lionflow.app.ui.LocalScreenScroll.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    var logY by remember { mutableStateOf<Float?>(null) }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { logY = it.positionInParent().y }) { SectionTitle("Charging log") }
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as no.lionflow.app.LionFlowApp
    // Runs once when the screen opens. The screen may still be laying out (cards above can change height in the
    // first frames), so keep jumping for up to ~1 s until the log's heading stays at the top.
    LaunchedEffect(Unit) {
        if (!ChargeLogJump.pending || scroll == null) return@LaunchedEffect
        val gap = with(density) { 12.dp.toPx() }
        var steady = 0
        try {
            for (frame in 0 until 60) {
                androidx.compose.runtime.withFrameNanos { }
                val y = logY ?: continue
                if (scroll.maxValue == Int.MAX_VALUE) continue   // height not known yet
                val target = (y + gap).toInt().coerceIn(0, scroll.maxValue)
                if (kotlin.math.abs(scroll.value - target) <= 2) { if (++steady >= 6) break } else { steady = 0; scroll.scrollTo(target) }
            }
        } finally {
            ChargeLogJump.pending = false
            app.remote.addLog("charging log jump: heading ${logY?.toInt()} px, scrolled to ${scroll.value} of ${scroll.maxValue}")
        }
    }

    // ---- totals for the last 30 days ----
    val since = System.currentTimeMillis() - 30 * 86_400_000L
    val recent = sessions.filter { it.start >= since }
    val matches = recent.map { it to ChargeLog.match(it, cfg) }
    val total = recent.sumOf { it.kwh }
    val home = matches.filter { it.second.kind == "home" }.sumOf { it.first.kwh }
    val away = total - home
    val priced = matches.filter { it.second.price != null }
    val cost = priced.sumOf { it.first.kwh * (it.second.price ?: 0.0) }
    LfCard {
        Text("Last 30 days", style = Type.small, color = c.muted)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(kwh(total), style = Type.display.copy(fontWeight = FontWeight.SemiBold), color = c.text)
            Spacer(Modifier.weight(1f))
            Text(nSessions(recent.size), style = Type.small, color = c.muted)
        }
        ProgressBar(if (total > 0) (home / total).toFloat() else 0f, c.meter)
        Row {
            Text("Home ${kwh(home)}", style = Type.small, color = c.text)
            Spacer(Modifier.weight(1f))
            Text("Away ${kwh(away)}", style = Type.small, color = c.text2)
        }
        Divider()
        Text(
            when {
                priced.isEmpty() -> "Add prices under Places & prices to see costs"
                priced.size < matches.size -> "≈ ${money(cost, cfg.currency)} for ${priced.size} of ${matches.size} sessions (others have no price)"
                else -> "≈ ${money(cost, cfg.currency)} estimated cost" + if (total > 0) " · ${money(cost / total, cfg.currency)}/kWh average" else ""
            },
            style = Type.small, color = c.text2,
        )
        if (cfg.home?.lat == null) Text("Set your home under Places & prices to split home and away.", style = Type.tiny, color = c.muted)
    }

    CostCard(sessions, cfg)

    // EV Remote: kWh per place; tapping one shows only its sessions below.
    var placeFilter by remember { mutableStateOf<String?>(null) }
    PlacesCard(sessions, cfg, placeFilter) { placeFilter = if (placeFilter == it) null else it }

    // ---- session in progress ----
    active?.let { a ->
        LfCard(onClick = { detail = a }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LfIcon(LfIcons.Bolt, c.accentInk, 18.dp)
                Text("Charging now · since ${SimpleDateFormat(no.lionflow.app.ui.l10n.TimeFmt.pattern("HH:mm"), no.lionflow.app.ui.l10n.L10n.locale).format(Date(a.start))}", style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = c.text)
            }
            Text("${a.startPct.toInt()} % → ${a.endPct.toInt()} % · ${kwh(a.kwh)} so far · ${ChargeLog.match(a, cfg).label}", style = Type.small, color = c.text2)
        }
    }

    // ---- sessions ----
    if (sessions.isEmpty()) {
        if (active == null) Text("No charging sessions yet. EV Remote logs a session each time it sees the car charging (it checks every ~10 minutes while charging).", style = Type.small, color = c.muted)
    } else {
        val shown = placeFilter?.let { f -> sessions.filter { placeKey(ChargeLog.match(it, cfg)) == f } } ?: sessions
        LfCard {
            placeFilter?.let { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Only $f · ${shown.size} sessions · ${kwh(shown.sumOf { it.kwh })}", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
                    Text("Show all", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = c.accentInk,
                        modifier = Modifier.clickable { placeFilter = null }.padding(vertical = 6.dp))
                }
                Divider()
            }
            val list = if (showAll) shown else shown.take(12)
            list.forEachIndexed { i, sess ->
                if (i > 0) Divider()
                SessionRow(sess, cfg) { detail = sess }
            }
            if (shown.size > 12) {
                Divider()
                Text(if (showAll) "Show fewer" else "Show all ${shown.size}", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = c.accentInk,
                    modifier = Modifier.fillMaxWidth().clickable { showAll = !showAll }.padding(vertical = 8.dp))
            }
        }
    }
    SecondaryButton("Places & prices", modifier = Modifier.fillMaxWidth()) { editPlaces = true }
    Text(
        "Built from the car's own reports, so start and end can be up to ~10 minutes off. Energy is what went into the battery; the meter at the charger reads a few percent more (charging losses).",
        style = Type.tiny, color = c.muted,
    )

    if (editPlaces) PlacesDialog(cfg, ui) { editPlaces = false }
    detail?.let { d -> SessionDialog(sessions.firstOrNull { it.id == d.id } ?: d, cfg, s, canDelete = d.id != active?.id) { detail = null } }
}

/** EV Remote: set before switching to the Charging tab to land on the charging log. */
object ChargeLogJump { var pending by mutableStateOf(false) }

/** EV Remote: the group a session counts under in "By place": a saved place's name, else "Other places". */
private fun placeKey(m: no.lionflow.app.model.PlaceMatch) = if (m.kind == "home" || m.kind == "known") m.label else "Other places"

/** EV Remote: kWh (and cost, where priced) per place, for a chosen period. Tapping a place filters the sessions. */
@Composable
private fun PlacesCard(sessions: List<ChargeSession>, cfg: PlacesConfig, selected: String?, onPick: (String) -> Unit) {
    val c = LocalLf.current
    if (sessions.isEmpty()) return
    // The same periods as "Charging costs", plus all time. Starts on this month.
    val periods = calendarPeriods(sessions) + Triple("All", 0L, Long.MAX_VALUE)
    var period by remember { mutableStateOf("This month") }
    var chart by remember { mutableStateOf(false) }
    val (_, from, to) = periods.firstOrNull { it.first == period } ?: periods[2]
    val matched = remember(sessions, cfg) { sessions.map { it to ChargeLog.match(it, cfg) } }
    val colors = placeColors(matched)
    val groups = matched.filter { it.first.start in from until to }.groupBy { placeKey(it.second) }
        .map { (k, v) -> Triple(k, v, v.sumOf { it.first.kwh }) }.sortedByDescending { it.third }
    LfCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("By place", style = Type.label, color = c.text, modifier = Modifier.weight(1f))
            ChartButton { chart = true }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            periods.forEach { (l, _, _) -> PickChip(l, period == l) { period = l } }
        }
        if (groups.isEmpty()) Text("No sessions in this period.", style = Type.small, color = c.muted)
        groups.forEachIndexed { i, (key, list, sum) ->
            if (i > 0) Divider()
            val priced = list.filter { it.second.price != null }
            val cost = priced.sumOf { it.first.kwh * (it.second.price ?: 0.0) }
            Row(Modifier.fillMaxWidth().clickable { onPick(key) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(end = 10.dp).size(10.dp).clip(CircleShape).background(colors[key] ?: c.muted))
                Column(Modifier.weight(1f)) {
                    Text(key, style = Type.body.copy(fontWeight = if (key == selected) FontWeight.SemiBold else FontWeight.Normal),
                        color = if (key == selected) c.accentInk else c.text)
                    Text(nSessions(list.size) + if (priced.isNotEmpty()) " · ≈ ${money(cost, cfg.currency)}" else "", style = Type.tiny, color = c.muted)
                }
                Text(kwh(sum), style = Type.stat.copy(fontSize = 18.sp), color = c.text)
            }
        }
        Text("Tap a place to see only its sessions.", style = Type.tiny, color = c.muted)
    }
    if (chart) ChargeChartSheet(sessions, cfg, cost = false, byPlace = true, weekly = period.endsWith("week")) { chart = false }
}

/** EV Remote: name the spot where a session charged; its position is kept, never shown. */
@Composable
private fun AddPlaceDialog(sess: ChargeSession, cfg: PlacesConfig, onClose: () -> Unit) {
    val c = LocalLf.current
    var name by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    val canHome = cfg.home?.lat == null
    var home by remember { mutableStateOf(false) }
    val colors = fieldColors()
    AlertDialog(
        onDismissRequest = onClose, containerColor = c.card,
        title = { Text("Add this place", color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canHome) Row(Modifier.fillMaxWidth().clickable { home = !home }, verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = home, onCheckedChange = { home = it })
                    Text("This is my home", style = Type.body, color = c.text)
                }
                if (!home) OutlinedTextField(modifier = Modifier.fillMaxWidth(), value = name, onValueChange = { name = it.take(30) }, singleLine = true, colors = colors,
                    label = { Text("Name (e.g. Work, Mall)") })
                OutlinedTextField(modifier = Modifier.fillMaxWidth(), value = price, onValueChange = { price = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(6) },
                    singleLine = true, colors = colors, label = { Text("Price per kWh (optional, 0 = free)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text("Sessions within ${(if (home) ChargeLog.HOME_RADIUS_M else ChargeLog.PLACE_RADIUS_M).toInt()} m of where the car stood count as this place.", style = Type.tiny, color = c.muted)
            }
        },
        confirmButton = {
            TextButton(enabled = home || name.isNotBlank(), onClick = {
                ChargeLog.addPlaceFrom(sess, name, home, price.replace(',', '.').toDoubleOrNull()); onClose()
            }) { Text("Save", color = c.accentInk) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel", color = c.muted) } },
    )
}

@Composable
private fun SessionRow(sess: ChargeSession, cfg: PlacesConfig, onClick: () -> Unit) {
    val c = LocalLf.current
    val m = ChargeLog.match(sess, cfg)
    val day = SimpleDateFormat(no.lionflow.app.ui.l10n.TimeFmt.pattern("EEE d MMM, HH:mm"), no.lionflow.app.ui.l10n.L10n.locale).format(Date(sess.start))
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(day, style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = c.text)
            Spacer(Modifier.weight(1f))
            Text(m.label.take(28), style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = if (m.kind == "home") c.accentInk else c.text2)
        }
        Text("${sess.startPct.toInt()} % → ${sess.endPct.toInt()} % · ${kwh(sess.kwh)} · ${dur(sess.hours)}", style = Type.small, color = c.text2)
        val bits = mutableListOf<String>()
        sess.avgKw?.let { bits += "avg ${f1(it)} kW" }
        sess.peakKw?.let { bits += "peak ${f1(it)} kW" }
        bits += if (sess.mode == "Quick") "DC" else "AC"
        bits += when { m.price == null -> "no price"; m.price == 0.0 -> "free"; else -> cost(sess, m.price, cfg.currency) }
        Text(bits.joinToString(" · "), style = Type.tiny, color = c.muted)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SessionDialog(sess: ChargeSession, cfg: PlacesConfig, s: AppSettings, canDelete: Boolean = true, onClose: () -> Unit) {
    val c = LocalLf.current
    val m = ChargeLog.match(sess, cfg)
    var addPlace by remember { mutableStateOf(false) }
    var change by remember { mutableStateOf(false) }
    val day = SimpleDateFormat("EEE d MMM yyyy", no.lionflow.app.ui.l10n.L10n.locale)
    val hm = SimpleDateFormat(no.lionflow.app.ui.l10n.TimeFmt.pattern("HH:mm"), no.lionflow.app.ui.l10n.L10n.locale)
    var confirmDelete by remember { mutableStateOf(false) }
    val sheet = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val home = m.kind == "home"
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onClose, sheetState = sheet, containerColor = c.bg,
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 4.dp).size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(c.line2)) },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Header: place + date
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(if (home) c.okBg else c.raisedBlue), contentAlignment = Alignment.Center) {
                    LfIcon(if (home) LfIcons.Home else LfIcons.Bolt, if (home) c.accentInk else c.blueInk, 22.dp)
                }
                Column(Modifier.weight(1f)) {
                    Text(m.label, style = Type.display.copy(fontSize = 24.sp), color = c.text, maxLines = 1)
                    Text("${day.format(Date(sess.start))} · ${hm.format(Date(sess.start))}–${hm.format(Date(sess.end))}", style = Type.small, color = c.muted)
                }
                Box(Modifier.size(36.dp).clip(CircleShape).background(c.raised).clickable(onClick = onClose), contentAlignment = Alignment.Center) { LfIcon(LfIcons.Close, c.text2, 18.dp) }
            }

            // Hero: energy + cost, battery bar
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.card).border(1.dp, c.line, RoundedCornerShape(22.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text("Energy", style = Type.tiny, color = c.muted)
                        Text(kwh(sess.kwh), style = Type.display.copy(fontSize = 34.sp, fontWeight = FontWeight.SemiBold), color = c.text)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Cost", style = Type.tiny, color = c.muted)
                        Text(when { m.price == null -> "—"; m.price == 0.0 -> "Free"; else -> cost(sess, m.price, cfg.currency) }, style = Type.display.copy(fontSize = 26.sp), color = c.accentInk)
                    }
                }
                // battery from → to
                Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(c.bar)) {
                    val a = (sess.startPct / 100).toFloat().coerceIn(0f, 1f); val b = (sess.endPct / 100).toFloat().coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth(b).height(10.dp).clip(RoundedCornerShape(5.dp)).background(c.meter))
                    Box(Modifier.fillMaxWidth(a).height(10.dp).clip(RoundedCornerShape(5.dp)).background(c.line2))
                }
                Row {
                    Text("${sess.startPct.toInt()} %", style = Type.small, color = c.muted)
                    Spacer(Modifier.weight(1f))
                    Text("+${(sess.endPct - sess.startPct).toInt()} %", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                    Spacer(Modifier.weight(1f))
                    Text("${sess.endPct.toInt()} %", style = Type.small, color = c.text)
                }
                if (m.price != null && m.price > 0) Text(if (sess.paid != null) String.format(Locale.US, "%.2f", m.price) + " ${cfg.currency}/kWh in the battery" else "${m.price} ${cfg.currency}/kWh", style = Type.tiny, color = c.muted)
            }

            // Stat grid
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(Modifier.weight(1f), "Duration", dur(sess.hours))
                StatTile(Modifier.weight(1f), "Type", if (sess.mode == "Quick") "Fast (DC)" else "AC")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(Modifier.weight(1f), "Average", sess.avgKw?.let { "${f1(it)} kW" } ?: "—")
                StatTile(Modifier.weight(1f), "Peak", sess.peakKw?.let { "${f1(it)} kW" } ?: "—")
            }

            // Where
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).border(1.dp, c.line, RoundedCornerShape(18.dp)).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LfIcon(LfIcons.Pin, c.muted, 20.dp)
                Column(Modifier.weight(1f)) {
                    // EV Remote: a saved place shows its name; otherwise "Add this place" (the position is never shown).
                    val saved = m.kind == "home" || m.kind == "known"
                    Text(when (m.kind) { "home" -> "Home"; "known" -> m.label; else -> if (sess.place != null) m.label else sess.source ?: if (sess.lat == null) "Unknown place" else "Not a saved place" }, style = Type.label, color = c.text)
                    Text(when {
                        sess.place != null -> "Set by you"
                        saved -> "Saved place"
                        sess.lat == null -> "Neither the car nor the phone gave a position"
                        else -> sess.address ?: "Where the phone left the car"
                    }, style = Type.small, color = c.muted)
                }
                if (m.kind != "home" && m.kind != "known" && sess.lat != null)
                    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(c.accent).clickable { addPlace = true }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Add place", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = c.onAccent)
                    }
                // Not while it is charging: the session is saved when it ends.
                if (canDelete) Box(Modifier.clip(RoundedCornerShape(12.dp)).background(c.raised).border(1.dp, c.line2, RoundedCornerShape(12.dp)).clickable { change = true }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("Change", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canDelete) TextButton(onClick = { if (confirmDelete) { ChargeLog.delete(sess.id); onClose() } else confirmDelete = true }) {
                    Text(if (confirmDelete) "Tap again to delete" else "Delete session", color = c.danger)
                }
                Spacer(Modifier.weight(1f))
                no.lionflow.app.ui.components.PrimaryButton("Done") { onClose() }
            }
        }
    }
    if (addPlace) AddPlaceDialog(sess, cfg) { addPlace = false }
    if (change) ChangeSessionDialog(sess, cfg) { change = false }
}

/** EV Remote: set where a session charged and what it cost, for when the car stood somewhere the phone wasn't. */
@Composable
private fun ChangeSessionDialog(sess: ChargeSession, cfg: PlacesConfig, onClose: () -> Unit) {
    val c = LocalLf.current
    val m = ChargeLog.match(sess, cfg)
    fun num(v: Double?) = v?.let { java.math.BigDecimal(it).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() }.orEmpty()
    var place by remember { mutableStateOf(sess.place ?: when (m.kind) { "home" -> "home"; "known" -> cfg.known.firstOrNull { it.name == m.label }?.id; else -> "other" }) }
    var picked by remember { mutableStateOf(sess.place != null) }   // untouched: the place stays as it was found
    var name by remember { mutableStateOf(sess.placeName?.takeIf { sess.place == "other" }.orEmpty()) }
    var total by remember { mutableStateOf(sess.pricePerKwh == null) }
    var price by remember { mutableStateOf(num(sess.paid ?: sess.pricePerKwh)) }
    val colors = fieldColors()
    AlertDialog(
        onDismissRequest = onClose, containerColor = c.card,
        title = { Text("Place and cost", color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PickChip("Other", place == "other") { place = "other"; picked = true }
                    if (cfg.home != null) PickChip("Home", place == "home") { place = "home"; picked = true }
                    cfg.known.forEach { k -> PickChip(k.name.ifBlank { "Known charger" }, place == k.id) { place = k.id; picked = true } }
                }
                if (place == "other") OutlinedTextField(modifier = Modifier.fillMaxWidth(), value = name, onValueChange = { name = it.take(30); picked = true }, singleLine = true, colors = colors,
                    label = { Text("Name (e.g. Work, Mall)") })
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PickChip("Total paid", total) { total = true }
                    PickChip("Price per kWh", !total) { total = false }
                }
                OutlinedTextField(modifier = Modifier.fillMaxWidth(), value = price, onValueChange = { price = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(7) },
                    singleLine = true, colors = colors, label = { Text(if (total) "Total paid" else "Price per kWh") }, suffix = { Text(cfg.currency, color = c.muted) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text("Leave the price empty to use the place's own.", style = Type.tiny, color = c.muted)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = price.replace(',', '.').toDoubleOrNull()
                ChargeLog.edit(sess.id, place.takeIf { picked }, name.takeIf { place == "other" }, v.takeIf { total }, v.takeIf { !total }); onClose()
            }) { Text("Save", color = c.accentInk) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel", color = c.muted) } },
    )
}

@Composable
private fun StatTile(modifier: Modifier, label: String, value: String) {
    val c = LocalLf.current
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(c.card).border(1.dp, c.line, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(label, style = Type.tiny, color = c.muted)
        Text(value, style = Type.stat.copy(fontSize = 20.sp), color = c.text)
    }
}

@Composable
private fun line(k: String, v: String) {
    val c = LocalLf.current
    Row { Text(k, style = Type.small, color = c.muted, modifier = Modifier.width(110.dp)); Text(v, style = Type.small, color = c.text) }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PlacesDialog(cfg: PlacesConfig, ui: UiState, onClose: () -> Unit) {
    val c = LocalLf.current
    var editing by remember { mutableStateOf<ChargePlace?>(null) }
    var ac by remember { mutableStateOf(if (cfg.publicAcPrice > 0) cfg.publicAcPrice.toString() else "") }
    var dc by remember { mutableStateOf(if (cfg.publicDcPrice > 0) cfg.publicDcPrice.toString() else "") }
    var cur by remember { mutableStateOf(cfg.currency) }
    val sheet = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun save() {
        ChargeLog.savePlaces(ChargeLog.places.value.copy(
            publicAcPrice = ac.replace(',', '.').toDoubleOrNull() ?: 0.0,
            publicDcPrice = dc.replace(',', '.').toDoubleOrNull() ?: 0.0,
            currency = cur.ifBlank { "kr" },
        ))
        onClose()
    }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onClose, sheetState = sheet, containerColor = c.bg,
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 4.dp).size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(c.line2)) },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Places & prices", style = Type.display.copy(fontSize = 26.sp), color = c.text)
                    Text("Used to split home and away charging, and to estimate what it costs.", style = Type.small, color = c.muted)
                }
                Box(Modifier.size(36.dp).clip(CircleShape).background(c.raised).clickable(onClick = onClose), contentAlignment = Alignment.Center) { LfIcon(LfIcons.Close, c.text2, 18.dp) }
            }

            // Your places
            SheetLabel("Your places")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.card).border(1.dp, c.line, RoundedCornerShape(20.dp))) {
                PlaceRow(LfIcons.Home, c.accentInk, c.okBg, "Home", cfg.home, cfg.currency) { editing = cfg.home ?: ChargePlace("home", "Home", "", null, null, 0.0) }
                cfg.known.forEach { k ->
                    Divider()
                    PlaceRow(LfIcons.Pin, c.blueInk, c.raisedBlue, k.name, k, cfg.currency) { editing = k }
                }
                if (cfg.known.size < ChargeLog.MAX_KNOWN) {
                    Divider()
                    Row(Modifier.fillMaxWidth().clickable { editing = ChargePlace("k" + System.currentTimeMillis(), "", "", null, null, 0.0) }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).border(1.5.dp, c.line2, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { LfIcon(LfIcons.Plus, c.accentInk, 18.dp) }
                        Column(Modifier.weight(1f)) {
                            Text("Add a charger", style = Type.label, color = c.accentInk)
                            Text("Work, cabin, a friend's place · ${ChargeLog.MAX_KNOWN - cfg.known.size} left · or from a charging session", style = Type.tiny, color = c.muted)
                        }
                    }
                }
            }

            // Public charging
            SheetLabel("Other chargers")
            Text("An estimate for charging anywhere else. Leave empty if you don't know.", style = Type.tiny, color = c.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PriceBox(Modifier.weight(1f), "Normal (AC)", ac, cur) { ac = it }
                PriceBox(Modifier.weight(1f), "Fast (DC)", dc, cur) { dc = it }
            }

            // Currency
            SheetLabel("Currency")
            (ChargeLog.CURRENCIES + cfg.currency).distinct().chunked(5).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    line.forEach { opt ->
                        val sel = cur == opt
                        Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(if (sel) c.accent else c.card)
                            .border(1.dp, if (sel) c.accent else c.line, RoundedCornerShape(14.dp)).clickable { cur = opt }, contentAlignment = Alignment.Center) {
                            Text(opt, style = Type.label, color = if (sel) c.onAccent else c.text)
                        }
                    }
                    repeat(5 - line.size) { Box(Modifier.weight(1f)) }
                }
            }

            no.lionflow.app.ui.components.PrimaryButton("Save", Modifier.fillMaxWidth().padding(top = 6.dp)) { save() }
        }
    }
    editing?.let { p -> PlaceEditor(p, ui) { editing = null } }
}

@Composable
private fun SheetLabel(text: String) {
    val c = LocalLf.current
    Text(text.uppercase(), style = Type.tiny.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp), color = c.muted, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun PlaceRow(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color,
                     title: String, p: ChargePlace?, currency: String, onClick: () -> Unit) {
    val c = LocalLf.current
    val set = p != null && p.lat != null
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(bg), contentAlignment = Alignment.Center) { LfIcon(icon, tint, 20.dp) }
        Column(Modifier.weight(1f)) {
            Text(title.ifBlank { "Charger" }, style = Type.label, color = c.text)
            Text(if (set) p!!.address.ifBlank { "Saved from a charging session" } else "Not set — tap to add", style = Type.tiny, color = if (set) c.muted else c.accentInk, maxLines = 1)
        }
        if (set && p!!.price >= 0) Box(Modifier.clip(RoundedCornerShape(10.dp)).background(c.raised).padding(horizontal = 10.dp, vertical = 5.dp)) {
            Text(if (p.price == 0.0) "Free" else "${p.price} $currency/kWh", style = Type.tiny.copy(fontWeight = FontWeight.SemiBold), color = c.text)
        }
        LfIcon(LfIcons.Chevron, c.muted, 16.dp)
    }
}

@Composable
private fun PriceBox(modifier: Modifier, label: String, value: String, currency: String, onChange: (String) -> Unit) {
    val c = LocalLf.current
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(c.card).border(1.dp, c.line, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(label, style = Type.tiny, color = c.muted)
        Row(verticalAlignment = Alignment.Bottom) {
            androidx.compose.foundation.text.BasicTextField(
                value = value,
                onValueChange = { onChange(it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(6)) },
                singleLine = true,
                textStyle = Type.display.copy(fontSize = 24.sp, color = c.text),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accentInk),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                decorationBox = { inner -> Box { if (value.isEmpty()) Text("0.00", style = Type.display.copy(fontSize = 24.sp), color = c.line2); inner() } },
            )
            Text("$currency/kWh", style = Type.tiny, color = c.muted, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}

@Composable
private fun PlaceEditor(p: ChargePlace, ui: UiState, onClose: () -> Unit) {
    val c = LocalLf.current
    val scope = rememberCoroutineScope()
    val isHome = p.id == "home"
    var name by remember { mutableStateOf(p.name) }
    var address by remember { mutableStateOf(p.address) }
    // EV Remote: empty = no price (stored as −1), 0 = free.
    var price by remember { mutableStateOf(if (p.price >= 0 && p.lat != null) p.price.toString() else "") }
    var lat by remember { mutableStateOf(p.lat) }
    var lon by remember { mutableStateOf(p.lon) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val colors = fieldColors()
    val carLat = ui.status?.lat; val carLon = ui.status?.lon

    fun store(la: Double?, lo: Double?) {
        val cfg = ChargeLog.places.value
        val np = p.copy(name = if (isHome) "Home" else name.trim().ifBlank { "Charger" }, address = address.trim(), lat = la, lon = lo,
            price = price.replace(',', '.').toDoubleOrNull() ?: -1.0)
        ChargeLog.savePlaces(if (isHome) cfg.copy(home = np) else cfg.copy(known = (cfg.known.filter { it.id != p.id } + np).take(ChargeLog.MAX_KNOWN)))
        onClose()
    }

    AlertDialog(
        onDismissRequest = onClose, containerColor = c.card,
        title = { Text(if (isHome) "Home" else if (p.name.isBlank()) "Add charger" else p.name, color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isHome) OutlinedTextField(modifier = Modifier.fillMaxWidth(), value = name, onValueChange = { name = it.take(30) }, singleLine = true, colors = colors, label = { Text("Name (e.g. Work, Cabin)") })
                OutlinedTextField(modifier = Modifier.fillMaxWidth(), value = address, onValueChange = { address = it.take(120); lat = null; lon = null }, singleLine = true, colors = colors, label = { Text("Address") })
                if (carLat != null && carLon != null) Text("Use the car's current location", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = c.accentInk,
                    modifier = Modifier.clickable {
                        lat = carLat; lon = carLon; status = "Using the car's location"
                        scope.launch { try { ChargeLog.reverseGeocode(carLat, carLon)?.let { address = it; lat = carLat; lon = carLon } } catch (_: Exception) { } }
                    }.padding(vertical = 4.dp))
                OutlinedTextField(modifier = Modifier.fillMaxWidth(), value = price, onValueChange = { price = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(6) }, singleLine = true, colors = colors,
                    label = { Text("Price per kWh (empty = no price, 0 = free)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text("Sessions within ${(if (isHome) ChargeLog.HOME_RADIUS_M else ChargeLog.PLACE_RADIUS_M).toInt()} m of this spot count as this place.", style = Type.tiny, color = c.muted)
                status?.let { Text(it, style = Type.tiny, color = c.text2) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (lat != null && lon != null) store(lat, lon)
                else if (address.isBlank()) status = "Enter an address or use the car's location"
                else {
                    busy = true; status = "Finding the address…"
                    scope.launch {
                        val r = try { ChargeLog.geocode(address) } catch (_: Exception) { null }
                        busy = false
                        if (r == null) status = "Couldn't find that address. Try adding the town, or use the car's location."
                        else store(r.first, r.second)
                    }
                }
            }) { Text(if (busy) "Saving…" else "Save", color = c.accentInk) }
        },
        dismissButton = {
            Row {
                if (!isHome && p.name.isNotBlank()) TextButton(onClick = {
                    val cfg = ChargeLog.places.value; ChargeLog.savePlaces(cfg.copy(known = cfg.known.filter { it.id != p.id })); onClose()
                }) { Text("Remove", color = c.danger) }
                TextButton(onClick = onClose) { Text("Cancel", color = c.muted) }
            }
        },
    )
}

@Composable
private fun fieldColors() = LocalLf.current.let { c ->
    OutlinedTextFieldDefaults.colors(
        focusedTextColor = c.text, unfocusedTextColor = c.text, focusedBorderColor = c.accentInk, unfocusedBorderColor = c.line2,
        focusedLabelColor = c.accentInk, unfocusedLabelColor = c.muted, cursorColor = c.accentInk,
    )
}


/** Registered charging costs per period (sessions with a known price). Weeks start on Monday. */
@Composable
private fun CostCard(sessions: List<ChargeSession>, cfg: PlacesConfig) {
    val c = LocalLf.current
    if (sessions.isEmpty()) return
    var chart by remember { mutableStateOf(false) }
    val periods = calendarPeriods(sessions)
    LfCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Charging costs", style = Type.label, color = c.text, modifier = Modifier.weight(1f))
            ChartButton { chart = true }
        }
        periods.forEachIndexed { i, (label, from, to) ->
            if (i > 0) Divider()
            val inP = sessions.filter { it.start in from until to }
            val kwhSum = inP.sumOf { it.kwh }
            val priced = inP.map { it to ChargeLog.match(it, cfg).price }
            val cost = priced.sumOf { (s, p) -> s.kwh * (p ?: 0.0) }
            val unpriced = priced.count { it.second == null }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = Type.body, color = c.text)
                    Text(kwh(kwhSum) + if (unpriced > 0) " · $unpriced without price" else "", style = Type.tiny, color = c.muted)
                }
                Text(if (inP.isEmpty() || unpriced == inP.size) "—" else money(cost, cfg.currency), style = Type.stat.copy(fontSize = 18.sp), color = c.text)
            }
        }
    }
    if (chart) ChargeChartSheet(sessions, cfg, cost = true, byPlace = false, weekly = false) { chart = false }
}

// ---------------------------------------------------------------------------------------------
// EV Remote: shared periods and the charts sheet.

/** Start of a calendar week (Monday), month or year, [back] of them ago (negative = ahead). */
private fun periodStart(field: Int, back: Int): Long = java.util.Calendar.getInstance().apply {
    firstDayOfWeek = java.util.Calendar.MONDAY
    set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    when (field) {
        java.util.Calendar.WEEK_OF_YEAR -> set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.MONDAY)
        java.util.Calendar.MONTH -> set(java.util.Calendar.DAY_OF_MONTH, 1)
        java.util.Calendar.YEAR -> set(java.util.Calendar.DAY_OF_YEAR, 1)
    }
    add(field, -back)
}.timeInMillis

/** This week, last week, this month, last month, this year (and last year when it has sessions). */
private fun calendarPeriods(sessions: List<ChargeSession>): List<Triple<String, Long, Long>> {
    val W = java.util.Calendar.WEEK_OF_YEAR; val M = java.util.Calendar.MONTH; val Y = java.util.Calendar.YEAR
    val far = Long.MAX_VALUE
    val list = mutableListOf(
        Triple("This week", periodStart(W, 0), far), Triple("Last week", periodStart(W, 1), periodStart(W, 0)),
        Triple("This month", periodStart(M, 0), far), Triple("Last month", periodStart(M, 1), periodStart(M, 0)),
        Triple("This year", periodStart(Y, 0), far),
    )
    if (sessions.any { it.start in periodStart(Y, 1) until periodStart(Y, 0) }) list += Triple("Last year", periodStart(Y, 1), periodStart(Y, 0))
    return list
}

@Composable
private fun ChartButton(onClick: () -> Unit) {
    val c = LocalLf.current
    Box(Modifier.size(34.dp).clip(CircleShape).background(c.raised).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        LfIcon(LfIcons.Chart, c.text2, 18.dp)
    }
}

@Composable
private fun PickChip(label: String, sel: Boolean, dot: androidx.compose.ui.graphics.Color? = null, onClick: () -> Unit) {
    val c = LocalLf.current
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel) c.accent else c.raised).clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        dot?.let { Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(it)) }
        Text(label, style = Type.tiny.copy(fontWeight = FontWeight.SemiBold), color = if (sel) c.onAccent else c.text2, maxLines = 1)
    }
}

/** Bar colour per place: home yellow, other saved places from a fixed set, the rest grey. */
@Composable
private fun placeColors(all: List<Pair<ChargeSession, no.lionflow.app.model.PlaceMatch>>): Map<String, androidx.compose.ui.graphics.Color> {
    // Ranked by all-time kWh, so a place keeps its colour whatever the period.
    val keys = all.groupBy { placeKey(it.second) }.map { (k, v) -> k to v.sumOf { it.first.kwh } }.sortedByDescending { it.second }.map { it.first }
    val c = LocalLf.current
    val set = listOf(0xFF4C8DF6, 0xFF3FB68B, 0xFFA57CF0, 0xFFF08A4B, 0xFF2EB8C4, 0xFFE0609A, 0xFF8FA83A, 0xFFB88A5A)
        .map { androidx.compose.ui.graphics.Color(it) }
    var i = 0
    return keys.associateWith { k -> when (k) { "Home" -> c.accent; "Other places" -> c.muted; else -> set[i++ % set.size] } }
}

/**
 * Charging per week or month as bars: total, or stacked by place; kWh or cost.
 * Tap a bar to see that week or month per place; tap a place to show only it.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ChargeChartSheet(sessions: List<ChargeSession>, cfg: PlacesConfig, cost: Boolean, byPlace: Boolean, weekly: Boolean, onClose: () -> Unit) {
    val c = LocalLf.current
    val spans = listOf("8 weeks" to 8, "16 weeks" to 16, "6 months" to 6, "12 months" to 12, "24 months" to 24)
    var span by remember { mutableStateOf(if (weekly) 0 else 2) }
    var showCost by remember { mutableStateOf(cost) }
    var split by remember { mutableStateOf(byPlace) }
    var only by remember { mutableStateOf<String?>(null) }
    val isWeek = span < 2
    val n = spans[span].second
    val field = if (isWeek) java.util.Calendar.WEEK_OF_YEAR else java.util.Calendar.MONTH
    var picked by remember(span) { mutableStateOf(n - 1) }

    val matched = remember(sessions, cfg) { sessions.map { it to ChargeLog.match(it, cfg) } }
    // Oldest first; the last bar is the current week or month.
    val buckets = (n - 1 downTo 0).map { back ->
        val from = periodStart(field, back)
        val to = if (back == 0) Long.MAX_VALUE else periodStart(field, back - 1)
        from to matched.filter { it.first.start in from until to }
    }
    fun value(m: Pair<ChargeSession, no.lionflow.app.model.PlaceMatch>) = if (showCost) m.first.kwh * (m.second.price ?: 0.0) else m.first.kwh
    val keys = buckets.flatMap { it.second }.groupBy { placeKey(it.second) }
        .map { (k, v) -> k to v.sumOf { value(it) } }.sortedByDescending { it.second }.map { it.first }
    val colors = placeColors(matched)
    val shownKeys = only?.let { listOf(it) } ?: keys
    // Per bar: list of (place, value), in the stacking order.
    val bars = buckets.map { (_, list) ->
        val byKey = list.groupBy { placeKey(it.second) }.mapValues { e -> e.value.sumOf { value(it) } }
        if (split || only != null) shownKeys.map { it to (byKey[it] ?: 0.0) } else listOf("" to byKey.values.sum())
    }
    val top = niceMax(bars.maxOfOrNull { b -> b.sumOf { it.second } } ?: 0.0)
    val labelFmt = SimpleDateFormat(if (isWeek) "d MMM" else "MMM", no.lionflow.app.ui.l10n.L10n.locale)

    val sheet = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onClose, sheetState = sheet, containerColor = c.bg,
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 4.dp).size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(c.line2)) },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Charging charts", style = Type.display.copy(fontSize = 24.sp), color = c.text, modifier = Modifier.weight(1f))
                Box(Modifier.size(36.dp).clip(CircleShape).background(c.raised).clickable(onClick = onClose), contentAlignment = Alignment.Center) { LfIcon(LfIcons.Close, c.text2, 18.dp) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                spans.forEachIndexed { i, (l, _) -> PickChip(l, span == i) { span = i } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PickChip("kWh", !showCost) { showCost = false }
                PickChip("Cost", showCost) { showCost = true }
                Spacer(Modifier.width(10.dp))
                PickChip("Total", !split) { split = false }
                PickChip("By place", split) { split = true }
            }

            // ---- bars ----
            val chartH = 180.dp
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.card).border(1.dp, c.line, RoundedCornerShape(22.dp)).padding(14.dp)) {
                Text(if (showCost) cfg.currency else "kWh", style = Type.tiny, color = c.muted, modifier = Modifier.padding(bottom = 4.dp))
                Row {
                    Column(Modifier.width(34.dp).height(chartH), verticalArrangement = Arrangement.SpaceBetween) {
                        Text(axis(top), style = Type.tiny, color = c.muted)
                        Text(axis(top / 2), style = Type.tiny, color = c.muted)
                        Text("0", style = Type.tiny, color = c.muted)
                    }
                    Box(Modifier.weight(1f).height(chartH)) {
                        Column(Modifier.matchParentSize(), verticalArrangement = Arrangement.SpaceBetween) {
                            repeat(3) { Box(Modifier.fillMaxWidth().height(1.dp).background(c.line)) }
                        }
                        Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.spacedBy(if (n > 12) 3.dp else 6.dp), verticalAlignment = Alignment.Bottom) {
                            bars.forEachIndexed { i, segs ->
                                Column(Modifier.weight(1f).height(chartH).clip(RoundedCornerShape(6.dp))
                                    .background(if (i == picked) c.raised else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable { picked = i }, verticalArrangement = Arrangement.Bottom) {
                                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))) {
                                        segs.asReversed().forEach { (k, v) ->
                                            if (v > 0 && top > 0) Box(Modifier.fillMaxWidth().height(chartH * (v / top).toFloat())
                                                .background(if (k.isEmpty()) c.accent else colors[k] ?: c.muted))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // x labels: at most ~6, always the picked one
                val step = maxOf(1, (n + 5) / 6)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Spacer(Modifier.width(34.dp))
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(if (n > 12) 3.dp else 6.dp)) {
                        buckets.forEachIndexed { i, (from, _) ->
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                if ((n - 1 - i) % step == 0)
                                    Text(labelFmt.format(Date(from)), style = Type.tiny.copy(fontWeight = if (i == picked) FontWeight.SemiBold else FontWeight.Normal),
                                        color = if (i == picked) c.text else c.muted, maxLines = 1, softWrap = false,
                                        modifier = Modifier.wrapContentWidth(unbounded = true))
                            }
                        }
                    }
                }
            }

            // ---- places (legend + filter) ----
            if (keys.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PickChip("All places", only == null) { only = null }
                keys.forEach { k -> PickChip(k, only == k, colors[k]) { only = if (only == k) null else k } }
            }

            // ---- picked week / month ----
            val (pFrom, pList) = buckets[picked]
            val pShown = only?.let { o -> pList.filter { placeKey(it.second) == o } } ?: pList
            val title = if (isWeek) "Week of " + SimpleDateFormat("d MMM", no.lionflow.app.ui.l10n.L10n.locale).format(Date(pFrom))
                else SimpleDateFormat("LLLL yyyy", no.lionflow.app.ui.l10n.L10n.locale).format(Date(pFrom)).replaceFirstChar { it.uppercase() }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.card).border(1.dp, c.line, RoundedCornerShape(22.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = Type.small, color = c.muted)
                        Text(kwh(pShown.sumOf { it.first.kwh }), style = Type.display.copy(fontSize = 28.sp, fontWeight = FontWeight.SemiBold), color = c.text)
                    }
                    val priced = pShown.filter { it.second.price != null }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(nSessions(pShown.size), style = Type.small, color = c.muted)
                        if (priced.isNotEmpty()) Text("≈ " + money(priced.sumOf { it.first.kwh * (it.second.price ?: 0.0) }, cfg.currency), style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                    }
                }
                val rows = pShown.groupBy { placeKey(it.second) }.map { (k, v) -> Triple(k, v, v.sumOf { it.first.kwh }) }.sortedByDescending { it.third }
                if (rows.isEmpty()) Text("No charging in this period.", style = Type.small, color = c.muted)
                rows.forEach { (k, v, sum) ->
                    Divider()
                    val priced = v.filter { it.second.price != null }
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.padding(end = 10.dp).size(10.dp).clip(CircleShape).background(colors[k] ?: c.muted))
                        Column(Modifier.weight(1f)) {
                            Text(k, style = Type.body, color = c.text)
                            Text(nSessions(v.size) + if (priced.isNotEmpty()) " · ≈ ${money(priced.sumOf { it.first.kwh * (it.second.price ?: 0.0) }, cfg.currency)}" else "", style = Type.tiny, color = c.muted)
                        }
                        Text(kwh(sum), style = Type.stat.copy(fontSize = 18.sp), color = c.text)
                    }
                }
            }

            // ---- whole span ----
            val all = buckets.flatMap { it.second }.let { l -> only?.let { o -> l.filter { placeKey(it.second) == o } } ?: l }
            val allKwh = all.sumOf { it.first.kwh }
            val allPriced = all.filter { it.second.price != null }
            Text(
                "${spans[span].first}: ${kwh(allKwh)} in ${all.size} sessions · ${kwh(allKwh / n)} per ${if (isWeek) "week" else "month"} on average" +
                    if (allPriced.isNotEmpty()) " · ≈ ${money(allPriced.sumOf { it.first.kwh * (it.second.price ?: 0.0) }, cfg.currency)}" else "",
                style = Type.small, color = c.text2,
            )
            if (showCost && allPriced.size < all.size) Text("${all.size - allPriced.size} sessions have no price and count as 0. Add prices under Places & prices.", style = Type.tiny, color = c.muted)
            Text("Tap a bar to see that ${if (isWeek) "week" else "month"} by place. Tap a place to show only it.", style = Type.tiny, color = c.muted)
        }
    }
}

/** A round top for the chart axis: 1, 2, 2.5 or 5 × 10ⁿ. */
private fun niceMax(v: Double): Double {
    if (v <= 0) return 0.0
    val p = Math.pow(10.0, Math.floor(Math.log10(v)))
    return listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * p }.first { it >= v }
}

private fun axis(v: Double) = if (v <= 0) "0" else String.format(Locale.US, if (v != Math.floor(v)) "%.1f" else "%.0f", v)
