package studio.laureltrim.presentation

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring as ComposeSpring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import studio.laureltrim.contract.*
import studio.laureltrim.core.R
import studio.laureltrim.domain.PeopleFilter
import studio.laureltrim.domain.SalonRules

val CharcoalBg = Color(0xFF0A0A0C)
val BrandLogoBg = Color(0xFF030405)
val GraphiteSurface = Color(0xFF141418)
val ElevatedSurface = Color(0xFF1B1B21)
val ChampagneGold = Color(0xFFDFBA6B)
val AntiqueBronze = Color(0xFF9A6A34)
val WarmIvory = Color(0xFFF6F1E8)
val MutedWarmGray = Color(0xFF9E988E)
val AlabasterBg = Color(0xFFF7F3EC)
val StoneSurface = Color(0xFFEDE7DC)

val Ink = CharcoalBg
val Gold = ChampagneGold
val Ivory = WarmIvory
private val Bark = AntiqueBronze
val LocalModel = staticCompositionLocalOf<SalonViewModel> { error("Salon ViewModel required") }
val LocalScreen = staticCompositionLocalOf<ScreenState> { error("Salon state required") }
val LocalSalonDarkTheme = staticCompositionLocalOf { false }

object SalonMotion {
    val Spring: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = ComposeSpring.StiffnessMediumLow)
    val SnappySpring: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = ComposeSpring.StiffnessMedium)
    val DpSpring: SpringSpec<Dp> = spring(dampingRatio = 0.78f, stiffness = ComposeSpring.StiffnessMedium)
    val OffsetSpring: SpringSpec<IntOffset> = spring(dampingRatio = 0.78f, stiffness = ComposeSpring.StiffnessMediumLow)
    val IntSizeSpring: SpringSpec<IntSize> = spring(dampingRatio = 0.78f, stiffness = ComposeSpring.StiffnessMediumLow)
    const val EnterDurationMs = 240
}

@Composable
fun SalonTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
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
        outline = ChampagneGold.copy(alpha = 0.22f)
    ) else lightColorScheme(
        primary = AntiqueBronze,
        onPrimary = Color.White,
        secondary = ChampagneGold,
        onSecondary = Color(0xFF111114),
        background = AlabasterBg,
        onBackground = Color(0xFF111114),
        surface = Color.White,
        surfaceContainer = StoneSurface,
        onSurface = Color(0xFF111114),
        onSurfaceVariant = Color(0xFF5D564C),
        outline = AntiqueBronze.copy(alpha = 0.28f)
    )
    val base = Typography()
    CompositionLocalProvider(LocalSalonDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = colors,
            typography = base.copy(
                headlineLarge = base.headlineLarge.copy(fontFamily = FontFamily.Serif, fontSize = 32.sp, lineHeight = 38.sp),
                headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Serif, fontSize = 24.sp, lineHeight = 30.sp),
                titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Serif),
                labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium)
            ),
            content = content
        )
    }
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
    val borderColor = ChampagneGold.copy(alpha = if (LocalSalonDarkTheme.current) 0.72f else 0.88f)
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

@Composable
fun Botanical(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val stem = Path().apply { moveTo(w * .12f, h * .97f); quadraticBezierTo(w * .52f, h * .7f, w * .84f, h * .04f) }
        drawPath(stem, Gold.copy(alpha = .45f), style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round))
        for (i in 0..6) {
            val f = i / 7f; val x = w * (.18f + .63f * f); val y = h * (.91f - .79f * f)
            for (side in listOf(-1, 1)) rotate(if (side < 0) -33f else 52f, Offset(x, y)) {
                val leaf = Path().apply {
                    moveTo(x, y); quadraticBezierTo(x - w * .13f, y - h * .09f, x, y - h * .20f)
                    quadraticBezierTo(x + w * .11f, y - h * .09f, x, y); close()
                }
                drawPath(leaf, Gold.copy(alpha = .46f), style = Stroke(width = .8.dp.toPx()))
            }
        }
    }
}

@Composable
fun StaggeredEntrance(index: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var revealed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!revealed) {
            delay(index.coerceIn(0, 6) * 42L)
            revealed = true
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = SalonMotion.Spring,
        label = "entrance_alpha"
    )
    val offsetY by animateFloatAsState(
        targetValue = if (revealed) 0f else 18f,
        animationSpec = SalonMotion.Spring,
        label = "entrance_offset"
    )
    Box(
        modifier.graphicsLayer {
            this.alpha = alpha
            this.translationY = offsetY
        }
    ) {
        content()
    }
}

enum class SalonGlyphType {
    CALENDAR, BOOKINGS, STAFF, CLOCK, WALLET, ALERT, BOOK_PLUS, CHECK_IN, CLIENT_PLUS, INVENTORY, REPORTS, CHEVRON
}

@Composable
fun SalonGlyph(
    type: SalonGlyphType,
    color: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier.size(18.dp)
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (type) {
            SalonGlyphType.CALENDAR -> {
                drawRoundRect(color, Offset(w * .14f, h * .22f), Size(w * .72f, h * .64f), CornerRadius(w * .12f), style = stroke)
                drawLine(color, Offset(w * .14f, h * .42f), Offset(w * .86f, h * .42f), stroke.width)
                drawLine(color, Offset(w * .32f, h * .12f), Offset(w * .32f, h * .28f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .68f, h * .12f), Offset(w * .68f, h * .28f), stroke.width, StrokeCap.Round)
                drawCircle(color, w * .06f, Offset(w * .5f, h * .64f))
            }
            SalonGlyphType.BOOKINGS -> {
                drawRoundRect(color, Offset(w * .18f, h * .14f), Size(w * .64f, h * .72f), CornerRadius(w * .1f), style = stroke)
                drawLine(color, Offset(w * .32f, h * .38f), Offset(w * .68f, h * .38f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .32f, h * .54f), Offset(w * .68f, h * .54f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .32f, h * .70f), Offset(w * .54f, h * .70f), stroke.width, StrokeCap.Round)
            }
            SalonGlyphType.STAFF -> {
                drawCircle(color, w * .15f, Offset(w * .5f, h * .33f), style = stroke)
                val arc = Path().apply {
                    moveTo(w * .2f, h * .84f)
                    quadraticBezierTo(w * .5f, h * .54f, w * .8f, h * .84f)
                }
                drawPath(arc, color, style = stroke)
            }
            SalonGlyphType.CLOCK -> {
                drawCircle(color, w * .36f, Offset(w * .5f, h * .5f), style = stroke)
                drawLine(color, Offset(w * .5f, h * .5f), Offset(w * .5f, h * .3f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .5f, h * .5f), Offset(w * .66f, h * .58f), stroke.width, StrokeCap.Round)
            }
            SalonGlyphType.WALLET -> {
                drawRoundRect(color, Offset(w * .14f, h * .24f), Size(w * .72f, h * .54f), CornerRadius(w * .12f), style = stroke)
                drawLine(color, Offset(w * .14f, h * .42f), Offset(w * .86f, h * .42f), stroke.width)
                drawCircle(color, w * .06f, Offset(w * .68f, h * .60f))
            }
            SalonGlyphType.ALERT -> {
                val p = Path().apply {
                    moveTo(w * .5f, h * .16f); lineTo(w * .86f, h * .82f); lineTo(w * .14f, h * .82f); close()
                }
                drawPath(p, color, style = stroke)
                drawLine(color, Offset(w * .5f, h * .42f), Offset(w * .5f, h * .58f), stroke.width, StrokeCap.Round)
                drawCircle(color, w * .045f, Offset(w * .5f, h * .71f))
            }
            SalonGlyphType.BOOK_PLUS -> {
                drawRoundRect(color, Offset(w * .14f, h * .20f), Size(w * .72f, h * .66f), CornerRadius(w * .12f), style = stroke)
                drawLine(color, Offset(w * .5f, h * .38f), Offset(w * .5f, h * .68f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .35f, h * .53f), Offset(w * .65f, h * .53f), stroke.width, StrokeCap.Round)
            }
            SalonGlyphType.CHECK_IN -> {
                drawCircle(color, w * .36f, Offset(w * .5f, h * .5f), style = stroke)
                val check = Path().apply {
                    moveTo(w * .33f, h * .51f); lineTo(w * .46f, h * .64f); lineTo(w * .69f, h * .38f)
                }
                drawPath(check, color, style = stroke)
            }
            SalonGlyphType.CLIENT_PLUS -> {
                drawCircle(color, w * .14f, Offset(w * .42f, h * .34f), style = stroke)
                val arc = Path().apply {
                    moveTo(w * .15f, h * .82f); quadraticBezierTo(w * .42f, h * .54f, w * .68f, h * .82f)
                }
                drawPath(arc, color, style = stroke)
                drawLine(color, Offset(w * .78f, h * .34f), Offset(w * .78f, h * .58f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .66f, h * .46f), Offset(w * .90f, h * .46f), stroke.width, StrokeCap.Round)
            }
            SalonGlyphType.INVENTORY -> {
                drawRoundRect(color, Offset(w * .18f, h * .22f), Size(w * .64f, h * .58f), CornerRadius(w * .1f), style = stroke)
                drawLine(color, Offset(w * .18f, h * .44f), Offset(w * .82f, h * .44f), stroke.width)
                drawLine(color, Offset(w * .42f, h * .58f), Offset(w * .58f, h * .58f), stroke.width, StrokeCap.Round)
            }
            SalonGlyphType.REPORTS -> {
                drawLine(color, Offset(w * .24f, h * .76f), Offset(w * .24f, h * .52f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .50f, h * .76f), Offset(w * .50f, h * .30f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .76f, h * .76f), Offset(w * .76f, h * .40f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * .14f, h * .82f), Offset(w * .86f, h * .82f), stroke.width, StrokeCap.Round)
            }
            SalonGlyphType.CHEVRON -> {
                val p = Path().apply {
                    moveTo(w * .38f, h * .26f); lineTo(w * .64f, h * .50f); lineTo(w * .38f, h * .74f)
                }
                drawPath(p, color, style = stroke)
            }
        }
    }
}

@Composable
fun TactileCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    active: Boolean = false,
    elevated: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val isDark = LocalSalonDarkTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (onClick != null && pressed) 0.97f else 1f,
        animationSpec = SalonMotion.SnappySpring,
        label = "tactile_scale"
    )
    val goldAccent = if (isDark) ChampagneGold else AntiqueBronze
    val borderTarget = when {
        active -> goldAccent.copy(alpha = if (isDark) 0.72f else 0.78f)
        pressed && onClick != null -> goldAccent.copy(alpha = 0.62f)
        isDark -> Color.White.copy(alpha = 0.10f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.42f)
    }
    val borderColor by animateColorAsState(borderTarget, label = "tactile_border")
    val baseColor = if (elevated) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface
    val topGlowAlpha = when {
        active || (pressed && onClick != null) -> if (isDark) 0.14f else 0.08f
        isDark -> 0.05f
        else -> 0f
    }

    val shape = RoundedCornerShape(18.dp)
    val clickModifier = if (onClick != null) {
        Modifier.clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
    } else {
        Modifier
    }

    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .then(clickModifier),
        shape = shape,
        color = baseColor,
        tonalElevation = if (isDark) 0.dp else 1.dp,
        shadowElevation = if (isDark) 0.dp else 2.dp,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            goldAccent.copy(alpha = topGlowAlpha),
                            Color.Transparent
                        )
                    )
                )
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content
        )
    }
}

@Composable
fun StatCard(
    label: String,
    value: String,
    glyph: SalonGlyphType,
    subtitle: String = "",
    highlight: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val accent = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
    TactileCard(
        modifier = modifier,
        onClick = onClick,
        active = highlight,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            SalonGlyph(glyph, color = accent, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun QuickActionTile(
    title: String,
    subtitle: String,
    glyph: SalonGlyphType,
    accent: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TactileCard(
        modifier = modifier,
        onClick = onClick,
        active = accent,
        elevated = accent,
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = if (accent) 0.22f else 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                SalonGlyph(glyph, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
            }
            SalonGlyph(SalonGlyphType.CHEVRON, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SegmentedToggle(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return
    val clamped = selectedIndex.coerceIn(0, options.lastIndex)
    val isDark = LocalSalonDarkTheme.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.28f else 0.35f))
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            val pillWidth = maxWidth / options.size
            val offsetX by animateDpAsState(
                targetValue = pillWidth * clamped,
                animationSpec = SalonMotion.DpSpring,
                label = "segment_pill"
            )
            Box(
                Modifier
                    .offset(x = offsetX)
                    .width(pillWidth)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isDark) ChampagneGold.copy(alpha = 0.18f) else Color.White
                    )
                    .border(
                        width = 1.dp,
                        color = if (isDark) ChampagneGold.copy(alpha = 0.45f) else AntiqueBronze.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(10.dp)
                    )
            )
            Row(Modifier.fillMaxWidth()) {
                options.forEachIndexed { idx, label ->
                    val selected = idx == clamped
                    Box(
                        Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(idx) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (selected) {
                                if (isDark) ChampagneGold else Color(0xFF111114)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun VisitProgressStepper(
    status: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val stages = listOf("confirmed", "checked_in", "in_progress", "completed")
    val stageLabels = listOf("Booked", "Checked in", "In chair", "Done")
    val normalized = status.lowercase(Locale.ROOT)
    val stageIndex = stages.indexOf(normalized)

    if (stageIndex < 0) {
        val pillColor = if (normalized == "cancelled" || normalized == "no_show") {
            MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        }
        val textColor = if (normalized == "cancelled" || normalized == "no_show") {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(8.dp),
            color = pillColor
        ) {
            Text(
                text = SalonRules.label(status),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall,
                color = textColor
            )
        }
        return
    }

    val progress by animateFloatAsState(
        targetValue = stageIndex / (stages.size - 1).toFloat(),
        animationSpec = SalonMotion.Spring,
        label = "visit_progress"
    )
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(inactiveColor)
            )
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(activeColor)
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                stages.indices.forEach { idx ->
                    val reached = idx <= stageIndex
                    val current = idx == stageIndex
                    Box(
                        Modifier
                            .size(if (current) 10.dp else 7.dp)
                            .clip(CircleShape)
                            .background(if (reached) activeColor else MaterialTheme.colorScheme.surfaceContainer)
                            .border(
                                width = if (current) 1.5.dp else 1.dp,
                                color = if (reached) activeColor else inactiveColor,
                                shape = CircleShape
                            )
                    )
                }
            }
        }
        if (!compact) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                stageLabels.forEachIndexed { idx, label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (idx <= stageIndex) activeColor else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun Hero(
    eyebrow: String,
    title: String,
    detail: String,
    emblem: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null
) {
    val isDark = LocalSalonDarkTheme.current
    val heroColors = if (isDark) {
        listOf(Color(0xFF17171D), CharcoalBg)
    } else {
        listOf(Color(0xFF1A1815), Color(0xFF0E0D0C))
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = CharcoalBg,
        border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.30f)),
        shadowElevation = if (isDark) 0.dp else 3.dp
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(heroColors))
        ) {
            Botanical(Modifier.align(Alignment.CenterEnd).width(114.dp).height(148.dp))
            Column(
                Modifier
                    .padding(horizontal = 20.dp, vertical = 20.dp)
                    .fillMaxWidth(.84f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    emblem?.invoke()
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            eyebrow.uppercase(),
                            color = ChampagneGold,
                            style = MaterialTheme.typography.labelSmall,
                            letterSpacing = 2.sp
                        )
                        Text(
                            title,
                            color = WarmIvory,
                            style = MaterialTheme.typography.headlineLarge
                        )
                    }
                }
                if (detail.isNotBlank()) {
                    Text(
                        detail,
                        color = WarmIvory.copy(alpha = .82f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                action?.invoke()
            }
        }
    }
}

@Composable
fun Section(title: String) {
    Text(title, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    TactileCard(content = content)
}

@Composable
fun Detail(title: String, detail: String = "") {
    Text(title, style = MaterialTheme.typography.titleMedium)
    if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Empty(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun PersonAvatar(
    name: String,
    photoPath: String = "",
    size: Dp = 40.dp,
    highlight: Boolean = false,
    modifier: Modifier = Modifier
) {
    val isDark = LocalSalonDarkTheme.current
    val model = LocalModel.current
    val initials = remember(name) {
        val parts = name.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        when {
            parts.isEmpty() -> "?"
            parts.size == 1 -> parts.first().take(2).uppercase(Locale.ROOT)
            else -> (parts.first().take(1) + parts.last().take(1)).uppercase(Locale.ROOT)
        }
    }
    val url by produceState<String?>(null, photoPath) {
        value = if (photoPath.isBlank()) null
        else try { model.photo(photoPath) } catch (e: Exception) { if (e is CancellationException) throw e; null }
    }
    val borderColor = if (highlight) {
        if (isDark) ChampagneGold.copy(alpha = 0.85f) else AntiqueBronze.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.35f else 0.45f)
    }
    val bgColor = if (highlight) {
        MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.20f else 0.14f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    Surface(
        modifier = modifier.size(size),
        shape = CircleShape,
        color = bgColor,
        border = BorderStroke(if (highlight) 1.5.dp else 1.dp, borderColor),
        tonalElevation = 0.dp
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (!url.isNullOrBlank()) {
                AsyncImage(
                    model = url,
                    contentDescription = name.ifBlank { null },
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                    contentScale = ContentScale.Crop
                )
            } else {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = (size.value * 0.34f).sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
fun GoldRadioIndicator(selected: Boolean, modifier: Modifier = Modifier) {
    val isDark = LocalSalonDarkTheme.current
    val active = if (isDark) ChampagneGold else AntiqueBronze
    val ringColor by animateColorAsState(
        targetValue = if (selected) active else MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.55f else 0.65f),
        label = "gold_radio_ring"
    )
    Box(
        modifier = modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (selected) active.copy(alpha = 0.16f) else Color.Transparent)
            .border(1.5.dp, ringColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(active)
            )
        }
    }
}

@Composable
fun CompactChipButton(
    label: String,
    accent: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val isDark = LocalSalonDarkTheme.current
    val active = enabled && !LocalScreen.current.busy
    val primaryColor = if (isDark) ChampagneGold else AntiqueBronze
    Surface(
        onClick = onClick,
        enabled = active,
        shape = RoundedCornerShape(10.dp),
        color = if (accent) primaryColor.copy(alpha = if (isDark) 0.18f else 0.12f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (accent) primaryColor.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        )
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (!active) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            else if (accent) primaryColor else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun Primary(label: String, enabled: Boolean = true, modifier: Modifier = Modifier, click: () -> Unit) {
    Button(
        onClick = click,
        enabled = enabled && !LocalScreen.current.busy,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.heightIn(min = 46.dp)
    ) { Text(label) }
}

@Composable
fun Action(label: String, enabled: Boolean = true, modifier: Modifier = Modifier, click: () -> Unit) {
    OutlinedButton(
        onClick = click,
        enabled = enabled && !LocalScreen.current.busy,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) { Text(label) }
}

@Composable
fun DestructiveAction(label: String, enabled: Boolean = true, modifier: Modifier = Modifier, click: () -> Unit) {
    val isDark = LocalSalonDarkTheme.current
    val crimson = if (isDark) Color(0xFFE06C75) else Color(0xFFB3261E)
    OutlinedButton(
        onClick = click,
        enabled = enabled && !LocalScreen.current.busy,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.heightIn(min = 46.dp),
        border = BorderStroke(1.dp, crimson.copy(alpha = 0.65f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = crimson.copy(alpha = 0.08f),
            contentColor = crimson
        )
    ) { Text(label) }
}

@Composable
fun GoldOutlinedAction(label: String, enabled: Boolean = true, modifier: Modifier = Modifier, click: () -> Unit) {
    val isDark = LocalSalonDarkTheme.current
    val goldAccent = if (isDark) ChampagneGold else AntiqueBronze
    OutlinedButton(
        onClick = click,
        enabled = enabled && !LocalScreen.current.busy,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.heightIn(min = 46.dp),
        border = BorderStroke(1.dp, goldAccent.copy(alpha = 0.65f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = goldAccent.copy(alpha = if (isDark) 0.08f else 0.05f),
            contentColor = goldAccent
        )
    ) { Text(label) }
}

fun deleteCustomersInput(ids: Collection<String>): JSONObject =
    obj("customer_ids" to JSONArray(SalonRules.deletePayloadIds(ids)))

fun deleteStaffInput(ids: Collection<String>): JSONObject =
    obj("employee_ids" to JSONArray(SalonRules.deletePayloadIds(ids)))

@Composable
fun OwnerSelectToggle(active: Boolean, onToggle: () -> Unit) {
    val isDark = LocalSalonDarkTheme.current
    val goldAccent = if (isDark) ChampagneGold else AntiqueBronze
    OutlinedButton(
        onClick = onToggle,
        enabled = !LocalScreen.current.busy,
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        border = BorderStroke(1.dp, goldAccent.copy(alpha = if (active) 0.85f else 0.50f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (active) goldAccent.copy(alpha = if (isDark) 0.18f else 0.12f) else Color.Transparent,
            contentColor = goldAccent
        ),
        modifier = Modifier.heightIn(min = 38.dp)
    ) {
        Text(if (active) "Done" else "Select", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun OwnerSelectionCheckbox(
    checked: Boolean,
    contentDescription: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val isDark = LocalSalonDarkTheme.current
    val goldAccent = if (isDark) ChampagneGold else AntiqueBronze
    Checkbox(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = CheckboxDefaults.colors(
            checkedColor = goldAccent,
            uncheckedColor = MaterialTheme.colorScheme.outline,
            checkmarkColor = if (isDark) Color(0xFF141418) else Color.White
        ),
        modifier = Modifier.semantics { this.contentDescription = contentDescription }
    )
}

@Composable
fun OwnerSelectionBar(
    selectedCount: Int,
    selectAllLabel: String,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onDeleteSelected: () -> Unit
) {
    TactileCard(active = selectedCount > 0, contentPadding = PaddingValues(14.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "$selectedCount selected",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onSelectAll, enabled = !LocalScreen.current.busy) {
                    Text(selectAllLabel, style = MaterialTheme.typography.labelMedium)
                }
                if (selectedCount > 0) {
                    TextButton(onClick = onClear, enabled = !LocalScreen.current.busy) {
                        Text("Clear", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        DestructiveAction(
            label = "Delete Selected ($selectedCount)",
            enabled = selectedCount > 0,
            modifier = Modifier.fillMaxWidth(),
            click = onDeleteSelected
        )
    }
}

@Composable
fun OwnerDeleteConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val isDark = LocalSalonDarkTheme.current
    val crimson = if (isDark) Color(0xFFE06C75) else Color(0xFFB3261E)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (isDark) Color(0xFF141418) else Color(0xFFFFFFFF),
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !LocalScreen.current.busy,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = crimson,
                    contentColor = if (isDark) Color(0xFF141418) else Color.White
                )
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !LocalScreen.current.busy) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun Money(v: String) {
    Text(
        SalonRules.money(v, LocalScreen.current.currency),
        fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum")
    )
}

@Composable
fun salonTextFieldColors(isDark: Boolean): TextFieldColors {
    val accent = if (isDark) ChampagneGold else AntiqueBronze
    val textColor = if (isDark) WarmIvory else Color(0xFF111114)
    val muted = if (isDark) MutedWarmGray else Color(0xFF5D564C)
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = if (isDark) ElevatedSurface else Color.White,
        unfocusedContainerColor = if (isDark) GraphiteSurface else Color(0xFFFAF7F2),
        focusedBorderColor = accent,
        unfocusedBorderColor = accent.copy(alpha = if (isDark) 0.24f else 0.34f),
        focusedLabelColor = accent,
        unfocusedLabelColor = muted,
        cursorColor = accent,
        focusedTextColor = textColor,
        unfocusedTextColor = textColor,
        focusedPlaceholderColor = muted,
        unfocusedPlaceholderColor = muted,
        focusedLeadingIconColor = accent,
        unfocusedLeadingIconColor = muted,
        focusedTrailingIconColor = accent,
        unfocusedTrailingIconColor = muted,
        selectionColors = TextSelectionColors(
            handleColor = accent,
            backgroundColor = accent.copy(alpha = 0.28f)
        )
    )
}

@Composable
fun salonTextFieldTextStyle(isDark: Boolean): TextStyle =
    MaterialTheme.typography.bodyLarge.copy(color = if (isDark) WarmIvory else Color(0xFF111114))

@Composable
fun SalonSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalSalonDarkTheme.current
    val accent = if (isDark) ChampagneGold else AntiqueBronze
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        textStyle = salonTextFieldTextStyle(isDark),
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = salonTextFieldColors(isDark),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(
                    onClick = {
                        onValueChange("")
                        onClear()
                    },
                    modifier = Modifier.semantics { contentDescription = "Clear search" }
                ) {
                    Text(
                        "✕",
                        style = MaterialTheme.typography.titleMedium,
                        color = accent
                    )
                }
            }
        } else {
            null
        }
    )
}

@Composable
fun MembershipTierSelector(
    selectedTier: String,
    onSelect: (String) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val tiers = remember { listOf("REGULAR", "PREMIUM", "ELITE") }
    val labels = remember { listOf("Regular", "Premium", "Elite") }
    val normalized = selectedTier.trim().uppercase(Locale.ROOT)
    val selectedIndex = tiers.indexOf(normalized).coerceAtLeast(0)
    SegmentedToggle(
        options = labels,
        selectedIndex = selectedIndex,
        onSelect = { idx -> if (enabled) onSelect(tiers[idx]) },
        modifier = modifier.graphicsLayer { alpha = if (enabled) 1f else 0.55f }
    )
}

fun peopleQueryJson(filter: PeopleFilter): JSONObject = JSONObject().apply {
    filter.toQueryParams().forEach { (k, v) -> put(k, v) }
}

@Composable
fun Remote(
    section: String,
    input: JSONObject = obj(),
    keepPrevious: Boolean = false,
    previousKey: Any = section,
    showInFlightProgress: Boolean = false,
    content: @Composable (JSONObject) -> Unit
) {
    val model = LocalModel.current; val revision = LocalScreen.current.revision; var retry by remember { mutableIntStateOf(0) }
    val keyInput = canonicalJson(input)
    var lastReady by remember(section, previousKey) { mutableStateOf<JSONObject?>(null) }
    key(section, keyInput) {
        val initial = remember(section, keyInput) { model.peek(section, input) }
        var inFlight by remember(section, keyInput) { mutableStateOf(initial == null) }
        val result by produceState<Load<JSONObject>>(
            initialValue = if (initial != null) Load.Ready(initial) else Load.Loading,
            section, keyInput, revision, retry
        ) {
            val hasData = value is Load.Ready
            val silent = hasData && retry == 0
            inFlight = true
            try {
                val fresh = model.read(section, input, silent = silent)
                lastReady = fresh
                value = Load.Ready(fresh)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is ApiError && e.status == 401) {
                    value = Load.Failed(model.handle(e))
                } else if (!hasData) {
                    value = Load.Failed(model.handle(e))
                }
            } finally {
                inFlight = false
            }
        }
        when (val r = result) {
            Load.Loading -> {
                val prev = lastReady
                LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
                if (keepPrevious && prev != null) {
                    content(prev)
                }
            }
            is Load.Failed -> Panel { Text(r.message); Action("Retry") { retry++ } }
            is Load.Ready -> {
                if (showInFlightProgress && inFlight) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                }
                LaunchedEffect(r.value) { lastReady = r.value }
                content(r.value)
            }
        }
    }
}

@Composable
fun Photo(path: String, description: String) {
    if (path.isBlank()) return
    val model = LocalModel.current
    val url by produceState<String?>(null, path) {
        value = try { model.photo(path) } catch (e: Exception) { if (e is CancellationException) throw e; null }
    }
    url?.let { AsyncImage(it, description, Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop) }
}

@Composable
fun PhotoButton(folder: String, action: String, id: String? = null) {
    val model = LocalModel.current; val state = LocalScreen.current
    val owner = state.identity.child(if (folder == "profile") "profile" else "branch").str("id")
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { model.upload(it, folder, owner, action, id) } }
    Action(state.uploadStatus.ifBlank { "Choose photograph" }) { launcher.launch("image/*") }
}

fun crmCustomerFields(c: JSONObject = obj()) = listOf(
    Field("name", "Full Name", c.str("display_name")),
    Field("phone", "Contact Phone", c.str("phone"), type = "phone"),
    Field("email", "Email Address", c.str("email"), type = "email", required = false),
    Field("membership_tier", "Membership Tier", c.str("tier").ifBlank { "REGULAR" }, type = "tier"),
    Field("birthday", "Date of Birth", c.str("birthday"), type = "date", required = false),
    Field("billing_address", "Street Address", c.str("billing_address"), required = false),
    Field("billing_city", "City", c.str("billing_city"), required = false),
    Field("preferences", "Internal Notes & Preferences", c.str("preferences"), type = "long", required = false)
)

data class Choice(val value: String, val label: String)
data class Field(val key: String, val title: String, val initial: String = "", val type: String = "text", val options: List<Choice> = emptyList(), val required: Boolean = true)
fun options(vararg items: String) = items.map { Choice(it, SalonRules.label(it)) }
fun List<JSONObject>.choices(key: String = "name") = map { Choice(it.str("id"), it.str(key)) }

@Composable
fun Select(title: String, items: List<Choice>, value: String, changed: (String) -> Unit) {
    val isDark = LocalSalonDarkTheme.current
    val hasBlankOption = items.any { it.value.isBlank() }
    val isFiltered = hasBlankOption && value.isNotBlank()
    val accent = if (isDark) ChampagneGold else AntiqueBronze
    val selectedLabel = items.firstOrNull { it.value == value }?.label ?: "Choose"
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (isFiltered) accent.copy(alpha = 0.72f) else MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.36f else 0.48f)
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (isFiltered) accent.copy(alpha = if (isDark) 0.14f else 0.08f) else Color.Transparent,
                contentColor = if (isFiltered) accent else MaterialTheme.colorScheme.onSurface
            )
        ) {
            Text(
                text = "$title · $selectedLabel",
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(Modifier.width(4.dp))
            Text("▾", style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.heightIn(max = 360.dp)
        ) {
            items.forEach { option ->
                val selected = option.value == value
                DropdownMenuItem(
                    text = {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = option.label,
                                modifier = Modifier.weight(1f),
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface
                            )
                            if (selected) {
                                Text("✓", color = accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    },
                    onClick = {
                        changed(option.value)
                        open = false
                    }
                )
            }
        }
    }
}

@Composable
fun DateField(title: String, value: String, withTime: Boolean = false, changed: (String) -> Unit) {
    val context = LocalContext.current; val zone = LocalScreen.current.zone
    val date = runCatching { if (withTime) Instant.parse(value).atZone(zone).toLocalDate() else LocalDate.parse(value) }.getOrElse { LocalDate.now(zone) }
    Action(title + " · " + (if (value.isBlank()) "Choose" else if (withTime) SalonRules.time(value, zone) else value)) {
        DatePickerDialog(context, { _, y, m, d ->
            val selected = LocalDate.of(y, m + 1, d)
            if (withTime) TimePickerDialog(context, { _, h, min -> changed(selected.atTime(h, min).atZone(zone).toInstant().toString()) }, 9, 0, true).show()
            else changed(selected.toString())
        }, date.year, date.monthValue - 1, date.dayOfMonth).show()
    }
}

@Composable
fun TimeField(title: String, value: String, defaultHour: Int = 9, defaultMinute: Int = 0, changed: (String) -> Unit) {
    val context = LocalContext.current
    val initial = runCatching { LocalTime.parse(value.trim()) }.getOrNull()
    val hour = initial?.hour ?: defaultHour
    val minute = initial?.minute ?: defaultMinute
    Action(title + " · " + (if (value.isBlank()) "Choose" else SalonRules.formatShiftTime(value))) {
        TimePickerDialog(context, { _, h, m ->
            changed(String.format(Locale.ROOT, "%02d:%02d", h, m))
        }, hour, minute, true).show()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditAction(
    label: String,
    action: String,
    fields: List<Field> = emptyList(),
    extra: JSONObject = obj(),
    detail: String = "",
    trigger: (@Composable (onClick: () -> Unit) -> Unit)? = null,
    onSubmitted: (JSONObject, JSONObject) -> Unit = { _, _ -> },
    complete: (JSONObject) -> Unit = {}
) {
    val model = LocalModel.current; val state = LocalScreen.current
    var open by remember { mutableStateOf(false) }
    if (trigger != null) trigger { open = true } else Action(label) { open = true }
    if (!open) return
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            fields.forEach { put(it.key, if (it.type == "tier" && it.initial.isBlank()) "REGULAR" else it.initial) }
        }
    }
    val isDark = LocalSalonDarkTheme.current
    ModalBottomSheet(
        onDismissRequest = { if (!state.busy) open = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Section(label); if (detail.isNotBlank()) Text(detail)
            for (f in fields) {
                val value = values[f.key].orEmpty(); val set: (String) -> Unit = { values[f.key] = it }
                val error = SalonRules.fieldError(f.type, value, f.required)
                when (f.type) {
                    "tier" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(f.title, style = MaterialTheme.typography.labelLarge)
                        MembershipTierSelector(value.ifBlank { "REGULAR" }, set)
                    }
                    "choice" -> Select(f.title, f.options, value, set)
                    "bool" -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(f.title, Modifier.weight(1f)); Switch(value == "true", { set(it.toString()) }) }
                    "date", "instant" -> DateField(f.title, value, f.type == "instant", set)
                    "time" -> TimeField(f.title, value, if (f.key == "closes") 18 else 9, 0, set)
                    "multi" -> {
                        Text(f.title)
                        for (option in f.options) {
                            val selected = value.split(',').filter(String::isNotBlank).toSet()
                            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(option.value in selected, { check -> set((if (check) selected + option.value else selected - option.value).joinToString(",")) }); Text(option.label) }
                        }
                    }
                    else -> OutlinedTextField(
                        value, set, label = { Text(f.title) }, singleLine = f.type != "long", modifier = Modifier.fillMaxWidth(),
                        textStyle = salonTextFieldTextStyle(isDark),
                        shape = RoundedCornerShape(12.dp),
                        colors = salonTextFieldColors(isDark),
                        isError = error != null,
                        supportingText = error?.let { msg -> { Text(msg) } },
                        visualTransformation = if (f.type == "password") PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = when (f.type) {
                                "number" -> KeyboardType.Decimal
                                "password" -> KeyboardType.Password
                                "phone" -> KeyboardType.Phone
                                "email" -> KeyboardType.Email
                                else -> KeyboardType.Text
                            }
                        )
                    )
                }
            }
            val hasShiftTimes = fields.any { it.key == "opens" && it.type == "time" } && fields.any { it.key == "closes" && it.type == "time" }
            val shiftOrderError = if (hasShiftTimes && !values["opens"].isNullOrBlank() && !values["closes"].isNullOrBlank() &&
                !SalonRules.validShiftWindow(values["opens"].orEmpty(), values["closes"].orEmpty())) "Closing time must be after opening time." else null
            if (shiftOrderError != null) Text(shiftOrderError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (state.message.isNotBlank() && state.message != "Saved") Text(state.message, style = MaterialTheme.typography.bodySmall)
            val valid = shiftOrderError == null && fields.all {
                val v = values[it.key].orEmpty()
                (!it.required || v.isNotBlank()) && SalonRules.fieldError(it.type, v, it.required) == null
            }
            Primary("Confirm", valid) {
                val data = JSONObject(extra.toString())
                for (f in fields) {
                    val v = values[f.key].orEmpty()
                    if (f.type == "multi") data.put(f.key, JSONArray(v.split(',').filter(String::isNotBlank)))
                    else if (f.type == "bool") data.put(f.key, v == "true")
                    else if (f.type == "tier") data.put(f.key, v.ifBlank { "REGULAR" }.uppercase(Locale.ROOT))
                    else if (v.isNotBlank()) data.put(f.key, if (f.type == "password") v else v.trim())
                    else if (f.type in listOf("date", "instant", "time", "choice", "number", "phone", "email")) data.put(f.key, JSONObject.NULL)
                    else data.put(f.key, "")
                }
                model.command(action, data) { open = false; onSubmitted(data, it); complete(it) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun Pager(page: Int, count: Int, change: (Int) -> Unit) {
    if (page > 0 || count == 50) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (page > 0) Action("Previous") { change(page - 1) }
        if (count == 50) Action("Next") { change(page + 1) }
    }
}
