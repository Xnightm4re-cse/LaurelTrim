package studio.laureltrim.presentation

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import studio.laureltrim.contract.*
import studio.laureltrim.domain.*

@Composable fun CustomerHome(go:(String)->Unit) {
    val s=LocalScreen.current; val id=s.identity; val today=LocalDate.now(s.zone)
    val name=id.child("profile").str("full_name").substringBefore(' ')
    Hero("Laurel & Trim", "Welcome, "+name,id.child("terms").str("tier")+" membership · "+id.str("points")+" points")
    Primary("Book an appointment"){go("catalog")}
    Section("Your next visit")
    Remote("visits",obj("from" to today.toString())) {data->
        val next=data.rows("visits").firstOrNull {it.str("status") in listOf("pending","confirmed","checked_in","in_progress") && Instant.parse(it.str("ends_at")).isAfter(Instant.now())}
        if(next==null) Empty("Your next appointment will appear here.")
        else Panel{Detail(next.str("service"),SalonRules.time(next.str("starts_at"),s.zone)+" · "+next.str("stylist"));Action("Manage visit"){go("visits")}}
    }
    Remote("catalog"){data->
        val services=data.rows("services").filter{it.optBoolean("active")}
        Section("Featured services")
        val featured=services.filter{it.optBoolean("featured")}.take(3)
        if(featured.isEmpty()) Empty("Explore the studio’s service menu.")
        featured.forEach {svc->ServiceCard(svc,go,false,data)}
        val popular=services.filter{it.optInt("popularity")>0}.sortedByDescending{it.optInt("popularity")}.take(3)
        if(popular.isNotEmpty()) {Section("Most booked");popular.forEach{svc->ServiceCard(svc,go,false,data)}}
        val preferred=id.child("customer").str("preferred_stylist")
        val stylists=data.rows("stylists").sortedWith(compareByDescending<JSONObject>{it.str("id")==preferred}.thenByDescending{it.optBoolean("favorite")}).take(4)
        if(stylists.isNotEmpty()) {Section("Meet your stylists");stylists.forEach {stylist->StylistCard(stylist)}}
        if(data.rows("offers").isNotEmpty()) {Section("Studio offers");data.rows("offers").forEach{p->Panel{Detail(p.str("code"),p.str("description"))}}}
    }
    Action("Membership card & upgrades"){go("wallet")}
}

@Composable private fun StylistCard(stylist:JSONObject) {
    val model=LocalModel.current
    Panel {
        Photo(stylist.str("photo_path"),stylist.str("name"));Detail(stylist.str("name"),stylist.str("designation"))
        val fav=stylist.optBoolean("favorite")
        Action(if(fav) "Remove favorite stylist" else "Favorite stylist"){model.command("favorite_stylist",obj("id" to stylist.str("id"),"enabled" to !fav))}
    }
}
@Composable fun Catalog(go:(String)->Unit,manage:Boolean) {
    Section(if(manage) "Service management" else "Service menu")
    var category by rememberSaveable{mutableStateOf("")};var saved by rememberSaveable{mutableStateOf(false)}
    Remote("catalog"){catalog->
        val categories=catalog.rows("categories").choices()
        Select("Category",listOf(Choice("","All services"))+categories,category){category=it}
        if(manage) ServiceEditor(null,catalog) else FilterChip(selected=saved,onClick={saved=!saved},label={Text("Favorites")})
        val services=catalog.rows("services").filter{(category.isBlank() || it.str("category_id")==category) && (!saved || it.optBoolean("favorite"))}
        if(services.isEmpty()) Empty("No services in this selection.")
        services.forEach {svc-> key(svc.str("id")) {ServiceCard(svc,go,manage,catalog)} }
        if(!manage) {
            Section(if(saved) "Favorite stylists" else "Stylist directory")
            val list=catalog.rows("stylists").filter{!saved || it.optBoolean("favorite")}
            if(list.isEmpty()) Empty("No stylists in this selection.")
            list.forEach{StylistCard(it)}
        }
    }
}
@Composable private fun ServiceCard(svc:JSONObject,go:(String)->Unit,manage:Boolean,catalog:JSONObject) {
    val model=LocalModel.current; val id=svc.str("id")
    Panel {
        Photo(svc.str("photo_path"),svc.str("name"));Detail(svc.str("name"),svc.str("description"))
        Text(svc.str("minutes")+" min · "+SalonRules.money(svc.str("price"),LocalScreen.current.currency))
        if(manage) {ServiceEditor(svc,catalog);PhotoButton("service","service",id)} else {
            Primary("Book "+svc.str("name")){go("book/"+id+"/self/new")}
            val fav=svc.optBoolean("favorite")
            Action(if(fav) "Remove favorite" else "Save to favorites"){model.command("favorite_service",obj("id" to id,"enabled" to !fav))}
        }
    }
}
@Composable private fun ServiceEditor(svc:JSONObject?,catalog:JSONObject) {
    val s=svc ?: obj()
    EditAction(if(svc==null) "Create service" else "Edit service","service",listOf(
        Field("name","Service name",s.str("name")),Field("category_id","Category",s.str("category_id"),"choice",catalog.rows("categories").choices()),
        Field("description","Description",s.str("description"),"long",required=false),Field("price","Price",s.str("price"),"number"),
        Field("minutes","Duration in minutes",s.str("minutes"),"number"),Field("discountable","Discount eligible",s.optBoolean("discountable",true).toString(),"bool"),
        Field("featured","Feature on home",s.optBoolean("featured").toString(),"bool"),Field("active","Available",s.optBoolean("active",true).toString(),"bool"),
        Field("minimum_tier","Minimum membership",s.str("minimum_tier","REGULAR"),"choice",options("REGULAR","PREMIUM","ELITE")),
        Field("skills","Required skills",s.strings("skills").joinToString(","),"multi",catalog.rows("skills").choices(),false)
    ),obj("id" to svc?.str("id")))
}

@Composable
private fun CustomerBookingPicker(
    selectedId: String,
    selectedName: String,
    selectedPhone: String,
    selectedTier: String,
    selectedPhotoPath: String,
    onSelect: (id: String, name: String, phone: String, tier: String, photoPath: String) -> Unit,
    onTierChanged: (String) -> Unit
) {
    val state = LocalScreen.current
    val model = LocalModel.current
    val isDark = LocalSalonDarkTheme.current
    var query by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable(search) { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(selectedId.isBlank()) }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed == search) return@LaunchedEffect
        delay(280)
        search = trimmed
        page = 0
    }

    val normalizedTier = selectedTier.trim().uppercase(Locale.ROOT).takeIf { it in setOf("REGULAR", "PREMIUM", "ELITE") } ?: "REGULAR"
    val canSetTier = state.can("crm.manage") || state.can("schedule.manage")

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TactileCard(
            active = selectedId.isNotBlank(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PersonAvatar(
                    name = if (selectedId.isNotBlank()) selectedName else "?",
                    photoPath = selectedPhotoPath,
                    size = 42.dp,
                    highlight = selectedId.isNotBlank()
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (selectedId.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                selectedName.ifBlank { "Selected customer" },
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
                                    normalizedTier,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Text(
                            selectedPhone.ifBlank { "Tap to switch customer" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text("Select customer", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Search directory, add new client, or walk-in",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                SalonGlyph(
                    SalonGlyphType.CHEVRON,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.size(16.dp)
                )
            }

            if (selectedId.isNotBlank() && canSetTier) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.24f else 0.32f)
                )
                Text(
                    "Membership tier",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MembershipTierSelector(
                    selectedTier = normalizedTier,
                    enabled = !state.busy,
                    onSelect = { newTier ->
                        if (newTier != normalizedTier) {
                            model.command(
                                "customer_membership_set",
                                obj("id" to selectedId, "membership_tier" to newTier)
                            ) { res ->
                                onTierChanged(res.str("tier").ifBlank { newTier })
                            }
                        }
                    }
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.can("crm.manage")) {
                EditAction(
                    label = "Add New Customer",
                    action = "customer_create",
                    fields = crmCustomerFields(),
                    onSubmitted = { submitted, created ->
                        val createdId = created.str("id")
                        if (createdId.isNotBlank()) {
                            val assignedTier = created.str("tier")
                                .ifBlank { submitted.str("membership_tier").ifBlank { "REGULAR" } }
                                .uppercase(Locale.ROOT)
                            onSelect(
                                createdId,
                                submitted.str("name").ifBlank { "New customer" },
                                submitted.str("phone"),
                                assignedTier,
                                ""
                            )
                            search = ""
                            query = ""
                            page = 0
                            expanded = false
                        }
                    },
                    trigger = { onClick ->
                        CompactChipButton("New Customer", accent = true, onClick = onClick)
                    }
                )
            }

            EditAction(
                label = "Add Walk-in Customer",
                action = "walk_in",
                fields = listOf(
                    Field("name", "Customer Name"),
                    Field("phone", "Phone number", type = "phone", required = false),
                    Field("membership_tier", "Membership Tier", "REGULAR", type = "tier")
                ),
                onSubmitted = { submitted, created ->
                    val createdId = created.str("id")
                    if (createdId.isNotBlank()) {
                        val assignedTier = created.str("tier")
                            .ifBlank { submitted.str("membership_tier").ifBlank { "REGULAR" } }
                            .uppercase(Locale.ROOT)
                        onSelect(
                            createdId,
                            submitted.str("name").ifBlank { "Walk-in customer" },
                            submitted.str("phone"),
                            assignedTier,
                            ""
                        )
                        search = ""
                        query = ""
                        page = 0
                        expanded = false
                    }
                },
                trigger = { onClick ->
                    CompactChipButton("Walk-in", onClick = onClick)
                }
            )

            if (selectedId.isNotBlank()) {
                CompactChipButton("Clear") {
                    onSelect("", "", "", "", "")
                    expanded = true
                }
            }
        }

        if (expanded) {
            TactileCard(elevated = true, contentPadding = PaddingValues(14.dp)) {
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
                Remote("people", obj("search" to search, "page" to page), keepPrevious = true, showInFlightProgress = true) { peopleData ->
                    val customers = peopleData.rows("customers")
                    if (customers.isEmpty()) {
                        Empty("No matching customers found.")
                    } else {
                        customers.forEach { c ->
                            val cid = c.str("id")
                            val cname = c.str("display_name")
                            val cphone = c.str("phone")
                            val ctier = c.str("tier")
                            val cphoto = c.str("photo_path")
                            val isSelected = selectedId == cid
                            TactileCard(
                                onClick = {
                                    onSelect(cid, cname, cphone, ctier, cphoto)
                                    expanded = false
                                },
                                active = isSelected,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    PersonAvatar(cname, cphoto, size = 36.dp, highlight = isSelected)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(cname, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val meta = listOf(cphone, ctier).filter(String::isNotBlank).joinToString(" · ")
                                        if (meta.isNotBlank()) {
                                            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    GoldRadioIndicator(isSelected)
                                }
                            }
                        }
                    }
                    Pager(page, customers.size) { page = it }
                }
            }
        }
    }
}

@Composable
fun Booking(initial: String, customer: String, visit: String, done: () -> Unit) {
    val s = LocalScreen.current; val model = LocalModel.current; val isDark = LocalSalonDarkTheme.current
    val moving = visit != "new"; val client = customer.takeUnless { it == "self" }
    var selectedCustomer by rememberSaveable { mutableStateOf("") }
    var selectedCustomerName by rememberSaveable { mutableStateOf("") }
    var selectedCustomerPhone by rememberSaveable { mutableStateOf("") }
    var selectedCustomerTier by rememberSaveable { mutableStateOf("") }
    var selectedCustomerPhoto by rememberSaveable { mutableStateOf("") }
    var quoteVersion by remember { mutableIntStateOf(0) }

    Section(if (moving) "Move appointment" else "Book an appointment")
    Remote("catalog") { catalog ->
        val services = catalog.rows("services").filter { it.optBoolean("active") }
        var serviceId by rememberSaveable(initial) { mutableStateOf(initial.takeUnless { it == "any" } ?: "") }
        var stylist by rememberSaveable(serviceId) { mutableStateOf("") }
        var date by rememberSaveable(serviceId) { mutableStateOf(LocalDate.now(s.zone).toString()) }
        var start by rememberSaveable(serviceId, stylist, date) { mutableStateOf("") }
        var promoText by rememberSaveable { mutableStateOf("") }; var applied by rememberSaveable(serviceId) { mutableStateOf("") }
        val service = services.firstOrNull { it.str("id") == serviceId }

        if (s.can("schedule.manage") && client == null && !moving) {
            CustomerBookingPicker(
                selectedId = selectedCustomer,
                selectedName = selectedCustomerName,
                selectedPhone = selectedCustomerPhone,
                selectedTier = selectedCustomerTier,
                selectedPhotoPath = selectedCustomerPhoto,
                onSelect = { id, name, phone, tier, photo ->
                    selectedCustomer = id
                    selectedCustomerName = name
                    selectedCustomerPhone = phone
                    selectedCustomerTier = tier
                    selectedCustomerPhoto = photo
                    quoteVersion += 1
                },
                onTierChanged = { updatedTier ->
                    selectedCustomerTier = updatedTier
                    quoteVersion += 1
                }
            )
        }

        if (moving && service != null) {
            TactileCard { Detail(service.str("name"), service.str("minutes") + " min · " + SalonRules.money(service.str("price"), s.currency)) }
        } else {
            Select("Service", services.choices(), serviceId) { serviceId = it }
        }
        if (service == null) {
            Empty(if (services.isEmpty()) "The salon hasn’t published any services yet." else "Choose a service to see available appointments.")
            return@Remote
        }

        val staff = catalog.rows("stylists").filter { it.strings("skills").containsAll(service.strings("skills")) }
        Text("Stylist", style = MaterialTheme.typography.titleMedium)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TactileCard(
                onClick = { stylist = "" },
                active = stylist.isBlank(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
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
                            .background(
                                if (stylist.isBlank()) MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.22f else 0.15f)
                                else MaterialTheme.colorScheme.surfaceContainer
                            )
                            .border(
                                width = 1.dp,
                                color = if (stylist.isBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+", style = MaterialTheme.typography.titleMedium, color = if (stylist.isBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Any available stylist", style = MaterialTheme.typography.titleSmall)
                        Text("Assigns first qualified stylist opening", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    GoldRadioIndicator(stylist.isBlank())
                }
            }
            staff.forEach { st ->
                val stId = st.str("id")
                val stCode = st.str("employee_code")
                val isSelected = stylist == stId
                TactileCard(
                    onClick = { stylist = stId },
                    active = isSelected,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        PersonAvatar(st.str("name"), st.str("photo_path"), size = 38.dp, highlight = isSelected)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(st.str("name"), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (stCode.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f)
                                    ) {
                                        Text(
                                            stCode,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                            Text(
                                st.str("designation").ifBlank { "Stylist" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        GoldRadioIndicator(isSelected)
                    }
                }
            }
        }

        DateField("Visit date", date) { date = it }
        var pending by rememberSaveable { mutableStateOf(false) }
        if (s.can("schedule.manage") && !moving) FilterChip(selected = pending, onClick = { pending = !pending }, label = { Text("Require approval") })

        val effectiveCustomer = client ?: selectedCustomer.ifBlank { null }
        val needsCustomer = s.can("schedule.manage") && effectiveCustomer == null
        val selection = BookingSelection(serviceId, stylist.ifBlank { null }, LocalDate.parse(date), null)
        val query = AppointmentRequest(selection, effectiveCustomer, visit.takeIf { moving }, applied, pending)

        Section("Available times")
        var retry by remember { mutableIntStateOf(0) }
        key(serviceId, stylist, date, effectiveCustomer, retry) {
            val slots by produceState<Load<List<Instant>>>(Load.Loading, query, s.revision) {
                while (true) {
                    val hasSlots = value is Load.Ready
                    try {
                        value = Load.Ready(model.slots(query))
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (e is ApiError && e.status == 401) {
                            value = Load.Failed(model.handle(e))
                            break
                        } else if (!hasSlots) {
                            value = Load.Failed(model.readable(e))
                        }
                    }
                    delay(20000)
                }
            }
            when (val r = slots) {
                Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is Load.Failed -> { Text(r.message); Action("Retry availability") { retry++ } }
                is Load.Ready -> {
                    val times = r.value.map(Instant::toString)
                    if (times.isEmpty()) {
                        Empty("No openings on this date. Choose another day or stylist.")
                    } else {
                        val goldFill = if (isDark) ChampagneGold else AntiqueBronze
                        val onGoldFill = if (isDark) CharcoalBg else Color.White
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val cols = if (maxWidth >= 420.dp) 4 else 3
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                times.chunked(cols).forEach { row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        row.forEach { t ->
                                            val selected = start == t
                                            Surface(
                                                onClick = { start = t },
                                                modifier = Modifier.weight(1f).height(40.dp),
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (selected) goldFill else MaterialTheme.colorScheme.surface,
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (selected) goldFill else MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.42f else 0.50f)
                                                )
                                            ) {
                                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                    Text(
                                                        text = SalonRules.time(t, s.zone, "HH:mm"),
                                                        style = MaterialTheme.typography.labelLarge.copy(
                                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                            fontFeatureSettings = "tnum"
                                                        ),
                                                        color = if (selected) onGoldFill else MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                            }
                                        }
                                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                    if (start in times) {
                        if (!moving) {
                            if (needsCustomer) {
                                Panel {
                                    Detail("Customer required", "Select a customer or add a walk-in above before requesting a quote or confirming this appointment.")
                                }
                            } else {
                                OutlinedTextField(
                                    value = promoText,
                                    onValueChange = { promoText = it },
                                    label = { Text("Promotional code (optional)") },
                                    singleLine = true,
                                    textStyle = salonTextFieldTextStyle(isDark),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = salonTextFieldColors(isDark),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Action("Apply code", promoText.trim() != applied) { applied = promoText.trim() }
                                key(effectiveCustomer, applied, start, selectedCustomerTier, quoteVersion) {
                                    val quote by produceState<Load<AppointmentQuote>>(Load.Loading) {
                                        value = try { Load.Ready(model.quote(query)) } catch (e: Exception) { if (e is CancellationException) throw e; Load.Failed(model.readable(e)) }
                                    }
                                    when (val q = quote) {
                                        Load.Loading -> LinearProgressIndicator()
                                        is Load.Failed -> { Text(q.message); Action("Clear code") { promoText = ""; applied = "" }; Action("Retry quote") { retry++ } }
                                        is Load.Ready -> TactileCard(active = true) {
                                            Detail("Your appointment", service.str("name") + " · " + SalonRules.time(start, s.zone))
                                            Text("Service price · " + SalonRules.money(q.value.listPrice.toPlainString(), s.currency))
                                            Text(q.value.tier + " discount · " + SalonRules.money(q.value.membershipDiscount.toPlainString(), s.currency))
                                            Text("Promotion · " + SalonRules.money(q.value.promotionDiscount.toPlainString(), s.currency))
                                            Money(q.value.total.toPlainString())
                                            Primary("Confirm appointment", promoText.trim() == applied && !needsCustomer, modifier = Modifier.fillMaxWidth()) {
                                                model.confirm(query.copy(selection = selection.copy(start = Instant.parse(start))), q.value, done)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Primary("Confirm new time", !needsCustomer, modifier = Modifier.fillMaxWidth()) {
                                model.confirm(query.copy(selection = selection.copy(start = Instant.parse(start))), null, done)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Visits(go: (String) -> Unit, management: Boolean, customer: String? = null) {
    val state = LocalScreen.current; val model = LocalModel.current; val today = LocalDate.now(state.zone)
    val isDark = LocalSalonDarkTheme.current
    var date by rememberSaveable { mutableStateOf(today.toString()) }
    var period by rememberSaveable { mutableStateOf("day") }
    var page by rememberSaveable(date, period) { mutableIntStateOf(0) }
    var selectedVisitId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingStatus by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var editingNotesVisitId by remember { mutableStateOf<String?>(null) }
    var notesDraft by remember { mutableStateOf("") }
    var reviewingVisitId by remember { mutableStateOf<String?>(null) }
    var ratingDraft by remember { mutableStateOf("5") }
    var commentDraft by remember { mutableStateOf("") }

    Section(if (customer != null) "Customer visits" else if (management) "Salon calendar" else "Your visits")

    if (management && customer == null) {
        val selectedDate = remember(date) { LocalDate.parse(date) }
        val weekStart = remember(selectedDate) { selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)) }
        val monthLabel = remember(selectedDate) { selectedDate.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ROOT)) }
        val goldAccent = if (isDark) ChampagneGold else AntiqueBronze
        val onGoldAccent = if (isDark) CharcoalBg else Color.White

        TactileCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(monthLabel, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { date = selectedDate.minusWeeks(1).toString() }) { Text("‹") }
                    TextButton(onClick = { date = today.toString() }) { Text("Today") }
                    TextButton(onClick = { date = selectedDate.plusWeeks(1).toString() }) { Text("›") }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (offset in 0..6) {
                    val day = weekStart.plusDays(offset.toLong())
                    val isSelected = day == selectedDate
                    val isToday = day == today
                    val dow = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ROOT)
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { date = day.toString() }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            dow,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) goldAccent else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) goldAccent else Color.Transparent)
                                .border(
                                    width = if (!isSelected && isToday) 1.dp else 0.dp,
                                    color = if (!isSelected && isToday) goldAccent.copy(alpha = 0.65f) else Color.Transparent,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                day.dayOfMonth.toString(),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = when {
                                    isSelected -> onGoldAccent
                                    isToday -> goldAccent
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }
        }

        val periods = listOf("day", "week", "month")
        SegmentedToggle(
            options = listOf("Day", "Week", "Month"),
            selectedIndex = periods.indexOf(period).coerceAtLeast(0),
            onSelect = { idx -> period = periods[idx] }
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DateField("Date", date) { date = it }
            if (state.can("schedule.manage")) {
                CompactChipButton("Create booking", accent = true) { go("book/any/self/new") }
            }
        }
    }

    val first = LocalDate.parse(date).let {
        when (period) {
            "week" -> it.minusDays((it.dayOfWeek.value - 1).toLong())
            "month" -> it.withDayOfMonth(1)
            else -> it
        }
    }
    val end = when (period) {
        "week" -> first.plusDays(6)
        "month" -> first.plusMonths(1).minusDays(1)
        else -> first
    }
    val range = management && customer == null

    Remote("visits", obj("page" to page, "from" to first.toString().takeIf { range }, "to" to end.toString().takeIf { range }, "customer_id" to customer)) { data ->
        val items = data.rows("visits")
        if (items.isEmpty()) Empty(if (management) "No appointments in this period." else "Your bookings will appear here.")

        items.forEach { a ->
            key(a.str("id")) {
                val status = a.str("status")
                val id = a.str("id")
                val activeVisit = status == "checked_in" || status == "in_progress"
                TactileCard(
                    onClick = { selectedVisitId = id },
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
                                SalonRules.time(a.str("starts_at"), state.zone, "HH:mm"),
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
                                .height(46.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (activeVisit) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                )
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (management) a.str("customer") else a.str("service"),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (management) "${a.str("service")} · ${a.str("stylist")}" else "${a.str("stylist")} · ${SalonRules.time(a.str("starts_at"), state.zone, "d MMM")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            VisitProgressStepper(status = status, compact = true)
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Money(a.str("total"))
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

        Pager(page, items.size) { page = it }
        Action("Refresh appointments") { model.refresh() }

        val activeVisit = selectedVisitId?.let { vid -> items.firstOrNull { it.str("id") == vid } }
        if (activeVisit != null) {
            val id = activeVisit.str("id")
            val status = activeVisit.str("status")
            val future = Instant.parse(activeVisit.str("starts_at")).isAfter(Instant.now())
            val assigned = state.staffId == activeVisit.str("employee_id") && state.can("service.perform")
            val personTitle = if (management) activeVisit.str("customer") else activeVisit.str("stylist")
            val transitions = Appointments.availableTransitions(status, state.can("schedule.manage"), assigned, !management, future)

            ModalBottomSheet(
                onDismissRequest = { if (!state.busy) selectedVisitId = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding()
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        PersonAvatar(personTitle, size = 46.dp, highlight = true)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(personTitle, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f)
                                ) {
                                    Text(
                                        SalonRules.label(status),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Text(
                                activeVisit.str("service") + " · " + SalonRules.time(activeVisit.str("starts_at"), state.zone),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "Stylist: " + activeVisit.str("stylist"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Money(activeVisit.str("total"))
                    }

                    VisitProgressStepper(status = status, compact = false)

                    if (activeVisit.str("notes").isNotBlank()) {
                        TactileCard(contentPadding = PaddingValues(12.dp)) {
                            Text("Notes", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(activeVisit.str("notes"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    val forward = transitions.filter { it in listOf("confirmed", "checked_in", "in_progress", "completed") }
                    val destructive = transitions.filter { it in listOf("cancelled", "no_show") }

                    forward.forEach { next ->
                        val label = when (next) {
                            "checked_in" -> "Check In"
                            "in_progress" -> "Start Service"
                            "completed" -> "Complete Service"
                            else -> "Approve Booking"
                        }
                        val detail = activeVisit.str("service") + " · " + SalonRules.time(activeVisit.str("starts_at"), state.zone)
                        Primary(label, modifier = Modifier.fillMaxWidth()) {
                            pendingStatus = Triple(next, label, detail)
                        }
                    }

                    destructive.forEach { next ->
                        val label = when (next) {
                            "cancelled" -> if (status == "checked_in") "Cancel checked-in visit" else "Cancel visit"
                            else -> "Mark no show"
                        }
                        val detail = buildString {
                            append(activeVisit.str("service")).append(" · ").append(SalonRules.time(activeVisit.str("starts_at"), state.zone))
                            if (status == "checked_in" && next == "cancelled") {
                                append("\nCancelling releases this stylist’s slot immediately.")
                            }
                        }
                        DestructiveAction(label, modifier = Modifier.fillMaxWidth()) {
                            pendingStatus = Triple(next, label, detail)
                        }
                    }

                    if ((!management || state.can("schedule.manage")) && status in listOf("pending", "confirmed") && future) {
                        GoldOutlinedAction(
                            if (management) "Reschedule or reassign" else "Reschedule",
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            selectedVisitId = null
                            go("book/" + activeVisit.str("service_id") + "/" + activeVisit.str("customer_id") + "/" + id)
                        }
                    }

                    if (management && state.can("cash.collect") && status !in listOf("cancelled", "no_show")) {
                        GoldOutlinedAction("Collect cash & receipts", modifier = Modifier.fillMaxWidth()) {
                            selectedVisitId = null
                            go("wallet")
                        }
                    }

                    if (assigned || state.can("schedule.manage") || (!management && status == "completed")) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if ((assigned || state.can("schedule.manage")) && !activeVisit.optBoolean("acknowledged")) {
                                Action("Acknowledge", modifier = Modifier.weight(1f)) {
                                    model.command("acknowledge", obj("id" to id))
                                }
                            }
                            if (assigned || state.can("schedule.manage")) {
                                Action("Service notes", modifier = Modifier.weight(1f)) {
                                    notesDraft = activeVisit.str("notes")
                                    editingNotesVisitId = id
                                }
                            }
                            if (!management && status == "completed") {
                                Action(
                                    if (activeVisit.isNull("rating")) "Rate your visit" else "Edit your review",
                                    modifier = Modifier.weight(1f)
                                ) {
                                    ratingDraft = activeVisit.str("rating").ifBlank { "5" }
                                    commentDraft = ""
                                    reviewingVisitId = id
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }

            pendingStatus?.let { (next, actionTitle, confirmText) ->
                AlertDialog(
                    onDismissRequest = { if (!state.busy) pendingStatus = null },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    title = { Text(actionTitle) },
                    text = { Text(confirmText) },
                    confirmButton = {
                        Button(
                            enabled = !state.busy,
                            onClick = {
                                model.command("visit_status", obj("id" to id, "status" to next)) {
                                    pendingStatus = null
                                }
                            }
                        ) { Text("Confirm") }
                    },
                    dismissButton = {
                        TextButton(enabled = !state.busy, onClick = { pendingStatus = null }) { Text("Dismiss") }
                    }
                )
            }

            if (editingNotesVisitId == id) {
                AlertDialog(
                    onDismissRequest = { if (!state.busy) editingNotesVisitId = null },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    title = { Text("Service notes") },
                    text = {
                        OutlinedTextField(
                            value = notesDraft,
                            onValueChange = { notesDraft = it },
                            label = { Text("Notes") },
                            textStyle = salonTextFieldTextStyle(isDark),
                            shape = RoundedCornerShape(12.dp),
                            colors = salonTextFieldColors(isDark),
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    confirmButton = {
                        Button(
                            enabled = !state.busy,
                            onClick = {
                                model.command("visit_note", obj("id" to id, "notes" to notesDraft.trim())) {
                                    editingNotesVisitId = null
                                }
                            }
                        ) { Text("Save") }
                    },
                    dismissButton = {
                        TextButton(enabled = !state.busy, onClick = { editingNotesVisitId = null }) { Text("Cancel") }
                    }
                )
            }

            if (reviewingVisitId == id) {
                AlertDialog(
                    onDismissRequest = { if (!state.busy) reviewingVisitId = null },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    title = { Text(if (activeVisit.isNull("rating")) "Rate your visit" else "Edit your review") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Select("Rating", (1..5).map { Choice(it.toString(), "$it / 5") }, ratingDraft) { ratingDraft = it }
                            OutlinedTextField(
                                value = commentDraft,
                                onValueChange = { commentDraft = it },
                                label = { Text("Review") },
                                textStyle = salonTextFieldTextStyle(isDark),
                                shape = RoundedCornerShape(12.dp),
                                colors = salonTextFieldColors(isDark),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            enabled = !state.busy && ratingDraft.isNotBlank(),
                            onClick = {
                                model.command("review", obj("id" to id, "rating" to ratingDraft, "comment" to commentDraft.trim())) {
                                    reviewingVisitId = null
                                }
                            }
                        ) { Text("Submit") }
                    },
                    dismissButton = {
                        TextButton(enabled = !state.busy, onClick = { reviewingVisitId = null }) { Text("Cancel") }
                    }
                )
            }
        }
    }
}
