package com.greeac.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.greeac.mobile.R

/**
 * Frame shared by every device panel: title, status and power on top, a scrolling body over a
 * backdrop in the wallpaper's colors, "Programação | Concluído" at the bottom. Page 0 is the
 * controls, page 1 the schedules; Back returns to page 0 before closing.
 *
 * [glow] tints the backdrop, for devices whose color is worth showing. [schedulable] is false for
 * devices without schedules. [canvasPage] makes page 1 a full-height surface that keeps every
 * touch: it does not scroll, has no footer and does not close on a tap outside.
 */
@Composable
fun SheetFrame(
    title: String,
    status: String,
    page: Int,
    onPage: (Int) -> Unit,
    onDone: () -> Unit,
    blurAvailable: Boolean,
    glow: Color = Color.Unspecified,
    schedulable: Boolean = true,
    pageTitle: String = "Programação",
    pageAction: (@Composable () -> Unit)? = null,
    canvasPage: Boolean = false,
    power: @Composable () -> Unit,
    body: @Composable ColumnScope.(page: Int) -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    BackHandler(enabled = page == 1) { onPage(0) }

    // Samsung blocks cross-window blur for third-party apps, so the backdrop is opaque: anything
    // less lets home-screen widgets ghost through.
    val canvas = canvasPage && page == 1
    val scheme = MaterialTheme.colorScheme
    val base = if (blurAvailable) scheme.surface.copy(alpha = 0.6f) else scheme.surfaceContainerLow
    val blooms = listOf(scheme.primaryContainer, scheme.tertiaryContainer, scheme.secondaryContainer)
    val backdropAlpha by animateFloatAsState(if (visible) 1f else 0f, tween(200), label = "backdrop")

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = backdropAlpha }
            .background(base)
            .drawBehind {
                // drawRect: each gradient must fade out on its own, with no shape edge.
                fun bloom(color: Color, x: Float, y: Float, r: Float, a: Float) = drawRect(
                    Brush.radialGradient(
                        0f to color.copy(alpha = a), 0.5f to color.copy(alpha = a * 0.45f), 1f to color.copy(alpha = 0f),
                        center = Offset(size.width * x, size.height * y),
                        radius = size.width * r,
                    ),
                )
                bloom(blooms[0], 0.05f, 0.1f, 1.15f, 0.85f)
                bloom(blooms[1], 1.05f, 0.5f, 1.05f, 0.7f)
                bloom(blooms[2], 0.1f, 1.0f, 1.1f, 0.8f)
                if (glow != Color.Unspecified) bloom(glow, 0.28f, 0.3f, 1.1f, glow.alpha)
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = { if (!canvas) onDone() }),
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = scaleIn(spring(0.85f, Spring.StiffnessMediumLow), initialScale = 0.95f) + fadeIn(tween(180)),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .then(if (canvas) Modifier.imePadding() else Modifier)
                    .padding(horizontal = 16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp, bottom = 10.dp).height(56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (page == 0) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
                            Text(status, fontSize = 14.sp, lineHeight = 19.sp, color = scheme.onSurfaceVariant)
                        }
                        power()
                    } else {
                        PressScale(onClick = { onPage(0) }, modifier = Modifier.offset(x = (-8).dp).size(44.dp)) {
                            Icon(painterResource(R.drawable.ic_back), "Voltar", modifier = Modifier.size(24.dp))
                        }
                        Text(pageTitle, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        pageAction?.invoke()
                    }
                }

                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        val forward = targetState > initialState
                        (slideInHorizontally { if (forward) it / 6 else -it / 6 } + fadeIn(tween(200)))
                            .togetherWith(slideOutHorizontally { if (forward) -it / 6 else it / 6 } + fadeOut(tween(120)))
                    },
                    modifier = Modifier.weight(1f),
                    label = "page",
                ) { p ->
                    Column(
                        if (canvasPage && p == 1) Modifier.fillMaxSize().padding(bottom = 12.dp) else Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) { body(p) }
                }

                if (!canvas) Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (page == 0 && schedulable) {
                        SheetButton("Programação", Modifier.weight(1f)) { onPage(1) }
                        Box(Modifier.width(1.dp).height(18.dp).background(scheme.onSurface.copy(alpha = 0.25f)))
                    }
                    SheetButton("Concluído", Modifier.weight(1f), onClick = onDone)
                }
            }
        }
    }
}

@Composable
private fun SheetButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    PressScale(onClick, modifier.height(54.dp)) {
        Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Frosted group, matching the cards of the system's detail screens. */
@Composable
fun Group(vertical: Dp = 14.dp, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(groupColor())
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f), shape)
            .padding(horizontal = 16.dp, vertical = vertical),
    ) { content() }
}
