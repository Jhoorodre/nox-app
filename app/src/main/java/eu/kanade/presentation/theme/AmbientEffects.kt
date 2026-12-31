/*
 * Adapted selectively from kiritsuguxs/yomotsu v0.24.0 (Apache License 2.0)
 * https://github.com/kiritsuguxs/yomotsu
 */
package eu.kanade.presentation.theme

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.kanade.domain.ui.UiPreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import tachiyomi.i18n.MR
import tachiyomi.i18n.ambient_aurora
import tachiyomi.i18n.ambient_embers
import tachiyomi.i18n.ambient_fireflies
import tachiyomi.i18n.ambient_fireworks
import tachiyomi.i18n.ambient_level_high
import tachiyomi.i18n.ambient_level_low
import tachiyomi.i18n.ambient_level_medium
import tachiyomi.i18n.ambient_off
import tachiyomi.i18n.ambient_rain
import tachiyomi.i18n.ambient_sakura
import tachiyomi.i18n.ambient_shooting_stars
import tachiyomi.i18n.ambient_snow
import tachiyomi.i18n.ambient_strength
import tachiyomi.i18n.ambient_title
import tachiyomi.presentation.core.components.material.LocalScreenBackdrop
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

@Composable
internal fun WithEffects(content: @Composable () -> Unit) {
    val prefs = remember { Injekt.get<UiPreferences>() }
    val effect by prefs.ambientEffect.collectAsState()
    val layer: (@Composable () -> Unit)? = if (effect in 1..8) {
        val intensity by prefs.ambientIntensity.collectAsState()
        val clock = effectClock()
        val draw: @Composable () -> Unit = remember(effect, intensity, clock) {
            { Particles(effect, intensity, clock) }
        }
        draw
    } else {
        null
    }
    CompositionLocalProvider(LocalScreenBackdrop provides layer, content = content)
}

@Composable
internal fun powerSaving(): Boolean {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var saving by remember { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                saving = power?.isPowerSaveMode == true
            }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return saving
}

@Composable
internal fun effectClock(saving: Boolean = powerSaving()): State<Float> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(lifecycle, saving) {
        if (!saving) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var last = 0L
                while (isActive && ValueAnimator.areAnimatorsEnabled()) {
                    val now = withFrameNanos { it }
                    if (last != 0L) seconds.floatValue += (now - last).coerceAtMost(100_000_000L) / 1e9f
                    last = now
                    // Target native 60fps pacing (16ms) without spinning CPU on 120Hz idle screens
                    delay(16L)
                }
            }
        }
    }
    return seconds
}

@Composable
internal fun EffectPicker(prefs: UiPreferences) {
    val selected by prefs.ambientEffect.collectAsState()
    val strength by prefs.ambientIntensity.collectAsState()
    val names = listOf(
        stringResource(MR.strings.ambient_off),
        stringResource(MR.strings.ambient_snow),
        stringResource(MR.strings.ambient_sakura),
        stringResource(MR.strings.ambient_aurora),
        stringResource(MR.strings.ambient_fireflies),
        stringResource(MR.strings.ambient_rain),
        stringResource(MR.strings.ambient_shooting_stars),
        stringResource(MR.strings.ambient_embers),
        stringResource(MR.strings.ambient_fireworks),
    )
    val levels = listOf(
        stringResource(MR.strings.ambient_level_low),
        stringResource(MR.strings.ambient_level_medium),
        stringResource(MR.strings.ambient_level_high),
    )
    val still = remember { mutableFloatStateOf(1.3f) }
    val clock = if (selected != 0) effectClock() else still
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(vertical = 12.dp)) {
        Text(
            stringResource(MR.strings.ambient_title),
            Modifier.padding(horizontal = 16.dp),
            color = colors.primary,
            style = MaterialTheme.typography.titleSmall,
        )
        LazyRow(
            modifier = Modifier.selectableGroup(),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(names.size) { i ->
                val active = selected == i
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier
                        .width(94.dp)
                        .clip(shape)
                        .selectable(active, role = Role.RadioButton) { prefs.ambientEffect.set(i) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(112.dp)
                            .clip(shape)
                            .background(colors.background)
                            .border(
                                if (active) 2.dp else 1.dp,
                                if (active) colors.primary else colors.outlineVariant,
                                shape,
                            ),
                    ) {
                        if (i != 0) Particles(i, strength, if (active) clock else still, true)
                    }
                    Text(
                        names[i],
                        Modifier.padding(vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) colors.primary else colors.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }
        if (selected != 0) {
            Text(
                stringResource(MR.strings.ambient_strength),
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(
                Modifier.padding(horizontal = 16.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                levels.forEachIndexed { index, label ->
                    FilterChip(
                        selected = strength == index + 1,
                        onClick = { prefs.ambientIntensity.set(index + 1) },
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun Particles(effect: Int, level: Int, clock: State<Float>, preview: Boolean = false) {
    val seed = remember { Random(2027).let { r -> FloatArray(240) { r.nextFloat() } } }
    val colors = MaterialTheme.colorScheme
    val ink = colors.onBackground
    val accent = colors.primary
    val secondaryAccent = LocalNoxSecondaryAccent.current
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        if (size.minDimension <= 0f) return@Canvas
        val t = clock.value
        val w = size.width
        val h = size.height
        val intensity = level.coerceIn(1, 3)
        val opacity = if (preview) 0.82f else 0.16f + 0.09f * intensity
        val unit = if (preview) 0.7.dp.toPx() else 1.dp.toPx()
        if (effect == 3) {
            repeat(3) { i ->
                val center = Offset(w * (0.5f + 0.42f * sin(t * 0.24f + i * 2f)), h * (0.2f + 0.23f * i))
                val color = if (i == 1) Color(0xFF21C9B0) else accent
                drawCircle(
                    Brush.radialGradient(
                        listOf(color.copy(alpha = opacity * 0.48f), color.copy(alpha = 0f)),
                        center,
                        w * 0.82f,
                    ),
                    w * 0.82f,
                    center,
                )
            }
            return@Canvas
        }
        val count = if (preview) 20 else 12 + 14 * intensity
        repeat(count) { i ->
            val a = seed[i * 4]
            val b = seed[i * 4 + 1]
            val c = seed[i * 4 + 2]
            val phase = seed[i * 4 + 3] * 6.28f
            val r = (0.65f + c * 1.35f) * unit
            val alpha = opacity * (0.4f + 0.6f * c)
            val x = w * a + sin(t * 0.7f + phase) * unit * 12f
            val y = h * ((b + t * (0.038f + c * 0.06f)) % 1f)
            when (effect) {
                1 -> drawCircle(ink, r, Offset(x, y), alpha)
                2 -> rotate(phase * 60f + t * 48f, Offset(x, y)) {
                    drawOval(Color(0xFFEF88B5), Offset(x - r, y - 2 * r), Size(2 * r, 4 * r), alpha)
                }
                4 -> {
                    val p = Offset(x, h * b + sin(t + phase) * 10 * unit)
                    val glow = alpha * (0.55f + 0.45f * sin(phase + t * 1.6f))
                    drawCircle(Color(0xFFE9CF52), 3 * r, p, glow * 0.2f)
                    drawCircle(Color(0xFFE9CF52), r, p, glow)
                }
                5 -> {
                    val top = h * ((b + t * (0.33f + c * 0.25f)) % 1f)
                    val left = a * w - top * 0.08f
                    drawLine(ink, Offset(left, top), Offset(left - unit, top + 12 * unit), unit, alpha = alpha)
                }
                6 -> {
                    // Estrelas Cadentes (Desktop parity: twinkling starfield + intensity-scaled glowing gradient meteors)
                    val twinkle = (0.45f + 0.55f * sin(t * (1.1f + c * 1.3f) + phase)).coerceIn(0f, 1f)
                    drawCircle(Color.White, r * 0.65f, Offset(a * w, b * h), alpha * twinkle)
                    val meteorCount = if (preview) 2 else (2 + intensity).coerceAtMost(5)
                    if (i < meteorCount) {
                        val cycle = (t * 0.32f + i * 0.37f) % 1f
                        if (cycle < 0.48f) {
                            val prog = cycle / 0.48f
                            val headX = w * (0.12f + (i * 0.19f) % 0.58f + prog * 0.46f)
                            val headY = h * (0.06f + (i % 3) * 0.16f + prog * 0.34f)
                            val tailLen = (if (preview) 42f else 110f) * unit * (1f - prog * 0.3f)
                            val tailEnd = Offset(headX - tailLen, headY - tailLen * 0.62f)
                            val head = Offset(headX, headY)
                            val fade = ((1f - prog) * if (prog < 0.12f) prog / 0.12f else 1f).coerceIn(0f, 1f)
                            val meteorColor = if (i % 3 == 2) secondaryAccent else Color.White
                            val trailBrush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    meteorColor.copy(alpha = fade * opacity * 0.6f),
                                    Color.White.copy(alpha = fade * opacity.coerceAtLeast(0.75f)),
                                ),
                                start = tailEnd,
                                end = head,
                            )
                            drawLine(
                                brush = trailBrush,
                                start = tailEnd,
                                end = head,
                                strokeWidth = (if (preview) 1.6f else 2.4f) * unit,
                            )
                            drawCircle(
                                color = Color.White,
                                radius = (if (preview) 2.2f else 3.4f) * unit,
                                center = head,
                                alpha = fade * (opacity * 1.4f).coerceAtMost(1f),
                            )
                        }
                    }
                }
                7 -> drawCircle(Color(0xFFFF8643), r, Offset(x, h - y), alpha * y / h.coerceAtLeast(1f))
                8 -> {
                    val f = (t * 0.42f + a) % 1f
                    if (i < intensity + 1 && f < 0.7f) {
                        val radius = size.minDimension * 0.26f * sqrt(f)
                        repeat(16) { k ->
                            val angle = k * 0.392699f + phase
                            val origin = Offset(w * (0.15f + 0.7f * b), h * (0.12f + 0.65f * c + 0.13f * f * f))
                            val ray = Offset(cos(angle), sin(angle)) * radius
                            drawLine(
                                if (i % 2 == 0) accent else secondaryAccent,
                                origin + ray * 0.78f,
                                origin + ray,
                                1.4f * unit,
                                alpha = opacity * (1f - f / 0.7f),
                            )
                        }
                    }
                }
            }
        }
    }
}
