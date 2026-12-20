package studio.laureltrim.presentation

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import org.json.JSONObject
import studio.laureltrim.contract.*
import studio.laureltrim.domain.SalonRules

private data class DeskTile(
    val title: String,
    val subtitle: String,
    val glyph: SalonGlyphType,
    val accent: Boolean = false,
    val route: String
)

@Composable fun DeskHome(go:(String)->Unit) {
    val s=LocalScreen.current
    val staff=s.identity.child("staff")
    val today=LocalDate.now(s.zone)
    val todayInput=remember(today) { obj("from" to today.toString(),"to" to today.toString()) }
    val dateLabel=remember(today) { today.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ROOT)) }
    val code=staff.str("employee_code")
    val eyebrow=if(code.isNotBlank()) "$code · $dateLabel" else dateLabel

    StaggeredEntrance(0) {
        Hero(
            eyebrow = eyebrow,
            title = "Welcome, " + staff.str("name").substringBefore(' '),
            detail = s.identity.rows("roles").joinToString { it.str("title") },
            emblem = { BrandLogo(size = BrandLogoSize.MEDIUM, contentDescription = null) }
        )
    }

    StaggeredEntrance(1) {
        Remote("visits", todayInput) { d ->
            val visits = d.rows("visits")
            val activeCount = visits.count { it.str("status") in setOf("confirmed", "checked_in", "in_progress") }
            val completedCount = visits.count { it.str("status") == "completed" }
            if (s.can("finance.read")) {
                Remote("report", todayInput) { r ->
                    val lowStock = r.optInt("low_stock")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard(
                            label = "Bookings",
                            value = visits.size.toString(),
                            glyph = SalonGlyphType.BOOKINGS,
                            subtitle = "$activeCount active",
                            onClick = { go("calendar") },
                            modifier = Modifier.weight(1f)
                        )
                        StatCard(
                            label = "Revenue",
                            value = SalonRules.money(r.str("revenue"), s.currency),
                            glyph = SalonGlyphType.WALLET,
                            subtitle = "${r.str("completed")} done",
                            highlight = true,
                            onClick = { go("reports") },
                            modifier = Modifier.weight(1f)
                        )
                        StatCard(
                            label = "Stock",
                            value = lowStock.toString(),
                            glyph = SalonGlyphType.ALERT,
                            subtitle = if (lowStock == 1) "1 alert" else "alerts",
                            highlight = lowStock > 0,
                            onClick = { go("stock") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                Remote("shift") { shiftData ->
                    val clockedIn = shiftData.optBoolean("clocked_in")
                    val shiftToday = shiftData.rows("schedules").firstOrNull {
                        it.str("employee_id") == s.staffId && it.optInt("weekday") == today.dayOfWeek.value
                    }
                    val shiftHours = shiftToday?.let {
                        SalonRules.formatShiftTime(it.str("opens")) + "–" + SalonRules.formatShiftTime(it.str("closes"))
                    } ?: "Tap to view"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard(
                            label = "Bookings",
                            value = visits.size.toString(),
                            glyph = SalonGlyphType.BOOKINGS,
                            subtitle = "$activeCount active",
                            onClick = { go("calendar") },
                            modifier = Modifier.weight(1f)
                        )
                        StatCard(
                            label = "Completed",
                            value = completedCount.toString(),
                            glyph = SalonGlyphType.CHECK_IN,
                            subtitle = "Today",
                            onClick = { go("calendar") },
                            modifier = Modifier.weight(1f)
                        )
                        StatCard(
                            label = "My shift",
                            value = if (clockedIn) "On duty" else "Off duty",
                            glyph = SalonGlyphType.CLOCK,
                            subtitle = shiftHours,
                            highlight = clockedIn,
                            onClick = { go("shift") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    val tiles = remember(s.identity) {
        buildList {
            if (s.can("schedule.manage")) {
                add(DeskTile("New Booking", "Schedule or walk-in", SalonGlyphType.BOOK_PLUS, accent = true, route = "book/any/self/new"))
            }
            add(DeskTile("Calendar", "Check in & queue", SalonGlyphType.CHECK_IN, route = "calendar"))
            if (s.can("crm.read") || s.can("crm.manage")) {
                add(DeskTile("Customers", "Client profiles & CRM", SalonGlyphType.CLIENT_PLUS, route = "people"))
            }
            if (s.can("inventory.read") || s.can("inventory.manage")) {
                add(DeskTile("Inventory", "Stock & supplies", SalonGlyphType.INVENTORY, route = "stock"))
            }
            if (s.can("finance.read")) {
                add(DeskTile("Reports", "Daily & monthly BDT", SalonGlyphType.REPORTS, route = "reports"))
            }
            add(DeskTile("My Shift", "Clock in & schedule", SalonGlyphType.CLOCK, route = "shift"))
        }.take(4)
    }

    StaggeredEntrance(2) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Section("Quick actions")
            tiles.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { tile ->
                        QuickActionTile(
                            title = tile.title,
                            subtitle = tile.subtitle,
                            glyph = tile.glyph,
                            accent = tile.accent,
                            onClick = { go(tile.route) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    var filterIndex by rememberSaveable { mutableIntStateOf(0) }
    StaggeredEntrance(3) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Section("Upcoming Bookings")
                TextButton(onClick = { go("calendar") }) { Text("View all") }
            }
            SegmentedToggle(
                options = listOf("Upcoming", "All today"),
                selectedIndex = filterIndex,
                onSelect = { filterIndex = it }
            )
            Remote("visits", todayInput) { d ->
                val visits = d.rows("visits")
                val shown = if (filterIndex == 0) {
                    visits.filter { it.str("status") in setOf("confirmed", "checked_in", "in_progress") }
                } else {
                    visits
                }
                if (shown.isEmpty()) {
                    TactileCard {
                        Empty(if (filterIndex == 0) "No upcoming appointments remaining today." else "No appointments scheduled for today.")
                    }
                }
                shown.take(6).forEach { v ->
                    val status = v.str("status")
                    val activeVisit = status == "checked_in" || status == "in_progress"
                    TactileCard(
                        onClick = { go("calendar") },
                        active = activeVisit,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(
                                Modifier.width(56.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    SalonRules.time(v.str("starts_at"), s.zone, "HH:mm"),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = if (activeVisit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    SalonRules.label(status),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (activeVisit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Box(
                                Modifier
                                    .width(2.dp)
                                    .height(44.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(
                                        if (activeVisit) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                    )
                            )
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    v.str("customer"),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    v.str("service"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                VisitProgressStepper(status = status, compact = true)
                            }
                            SalonGlyph(
                                SalonGlyphType.CHEVRON,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    StaggeredEntrance(4) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.can("finance.read")) {
                Remote("report", todayInput) { r ->
                    TactileCard(onClick = { go("reports") }) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Detail("Revenue overview")
                            Text("Reports ›", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        Text("This month · " + SalonRules.money(r.str("current_month_revenue"), s.currency))
                        Text(
                            "Total revenue · " + SalonRules.money(r.str("lifetime_revenue"), s.currency),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            Remote("shift") { data ->
                TactileCard(onClick = { go("shift") }) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Detail("Your shift", if (data.optBoolean("clocked_in")) "Clocked in" else "Clocked out")
                        Text("Attendance ›", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    data.rows("schedules").filter { it.str("employee_id") == s.staffId && it.optInt("weekday") == today.dayOfWeek.value }.forEach {
                        Text(
                            SalonRules.formatShiftTime(it.str("opens")) + " – " + SalonRules.formatShiftTime(it.str("closes")),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(72.dp))
        }
    }
}
private data class ToolEntry(
    val title: String,
    val subtitle: String,
    val glyph: SalonGlyphType,
    val route: String,
    val badge: String? = null
)

@Composable
fun Tools(go: (String) -> Unit) {
    val s = LocalScreen.current
    val isDark = LocalSalonDarkTheme.current
    val inboxBadge = SalonRules.unreadBadgeText(s.unreadCount)
    val entries = buildList {
        if (s.can("staff.manage")) add(ToolEntry("Team directory", "Staff, weekly shifts & roles", SalonGlyphType.STAFF, "team"))
        if (s.can("catalog.manage")) add(ToolEntry("Services", "Pricing, durations & skills", SalonGlyphType.BOOKINGS, "services"))
        if (s.can("plans.manage")) add(ToolEntry("Memberships, offers & rewards", "Tiers, promo codes & loyalty", SalonGlyphType.CALENDAR, "plans"))
        if (s.can("stock.manage")) add(ToolEntry("Stockroom", "Products, suppliers & movements", SalonGlyphType.INVENTORY, "stock"))
        if (s.can("finance.read") || s.can("finance.write")) add(ToolEntry("Financial reports", "Revenue, payroll & expenses", SalonGlyphType.REPORTS, "reports"))
        if (s.can("crm.manage") || s.can("schedule.manage")) add(ToolEntry("Customer directory", "Client profiles & booking history", SalonGlyphType.CLIENT_PLUS, "people"))
        if (s.can("cash.collect") || s.can("finance.read")) add(ToolEntry("Payments & receipts", "Invoices, cash & PDF receipts", SalonGlyphType.WALLET, "wallet"))
        add(ToolEntry("Inbox & support", "Alerts & staff notifications", SalonGlyphType.BOOKINGS, "inbox", badge = inboxBadge))
        add(ToolEntry("My shift", "Clock in, attendance & leave", SalonGlyphType.CLOCK, "shift"))
    }
    Section("Salon operations")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        entries.forEach { entry ->
            TactileCard(
                onClick = { go(entry.route) },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.16f else 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        SalonGlyph(entry.glyph, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(entry.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(entry.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!entry.badge.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary
                        ) {
                            Text(
                                entry.badge,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                    SalonGlyph(
                        SalonGlyphType.CHEVRON,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
@Composable
fun Shift() {
    val s = LocalScreen.current; val model = LocalModel.current
    val isDark = LocalSalonDarkTheme.current
    val today = LocalDate.now(s.zone)
    val staff = s.identity.child("staff")
    var page by rememberSaveable { mutableIntStateOf(0) }
    var confirmClockOut by remember { mutableStateOf(false) }

    val emerald = if (isDark) Color(0xFF2E9E6B) else Color(0xFF1E7E52)
    val goldAccent = if (isDark) ChampagneGold else AntiqueBronze
    val crimson = if (isDark) Color(0xFFE06C75) else Color(0xFFB3261E)

    Section("My shift")
    Remote("shift", obj("page" to page)) { d ->
        val inside = d.optBoolean("clocked_in")
        val logs = d.rows("attendance")
        val activeLog = logs.firstOrNull { it.str("employee_id") == s.staffId && it.str("clock_out").isBlank() }
        val mySchedules = d.rows("schedules").filter { it.str("employee_id") == s.staffId }
            .sortedWith(compareBy<JSONObject> { it.optInt("weekday") }.thenBy { it.str("opens") })
        val todayShift = mySchedules.firstOrNull { it.optInt("weekday") == today.dayOfWeek.value }

        StaggeredEntrance(0) {
            TactileCard(active = inside, contentPadding = PaddingValues(16.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        staff.str("name").ifBlank { "My shift" },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (inside) emerald.copy(alpha = if (isDark) 0.18f else 0.12f) else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (inside) emerald.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                        )
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (inside) emerald else MaterialTheme.colorScheme.onSurfaceVariant)
                            )
                            Text(
                                text = if (inside) "Clocked in" else "Off shift",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (inside) emerald else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (inside && activeLog != null && activeLog.str("clock_in").isNotBlank()) {
                    Text(
                        "On shift since " + SalonRules.time(activeLog.str("clock_in"), s.zone, "HH:mm"),
                        style = MaterialTheme.typography.bodySmall,
                        color = emerald
                    )
                }

                Text(
                    text = if (todayShift != null) {
                        "Today’s shift · " + SalonRules.formatShiftTime(todayShift.str("opens")) + " – " + SalonRules.formatShiftTime(todayShift.str("closes"))
                    } else {
                        "No shift scheduled today"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(2.dp))
                if (inside) {
                    Primary("Clock out", modifier = Modifier.fillMaxWidth()) { confirmClockOut = true }
                } else {
                    Primary("Clock in", modifier = Modifier.fillMaxWidth()) {
                        model.command("clock", obj("direction" to "in"))
                    }
                }
            }
        }

        if (confirmClockOut) {
            AlertDialog(
                onDismissRequest = { if (!s.busy) confirmClockOut = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                title = { Text("Clock out") },
                text = { Text("End your active shift now? You can clock back in later if needed.") },
                confirmButton = {
                    Button(
                        enabled = !s.busy,
                        onClick = {
                            model.command("clock", obj("direction" to "out")) { confirmClockOut = false }
                        }
                    ) { Text("Clock out") }
                },
                dismissButton = {
                    TextButton(enabled = !s.busy, onClick = { confirmClockOut = false }) { Text("Cancel") }
                }
            )
        }

        StaggeredEntrance(1) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Section("This month")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard(
                        label = "Completed",
                        value = d.str("month_completed").ifBlank { "0" },
                        glyph = SalonGlyphType.CHECK_IN,
                        subtitle = "This month",
                        modifier = Modifier.weight(1f)
                    )
                    StatCard(
                        label = "Commission",
                        value = SalonRules.money(d.str("commission"), s.currency),
                        glyph = SalonGlyphType.WALLET,
                        subtitle = "This month",
                        highlight = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                val pay = staff.str("salary")
                if (pay.isNotBlank()) {
                    TactileCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Base salary", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Money(pay)
                        }
                    }
                }
            }
        }

        StaggeredEntrance(2) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Section("Upcoming assignments")
                Remote("visits", obj("from" to today.toString(), "own" to true)) { upcoming ->
                    val visits = upcoming.rows("visits")
                        .filter {
                            it.str("status") in listOf("confirmed", "pending", "checked_in", "in_progress") &&
                                java.time.Instant.parse(it.str("ends_at")).isAfter(java.time.Instant.now())
                        }
                        .take(5)
                    if (visits.isEmpty()) {
                        TactileCard { Empty("No upcoming assignments.") }
                    } else {
                        visits.forEach { v ->
                            val status = v.str("status")
                            val activeVisit = status == "checked_in" || status == "in_progress"
                            TactileCard(
                                active = activeVisit,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(Modifier.width(56.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            SalonRules.time(v.str("starts_at"), s.zone, "HH:mm"),
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = if (activeVisit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            SalonRules.time(v.str("starts_at"), s.zone, "d MMM"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Box(
                                        Modifier
                                            .width(2.dp)
                                            .height(42.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(
                                                if (activeVisit) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                            )
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(v.str("service"), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            v.str("customer") + " · " + SalonRules.label(status),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        VisitProgressStepper(status = status, compact = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        StaggeredEntrance(3) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Section("Working schedule")
                TactileCard {
                    if (mySchedules.isEmpty()) {
                        Empty("No weekly schedule configured.")
                    } else {
                        mySchedules.forEach { w ->
                            val dayName = DayOfWeek.of(w.optInt("weekday")).name.lowercase(Locale.ROOT)
                                .replaceFirstChar(Char::uppercase)
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(dayName, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    SalonRules.formatShiftTime(w.str("opens")) + " – " + SalonRules.formatShiftTime(w.str("closes")),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                Section("Attendance")
                if (logs.isEmpty()) {
                    TactileCard { Empty("No time entries yet.") }
                } else {
                    logs.forEach { a ->
                        TactileCard {
                            val clockOut = a.str("clock_out").takeIf { it.isNotBlank() }?.let { SalonRules.time(it, s.zone) } ?: "Active"
                            Detail(a.str("name"), SalonRules.time(a.str("clock_in"), s.zone) + " – " + clockOut)
                            if (s.can("attendance.manage")) {
                                EditAction(
                                    "Correct time entry",
                                    "attendance_edit",
                                    listOf(
                                        Field("clock_in", "Clock in", a.str("clock_in"), "instant"),
                                        Field("clock_out", "Clock out", a.str("clock_out"), "instant", required = false)
                                    ),
                                    obj("id" to a.str("id"))
                                )
                            }
                        }
                    }
                }
            }
        }

        val leaves = d.rows("leave")
        StaggeredEntrance(4) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Section("Leave")
                EditAction(
                    label = "Request leave",
                    action = "leave",
                    fields = listOf(
                        Field("starts", "First day", type = "date"),
                        Field("ends", "Last day", type = "date"),
                        Field("reason", "Reason")
                    ),
                    trigger = { onClick ->
                        GoldOutlinedAction("Request leave", modifier = Modifier.fillMaxWidth(), click = onClick)
                    }
                )
                if (leaves.isEmpty()) {
                    TactileCard { Empty("No leave requests.") }
                } else {
                    leaves.forEach { l ->
                        val lStatus = l.str("status").lowercase(Locale.ROOT)
                        val badgeColor = when (lStatus) {
                            "approved" -> emerald
                            "pending" -> goldAccent
                            else -> crimson
                        }
                        TactileCard(
                            modifier = Modifier.animateContentSize(SalonMotion.IntSizeSpring),
                            active = lStatus == "pending"
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(l.str("name"), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = badgeColor.copy(alpha = if (isDark) 0.18f else 0.12f),
                                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.50f))
                                ) {
                                    Text(
                                        SalonRules.label(lStatus),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = badgeColor
                                    )
                                }
                            }
                            Text(
                                l.str("starts") + " – " + l.str("ends"),
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(l.str("reason"), style = MaterialTheme.typography.bodyMedium)
                            if (s.can("attendance.manage") && lStatus == "pending") {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.weight(1f)) {
                                        EditAction(
                                            label = "Approve leave",
                                            action = "leave_decide",
                                            extra = obj("id" to l.str("id"), "status" to "approved"),
                                            trigger = { onClick ->
                                                Primary("Approve", modifier = Modifier.fillMaxWidth(), click = onClick)
                                            }
                                        )
                                    }
                                    Box(Modifier.weight(1f)) {
                                        EditAction(
                                            label = "Decline leave",
                                            action = "leave_decide",
                                            extra = obj("id" to l.str("id"), "status" to "declined"),
                                            trigger = { onClick ->
                                                DestructiveAction("Decline", modifier = Modifier.fillMaxWidth(), click = onClick)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Pager(page, maxOf(leaves.size, logs.size)) { page = it }
            }
        }
    }
}
@Composable
fun People(go: (String) -> Unit) {
    val m = LocalModel.current
    val s = LocalScreen.current
    val isDark = LocalSalonDarkTheme.current
    var query by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var inactivity by rememberSaveable { mutableStateOf("") }
    var tierFilter by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable(search, tierFilter, inactivity) { mutableIntStateOf(0) }
    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selectedCustomerIds by remember { mutableStateOf(emptySet<String>()) }
    var pendingSingleDelete by remember { mutableStateOf<JSONObject?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed == search) return@LaunchedEffect
        delay(280)
        search = trimmed
        page = 0
    }

    val peopleFilter = SalonRules.peopleFilter(
        search = search,
        page = page,
        tier = tierFilter,
        inactiveDays = inactivity
    )
    val peopleInput = peopleQueryJson(peopleFilter)

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(Modifier.weight(1f)) {
            Section("Customer CRM & Directory")
        }
        if (s.isOwner) {
            OwnerSelectToggle(active = selectMode) {
                selectMode = !selectMode
                if (!selectMode) selectedCustomerIds = emptySet()
            }
        }
    }
    SalonSearchField(
        value = query,
        onValueChange = { query = it },
        label = "Search customers",
        placeholder = "Name, phone, email or ID",
        onSearch = {
            search = query.trim()
            page = 0
        },
        onClear = {
            query = ""
            search = ""
            page = 0
        }
    )
    if (s.can("crm.manage")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Select("Tier", listOf(Choice("", "All Tiers"), Choice("REGULAR", "Regular"), Choice("PREMIUM", "Premium"), Choice("ELITE", "Elite")), tierFilter) {
                    tierFilter = it; page = 0
                }
            }
            Box(Modifier.weight(1f)) {
                Select("Activity", listOf(Choice("", "All Customers")) + listOf(30, 60, 90, 180).map { Choice(it.toString(), "Inactive $it d") }, inactivity) {
                    inactivity = it; page = 0
                }
            }
        }
        if (tierFilter.isNotBlank() || inactivity.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val activeSummary = buildList {
                    peopleFilter.tier?.let { add(SalonRules.label(it)) }
                    peopleFilter.inactiveDays?.let { add("Inactive $it d") }
                }.joinToString(" · ")
                Text(
                    "Filtering: $activeSummary",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    tierFilter = ""
                    inactivity = ""
                    page = 0
                }) {
                    Text("Reset filters", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        EditAction(
            label = "Add New Customer",
            action = "customer_create",
            fields = crmCustomerFields(),
            complete = {
                query = ""
                search = ""
                tierFilter = ""
                inactivity = ""
                page = 0
            }
        )
    } else if (s.can("schedule.manage")) {
        EditAction(
            label = "Add Walk-in Customer",
            action = "walk_in",
            fields = listOf(
                Field("name", "Customer Name"),
                Field("phone", "Phone number", type = "phone", required = false),
                Field("membership_tier", "Membership Tier", "REGULAR", type = "tier")
            ),
            complete = {
                query = ""
                search = ""
                page = 0
            }
        )
    }

    Remote(
        section = "people",
        input = peopleInput,
        keepPrevious = true,
        previousKey = peopleFilter.tier to peopleFilter.inactiveDays,
        showInFlightProgress = true
    ) { d ->
        val rawCustomers = d.rows("customers")
        val customers = rawCustomers.filter { peopleFilter.matchesTier(it.str("tier")) }
        val visibleIds = remember(customers) { customers.map { it.str("id") }.filter(String::isNotBlank).toSet() }
        LaunchedEffect(visibleIds) {
            val cleaned = selectedCustomerIds.intersect(visibleIds)
            if (cleaned != selectedCustomerIds) selectedCustomerIds = cleaned
        }

        if (s.isOwner && selectMode && customers.isNotEmpty()) {
            OwnerSelectionBar(
                selectedCount = selectedCustomerIds.size,
                selectAllLabel = "Select visible",
                onSelectAll = { selectedCustomerIds = visibleIds },
                onClear = { selectedCustomerIds = emptySet() },
                onDeleteSelected = { confirmBatchDelete = true }
            )
        }

        if (customers.isEmpty()) {
            val emptyMessage = if (peopleFilter.tier != null) {
                "No ${SalonRules.label(peopleFilter.tier)} customer profiles match the current filters."
            } else {
                "No matching customer profiles found."
            }
            TactileCard {
                Empty(emptyMessage)
                if (query.isNotBlank() || search.isNotBlank() || tierFilter.isNotBlank() || inactivity.isNotBlank()) {
                    Action("Reset filters") {
                        query = ""
                        search = ""
                        tierFilter = ""
                        inactivity = ""
                        page = 0
                    }
                }
            }
        }
        customers.forEach { c ->
            key(c.str("id")) {
                val id = c.str("id")
                val isSelected = s.isOwner && selectMode && id in selectedCustomerIds
                TactileCard(active = isSelected) {
                    val tier = c.str("tier").ifBlank { "REGULAR" }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (s.isOwner && selectMode) {
                            OwnerSelectionCheckbox(
                                checked = isSelected,
                                contentDescription = "Select ${c.str("display_name")}"
                            ) { checked ->
                                selectedCustomerIds = if (checked) selectedCustomerIds + id else selectedCustomerIds - id
                            }
                        }
                        PersonAvatar(c.str("display_name"), c.str("photo_path"), size = 44.dp, highlight = tier != "REGULAR")
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    c.str("display_name"),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f)
                                ) {
                                    Text(
                                        tier,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            val last = c.str("last_visit")
                            Text(
                                if (last.isBlank()) "No completed visits yet" else "Last visit · " + SalonRules.time(last, s.zone, "d MMM yyyy"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (s.can("crm.manage")) {
                        val contactInfo = listOf(c.str("phone"), c.str("email")).filter(String::isNotBlank).joinToString(" · ")
                        if (contactInfo.isNotBlank()) Text(contactInfo, style = MaterialTheme.typography.bodyMedium)
                        val location = listOf(c.str("billing_address"), c.str("billing_city")).filter(String::isNotBlank).joinToString(", ")
                        if (location.isNotBlank()) Text("Address · " + location, style = MaterialTheme.typography.bodySmall)
                        if (c.str("birthday").isNotBlank()) Text("Birthday · " + c.str("birthday"), style = MaterialTheme.typography.bodySmall)

                        Text(
                            "Visits: " + c.str("total_visits", "0") + " · Spent: " + SalonRules.money(c.str("total_spending"), s.currency) + " · Points: " + c.str("points", "0"),
                            style = MaterialTheme.typography.bodySmall
                        )

                        if (c.str("preferences").isNotBlank()) {
                            Text("Notes: " + c.str("preferences"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        EditAction("Edit Customer Profile", "customer_edit", crmCustomerFields(c), extra = obj("id" to id))
                        PhotoButton("customer", "customer_edit", id)
                        Action("Booking History") { go("history/" + id) }
                    }
                    if (s.can("schedule.manage")) Action("Book Appointment") { go("book/any/" + id + "/new") }
                    if (s.isOwner) {
                        DestructiveAction("Delete Customer", modifier = Modifier.fillMaxWidth()) {
                            pendingSingleDelete = c
                        }
                    }
                }
            }
        }
        Pager(page, rawCustomers.size) { page = it }

        if (s.isOwner) {
            pendingSingleDelete?.let { target ->
                val targetId = target.str("id")
                val targetName = target.str("display_name")
                val targetPhone = target.str("phone").ifBlank { "No phone on file" }
                val visits = target.str("total_visits", "0")
                OwnerDeleteConfirmDialog(
                    title = "Delete $targetName?",
                    body = "Phone: $targetPhone\nCompleted visits: $visits\n\nThis permanently deletes this customer profile, their appointments, payments, loyalty balance, memberships, and sign-in account. This action cannot be undone.",
                    confirmLabel = "Delete permanently",
                    onDismiss = { pendingSingleDelete = null },
                    onConfirm = {
                        m.command("customers_delete", deleteCustomersInput(listOf(targetId))) {
                            pendingSingleDelete = null
                            selectedCustomerIds = selectedCustomerIds - targetId
                        }
                    }
                )
            }
            if (confirmBatchDelete && selectedCustomerIds.isNotEmpty()) {
                val chosen = customers.filter { it.str("id") in selectedCustomerIds }
                val preview = SalonRules.selectionPreview(chosen.map { it.str("display_name") })
                val count = selectedCustomerIds.size
                OwnerDeleteConfirmDialog(
                    title = "Delete $count selected ${if (count == 1) "customer" else "customers"}?",
                    body = "Selected: $preview\n\nThis permanently deletes every selected customer profile along with their appointments, payments, loyalty points, memberships, and sign-in accounts. This action cannot be undone.",
                    confirmLabel = "Delete $count ${if (count == 1) "customer" else "customers"}",
                    onDismiss = { confirmBatchDelete = false },
                    onConfirm = {
                        val idsToDelete = selectedCustomerIds
                        m.command("customers_delete", deleteCustomersInput(idsToDelete)) {
                            confirmBatchDelete = false
                            selectedCustomerIds = emptySet()
                            selectMode = false
                        }
                    }
                )
            }
        }
    }
}
@Composable
fun Team() {
    val m = LocalModel.current
    val s = LocalScreen.current
    val isDark = LocalSalonDarkTheme.current
    var sectionTab by rememberSaveable { mutableIntStateOf(0) }
    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selectedEmployeeIds by remember { mutableStateOf(emptySet<String>()) }
    var pendingSingleDelete by remember { mutableStateOf<JSONObject?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(Modifier.weight(1f)) {
            Section("Team directory")
        }
        if (s.isOwner && (!s.can("roles.manage") || sectionTab == 0)) {
            OwnerSelectToggle(active = selectMode) {
                selectMode = !selectMode
                if (!selectMode) selectedEmployeeIds = emptySet()
            }
        }
    }
    Remote("team") { d ->
        val roles = d.rows("roles")
            .filter { it.str("code") != "owner" && (!it.optBoolean("privileged") || s.can("roles.manage")) }
            .map { Choice(it.str("code"), it.str("title")) }

        if (s.can("roles.manage")) {
            SegmentedToggle(
                options = listOf("Directory", "Permissions"),
                selectedIndex = sectionTab,
                onSelect = {
                    sectionTab = it
                    if (it != 0) {
                        selectMode = false
                        selectedEmployeeIds = emptySet()
                    }
                }
            )
        }

        if (!s.can("roles.manage") || sectionTab == 0) {
            EditAction(
                "Add employee",
                "staff_create",
                listOf(
                    Field("name", "Full name"),
                    Field("email", "Contact email", type = "email", required = false),
                    Field("phone", "Phone", type = "phone", required = false),
                    Field("designation", "Designation"),
                    Field("role", "Role", type = "choice", options = roles),
                    Field("password", "Initial password (10–128 characters)", type = "password"),
                    Field("salary", "Salary", "0", "number"),
                    Field("commission_pct", "Commission %", "0", "number")
                )
            )
            val team = d.rows("employees")
            val eligibleIds = remember(team, s.staffId) {
                team.filter { SalonRules.isDeletableStaff(it.str("id"), it.str("role"), s.staffId) }
                    .map { it.str("id") }
                    .toSet()
            }
            LaunchedEffect(eligibleIds) {
                val cleaned = selectedEmployeeIds.intersect(eligibleIds)
                if (cleaned != selectedEmployeeIds) selectedEmployeeIds = cleaned
            }

            if (s.isOwner && selectMode) {
                OwnerSelectionBar(
                    selectedCount = selectedEmployeeIds.size,
                    selectAllLabel = "Select eligible",
                    onSelectAll = { selectedEmployeeIds = eligibleIds },
                    onClear = { selectedEmployeeIds = emptySet() },
                    onDeleteSelected = { confirmBatchDelete = true }
                )
            }

            Remote("shift") { shiftData ->
                val schedulesByEmployee = shiftData.rows("schedules").groupBy { it.str("employee_id") }
                team.forEach { e ->
                    key(e.str("id")) {
                        val id = e.str("id")
                        val active = e.optBoolean("active")
                        val empSkills = e.strings("skills")
                        val roleTitle = SalonRules.label(e.str("role"))
                        val empSchedules = schedulesByEmployee[id].orEmpty()
                            .sortedWith(compareBy<JSONObject> { it.optInt("weekday") }.thenBy { it.str("opens") })
                        val canEdit = e.str("role") !in listOf("owner", "manager") || s.can("roles.manage")
                        val isDeletable = s.isOwner && SalonRules.isDeletableStaff(id, e.str("role"), s.staffId)
                        val isSelected = selectMode && isDeletable && id in selectedEmployeeIds
                        var expanded by rememberSaveable(id) { mutableStateOf(false) }
                        var detailTab by rememberSaveable(id) { mutableIntStateOf(0) }
                        var expandedDay by rememberSaveable(id) { mutableIntStateOf(0) }
                        val chevronRotation by animateFloatAsState(
                            targetValue = if (expanded) 90f else 0f,
                            animationSpec = SalonMotion.SnappySpring,
                            label = "staff_chevron"
                        )

                        TactileCard(
                            modifier = Modifier.animateContentSize(SalonMotion.IntSizeSpring),
                            active = expanded || isSelected,
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { expanded = !expanded },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (s.isOwner && selectMode) {
                                    if (isDeletable) {
                                        OwnerSelectionCheckbox(
                                            checked = isSelected,
                                            contentDescription = "Select ${e.str("display_name")}"
                                        ) { checked ->
                                            selectedEmployeeIds = if (checked) selectedEmployeeIds + id else selectedEmployeeIds - id
                                        }
                                    } else {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.65f else 0.9f)
                                        ) {
                                            Text(
                                                "Protected",
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                PersonAvatar(e.str("display_name"), e.str("photo_path"), size = 44.dp, highlight = active)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            e.str("display_name"),
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (e.str("employee_code").isNotBlank()) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f)
                                            ) {
                                                Text(
                                                    e.str("employee_code"),
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                        if (!active) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                                            ) {
                                                Text(
                                                    "Inactive",
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                    val skillSummary = if (empSkills.isEmpty()) "0 skills"
                                    else "${empSkills.size} ${if (empSkills.size == 1) "skill" else "skills"}"
                                    Text(
                                        "$roleTitle · ${e.str("designation")} · $skillSummary",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                SalonGlyph(
                                    SalonGlyphType.CHEVRON,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .graphicsLayer { rotationZ = chevronRotation }
                                )
                            }

                            if (expanded) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.25f else 0.35f)
                                )
                                val contact = listOf(e.str("phone"), e.str("email")).filter(String::isNotBlank).joinToString(" · ")
                                if (contact.isNotBlank()) {
                                    Text(contact, style = MaterialTheme.typography.bodySmall)
                                }
                                Text(
                                    "Joined ${e.str("joined")} · ${empSchedules.size} scheduled ${if (empSchedules.size == 1) "day" else "days"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                SalonRules.compensationSummary(e.str("salary"), e.str("commission_pct"), s.currency)?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                }
                                if (empSkills.isNotEmpty()) {
                                    Text(
                                        "Skills: " + empSkills.joinToString(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                SegmentedToggle(
                                    options = listOf("Schedule", "Actions"),
                                    selectedIndex = detailTab,
                                    onSelect = { detailTab = it }
                                )

                                if (detailTab == 0) {
                                    Text("Weekly shifts", style = MaterialTheme.typography.titleSmall)
                                    if (empSchedules.isEmpty()) {
                                        Text(
                                            "No weekly shifts configured (unavailable for booking)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    for (dayNum in 1..7) {
                                        val dayName = DayOfWeek.of(dayNum).name.lowercase(Locale.ROOT)
                                            .replaceFirstChar { c -> c.titlecase(Locale.ROOT) }
                                        val dayShift = empSchedules.firstOrNull { it.optInt("weekday") == dayNum }
                                        val dayOpen = expandedDay == dayNum
                                        val dayAngle by animateFloatAsState(
                                            targetValue = if (dayOpen) 90f else 0f,
                                            animationSpec = SalonMotion.SnappySpring,
                                            label = "day_chevron"
                                        )
                                        TactileCard(
                                            modifier = Modifier.animateContentSize(SalonMotion.IntSizeSpring),
                                            elevated = true,
                                            active = dayOpen || dayShift != null,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                                        ) {
                                            Row(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .clickable { expandedDay = if (dayOpen) 0 else dayNum },
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(dayName, style = MaterialTheme.typography.titleSmall)
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = if (dayShift != null) {
                                                            SalonRules.formatShiftTime(dayShift.str("opens")) + " – " + SalonRules.formatShiftTime(dayShift.str("closes"))
                                                        } else {
                                                            "Off"
                                                        },
                                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                                        color = if (dayShift != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    SalonGlyph(
                                                        SalonGlyphType.CHEVRON,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier
                                                            .size(14.dp)
                                                            .graphicsLayer { rotationZ = dayAngle }
                                                    )
                                                }
                                            }
                                            if (dayOpen) {
                                                if (dayShift != null) {
                                                    Text(
                                                        "Bookings are open during this window.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                } else {
                                                    Text(
                                                        "No shift configured for $dayName.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                if (canEdit) {
                                                    EditAction(
                                                        label = if (dayShift == null) "Set $dayName shift" else "Edit $dayName shift",
                                                        action = "schedule",
                                                        fields = listOf(
                                                            Field("opens", "Opening time", dayShift?.str("opens").orEmpty(), "time"),
                                                            Field("closes", "Closing time", dayShift?.str("closes").orEmpty(), "time")
                                                        ),
                                                        extra = obj("employee_id" to id, "weekday" to dayNum.toString())
                                                    )
                                                    if (dayShift != null) {
                                                        EditAction(
                                                            label = "Remove $dayName shift",
                                                            action = "schedule_clear",
                                                            fields = emptyList(),
                                                            extra = obj("employee_id" to id, "weekday" to dayNum.toString()),
                                                            detail = "Removes the configured shift for $dayName. Upcoming visits on that day must be moved first.",
                                                            trigger = { onClick ->
                                                                DestructiveAction("Remove $dayName shift", modifier = Modifier.fillMaxWidth(), click = onClick)
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    if (canEdit) {
                                        EditAction(
                                            "Edit employee",
                                            "staff_edit",
                                            listOf(
                                                Field("name", "Name", e.str("display_name")),
                                                Field("designation", "Designation", e.str("designation")),
                                                Field("phone", "Phone", e.str("phone"), type = "phone", required = false),
                                                Field("salary", "Salary", e.str("salary"), "number"),
                                                Field("commission_pct", "Commission %", e.str("commission_pct"), "number"),
                                                Field("active", "Active", active.toString(), "bool")
                                            ),
                                            obj("id" to id)
                                        )
                                        if (e.str("role") != "owner") {
                                            EditAction(
                                                "Assign role",
                                                "role_assign",
                                                listOf(Field("role", "Role", e.str("role"), "choice", roles)),
                                                obj("id" to id)
                                            )
                                        }
                                        EditAction(
                                            "Reset credentials",
                                            "staff_reset",
                                            listOf(Field("password", "New password (10–128 characters)", type = "password")),
                                            obj("id" to id)
                                        )
                                        EditAction(
                                            "Assign skill",
                                            "skill",
                                            listOf(Field("name", "Skill name")),
                                            obj("employee_id" to id)
                                        )
                                        PhotoButton("team", "staff_edit", id)
                                        if (isDeletable) {
                                            DestructiveAction("Delete Staff Account", modifier = Modifier.fillMaxWidth()) {
                                                pendingSingleDelete = e
                                            }
                                        }
                                    } else {
                                        Text(
                                            "Owner permissions are required to edit this profile.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (s.isOwner) {
                pendingSingleDelete?.let { target ->
                    val targetId = target.str("id")
                    val targetName = target.str("display_name")
                    val targetCode = target.str("employee_code").ifBlank { "Staff" }
                    val targetRole = SalonRules.label(target.str("role"))
                    OwnerDeleteConfirmDialog(
                        title = "Delete $targetName ($targetCode)?",
                        body = "Role: $targetRole\n\nThis permanently deletes this staff account and immediately revokes their app access. Historical customer appointments and shop revenue will be preserved. This action cannot be undone.",
                        confirmLabel = "Delete staff account",
                        onDismiss = { pendingSingleDelete = null },
                        onConfirm = {
                            m.command("staff_delete", deleteStaffInput(listOf(targetId))) {
                                pendingSingleDelete = null
                                selectedEmployeeIds = selectedEmployeeIds - targetId
                            }
                        }
                    )
                }
                if (confirmBatchDelete && selectedEmployeeIds.isNotEmpty()) {
                    val chosen = team.filter { it.str("id") in selectedEmployeeIds }
                    val preview = SalonRules.selectionPreview(chosen.map { emp ->
                        val code = emp.str("employee_code")
                        if (code.isNotBlank()) "${emp.str("display_name")} ($code)" else emp.str("display_name")
                    })
                    val count = selectedEmployeeIds.size
                    OwnerDeleteConfirmDialog(
                        title = "Delete $count selected staff ${if (count == 1) "account" else "accounts"}?",
                        body = "Selected: $preview\n\nEvery selected staff member will immediately lose app access. Historical customer visits and shop revenue will be preserved. This action cannot be undone.",
                        confirmLabel = "Delete $count ${if (count == 1) "account" else "accounts"}",
                        onDismiss = { confirmBatchDelete = false },
                        onConfirm = {
                            val idsToDelete = selectedEmployeeIds
                            m.command("staff_delete", deleteStaffInput(idsToDelete)) {
                                confirmBatchDelete = false
                                selectedEmployeeIds = emptySet()
                                selectMode = false
                            }
                        }
                    )
                }
            }
        } else if (s.can("roles.manage")) {
            Section("Role permissions")
            d.rows("roles").forEach { r ->
                TactileCard {
                    Detail(
                        r.str("title"),
                        d.rows("permissions").filter { it.str("role_code") == r.str("code") }.joinToString { it.str("permission") }
                    )
                }
            }
            EditAction(
                "Configure employee permission",
                "permission",
                listOf(
                    Field("role", "Role", type = "choice", options = roles.filter { it.value != "manager" }),
                    Field("permission", "Permission", type = "choice", options = options("schedule.manage", "service.perform", "cash.collect", "stock.manage", "salary.self")),
                    Field("enabled", "Grant permission", "true", "bool")
                )
            )
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun StockMovementAction(product:JSONObject) {
    val model=LocalModel.current; val state=LocalScreen.current
    var open by remember { mutableStateOf(false) }
    Action("Record movement") { open=true }
    if(!open) return
    var kind by remember { mutableStateOf("usage") }
    var decrease by remember { mutableStateOf(true) }
    var quantityText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val currentQty=product.str("quantity").toBigDecimalOrNull() ?: BigDecimal.ZERO
    val computedDelta=SalonRules.stockDelta(kind,quantityText,decrease = kind=="usage" || (kind=="adjustment" && decrease))
    val nextQty=computedDelta?.let { currentQty.add(it) }
    val qtyError=when {
        quantityText.isBlank() -> null
        computedDelta==null -> if(kind=="purchase") "Enter a positive quantity greater than zero." else "Enter a non-zero numeric quantity."
        nextQty!=null && nextQty.signum()<0 -> "Stock cannot drop below zero (available: "+currentQty.stripTrailingZeros().toPlainString()+")."
        else -> null
    }
    val isDark = LocalSalonDarkTheme.current
    ModalBottomSheet(onDismissRequest={ if(!state.busy) open=false },sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=22.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Section("Record movement")
            Text(product.str("name")+" · Current stock: "+currentQty.stripTrailingZeros().toPlainString(),style=MaterialTheme.typography.bodySmall)
            Select("Movement",listOf(Choice("purchase","Purchase (add stock)"),Choice("usage","Usage (deduct stock)"),Choice("adjustment","Adjustment")),kind) {
                kind=it
                if(it=="purchase") decrease=false else if(it=="usage") decrease=true
            }
            if(kind=="adjustment") {
                Select("Adjustment direction",listOf(Choice("add","Add to stock (+)"),Choice("deduct","Deduct from stock (-)")),if(decrease) "deduct" else "add") {
                    decrease = it=="deduct"
                }
            }
            OutlinedTextField(
                value=quantityText,
                onValueChange={quantityText=it},
                label={Text(when(kind) { "usage"->"Quantity used (deducted automatically)"; "purchase"->"Quantity purchased"; else->"Adjustment quantity" })},
                singleLine=true,
                textStyle=salonTextFieldTextStyle(isDark),
                shape=RoundedCornerShape(12.dp),
                colors=salonTextFieldColors(isDark),
                isError=qtyError!=null,
                supportingText=qtyError?.let { msg -> { Text(msg) } },
                modifier=Modifier.fillMaxWidth(),
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal)
            )
            if(computedDelta!=null && nextQty!=null && qtyError==null) {
                val sign=if(computedDelta.signum()>0) "+" else ""
                Text("Stock change: "+sign+computedDelta.stripTrailingZeros().toPlainString()+" · New balance: "+nextQty.stripTrailingZeros().toPlainString(),
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
            }
            OutlinedTextField(
                value=note,
                onValueChange={note=it},
                label={Text("Reason")},
                singleLine=true,
                textStyle=salonTextFieldTextStyle(isDark),
                shape=RoundedCornerShape(12.dp),
                colors=salonTextFieldColors(isDark),
                modifier=Modifier.fillMaxWidth()
            )
            if(state.message.isNotBlank() && state.message!="Saved") Text(state.message,style=MaterialTheme.typography.bodySmall)
            val valid=computedDelta!=null && qtyError==null && note.isNotBlank()
            Primary("Confirm",valid) {
                val delta=requireNotNull(computedDelta)
                model.command("stock",obj("id" to product.str("id"),"kind" to kind,"delta" to delta.toPlainString(),"note" to note.trim())) { open=false }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
@Composable fun Stock() {
    val s=LocalScreen.current;var page by rememberSaveable{mutableIntStateOf(0)}
    Section("Stockroom")
    Remote("inventory",obj("page" to page)){d->
        val suppliers=d.rows("suppliers").choices()
        EditAction("Add or update supplier","supplier",listOf(Field("name","Supplier name"),Field("contact","Contact",required=false)))
        fun productFields(p:JSONObject)=listOf(Field("sku","SKU",p.str("sku")),Field("name","Product name",p.str("name")),
            Field("category","Category",p.str("category"),required=false),Field("purchase_price","Purchase price",p.str("purchase_price"),"number"),
            Field("selling_price","Selling price",p.str("selling_price"),"number"),Field("minimum","Minimum quantity",p.str("minimum","0"),"number"),
            Field("supplier_id","Supplier",p.str("supplier_id"),"choice",listOf(Choice("","Unassigned"))+suppliers,false),Field("expires","Expiration date",p.str("expires"),"date",required=false))
        EditAction("Add product","product",productFields(obj()))
        val products=d.rows("products");if(products.isEmpty()) Empty("No stock items yet.")
        products.forEach{p->Panel{
            Detail(p.str("name"),p.str("sku")+" · "+p.str("quantity")+" available");if(p.optDouble("quantity")<=p.optDouble("minimum")) Text("Low stock",color=MaterialTheme.colorScheme.error)
            Text("Purchase "+SalonRules.money(p.str("purchase_price"),s.currency)+" · Sale "+SalonRules.money(p.str("selling_price"),s.currency))
            StockMovementAction(p)
            EditAction("Update product","product",productFields(p))
        }}
        Section("Movement history");val moves=d.rows("movements")
        moves.forEach{m->Detail(m.str("name")+" · "+m.str("delta"),m.str("kind")+" · "+m.str("note")+" · "+SalonRules.time(m.str("created_at"),s.zone))}
        Pager(page,moves.size){page=it}
    }
}
@Composable fun PlanAdmin(){
    val s=LocalScreen.current;Section("Plans & offers")
    val tiers=options("REGULAR","PREMIUM","ELITE")
    Remote("wallet"){wallet->
        wallet.rows("plans").forEach{p->Detail(p.str("tier")+" · "+p.str("months")+" months",SalonRules.money(p.str("price"),s.currency)+" · "+if(p.optBoolean("active")) "Available" else "Inactive")}
        EditAction("Set membership price","plan",listOf(Field("tier","Tier",type="choice",options=tiers),Field("months","Billing period",type="choice",
            options=listOf(Choice("1","Monthly"),Choice("3","Quarterly"),Choice("12","Annual"))),Field("price","Plan price",type="number"),Field("active","Available","true","bool")))
        Remote("catalog"){catalog->
            for(b in wallet.rows("benefits")) {
                EditAction("Configure "+b.str("tier").lowercase()+" benefits","benefits",listOf(Field("description","Benefits",b.str("description"),"long",required=false),
                    Field("discount_pct","Service discount %",b.str("discount_pct"),"number"),Field("points_per_unit","Points per currency unit",b.str("points_per_unit"),"number"),
                    Field("priority_days","Extra advance booking days",b.str("priority_days"),"number"),Field("complimentary_service","Complimentary service",b.str("complimentary_service"),"choice",
                        listOf(Choice("","None"))+catalog.rows("services").choices(),false),Field("complimentary_count","Complimentary visits per term",b.str("complimentary_count"),"number")),obj("tier" to b.str("tier")))
            }
            catalog.rows("offers").forEach{p->Detail(p.str("code"),p.str("description"))}
            EditAction("Publish or update offer","promotion",listOf(Field("code","Promo code"),Field("description","Offer description"),
                Field("discount_pct","Discount %",type="number"),Field("starts_at","Starts",type="instant"),Field("ends_at","Ends",type="instant"),
                Field("max_uses","Maximum redemptions",type="number",required=false),Field("tier","Membership eligibility",type="choice",options=listOf(Choice("","All tiers"))+tiers,required=false),
                Field("active","Active","true","bool"),Field("announce","Notify opted-in members","false","bool")))
        }
        Section("Rewards")
        val branch=s.identity.child("branch")
        EditAction("Referral & birthday points","rewards_config",listOf(Field("referral_points","Referral points",branch.str("referral_points"),"number"),
            Field("birthday_points","Birthday points",branch.str("birthday_points"),"number")))
        EditAction("Set loyalty reward","reward_config",listOf(Field("name","Reward name"),Field("points","Points required",type="number"),Field("active","Available","true","bool")))
    }
}
@Composable fun Reports() {
    val s=LocalScreen.current;val today=LocalDate.now(s.zone)
    var period by rememberSaveable{mutableStateOf("month")};var date by rememberSaveable{mutableStateOf(today.toString())}
    Section("Business reports")
    if(s.can("finance.read")) {
        Select("Period",options("day","week","month","year"),period){period=it};DateField("Report date",date){date=it}
        val selected=LocalDate.parse(date);val start=when(period){"week"->selected.minusDays((selected.dayOfWeek.value-1).toLong());"month"->selected.withDayOfMonth(1);"year"->selected.withDayOfYear(1);else->selected}
        val end=when(period){"week"->start.plusDays(6);"month"->start.plusMonths(1).minusDays(1);"year"->start.plusYears(1).minusDays(1);else->start}
        Remote("report",obj("from" to start.toString(),"to" to end.toString())){r->
            Hero("Net revenue",SalonRules.money(r.str("revenue"),s.currency),start.toString()+" – "+end)
            Panel{for(k in listOf("receipts","expenses","salaries","commissions","supplies","profit","pending")) Detail(SalonRules.label(k),SalonRules.money(r.str(k),s.currency))}
            Panel{for(k in listOf("customers","new_customers","active_memberships","appointments","completed","cancelled","low_stock")) Text(SalonRules.label(k)+" · "+r.str(k))}
            for((k,label) in listOf("daily" to "Daily revenue","monthly" to "Monthly revenue","service_revenue" to "Service revenue","popularity" to "Popular services",
                "team" to "Employee performance","distribution" to "Membership distribution","retention" to "Customer retention")) {
                Section(label);if(k=="daily") RevenueTrend(r.rows(k),start,end) else Chart(r.rows(k))
            }
        }
    }
    if(s.can("finance.write")) {
        EditAction("Record expense","expense",listOf(Field("label","Expense description"),Field("amount","Amount",type="number"),Field("date","Expense date",today.toString(),"date")))
        Remote("payroll_roster"){roster->
            val employeeOptions=roster.rows("employees").map{e->
                Choice(e.str("id"),SalonRules.payrollEmployeeLabel(e.str("display_name"),e.str("employee_code"),e.optBoolean("active",true)))
            }
            EditAction("Record salary payment","salary",listOf(Field("employee_id","Employee",type="choice",options=employeeOptions),
                Field("period","Payroll month",today.withDayOfMonth(1).toString(),"date"),Field("amount","Amount paid",type="number")))
        }
    }
}
@Composable private fun Chart(rows:List<JSONObject>) {
    if(rows.isEmpty()){Empty("No activity in this period.");return}
    val peak=rows.maxOf{kotlin.math.abs(it.optDouble("value",0.0))}.coerceAtLeast(1.0)
    Panel {for(r in rows) {
        val n=r.optDouble("value",0.0)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(r.str("label"));Text(r.str("value"))}
        Box(Modifier.fillMaxWidth().height(5.dp).background(MaterialTheme.colorScheme.surfaceContainer)) {
            Spacer(Modifier.fillMaxWidth((kotlin.math.abs(n)/peak).toFloat().coerceIn(0f,1f)).height(5.dp)
                .background(if(n<0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary))
        }
    }}
}


@Composable private fun RevenueTrend(rows:List<JSONObject>,start:LocalDate,end:LocalDate) {
    if(rows.isEmpty()){ Empty("No revenue in this period.");return }
    val amounts=rows.associate { it.str("label") to it.optDouble("value",0.0) }
    val values=generateSequence(start){it.plusDays(1)}.takeWhile{!it.isAfter(end)}.map{amounts[it.toString()] ?: 0.0}.toList()
    val low=minOf(0.0,values.min());val high=maxOf(0.0,values.max())
    val stroke=MaterialTheme.colorScheme.primary;val grid=MaterialTheme.colorScheme.outline.copy(alpha=.3f)
    Panel {
        Text("Peak · "+SalonRules.money(values.max().toBigDecimal().toPlainString(),LocalScreen.current.currency))
        Canvas(Modifier.fillMaxWidth().height(116.dp).semantics { contentDescription="Daily net revenue from "+start+" to "+end+", range "+low+" to "+high }) {
            val pad=5.dp.toPx();val height=size.height-2*pad
            fun point(index:Int,v:Double)=Offset(pad+(size.width-2*pad)*index/(values.size-1).coerceAtLeast(1),
                pad+height*(1-(v-low)/(high-low).coerceAtLeast(1.0)).toFloat())
            for(i in 0..3){val y=pad+height*i/3;drawLine(grid,Offset(pad,y),Offset(size.width-pad,y),1.dp.toPx())}
            if(values.size==1) drawCircle(stroke,4.dp.toPx(),point(0,values[0]))
            else for(i in 1 until values.size) drawLine(stroke,point(i-1,values[i-1]),point(i,values[i]),2.dp.toPx())
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(start.toString());Text(end.toString())}
    }
}
