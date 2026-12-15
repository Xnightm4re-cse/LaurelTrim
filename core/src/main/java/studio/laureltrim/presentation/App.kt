package studio.laureltrim.presentation

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.*
import java.time.LocalDate
import studio.laureltrim.contract.*
import studio.laureltrim.domain.SalonRules

@Composable
private fun salonTextFieldColors(isDark: Boolean) = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = if (isDark) ElevatedSurface else Color.White,
    unfocusedContainerColor = if (isDark) GraphiteSurface else Color(0xFFFAF7F2),
    focusedBorderColor = if (isDark) ChampagneGold else AntiqueBronze,
    unfocusedBorderColor = if (isDark) ChampagneGold.copy(alpha = 0.24f) else AntiqueBronze.copy(alpha = 0.34f),
    focusedLabelColor = if (isDark) ChampagneGold else AntiqueBronze,
    unfocusedLabelColor = if (isDark) MutedWarmGray else Color(0xFF5D564C),
    cursorColor = if (isDark) ChampagneGold else AntiqueBronze,
    focusedTextColor = if (isDark) WarmIvory else Color(0xFF111114),
    unfocusedTextColor = if (isDark) WarmIvory else Color(0xFF111114)
)

@Composable fun SalonApp(model:SalonViewModel, management:Boolean) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {model.start(management)}
    CompositionLocalProvider(LocalModel provides model,LocalScreen provides state) {
        SalonTheme {
            Surface(modifier=Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
                when(state.gate) {
                    Gate.STARTING -> Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {CircularProgressIndicator(color=ChampagneGold)}
                    Gate.LOGIN -> AuthScreen(management)
                    Gate.FAILED -> Column(Modifier.systemBarsPadding().padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Section("Connect to the salon");Text(state.message)
                        Primary("Retry"){model.start(management,true)};Action("Sign out"){model.logout()}
                    }
                    Gate.READY -> Workspace(management)
                }
            }
        }
    }
}

@Composable
private fun AuthScreen(management: Boolean) {
    val model = LocalModel.current; val state = LocalScreen.current
    val isDark = LocalSalonDarkTheme.current
    var mode by rememberSaveable { mutableStateOf(if (management) "staff" else "login") }
    var identity by rememberSaveable { mutableStateOf("") }; var name by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }; var code by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    LaunchedEffect(state.nextAuth, state.message) { if (state.nextAuth.isNotBlank()) mode = state.nextAuth }
    val titles = mapOf(
        "staff" to "Team Sign In", "login" to "Welcome Back", "join" to "Join the Studio", "recover" to "Recover Account",
        "phone" to "Continue by Phone", "sms" to "Verify Phone", "recovery" to "Choose New Password", "signup" to "Verify Email"
    )
    val fieldColors = salonTextFieldColors(isDark)
    val goldAccent = if (isDark) ChampagneGold else AntiqueBronze
    val buttonTextColor = if (isDark) CharcoalBg else Color.White

    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StaggeredEntrance(0) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(144.dp)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        ChampagneGold.copy(alpha = if (isDark) 0.24f else 0.20f),
                                        ChampagneGold.copy(alpha = 0.06f),
                                        Color.Transparent
                                    )
                                ),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        BrandLogo(
                            size = BrandLogoSize.HERO,
                            customSize = 104.dp,
                            contentDescription = "Laurel & Trim Gents Parlour Logo"
                        )
                    }
                    Text(
                        text = if (management) "SALON DESK" else "YOUR STUDIO",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 2.sp
                    )
                    Text(
                        text = if (management) "Staff & Management Portal" else "Appointments & Membership",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                }
            }

            StaggeredEntrance(1) {
                TactileCard(contentPadding = PaddingValues(18.dp)) {
                    Text(
                        text = titles[mode].orEmpty(),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (mode == "join") {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Full name") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors
                        )
                    }
                    OutlinedTextField(
                        value = identity,
                        onValueChange = { identity = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = when (mode) {
                                "phone", "sms" -> KeyboardType.Phone
                                "staff" -> KeyboardType.Text
                                else -> KeyboardType.Email
                            }
                        ),
                        label = {
                            Text(
                                when (mode) {
                                    "staff" -> "Employee ID (e.g. LT-1001)"
                                    "phone", "sms" -> "Phone with country code"
                                    "login" -> "Email or phone"
                                    else -> "Email"
                                }
                            )
                        }
                    )
                    if (mode in listOf("signup", "sms", "recovery")) {
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text("Verification code") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                    val needsPassword = mode in listOf("login", "staff", "join", "recovery")
                    if (needsPassword) {
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(if (mode == "recovery") "New password" else "Password") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            trailingIcon = {
                                TextButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Text(
                                        if (passwordVisible) "Hide" else "Show",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                        )
                    }
                    if (!model.configured) {
                        Text(
                            "Connect this build to your salon using the Supabase settings in local.properties.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state.message.isNotBlank()) {
                        Text(state.message, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                    }
                    val valid = identity.isNotBlank() && (!needsPassword || password.isNotBlank()) && (mode != "join" || name.isNotBlank()) &&
                        (mode !in listOf("join", "recovery") || password.length >= 10) && (mode !in listOf("sms", "signup", "recovery") || code.isNotBlank())
                    val submitLabel = when (mode) {
                        "staff", "login" -> "Sign In"
                        "join" -> "Create Account"
                        "phone", "recover" -> "Send Code"
                        else -> "Verify"
                    }
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { model.auth(mode, identity, password, name, code) },
                        enabled = valid && !state.busy,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = goldAccent,
                            contentColor = buttonTextColor,
                            disabledContainerColor = goldAccent.copy(alpha = 0.28f),
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        if (state.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = buttonTextColor
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(submitLabel, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
                    }
                }
            }

            if (!management) {
                val switch: (String) -> Unit = { mode = it; password = ""; code = ""; model.clearAuthMessage() }
                if (mode == "login") {
                    Action("Create an account", modifier = Modifier.fillMaxWidth()) { switch("join") }
                    Action("Use a phone code", modifier = Modifier.fillMaxWidth()) { switch("phone") }
                    TextButton(onClick = { switch("recover") }) { Text("Forgot password?", color = MaterialTheme.colorScheme.primary) }
                } else {
                    Action("Back to sign in", modifier = Modifier.fillMaxWidth()) { switch("login") }
                }
            }
        }
    }
}

private data class Tab(val route:String,val label:String)
@Composable private fun TabIcon(kind:String) {
    val tint=LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        val u=size.width/24; val pen=Stroke(width=1.6f*u)
        fun line(x:Float,y:Float,a:Float,b:Float)=drawLine(tint,Offset(x*u,y*u),Offset(a*u,b*u),1.6f*u)
        when(kind) {
            "home" -> { line(2f,11f,12f,3f);line(12f,3f,22f,11f);line(5f,10f,5f,21f);line(5f,21f,19f,21f);line(19f,21f,19f,10f) }
            "visits","calendar" -> {drawRect(tint,Offset(3*u,5*u),Size(18*u,16*u),style=pen);line(3f,10f,21f,10f);line(8f,2f,8f,7f);line(16f,2f,16f,7f)}
            "wallet" -> {drawRect(tint,Offset(2*u,5*u),Size(20*u,15*u),style=pen);line(2f,10f,22f,10f);line(6f,16f,11f,16f)}
            "shift" -> {drawCircle(tint,9*u,style=pen);line(12f,6f,12f,12f);line(12f,12f,16f,15f)}
            else -> {for(x in listOf(3,14)) for(y in listOf(3,14)) drawRect(tint,Offset(x*u,y*u),Size(7*u,7*u),style=pen)}
        }
    }
}
@Composable private fun Workspace(management:Boolean) {
    val nav=rememberNavController(); val model=LocalModel.current; val state=LocalScreen.current
    val route=nav.currentBackStackEntryAsState().value?.destination?.route ?: "home"
    val lifecycle=LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) { lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.observeChanges() } }
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver { _,event -> if(event==Lifecycle.Event.ON_RESUME) model.silentRefresh(refreshIdentity=true) }
        lifecycle.lifecycle.addObserver(observer);onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val tabs=if(management) listOf(Tab("home","Today"),Tab("calendar","Calendar"),Tab("shift","My shift"),Tab("tools","Tools"))
        else listOf(Tab("home","Studio"),Tab("catalog","Services"),Tab("visits","Visits"),Tab("wallet","Wallet"))
    val go:(String)->Unit={target->nav.navigate(target){launchSingleTop=true}}
    val snackbar=remember {SnackbarHostState()}
    val unreadBadge=SalonRules.unreadBadgeText(state.unreadCount)
    val isDark=LocalSalonDarkTheme.current
    val tabRoutes=remember(tabs) { tabs.map { it.route }.toSet() }
    val hairlineColor=MaterialTheme.colorScheme.outline.copy(alpha=if(isDark) 0.24f else 0.30f)
    LaunchedEffect(state.message){if(state.message.isNotBlank()) {snackbar.showSnackbar(state.message);model.notice("")}}
    Scaffold(
        containerColor=MaterialTheme.colorScheme.background,
        snackbarHost={SnackbarHost(snackbar)},
        topBar={
            Surface(color=if(isDark) CharcoalBg else MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                    val topLevel = route in tabRoutes
                    Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                        if(!topLevel) {
                            TextButton(onClick={nav.popBackStack()}){Text("Back")}
                        } else {
                            BrandLogo(size = BrandLogoSize.COMPACT, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("LAUREL & TRIM",Modifier.weight(1f),fontFamily=FontFamily.Serif,letterSpacing=1.4.sp,fontSize=17.sp)
                        TextButton(onClick={go("inbox")}) {
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                Text("Inbox")
                                if(unreadBadge!=null) {
                                    Badge(
                                        containerColor=MaterialTheme.colorScheme.primary,
                                        contentColor=MaterialTheme.colorScheme.onPrimary
                                    ) { Text(unreadBadge) }
                                }
                            }
                        }
                        TextButton(onClick={go("account")}){Text("Account")}
                    }
                    if(state.uploadStatus.isNotBlank()) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.primary)
                        Text(
                            state.uploadStatus,
                            modifier=Modifier.padding(horizontal=16.dp,vertical=4.dp),
                            style=MaterialTheme.typography.bodySmall,
                            color=MaterialTheme.colorScheme.primary
                        )
                    }
                    HorizontalDivider(color=hairlineColor,thickness=1.dp)
                }
            }
        },
        floatingActionButton={
            if(management && route=="home" && state.can("schedule.manage")) {
                FloatingActionButton(
                    onClick={go("book/any/self/new")},
                    shape=CircleShape,
                    containerColor=if(isDark) ChampagneGold else AntiqueBronze,
                    contentColor=if(isDark) CharcoalBg else Color.White,
                    elevation=FloatingActionButtonDefaults.elevation(defaultElevation=4.dp,pressedElevation=8.dp)
                ) {
                    Text("+",fontSize=24.sp,fontWeight=FontWeight.Light)
                }
            }
        },
        bottomBar={
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider(color=hairlineColor,thickness=1.dp)
                NavigationBar(
                    containerColor=if(isDark) CharcoalBg else Color.White,
                    tonalElevation=0.dp
                ) {
                    tabs.forEach {tab->
                        val selected=route==tab.route
                        NavigationBarItem(
                            selected=selected,
                            onClick={nav.navigate(tab.route){
                                popUpTo("home"){saveState=true};launchSingleTop=true;restoreState=true
                            }},
                            icon={TabIcon(tab.route)},
                            label={Text(tab.label,fontWeight=if(selected) FontWeight.SemiBold else FontWeight.Normal)},
                            colors=NavigationBarItemDefaults.colors(
                                selectedIconColor=MaterialTheme.colorScheme.primary,
                                selectedTextColor=MaterialTheme.colorScheme.primary,
                                indicatorColor=MaterialTheme.colorScheme.primary.copy(alpha=if(isDark) 0.18f else 0.14f),
                                unselectedIconColor=MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor=MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        }
    ) {padding->
        Box(Modifier.padding(padding).fillMaxSize(),contentAlignment=Alignment.TopCenter) {
            NavHost(
                navController=nav,
                startDestination="home",
                modifier=Modifier.widthIn(max=800.dp).fillMaxWidth(),
                enterTransition={
                    if(initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes) {
                        fadeIn(tween(200))+scaleIn(initialScale=0.985f,animationSpec=tween(200))
                    } else {
                        slideInHorizontally(SalonMotion.OffsetSpring){it/6}+fadeIn(tween(220))
                    }
                },
                exitTransition={
                    if(initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes) {
                        fadeOut(tween(150))
                    } else {
                        slideOutHorizontally(SalonMotion.OffsetSpring){-it/8}+fadeOut(tween(160))
                    }
                },
                popEnterTransition={
                    if(initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes) {
                        fadeIn(tween(200))+scaleIn(initialScale=0.985f,animationSpec=tween(200))
                    } else {
                        slideInHorizontally(SalonMotion.OffsetSpring){-it/6}+fadeIn(tween(220))
                    }
                },
                popExitTransition={
                    if(initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes) {
                        fadeOut(tween(150))
                    } else {
                        slideOutHorizontally(SalonMotion.OffsetSpring){it/6}+fadeOut(tween(160))
                    }
                }
            ) {
                composable("home"){ Page { if(management) DeskHome(go) else CustomerHome(go) } }
                composable("account"){Page {Account(management,go)}}
                composable("inbox"){Page {Inbox()}}
                composable("catalog"){Page {Catalog(go,manage=false)}}
                composable("visits"){Page {Visits(go,false)}}
                composable("calendar"){Page {Visits(go,true)}}
                composable("wallet"){Page {Wallet(management)}}
                composable("shift"){Page {Shift()}}
                composable("tools"){Page {Tools(go)}}
                composable("team"){Page {Team()}}
                composable("people"){Page {People(go)}}
                composable("stock"){Page {Stock()}}
                composable("reports"){Page {Reports()}}
                composable("plans"){Page {PlanAdmin()}}
                composable("services"){Page {Catalog(go,manage=true)}}
                composable("book/{service}/{customer}/{visit}"){entry->Page {
                    Booking(entry.arguments?.getString("service").orEmpty(),entry.arguments?.getString("customer").orEmpty(),
                        entry.arguments?.getString("visit").orEmpty()) {go(if(management) "calendar" else "visits")}
                }}
                composable("history/{customer}"){entry->Page {Visits(go,true,entry.arguments?.getString("customer"))}}
            }
        }
    }
}
@Composable private fun Page(content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal=20.dp,vertical=12.dp),
        verticalArrangement=Arrangement.spacedBy(11.dp),content=content)
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangePasswordSheet(open: Boolean, onDismiss: () -> Unit) {
    if (!open) return
    val model = LocalModel.current; val state = LocalScreen.current
    val isDark = LocalSalonDarkTheme.current
    val fieldColors = salonTextFieldColors(isDark)
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    val passwordError = SalonRules.passwordError(newPassword)
    val confirmError = if (confirmPassword.isNotEmpty() && newPassword != confirmPassword) "Passwords do not match." else null
    val canSubmit = SalonRules.canSubmitPasswordChange(newPassword, confirmPassword)
    ModalBottomSheet(
        onDismissRequest = { if (!state.busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 22.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Section("Change password")
            Text(
                "Choose a new password of at least ${SalonRules.MIN_PASSWORD_LENGTH} characters.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = newPassword,
                onValueChange = { newPassword = it },
                label = { Text("New password (min ${SalonRules.MIN_PASSWORD_LENGTH} characters)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                isError = passwordError != null,
                supportingText = passwordError?.let { msg -> { Text(msg) } },
                trailingIcon = {
                    TextButton(onClick = { showNew = !showNew }) {
                        Text(if (showNew) "Hide" else "Show", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                },
                visualTransformation = if (showNew) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                label = { Text("Confirm new password") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                isError = confirmError != null,
                supportingText = confirmError?.let { msg -> { Text(msg) } },
                trailingIcon = {
                    TextButton(onClick = { showConfirm = !showConfirm }) {
                        Text(if (showConfirm) "Hide" else "Show", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                },
                visualTransformation = if (showConfirm) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            if (state.message.isNotBlank() && state.message != "Password updated") {
                Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Primary("Update password", canSubmit, modifier = Modifier.fillMaxWidth()) {
                model.command("update_password", obj("password" to newPassword)) {
                    newPassword = ""
                    confirmPassword = ""
                    onDismiss()
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AccountRow(
    title: String,
    subtitle: String,
    badge: String? = null,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!badge.isNullOrBlank()) {
            Badge(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) { Text(badge) }
        }
        SalonGlyph(
            SalonGlyphType.CHEVRON,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
fun Account(management: Boolean, go: (String) -> Unit) {
    val s = LocalScreen.current; val model = LocalModel.current
    val isDark = LocalSalonDarkTheme.current
    val p = s.identity.child("profile"); val c = s.identity.child("customer")
    val staff = s.identity.child("staff"); val branch = s.identity.child("branch")
    val roleList = s.identity.rows("roles")
    val roleTitles = roleList.map { it.str("title") }.filter(String::isNotBlank)
    val isPrivilegedStaff = roleList.any { it.str("code") in setOf("owner", "manager") }
    val unreadBadge = SalonRules.unreadBadgeText(s.unreadCount)
    val hairline = MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.25f else 0.35f)

    var showChangePassword by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val notificationLauncher = if (Build.VERSION.SDK_INT >= 33) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            model.notice(if (allowed) "Push notifications enabled" else "Notification permission was declined")
        }
    } else null

    Section("Your account")

    StaggeredEntrance(0) {
        if (management) {
            val staffName = staff.str("name").ifBlank { p.str("full_name") }
            val photoPath = staff.str("photo_path").ifBlank { p.str("photo_path") }
            val empCode = staff.str("employee_code")
            val designation = staff.str("designation")
            val contact = listOf(p.str("email"), p.str("phone")).filter(String::isNotBlank).joinToString(" · ")

            TactileCard(contentPadding = PaddingValues(16.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PersonAvatar(name = staffName, photoPath = photoPath, size = 60.dp, highlight = true)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            staffName.ifBlank { "Staff Member" },
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (empCode.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f)
                                ) {
                                    Text(
                                        empCode,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            if (designation.isNotBlank()) {
                                Text(
                                    designation,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (roleTitles.isNotEmpty()) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                roleTitles.forEach { roleTitle ->
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, hairline)
                                    ) {
                                        Text(
                                            roleTitle,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                    BrandLogo(size = BrandLogoSize.COMPACT, customSize = 28.dp, contentDescription = "Laurel & Trim emblem")
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = hairline)

                if (branch.str("name").isNotBlank()) {
                    Text("Branch · " + branch.str("name"), style = MaterialTheme.typography.bodySmall)
                }
                if (contact.isNotBlank()) {
                    Text(contact, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (staff.str("id").isNotBlank() && (s.can("roles.manage") || (s.can("staff.manage") && !isPrivilegedStaff))) {
                    PhotoButton("team", "staff_edit", staff.str("id"))
                }
            }
        } else {
            TactileCard {
                Photo(p.str("photo_path"), "Profile photograph")
                Detail(p.str("full_name"), p.str("email"))
                Text(p.str("phone"))
                Text("Member since " + p.str("created_at").take(10))
                Text("Customer ID · " + c.str("id"), style = MaterialTheme.typography.bodySmall)
                PhotoButton("profile", "profile")
            }
        }
    }

    if (!management) {
        Remote("catalog") { catalog ->
            EditAction(
                "Edit profile", "profile",
                listOf(
                    Field("full_name", "Full name", p.str("full_name")),
                    Field("phone", "Contact phone", p.str("phone"), required = false),
                    Field("birthday", "Date of birth", c.str("birthday"), "date", required = false),
                    Field("gender", "Gender", c.str("gender"), required = false),
                    Field("billing_address", "Billing address", c.str("billing_address"), required = false),
                    Field("billing_city", "City", c.str("billing_city"), required = false),
                    Field("billing_country", "Country", c.str("billing_country"), required = false),
                    Field("preferences", "Grooming preferences", c.str("preferences"), "long", required = false),
                    Field(
                        "preferred_stylist", "Preferred stylist", c.str("preferred_stylist"), "choice",
                        listOf(Choice("", "Any stylist")) + catalog.rows("stylists").choices(), false
                    )
                )
            )
            EditAction("Change sign-in email", "update_email", listOf(Field("email", "New email address")))
            Detail("Referral code", c.str("referral_code"))
            EditAction("Apply referral code", "referral", listOf(Field("code", "Referral code")))
        }
    }

    StaggeredEntrance(1) {
        TactileCard(contentPadding = PaddingValues(0.dp)) {
            AccountRow(
                title = "Inbox & notifications",
                subtitle = if (unreadBadge != null) "$unreadBadge unread message(s)" else "All notifications caught up",
                badge = unreadBadge,
                onClick = { go("inbox") }
            )
            if (management) {
                HorizontalDivider(color = hairline)
                AccountRow(
                    title = "Change password",
                    subtitle = "Minimum ${SalonRules.MIN_PASSWORD_LENGTH} characters",
                    onClick = { showChangePassword = true }
                )
            }
            if (notificationLauncher != null) {
                HorizontalDivider(color = hairline)
                AccountRow(
                    title = "Push notifications",
                    subtitle = "Manage system alert permission",
                    onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                )
            }
            HorizontalDivider(color = hairline)
            AccountRow(
                title = "Refresh profile",
                subtitle = "Sync roles, branch & schedule cache",
                onClick = { model.silentRefresh(refreshIdentity = true) }
            )
        }
    }

    StaggeredEntrance(2) {
        DestructiveAction("Sign out", modifier = Modifier.fillMaxWidth()) {
            confirmSignOut = true
        }
    }

    ChangePasswordSheet(open = showChangePassword, onDismiss = { showChangePassword = false })

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { if (!s.busy) confirmSignOut = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Sign out") },
            text = { Text("Sign out of this device? You can sign back in anytime with your credentials.") },
            confirmButton = {
                Button(
                    enabled = !s.busy,
                    onClick = {
                        confirmSignOut = false
                        model.logout()
                    }
                ) { Text("Sign out") }
            },
            dismissButton = {
                TextButton(enabled = !s.busy, onClick = { confirmSignOut = false }) { Text("Cancel") }
            }
        )
    }
}
@Composable fun Inbox() {
    val state=LocalScreen.current;val model=LocalModel.current;var page by rememberSaveable{mutableIntStateOf(0)}
    Section("Inbox")
    Remote("inbox",obj("page" to page)){data->
        val items=data.rows("notifications")
        if(items.isEmpty()) Empty("You’re up to date.")
        items.forEach {n->Panel {Detail(n.str("title"),n.str("body"))
            if(n.str("read_at").isBlank()) Action("Mark as read"){model.command("notification_read",obj("id" to n.str("id")))}
        }}
        Pager(page,items.size){page=it}
        val prefs=data.child("preferences")
        EditAction("Notification preferences","preferences",listOf("bookings","membership","offers","operations","rewards").map {
            Field(it,studio.laureltrim.domain.SalonRules.label(it),prefs.optBoolean(it).toString(),"bool")
        })
        if(state.staffId.isBlank()) EditAction("Contact the salon","support",listOf(Field("message","How can we help?",type="long")))
        if(state.staffId.isBlank() || state.can("crm.manage")) {
            Section("Support");val tickets=data.rows("tickets")
            if(tickets.isEmpty()) Empty("No support requests.")
            tickets.forEach {t->Panel { Detail(t.str("customer"),t.str("message"));Text(t.str("response","Awaiting a reply"))
                if(state.can("crm.manage")) EditAction("Reply","support_reply",listOf(Field("response","Response",t.str("response"),"long")),obj("id" to t.str("id")))
            }}
            if(state.can("crm.manage")) {Section("Customer feedback");data.rows("reviews").forEach{r->Panel{Detail(r.str("customer")+" · "+r.str("rating")+"/5",r.str("comment"))}}}
        }
    }
}
