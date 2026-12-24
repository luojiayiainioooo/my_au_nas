package io.github.auconputer.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.auconputer.app.ui.components.iosPressScale

private val TimerIvory = Color(0xFFF5F5F7)
private val TimerGreen = Color(0xFF30D158)
private val TimerOrange = Color(0xFFFF9F0A)

/** 番茄钟三档默认专注/休息时长 */
enum class PomodoroPreset(
    val label: String,
    val focusMin: Int,
    val shortBreakMin: Int,
    val longBreakMin: Int
) {
    P25_5("25/5", 25, 5, 15),
    P50_10("50/10", 50, 10, 20),
    P60_15("60/15", 60, 15, 30)
}

/** 番茄钟阶段 */
enum class PomodoroPhase(val label: String) {
    FOCUS("专注"),
    SHORT_BREAK("短休"),
    LONG_BREAK("长休")
}

/** 番茄钟完整状态（提升至主屏，跨页滑动不丢失） */
data class PomodoroState(
    val preset: PomodoroPreset = PomodoroPreset.P25_5,
    val phase: PomodoroPhase = PomodoroPhase.FOCUS,
    val cycleIndex: Int = 1,
    val totalCycles: Int = 4,
    val remainingSec: Int = PomodoroPreset.P25_5.focusMin * 60,
    val running: Boolean = false
) {
    fun phaseDurationSec(p: PomodoroPhase = phase, pr: PomodoroPreset = preset): Int = when (p) {
        PomodoroPhase.FOCUS -> pr.focusMin * 60
        PomodoroPhase.SHORT_BREAK -> pr.shortBreakMin * 60
        PomodoroPhase.LONG_BREAK -> pr.longBreakMin * 60
    }

    fun toggleRun(): PomodoroState {
        val safeRem = if (remainingSec <= 0) phaseDurationSec() else remainingSec
        return copy(remainingSec = safeRem, running = !running)
    }

    fun reset(): PomodoroState = copy(
        remainingSec = phaseDurationSec(),
        running = false
    )

    fun selectPreset(next: PomodoroPreset): PomodoroState = copy(
        preset = next,
        phase = PomodoroPhase.FOCUS,
        cycleIndex = 1,
        remainingSec = next.focusMin * 60,
        running = false
    )

    fun nextPhase(autoRun: Boolean = false): PomodoroState {
        val (nextP, nextCycle) = when (phase) {
            PomodoroPhase.FOCUS -> {
                if (cycleIndex >= totalCycles) PomodoroPhase.LONG_BREAK to totalCycles
                else PomodoroPhase.SHORT_BREAK to cycleIndex
            }
            PomodoroPhase.SHORT_BREAK -> {
                PomodoroPhase.FOCUS to (cycleIndex + 1).coerceAtMost(totalCycles)
            }
            PomodoroPhase.LONG_BREAK -> {
                PomodoroPhase.FOCUS to 1
            }
        }
        return copy(
            phase = nextP,
            cycleIndex = nextCycle,
            remainingSec = phaseDurationSec(nextP, preset),
            running = autoRun
        )
    }

    fun tickOneSecond(): Pair<PomodoroState, String?> {
        if (!running) return this to null
        if (remainingSec > 1) {
            return copy(remainingSec = remainingSec - 1) to null
        }
        val msg = when (phase) {
            PomodoroPhase.FOCUS -> "专注完成，休息一下"
            PomodoroPhase.SHORT_BREAK -> "短休结束，准备专注"
            PomodoroPhase.LONG_BREAK -> "长休结束，开启新一轮"
        }
        return nextPhase(autoRun = false) to msg
    }
}

/** 倒计时默认预设分钟 */
val COUNTDOWN_PRESET_MINUTES: List<Int> = listOf(5, 15, 30, 60)

/** 倒计时完整状态（提升至主屏，跨页滑动不丢失） */
data class CountdownState(
    val targetMinutes: Int = 15,
    val remainingSec: Int = 15 * 60,
    val running: Boolean = false,
    val finished: Boolean = false
) {
    fun toggleRun(): CountdownState {
        if (running) return copy(running = false)
        val safeRem = if (remainingSec <= 0) targetMinutes * 60 else remainingSec
        return copy(remainingSec = safeRem, running = true, finished = false)
    }

    fun reset(): CountdownState = copy(
        remainingSec = targetMinutes * 60,
        running = false,
        finished = false
    )

    fun selectPreset(minutes: Int): CountdownState {
        val m = minutes.coerceIn(1, 180)
        return copy(
            targetMinutes = m,
            remainingSec = m * 60,
            running = false,
            finished = false
        )
    }

    fun adjustMinutes(deltaMin: Int): CountdownState {
        return if (running) {
            val nextSec = (remainingSec + deltaMin * 60).coerceIn(60, 180 * 60)
            copy(remainingSec = nextSec, finished = false)
        } else {
            val nextMin = (targetMinutes + deltaMin).coerceIn(1, 180)
            copy(
                targetMinutes = nextMin,
                remainingSec = nextMin * 60,
                finished = false
            )
        }
    }

    fun tickOneSecond(): Pair<CountdownState, String?> {
        if (!running) return this to null
        if (remainingSec > 1) {
            return copy(remainingSec = remainingSec - 1) to null
        }
        return copy(remainingSec = 0, running = false, finished = true) to "倒计时结束"
    }
}

/** 双联翻页卡显示拆分 */
data class TimerCardParts(
    val left: String,
    val right: String,
    val subRight: String?
)

fun splitTimerDisplay(totalSec: Int): TimerCardParts {
    val safe = totalSec.coerceAtLeast(0)
    return if (safe >= 3600) {
        val hh = safe / 3600
        val mm = (safe % 3600) / 60
        val ss = safe % 60
        TimerCardParts("%02d".format(hh), "%02d".format(mm), "%02d".format(ss))
    } else {
        val mm = safe / 60
        val ss = safe % 60
        TimerCardParts("%02d".format(mm), "%02d".format(ss), null)
    }
}

fun formatCompactRemaining(totalSec: Int): String {
    val safe = totalSec.coerceAtLeast(0)
    val hh = safe / 3600
    val mm = (safe % 3600) / 60
    val ss = safe % 60
    return if (hh > 0) "%d:%02d:%02d".format(hh, mm, ss) else "%02d:%02d".format(mm, ss)
}

/** 番茄钟页（在时钟左滑进入） */
@Composable
fun HubPomodoroPage(
    state: PomodoroState,
    cardW: Dp,
    cardH: Dp,
    cardGap: Dp,
    cardColor: Color,
    digitColor: Color,
    fontWeight: FontWeight,
    isWide: Boolean,
    petEnabled: Boolean,
    onToggleRun: () -> Unit,
    onReset: () -> Unit,
    onSkipPhase: () -> Unit,
    onSelectPreset: (PomodoroPreset) -> Unit
) {
    val parts = splitTimerDisplay(state.remainingSec)
    val phaseHeader = "${state.phase.label} · ${state.cycleIndex}/${state.totalCycles}"
    val startPad = if (petEnabled && isWide) 188.dp else 20.dp

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(cardGap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StandByFlipCard(
                value = parts.left,
                cardWidth = cardW,
                cardHeight = cardH,
                cardColor = cardColor,
                digitColor = digitColor,
                fontWeight = fontWeight,
                topCenterLabel = phaseHeader
            )
            StandByFlipCard(
                value = parts.right,
                cardWidth = cardW,
                cardHeight = cardH,
                cardColor = cardColor,
                digitColor = digitColor,
                fontWeight = fontWeight,
                bottomRightLabel = parts.subRight
            )
        }

        Spacer(Modifier.height(if (isWide) 14.dp else 10.dp))

        // 液态玻璃操作胶囊行（与顶栏同高 36dp，避让左下角桌宠）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = startPad, end = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassPill(height = 36.dp, onClick = onToggleRun) {
                    Icon(
                        imageVector = if (state.running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (state.running) TimerOrange else TimerGreen,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (state.running) "暂停" else "开始",
                        color = TimerIvory,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                LiquidGlassPill(height = 36.dp, onClick = onReset) {
                    Icon(
                        imageVector = Icons.Rounded.Replay,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "重置",
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                LiquidGlassPill(height = 36.dp, onClick = onSkipPhase) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "切段",
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 无框轻量档位选择条（与时钟页世界时钟 100% 同风格）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = startPad, end = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PomodoroPreset.entries.forEachIndexed { idx, preset ->
                    val selected = state.preset == preset
                    if (idx > 0) {
                        Text(
                            text = "  ·  ",
                            color = TimerIvory.copy(alpha = 0.35f),
                            fontSize = 12.sp
                        )
                    }
                    Text(
                        text = preset.label,
                        color = TimerIvory.copy(alpha = if (selected) 0.96f else 0.58f),
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .iosPressScale(0.97f) { onSelectPreset(preset) }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

/** 倒计时页（在时钟右滑进入） */
@Composable
fun HubCountdownPage(
    state: CountdownState,
    cardW: Dp,
    cardH: Dp,
    cardGap: Dp,
    cardColor: Color,
    digitColor: Color,
    fontWeight: FontWeight,
    isWide: Boolean,
    petEnabled: Boolean,
    onToggleRun: () -> Unit,
    onReset: () -> Unit,
    onAdjustMinutes: (Int) -> Unit,
    onSelectPreset: (Int) -> Unit
) {
    val parts = splitTimerDisplay(state.remainingSec)
    val statusHeader: String? = when {
        state.finished -> "已结束"
        state.running -> "计时中"
        else -> null
    }
    val startPad = if (petEnabled && isWide) 188.dp else 20.dp

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(cardGap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StandByFlipCard(
                value = parts.left,
                cardWidth = cardW,
                cardHeight = cardH,
                cardColor = cardColor,
                digitColor = digitColor,
                fontWeight = fontWeight,
                topCenterLabel = statusHeader
            )
            StandByFlipCard(
                value = parts.right,
                cardWidth = cardW,
                cardHeight = cardH,
                cardColor = cardColor,
                digitColor = digitColor,
                fontWeight = fontWeight,
                bottomRightLabel = parts.subRight
            )
        }

        Spacer(Modifier.height(if (isWide) 14.dp else 10.dp))

        // 液态玻璃操作胶囊行（与顶栏同高 36dp，避让左下角桌宠）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = startPad, end = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassPill(height = 36.dp, onClick = onToggleRun) {
                    Icon(
                        imageVector = if (state.running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (state.running) TimerOrange else TimerGreen,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (state.running) "暂停" else "开始",
                        color = TimerIvory,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                LiquidGlassPill(height = 36.dp, onClick = { onAdjustMinutes(-1) }) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "1分",
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                LiquidGlassPill(height = 36.dp, onClick = { onAdjustMinutes(1) }) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "1分",
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                LiquidGlassPill(height = 36.dp, onClick = onReset) {
                    Icon(
                        imageVector = Icons.Rounded.Replay,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "重置",
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 无框轻量预设时长条（5 / 15 / 30 / 60 分）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = startPad, end = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                COUNTDOWN_PRESET_MINUTES.forEachIndexed { idx, minutes ->
                    val selected = !state.running && state.targetMinutes == minutes
                    if (idx > 0) {
                        Text(
                            text = "  ·  ",
                            color = TimerIvory.copy(alpha = 0.35f),
                            fontSize = 12.sp
                        )
                    }
                    Text(
                        text = "${minutes}分",
                        color = TimerIvory.copy(alpha = if (selected) 0.96f else 0.58f),
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .iosPressScale(0.97f) { onSelectPreset(minutes) }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}
