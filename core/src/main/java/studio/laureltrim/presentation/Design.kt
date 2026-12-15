package studio.laureltrim.presentation

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import studio.laureltrim.contract.*
import studio.laureltrim.core.R
import studio.laureltrim.domain.SalonRules

val CharcoalBg = Color(0xFF0B0B0D)
val BrandLogoBg = Color(0xFF030405)
val GraphiteSurface = Color(0xFF151518)
val ElevatedSurface = Color(0xFF1D1D21)
val ChampagneGold = Color(0xFFD6AD65)
val AntiqueBronze = Color(0xFFA87543)
val WarmIvory = Color(0xFFF5F0E7)
val MutedWarmGray = Color(0xFFA7A19A)

val Ink = CharcoalBg
val Gold = ChampagneGold
val Ivory = WarmIvory
private val Bark = AntiqueBronze
val LocalModel = staticCompositionLocalOf<SalonViewModel> { error("Salon ViewModel required") }
val LocalScreen = staticCompositionLocalOf<ScreenState> { error("Salon state required") }

@Composable fun SalonTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) darkColorScheme(
        primary = ChampagneGold,
        onPrimary = CharcoalBg,
        secondary = AntiqueBronze,
        onSecondary = WarmIvory,
        background = CharcoalBg,
        onBackground = WarmIvory,
        surface = GraphiteSurface,
        surfaceContainer = ElevatedSurface,
        onSurface = WarmIvory,
        onSurfaceVariant = MutedWarmGray,
        outline = AntiqueBronze.copy(alpha = 0.4f)
    ) else lightColorScheme(
        primary = AntiqueBronze,
        onPrimary = Color.White,
        secondary = ChampagneGold,
        onSecondary = CharcoalBg,
        background = WarmIvory,
        onBackground = CharcoalBg,
        surface = Color(0xFFFFFCF5),
        surfaceContainer = Color(0xFFF0ECDF),
        onSurface = CharcoalBg,
        onSurfaceVariant = Color(0xFF5A544A),
        outline = AntiqueBronze.copy(alpha = 0.5f)
    )
    val base = Typography()
    MaterialTheme(colorScheme=colors, typography=base.copy(
        headlineLarge=base.headlineLarge.copy(fontFamily=FontFamily.Serif,fontSize=36.sp),
        headlineMedium=base.headlineMedium.copy(fontFamily=FontFamily.Serif),
        titleLarge=base.titleLarge.copy(fontFamily=FontFamily.Serif),
        labelLarge=base.labelLarge.copy(fontWeight=FontWeight.Medium)
    ), content=content)
}

enum class BrandLogoSize(val dp: Dp, val borderWidth: Dp) {
    COMPACT(24.dp, 1.dp),
    MEDIUM(36.dp, 1.25.dp),
    HERO(104.dp, 1.75.dp)
}

@Composable
fun BrandLogo(
    size: BrandLogoSize = BrandLogoSize.MEDIUM,
    modifier: Modifier = Modifier,
    customSize: Dp = size.dp,
    contentDescription: String? = "Laurel & Trim Logo"
) {
    val borderColor = ChampagneGold.copy(alpha = if (isSystemInDarkTheme()) 0.72f else 0.88f)
    Surface(
        modifier = modifier.size(customSize),
        shape = CircleShape,
        color = BrandLogoBg,
        border = BorderStroke(size.borderWidth, borderColor),
        tonalElevation = 0.dp
    ) {
        Image(
            painter = painterResource(id = R.drawable.laurel_trim_logo),
            contentDescription = contentDescription,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape),
            contentScale = ContentScale.Crop
        )
    }
}

@Composable fun Botanical(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w=size.width; val h=size.height
        val stem=Path().apply { moveTo(w*.12f,h*.97f); quadraticBezierTo(w*.52f,h*.7f,w*.84f,h*.04f) }
        drawPath(stem,Gold.copy(alpha=.5f),style=Stroke(width=1.2.dp.toPx()))
        for(i in 0..6) {
            val f=i/7f; val x=w*(.18f+.63f*f); val y=h*(.91f-.79f*f)
            for (side in listOf(-1,1)) rotate(if(side<0) -33f else 52f,Offset(x,y)) {
                val leaf=Path().apply { moveTo(x,y); quadraticBezierTo(x-w*.13f,y-h*.09f,x,y-h*.20f)
                    quadraticBezierTo(x+w*.11f,y-h*.09f,x,y); close() }
                drawPath(leaf,Gold.copy(alpha=.52f),style=Stroke(width=.8.dp.toPx()))
            }
        }
    }
}
@Composable fun Hero(
    eyebrow: String,
    title: String,
    detail: String,
    emblem: (@Composable () -> Unit)? = null,
    action: (@Composable ()->Unit)? = null
) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Ink)) {
        Botanical(Modifier.align(Alignment.CenterEnd).width(118.dp).height(156.dp))
        Column(Modifier.padding(24.dp).fillMaxWidth(.82f),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                emblem?.invoke()
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(eyebrow.uppercase(),color=Gold,style=MaterialTheme.typography.labelSmall,letterSpacing=2.sp)
                    Text(title,color=Ivory,style=MaterialTheme.typography.headlineLarge)
                }
            }
            if(detail.isNotBlank()) Text(detail,color=Ivory.copy(alpha=.85f),style=MaterialTheme.typography.bodyMedium)
            action?.invoke()
        }
    }
}
@Composable fun Section(title:String) {
    Text(title,Modifier.padding(top=10.dp).semantics { heading() },style=MaterialTheme.typography.headlineMedium)
}
@Composable fun Panel(content:@Composable ColumnScope.()->Unit) {
    Surface(shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surface,tonalElevation=1.dp,
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.24f))) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp),content=content)
    }
}
@Composable fun Detail(title:String,detail:String="") {
    Text(title,style=MaterialTheme.typography.titleMedium)
    if(detail.isNotBlank()) Text(detail,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable fun Empty(text:String) { Text(text,Modifier.fillMaxWidth().padding(vertical=8.dp),color=MaterialTheme.colorScheme.onSurfaceVariant) }
@Composable fun Primary(label:String,enabled:Boolean=true,click:()->Unit) {
    Button(onClick=click,enabled=enabled && !LocalScreen.current.busy,shape=RoundedCornerShape(12.dp),modifier=Modifier.heightIn(min=46.dp)) { Text(label) }
}
@Composable fun Action(label:String,enabled:Boolean=true,click:()->Unit) {
    OutlinedButton(onClick=click,enabled=enabled && !LocalScreen.current.busy,shape=RoundedCornerShape(12.dp)) { Text(label) }
}
@Composable fun Money(v:String) { Text(SalonRules.money(v,LocalScreen.current.currency),fontWeight=FontWeight.SemiBold) }
@Composable fun Remote(section:String, input:JSONObject=obj(), content:@Composable (JSONObject)->Unit) {
    val model=LocalModel.current; val revision=LocalScreen.current.revision; var retry by remember { mutableIntStateOf(0) }
    val keyInput=input.toString()
    key(section,keyInput) {
        val initial=remember(section,keyInput) { model.peek(section,input) }
        val result by produceState<Load<JSONObject>>(
            initialValue = if (initial != null) Load.Ready(initial) else Load.Loading,
            revision, retry
        ) {
            val hasData = value is Load.Ready
            val silent = hasData && retry == 0
            try {
                val fresh = model.read(section, input, silent = silent)
                value = Load.Ready(fresh)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is ApiError && e.status == 401) {
                    value = Load.Failed(model.handle(e))
                } else if (!hasData) {
                    value = Load.Failed(model.handle(e))
                }
            }
        }
        when(val r=result) {
            Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is Load.Failed -> Panel { Text(r.message); Action("Retry"){retry++} }
            is Load.Ready -> content(r.value)
        }
    }
}
@Composable fun Photo(path:String,description:String) {
    if(path.isBlank()) return
    val model=LocalModel.current
    val url by produceState<String?>(null,path) {
        value=try {model.photo(path)} catch(e:Exception) { if(e is CancellationException) throw e; null }
    }
    url?.let { AsyncImage(it,description,Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(10.dp)),contentScale=ContentScale.Crop) }
}
@Composable fun PhotoButton(folder:String,action:String,id:String?=null) {
    val model=LocalModel.current; val state=LocalScreen.current
    val owner=state.identity.child(if(folder=="profile") "profile" else "branch").str("id")
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { model.upload(it,folder,owner,action,id) } }
    Action(state.uploadStatus.ifBlank { "Choose photograph" }) { launcher.launch("image/*") }
}

fun crmCustomerFields(c: JSONObject = obj()) = listOf(
    Field("name", "Full Name", c.str("display_name")),
    Field("phone", "Contact Phone", c.str("phone"), type = "phone"),
    Field("email", "Email Address", c.str("email"), type = "email", required = false),
    Field("birthday", "Date of Birth", c.str("birthday"), type = "date", required = false),
    Field("billing_address", "Street Address", c.str("billing_address"), required = false),
    Field("billing_city", "City", c.str("billing_city"), required = false),
    Field("preferences", "Internal Notes & Preferences", c.str("preferences"), type = "long", required = false)
)

data class Choice(val value:String,val label:String)
data class Field(val key:String,val title:String,val initial:String="",val type:String="text",val options:List<Choice> = emptyList(),val required:Boolean=true)
fun options(vararg items:String) = items.map { Choice(it,SalonRules.label(it)) }
fun List<JSONObject>.choices(key:String="name")=map { Choice(it.str("id"),it.str(key)) }

@Composable fun Select(title:String,items:List<Choice>,value:String,changed:(String)->Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick={open=true},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp)) {
            Text(title + " · " + (items.firstOrNull { it.value==value }?.label ?: "Choose"),Modifier.weight(1f)); Text("▾")
        }
        DropdownMenu(expanded=open,onDismissRequest={open=false},modifier=Modifier.heightIn(max=360.dp)) {
            items.forEach { DropdownMenuItem(text={Text(it.label)},onClick={changed(it.value);open=false}) }
        }
    }
}
@Composable fun DateField(title:String,value:String,withTime:Boolean=false,changed:(String)->Unit) {
    val context=LocalContext.current; val zone=LocalScreen.current.zone
    val date=runCatching { if(withTime) Instant.parse(value).atZone(zone).toLocalDate() else LocalDate.parse(value) }.getOrElse { LocalDate.now(zone) }
    Action(title+" · "+(if(value.isBlank()) "Choose" else if(withTime) SalonRules.time(value,zone) else value)) {
        DatePickerDialog(context,{ _,y,m,d ->
            val selected=LocalDate.of(y,m+1,d)
            if(withTime) TimePickerDialog(context,{_,h,min -> changed(selected.atTime(h,min).atZone(zone).toInstant().toString())},9,0,true).show()
            else changed(selected.toString())
        },date.year,date.monthValue-1,date.dayOfMonth).show()
    }
}
@Composable fun TimeField(title:String,value:String,defaultHour:Int=9,defaultMinute:Int=0,changed:(String)->Unit) {
    val context=LocalContext.current
    val initial=runCatching { LocalTime.parse(value.trim()) }.getOrNull()
    val hour=initial?.hour ?: defaultHour
    val minute=initial?.minute ?: defaultMinute
    Action(title+" · "+(if(value.isBlank()) "Choose" else SalonRules.formatShiftTime(value))) {
        TimePickerDialog(context,{ _,h,m ->
            changed(String.format(Locale.ROOT,"%02d:%02d",h,m))
        },hour,minute,true).show()
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun EditAction(label:String,action:String,fields:List<Field> = emptyList(),extra:JSONObject=obj(),detail:String="",
                            onSubmitted:(JSONObject,JSONObject)->Unit={_,_->},complete:(JSONObject)->Unit={}) {
    val model=LocalModel.current; val state=LocalScreen.current
    var open by remember { mutableStateOf(false) }
    Action(label) { open=true }
    if(!open) return
    val values=remember { mutableStateMapOf<String,String>().apply { fields.forEach { put(it.key,it.initial) } } }
    ModalBottomSheet(onDismissRequest={ if(!state.busy) open=false },sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal=22.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Section(label); if(detail.isNotBlank()) Text(detail)
            for(f in fields) {
                val value=values[f.key].orEmpty(); val set:(String)->Unit={values[f.key]=it}
                val error=SalonRules.fieldError(f.type,value,f.required)
                when(f.type) {
                    "choice" -> Select(f.title,f.options,value,set)
                    "bool" -> Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) { Text(f.title,Modifier.weight(1f)); Switch(value=="true",{set(it.toString())}) }
                    "date","instant" -> DateField(f.title,value,f.type=="instant",set)
                    "time" -> TimeField(f.title,value,if(f.key=="closes") 18 else 9,0,set)
                    "multi" -> { Text(f.title); for(option in f.options) {
                        val selected=value.split(',').filter(String::isNotBlank).toSet()
                        Row(verticalAlignment=Alignment.CenterVertically) { Checkbox(option.value in selected,{check->set((if(check) selected+option.value else selected-option.value).joinToString(","))});Text(option.label) }
                    } }
                    else -> OutlinedTextField(value,set,label={Text(f.title)},singleLine=f.type!="long",modifier=Modifier.fillMaxWidth(),
                        isError=error!=null,
                        supportingText=error?.let { msg -> { Text(msg) } },
                        visualTransformation=if(f.type=="password") PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions=KeyboardOptions(keyboardType=when(f.type) {
                            "number"->KeyboardType.Decimal
                            "password"->KeyboardType.Password
                            "phone"->KeyboardType.Phone
                            "email"->KeyboardType.Email
                            else->KeyboardType.Text
                        }))
                }
            }
            val hasShiftTimes=fields.any{it.key=="opens" && it.type=="time"} && fields.any{it.key=="closes" && it.type=="time"}
            val shiftOrderError=if(hasShiftTimes && !values["opens"].isNullOrBlank() && !values["closes"].isNullOrBlank() &&
                !SalonRules.validShiftWindow(values["opens"].orEmpty(),values["closes"].orEmpty())) "Closing time must be after opening time." else null
            if(shiftOrderError!=null) Text(shiftOrderError,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
            if(state.message.isNotBlank() && state.message!="Saved") Text(state.message,style=MaterialTheme.typography.bodySmall)
            val valid=shiftOrderError==null && fields.all {
                val v=values[it.key].orEmpty()
                (!it.required || v.isNotBlank()) && SalonRules.fieldError(it.type,v,it.required)==null
            }
            Primary("Confirm", valid) {
                val data=JSONObject(extra.toString())
                for(f in fields) {
                    val v=values[f.key].orEmpty()
                    if(f.type=="multi") data.put(f.key,JSONArray(v.split(',').filter(String::isNotBlank)))
                    else if(f.type=="bool") data.put(f.key,v=="true")
                    else if(v.isNotBlank()) data.put(f.key,if(f.type=="password") v else v.trim())
                    else if(f.type in listOf("date","instant","time","choice","number","phone","email")) data.put(f.key,JSONObject.NULL)
                    else data.put(f.key,"")
                }
                model.command(action,data) { open=false;onSubmitted(data,it);complete(it) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
@Composable fun Pager(page:Int,count:Int,change:(Int)->Unit) {
    if(page>0 || count==50) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(page>0) Action("Previous") {change(page-1)}
        if(count==50) Action("Next") {change(page+1)}
    }
}
