package com.greeac.widgets

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

/** One UI Sans, the phone's own interface font, without Roboto's added tracking. */
private val SystemType = Typography().run {
    val sans = FontFamily(
        listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map { Font(DeviceFontFamilyName("sec"), weight = it) },
    )
    fun TextStyle.ui() = copy(fontFamily = sans, letterSpacing = 0.sp)
    copy(
        titleMedium = titleMedium.ui(), bodyLarge = bodyLarge.ui(), bodySmall = bodySmall.ui(), labelLarge = labelLarge.ui().copy(fontSize = 16.sp),
    )
}

/** Color, font and city of one placed widget. Opened from the launcher's own "Settings" button. */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(clear), SystemBarStyle.dark(clear))
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        val design = Widgets.designOf(this, id)
        if (design == null) {
            finish()
            return
        }
        setContent {
            MaterialTheme(dynamicDarkColorScheme(this), typography = SystemType) {
                Settings(id, design) {
                    setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                    finish()
                }
            }
        }
    }

    /** Choices are saved as they are made; however the person leaves, the widgets follow. */
    override fun onStop() {
        super.onStop()
        val app = applicationContext
        thread { Widgets.showAll(app) }
    }
}

@Composable
private fun Settings(id: Int, design: Design, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palettes = remember { Palette.all(context) }
    var palette by remember { mutableStateOf(Palette.find(context, Widgets.paletteKey(context, id))) }
    var family by remember { mutableStateOf(Widgets.family(context, id, design)) }
    var city by remember { mutableStateOf(Weather.city(context)) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<City>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var fresh by remember { mutableIntStateOf(0) }
    val size = remember { Widgets.size(context, id, design) }

    LaunchedEffect(city) {
        if (Weather.stale(context)) {
            problem = withContext(Dispatchers.IO) { runCatching { Weather.refresh(context) } }
                .exceptionOrNull()?.let { "Sem conexão com o serviço de clima" }
            fresh++
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth().clickable(remember { MutableInteractionSource() }, null, onClick = done), Alignment.Center) {
            AndroidView(::FrameLayout, Modifier.size(size.width.dp, size.height.dp)) { frame ->
                fresh // redraw when the weather arrives
                frame.removeAllViews()
                frame.addView(Widgets.views(context, design, size, palette, family).apply(context, frame))
            }
        }
        Surface(shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(24.dp), Arrangement.spacedBy(16.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    for (p in palettes) Swatch(p, p.key == palette.key) {
                        palette = p
                        Widgets.setPalette(context, id, p.key)
                    }
                }
                Fonts(family) {
                    family = it
                    Widgets.setFamily(context, id, it)
                }
                val search = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { Weather.search(query) } }
                        found = result.getOrNull()
                        problem = when {
                            result.isFailure -> "Sem conexão com o serviço de clima"
                            found.isNullOrEmpty() -> "Cidade não encontrada"
                            else -> null
                        }
                    }
                }
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Cidade: ${city.name}") }, shape = RoundedCornerShape(18.dp),
                    supportingText = problem?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) search() }),
                )
                for (c in found.orEmpty()) Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                        Weather.setCity(context, c)
                        city = c
                        found = null
                        query = ""
                    }.padding(8.dp),
                ) {
                    Text(c.name)
                    Text(c.region, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(done, Modifier.fillMaxWidth().height(52.dp)) { Text("Concluído") }
            }
        }
    }
}

@Composable
private fun Swatch(palette: Palette, chosen: Boolean, pick: () -> Unit) {
    val ring = if (chosen) Color.White else Color.Transparent
    Box(
        Modifier.size(56.dp).border(2.dp, ring, CircleShape).padding(5.dp).clip(CircleShape)
            .background(Brush.verticalGradient(palette.ramp.map { Color(it) })).clickable(onClick = pick)
            .semantics { contentDescription = palette.label; selected = chosen },
    )
}

/** Every font shown by the digits it draws, from one edge of the sheet to the other. */
@Composable
private fun Fonts(chosen: Family, pick: (Family) -> Unit) {
    val context = LocalContext.current
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (chosen.ordinal - 1).coerceAtLeast(0))
    LazyRow(Modifier.edgeToEdge(24.dp), state, PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(Family.entries) { f ->
            val on = f == chosen
            val colors = MaterialTheme.colorScheme
            Column(
                Modifier.width(92.dp).clip(RoundedCornerShape(18.dp)).background(if (on) colors.primaryContainer else colors.surfaceContainerHighest)
                    .clickable { pick(f) }.semantics { selected = on }.padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val ink = if (on) colors.onPrimaryContainer else colors.onSurface
                val face = remember(f) { FontFamily(f.typeface(context, Face.Text.weight)) }
                Box(Modifier.height(38.dp), Alignment.Center) { Text("12:30", color = ink, fontFamily = face, fontSize = 25.sp, maxLines = 1, softWrap = false) }
                Text(f.label, color = ink, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Lets a row scroll under the sheet's own side padding. */
private fun Modifier.edgeToEdge(side: Dp) = layout { child, limits ->
    val extra = side.roundToPx() * 2
    val placed = child.measure(limits.copy(maxWidth = limits.maxWidth + extra))
    layout(limits.maxWidth, placed.height) { placed.place(-extra / 2, 0) }
}
