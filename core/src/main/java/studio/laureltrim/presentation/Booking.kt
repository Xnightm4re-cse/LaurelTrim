package studio.laureltrim.presentation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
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

@Composable private fun CustomerBookingPicker(
    selectedId: String,
    selectedLabel: String,
    onSelect: (String, String) -> Unit
) {
    val state = LocalScreen.current
    var queryText by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable(search) { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(selectedId.isBlank()) }

    fun customerLabel(name: String, phone: String, fallback: String): String {
        val parts = listOf(name.trim(), phone.trim()).filter(String::isNotBlank)
        return if (parts.isNotEmpty()) parts.joinToString(" · ") else fallback
    }

    Panel {
        if (selectedId.isNotBlank()) {
            Detail("Customer", selectedLabel.ifBlank { "Selected customer" })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(if (expanded) "Hide customer list" else "Change customer") { expanded = !expanded }
                Action("Clear") {
                    onSelect("", "")
                    expanded = true
                }
            }
        } else {
            Detail("Customer", "Select an existing customer, add a new customer, or add a walk-in before requesting a quote.")
        }

        if (state.can("crm.manage")) {
            EditAction(
                label = "Add New Customer",
                action = "customer_create",
                fields = crmCustomerFields(),
                onSubmitted = { submitted, created ->
                    val createdId = created.str("id")
                    if (createdId.isNotBlank()) {
                        onSelect(createdId, customerLabel(submitted.str("name"), submitted.str("phone"), "New customer"))
                        search = ""
                        queryText = ""
                        page = 0
                        expanded = false
                    }
                }
            )
        }

        EditAction(
            label = "Add Walk-in Customer",
            action = "walk_in",
            fields = listOf(
                Field("name", "Customer Name"),
                Field("phone", "Phone number", type = "phone", required = false)
            ),
            onSubmitted = { submitted, created ->
                val createdId = created.str("id")
                if (createdId.isNotBlank()) {
                    onSelect(createdId, customerLabel(submitted.str("name"), submitted.str("phone"), "Walk-in customer"))
                    search = ""
                    queryText = ""
                    page = 0
                    expanded = false
                }
            }
        )

        if (expanded) {
            OutlinedTextField(
                value = queryText,
                onValueChange = { queryText = it },
                label = { Text("Search customer by name, phone, email or ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Search") {
                    search = queryText.trim()
                    page = 0
                }
                if (search.isNotBlank() || queryText.isNotBlank()) {
                    Action("Reset") {
                        queryText = ""
                        search = ""
                        page = 0
                    }
                }
            }
            Remote("people", obj("search" to search, "page" to page)) { peopleData ->
                val customers = peopleData.rows("customers")
                if (customers.isEmpty()) {
                    Empty("No matching customers found.")
                } else {
                    customers.forEach { c ->
                        val cid = c.str("id")
                        val cname = c.str("display_name")
                        val meta = listOf(c.str("phone"), c.str("tier")).filter(String::isNotBlank).joinToString(" · ")
                        val label = if (meta.isNotBlank()) "$cname · $meta" else cname
                        FilterChip(
                            selected = selectedId == cid,
                            onClick = {
                                onSelect(cid, label)
                                expanded = false
                            },
                            label = { Text(label) }
                        )
                    }
                }
                Pager(page, customers.size) { page = it }
            }
        }
    }
}

@Composable fun Booking(initial:String,customer:String,visit:String,done:()->Unit) {
    val s=LocalScreen.current;val model=LocalModel.current
    val moving=visit!="new"; val client=customer.takeUnless{it=="self"}
    var selectedCustomer by rememberSaveable { mutableStateOf("") }
    var selectedCustomerLabel by rememberSaveable { mutableStateOf("") }
    Section(if(moving) "Move appointment" else "Book an appointment")
    Remote("catalog"){catalog->
        val services=catalog.rows("services").filter {it.optBoolean("active")}
        var serviceId by rememberSaveable(initial){mutableStateOf(initial.takeUnless{it=="any"} ?: "")}
        var stylist by rememberSaveable(serviceId){mutableStateOf("")}
        var date by rememberSaveable(serviceId){mutableStateOf(LocalDate.now(s.zone).toString())}
        var start by rememberSaveable(serviceId,stylist,date){mutableStateOf("")}
        var promoText by rememberSaveable {mutableStateOf("")};var applied by rememberSaveable(serviceId){mutableStateOf("")}
        val service=services.firstOrNull{it.str("id")==serviceId}

        if(s.can("schedule.manage") && client==null && !moving) {
            CustomerBookingPicker(
                selectedId = selectedCustomer,
                selectedLabel = selectedCustomerLabel,
                onSelect = { id, label ->
                    selectedCustomer = id
                    selectedCustomerLabel = label
                }
            )
        }

        if(moving && service!=null) Detail(service.str("name")) else Select("Service",services.choices(),serviceId){serviceId=it}
        if(service==null) {Empty(if(services.isEmpty()) "The salon hasn’t published any services yet." else "Choose a service to see available appointments.");return@Remote}
        val staff=catalog.rows("stylists").filter{it.strings("skills").containsAll(service.strings("skills"))}
        Select("Stylist",listOf(Choice("","Any available stylist"))+staff.choices(),stylist){stylist=it}
        DateField("Visit date",date){date=it}
        var pending by rememberSaveable { mutableStateOf(false) }
        if(s.can("schedule.manage") && !moving) FilterChip(selected=pending,onClick={pending=!pending},label={Text("Require approval")})
        val effectiveCustomer = client ?: selectedCustomer.ifBlank { null }
        val needsCustomer = s.can("schedule.manage") && effectiveCustomer == null
        val selection=BookingSelection(serviceId,stylist.ifBlank{null},LocalDate.parse(date),null)
        val query=AppointmentRequest(selection,effectiveCustomer,visit.takeIf{moving},applied,pending)
        Section("Available times")
        var retry by remember{mutableIntStateOf(0)}
        key(serviceId,stylist,date,effectiveCustomer,retry) {
            val slots by produceState<Load<List<Instant>>>(Load.Loading,query,s.revision) {
                while(true) {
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
            when(val r=slots) {
                Load.Loading->LinearProgressIndicator(Modifier.fillMaxWidth())
                is Load.Failed->{Text(r.message);Action("Retry availability"){retry++}}
                is Load.Ready->{
                    val times=r.value.map(Instant::toString)
                    if(times.isEmpty()) Empty("No openings on this date. Choose another day or stylist.")
                    times.chunked(3).forEach{row->Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){row.forEach{t->
                        FilterChip(selected=start==t,onClick={start=t},label={Text(SalonRules.time(t,s.zone,"HH:mm"))})
                    }}}
                    if(start in times) {
                        if(!moving) {
                            if(needsCustomer) {
                                Panel {
                                    Detail("Customer required", "Select a customer or add a walk-in above before requesting a quote or confirming this appointment.")
                                }
                            } else {
                                OutlinedTextField(promoText,{promoText=it},label={Text("Promotional code (optional)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                                Action("Apply code",promoText.trim()!=applied){applied=promoText.trim()}
                                key(effectiveCustomer,applied,start) {
                                    val quote by produceState<Load<AppointmentQuote>>(Load.Loading) {
                                        value=try{Load.Ready(model.quote(query))}catch(e:Exception){if(e is CancellationException) throw e;Load.Failed(model.readable(e))}
                                    }
                                    when(val q=quote){
                                        Load.Loading->LinearProgressIndicator()
                                        is Load.Failed->{ Text(q.message);Action("Clear code"){promoText="";applied=""};Action("Retry quote"){retry++} }
                                        is Load.Ready->Panel{
                                            Detail("Your appointment",service.str("name")+" · "+SalonRules.time(start,s.zone))
                                            Text("Service price · "+SalonRules.money(q.value.listPrice.toPlainString(),s.currency))
                                            Text(q.value.tier+" discount · "+SalonRules.money(q.value.membershipDiscount.toPlainString(),s.currency))
                                            Text("Promotion · "+SalonRules.money(q.value.promotionDiscount.toPlainString(),s.currency))
                                            Money(q.value.total.toPlainString())
                                            Primary("Confirm appointment",promoText.trim()==applied && !needsCustomer){
                                                model.confirm(query.copy(selection=selection.copy(start=Instant.parse(start))),q.value,done)
                                            }
                                        }
                                    }
                                }
                            }
                        } else Primary("Confirm new time", !needsCustomer){model.confirm(query.copy(selection=selection.copy(start=Instant.parse(start))),null,done)}
                    }
                }
            }
        }
    }
}
@Composable fun Visits(go:(String)->Unit,management:Boolean,customer:String?=null) {
    val state=LocalScreen.current;val model=LocalModel.current;val today=LocalDate.now(state.zone)
    var date by rememberSaveable{mutableStateOf(today.toString())}
    var period by rememberSaveable{mutableStateOf("day")};var page by rememberSaveable(date,period){mutableIntStateOf(0)}
    Section(if(customer!=null) "Customer visits" else if(management) "Salon calendar" else "Your visits")
    if(management && customer==null) {
        DateField("Calendar date",date){date=it}
        Select("View",options("day","week","month"),period){period=it}
        if(state.can("schedule.manage")) Action("Create appointment or walk-in"){go("book/any/self/new")}
    }
    val first=LocalDate.parse(date).let{when(period){"week"->it.minusDays((it.dayOfWeek.value-1).toLong());"month"->it.withDayOfMonth(1);else->it}}
    val end=when(period){"week"->first.plusDays(6);"month"->first.plusMonths(1).minusDays(1);else->first}
    val range=management && customer==null
    Remote("visits",obj("page" to page,"from" to first.toString().takeIf{range},"to" to end.toString().takeIf{range},"customer_id" to customer)){data->
        val items=data.rows("visits")
        if(items.isEmpty()) Empty(if(management) "No appointments in this period." else "Your bookings will appear here.")
        items.forEach{a->key(a.str("id")){Panel {
            val status=a.str("status");val id=a.str("id")
            Detail(a.str("service"),SalonRules.time(a.str("starts_at"),state.zone))
            Text((if(management) a.str("customer")+" · " else "")+a.str("stylist")+" · "+SalonRules.label(status))
            Money(a.str("total"))
            val future=Instant.parse(a.str("starts_at")).isAfter(Instant.now())
            val assigned=state.staffId==a.str("employee_id") && state.can("service.perform")
            if((!management || state.can("schedule.manage")) && status in listOf("pending","confirmed") && future)
                Action(if(management) "Reschedule or reassign" else "Reschedule"){go("book/"+a.str("service_id")+"/"+a.str("customer_id")+"/"+id)}
            for(next in Appointments.availableTransitions(status,state.can("schedule.manage"),assigned,!management,future)){
                val actionLabel = when(next){
                    "cancelled" -> if (status == "checked_in") "Cancel checked-in visit" else "Cancel appointment"
                    "in_progress" -> "Start service"
                    "completed" -> "Complete service"
                    "confirmed" -> "Approve booking"
                    "checked_in" -> "Check in"
                    else -> "Mark no show"
                }
                val confirmDetail = buildString {
                    append(a.str("service")).append(" · ").append(SalonRules.time(a.str("starts_at"),state.zone))
                    if (status == "checked_in" && next == "cancelled") {
                        append("\nCancelling releases this stylist’s slot immediately.")
                    }
                }
                EditAction(actionLabel,"visit_status",extra=obj("id" to id,"status" to next),detail=confirmDetail)
            }
            if(assigned || state.can("schedule.manage")) {
                if(!a.optBoolean("acknowledged")) Action("Acknowledge"){model.command("acknowledge",obj("id" to id))}
                EditAction("Service notes","visit_note",listOf(Field("notes","Notes",a.str("notes"),"long",required=false)),obj("id" to id))
            }
            if(!management && status=="completed") EditAction(if(a.isNull("rating")) "Rate your visit" else "Edit your review","review",
                listOf(Field("rating","Rating",a.str("rating"),"choice",(1..5).map{Choice(it.toString(),it.toString()+" / 5")}),Field("comment","Review",type="long",required=false)),obj("id" to id))
        }}}
        Pager(page,items.size){page=it}; Action("Refresh appointments"){model.refresh()}
    }
}
