package com.instalogger.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instalogger.app.R
import com.instalogger.app.util.AppLockManager
import com.instalogger.app.util.PinHapticHelper
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

private enum class CalcOp(val symbol: String) {
    ADD("+"),
    SUBTRACT("−"),
    MULTIPLY("×"),
    DIVIDE("÷")
}

private data class CalcState(
    val currentInput: String = "0",
    val accumulator: BigDecimal? = null,
    val pendingOp: CalcOp? = null,
    val lastOp: CalcOp? = null,
    val lastOperand: BigDecimal? = null,
    val waitingForNewInput: Boolean = false,
    val expressionLine: String = "",
    val isError: Boolean = false,
    val rawDigitBuffer: String = ""
)

private object CalculatorEngine {
    private val mathContext = MathContext(15, RoundingMode.HALF_UP)

    fun inputDigit(state: CalcState, digit: String): CalcState {
        if (state.isError) {
            return CalcState(
                currentInput = digit,
                rawDigitBuffer = digit
            )
        }
        val nextBuffer = if (state.pendingOp == null && !state.waitingForNewInput) {
            (state.rawDigitBuffer + digit).take(16)
        } else if (state.pendingOp == null && state.waitingForNewInput) {
            digit
        } else {
            ""
        }

        if (state.waitingForNewInput) {
            return state.copy(
                currentInput = digit,
                waitingForNewInput = false,
                rawDigitBuffer = nextBuffer
            )
        }

        val cleanCurrent = state.currentInput
        val digitCount = cleanCurrent.count { it.isDigit() }
        if (digitCount >= 12) return state

        val nextInput = when {
            cleanCurrent == "0" -> digit
            cleanCurrent == "-0" -> "-$digit"
            else -> cleanCurrent + digit
        }
        return state.copy(
            currentInput = nextInput,
            rawDigitBuffer = nextBuffer
        )
    }

    fun inputDecimal(state: CalcState): CalcState {
        if (state.isError) {
            return CalcState(currentInput = "0.", rawDigitBuffer = "")
        }
        if (state.waitingForNewInput) {
            return state.copy(
                currentInput = "0.",
                waitingForNewInput = false,
                rawDigitBuffer = ""
            )
        }
        if (state.currentInput.contains('.')) return state
        return state.copy(
            currentInput = state.currentInput + ".",
            rawDigitBuffer = ""
        )
    }

    fun backspace(state: CalcState): CalcState {
        if (state.isError) return CalcState()
        if (state.waitingForNewInput) return state
        val trimmed = state.currentInput.dropLast(1)
        val nextInput = if (trimmed.isEmpty() || trimmed == "-") "0" else trimmed
        val nextBuffer = if (state.rawDigitBuffer.isNotEmpty()) state.rawDigitBuffer.dropLast(1) else ""
        return state.copy(
            currentInput = nextInput,
            rawDigitBuffer = nextBuffer
        )
    }

    fun clear(state: CalcState): CalcState {
        val hasCurrentEntry = !state.waitingForNewInput && state.currentInput != "0" && !state.isError
        return if (hasCurrentEntry && state.pendingOp != null) {
            state.copy(
                currentInput = "0",
                rawDigitBuffer = ""
            )
        } else {
            CalcState()
        }
    }

    fun toggleSign(state: CalcState): CalcState {
        if (state.isError || state.currentInput == "0") return state
        val toggled = if (state.currentInput.startsWith("-")) {
            state.currentInput.removePrefix("-")
        } else {
            "-" + state.currentInput
        }
        return state.copy(
            currentInput = toggled,
            waitingForNewInput = false,
            rawDigitBuffer = ""
        )
    }

    fun percent(state: CalcState): CalcState {
        if (state.isError) return CalcState()
        val current = state.currentInput.toBigDecimalOrNull() ?: return state
        val hundred = BigDecimal(100)
        val result = if (state.accumulator != null && (state.pendingOp == CalcOp.ADD || state.pendingOp == CalcOp.SUBTRACT)) {
            state.accumulator.multiply(current, mathContext).divide(hundred, mathContext)
        } else {
            current.divide(hundred, mathContext)
        }
        return state.copy(
            currentInput = bigDecimalToRaw(result),
            waitingForNewInput = false,
            rawDigitBuffer = ""
        )
    }

    fun applyOperator(state: CalcState, op: CalcOp): CalcState {
        if (state.isError) return CalcState()
        val current = state.currentInput.toBigDecimalOrNull() ?: BigDecimal.ZERO

        if (state.accumulator != null && state.pendingOp != null && !state.waitingForNewInput) {
            val computed = evaluate(state.accumulator, current, state.pendingOp)
                ?: return CalcState(isError = true, expressionLine = "")
            val formattedAcc = formatDisplayNumber(bigDecimalToRaw(computed))
            return state.copy(
                currentInput = bigDecimalToRaw(computed),
                accumulator = computed,
                pendingOp = op,
                lastOp = op,
                lastOperand = null,
                waitingForNewInput = true,
                expressionLine = "$formattedAcc ${op.symbol}",
                rawDigitBuffer = ""
            )
        }

        val base = if (state.waitingForNewInput && state.accumulator != null) state.accumulator else current
        return state.copy(
            accumulator = base,
            pendingOp = op,
            waitingForNewInput = true,
            expressionLine = "${formatDisplayNumber(bigDecimalToRaw(base))} ${op.symbol}",
            rawDigitBuffer = ""
        )
    }

    fun equals(state: CalcState): CalcState {
        if (state.isError) return CalcState()
        val current = state.currentInput.toBigDecimalOrNull() ?: BigDecimal.ZERO

        val op = state.pendingOp ?: state.lastOp ?: return state.copy(
            waitingForNewInput = true,
            rawDigitBuffer = ""
        )
        val left = if (state.pendingOp != null) (state.accumulator ?: current) else current
        val right = if (state.pendingOp != null) current else (state.lastOperand ?: current)

        val computed = evaluate(left, right, op)
            ?: return CalcState(isError = true, expressionLine = "")

        val expr = "${formatDisplayNumber(bigDecimalToRaw(left))} ${op.symbol} ${formatDisplayNumber(bigDecimalToRaw(right))} ="
        return CalcState(
            currentInput = bigDecimalToRaw(computed),
            accumulator = computed,
            pendingOp = null,
            lastOp = op,
            lastOperand = right,
            waitingForNewInput = true,
            expressionLine = expr,
            isError = false,
            rawDigitBuffer = ""
        )
    }

    private fun evaluate(a: BigDecimal, b: BigDecimal, op: CalcOp): BigDecimal? {
        return try {
            when (op) {
                CalcOp.ADD -> a.add(b, mathContext)
                CalcOp.SUBTRACT -> a.subtract(b, mathContext)
                CalcOp.MULTIPLY -> a.multiply(b, mathContext)
                CalcOp.DIVIDE -> {
                    if (b.compareTo(BigDecimal.ZERO) == 0) null
                    else a.divide(b, mathContext)
                }
            }
        } catch (_: ArithmeticException) {
            null
        }
    }

    private fun bigDecimalToRaw(value: BigDecimal): String {
        val stripped = value.stripTrailingZeros()
        if (stripped.compareTo(BigDecimal.ZERO) == 0) return "0"
        val plain = stripped.toPlainString()
        return if (plain.length > 14) {
            val df = DecimalFormat("0.######E0", DecimalFormatSymbols(Locale.US))
            df.format(stripped)
        } else {
            plain
        }
    }

    fun formatDisplayNumber(raw: String): String {
        if (raw.contains('E') || raw.contains('e')) return raw
        val negative = raw.startsWith("-")
        val body = if (negative) raw.substring(1) else raw
        val dotIdx = body.indexOf('.')
        val intPart = if (dotIdx >= 0) body.substring(0, dotIdx) else body
        val fracPart = if (dotIdx >= 0) body.substring(dotIdx) else ""

        val grouped = buildString {
            val len = intPart.length
            for (i in 0 until len) {
                append(intPart[i])
                val remaining = len - i - 1
                if (remaining > 0 && remaining % 3 == 0) {
                    append(',')
                }
            }
        }
        return (if (negative) "−" else "") + grouped + fracPart
    }
}

@Composable
fun CalculatorVaultScreen(
    appLockManager: AppLockManager,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val autoUnlock by appLockManager.isCalculatorAutoUnlock.collectAsStateWithLifecycle()

    var calcState by remember { mutableStateOf(CalcState()) }

    BackHandler {
        context.findHostActivity()?.finishAffinity()
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val bgColor = if (isDark) Color(0xFF0C0D11) else Color(0xFFF3F5F8)
    val displayPrimaryColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val displaySecondaryColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val digitBg = if (isDark) Color(0xFF1D2028) else Color(0xFFFFFFFF)
    val digitFg = if (isDark) Color(0xFFF8FAFC) else Color(0xFF111827)
    val digitBorder = if (isDark) Color.White.copy(alpha = 0.06f) else Color(0xFFE2E8F0)
    val utilBg = if (isDark) Color(0xFF2B2F3B) else Color(0xFFE2E6EE)
    val utilFg = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
    val opBg = if (isDark) Color(0xFFF59E0B) else Color(0xFFEA8C00)
    val opFg = if (isDark) Color(0xFF0C0D11) else Color.White
    val opActiveBg = if (isDark) Color(0xFFF8FAFC) else Color(0xFF111827)
    val opActiveFg = opBg

    val clearLabel = if (!calcState.waitingForNewInput && calcState.currentInput != "0" && !calcState.isError) "C" else "AC"
    val formattedOutput = remember(calcState.currentInput, calcState.isError) {
        if (calcState.isError) null else CalculatorEngine.formatDisplayNumber(calcState.currentInput)
    }
    val errorText = stringResource(R.string.calc_error_label)
    val displayText = formattedOutput ?: errorText

    val dynamicFontSize = remember(displayText.length) {
        when {
            displayText.length <= 7 -> 64.sp
            displayText.length <= 10 -> 50.sp
            displayText.length <= 13 -> 38.sp
            else -> 30.sp
        }
    }

    fun handleDigit(digit: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val updated = CalculatorEngine.inputDigit(calcState, digit)
        calcState = updated
        if (autoUnlock && updated.rawDigitBuffer.length >= 4 && updated.pendingOp == null) {
            if (appLockManager.unlockCalculatorWithCode(updated.rawDigitBuffer)) {
                PinHapticHelper.performSuccess(context, view)
            }
        }
    }

    fun handleEquals() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val candidate = calcState.rawDigitBuffer
        if (candidate.length >= 4 && calcState.pendingOp == null) {
            if (appLockManager.unlockCalculatorWithCode(candidate)) {
                PinHapticHelper.performSuccess(context, view)
                return
            }
        }
        calcState = CalculatorEngine.equals(calcState)
    }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("calculator_vault_screen"),
        color = bgColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.Bottom
        ) {
            // Clean calculator readout zone
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.End
            ) {
                AnimatedContent(
                    targetState = calcState.expressionLine,
                    transitionSpec = {
                        (fadeIn(tween(150)) + slideInVertically(tween(150)) { it / 4 })
                            .togetherWith(fadeOut(tween(110)) + slideOutVertically(tween(110)) { -it / 4 })
                    },
                    label = "calc_expr_line"
                ) { expr ->
                    Text(
                        text = expr,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Normal,
                            fontFeatureSettings = "tnum"
                        ),
                        color = displaySecondaryColor,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 28.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = displayText,
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontSize = dynamicFontSize,
                        lineHeight = dynamicFontSize * 1.12f,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-1.2).sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = displayPrimaryColor,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calc_display_text")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 5-row precision keypad
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Row 1: AC/C, Backspace, %, ÷
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CalcKey(
                        label = clearLabel,
                        containerColor = utilBg,
                        contentColor = utilFg,
                        borderColor = Color.Transparent,
                        modifier = Modifier.weight(1f).testTag("calc_key_clear"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.clear(calcState)
                        }
                    )
                    CalcKey(
                        icon = Icons.AutoMirrored.Rounded.Backspace,
                        contentDesc = "Backspace",
                        containerColor = utilBg,
                        contentColor = utilFg,
                        borderColor = Color.Transparent,
                        modifier = Modifier.weight(1f).testTag("calc_key_backspace"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.backspace(calcState)
                        }
                    )
                    CalcKey(
                        label = "%",
                        containerColor = utilBg,
                        contentColor = utilFg,
                        borderColor = Color.Transparent,
                        modifier = Modifier.weight(1f).testTag("calc_key_percent"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.percent(calcState)
                        }
                    )
                    val divActive = calcState.pendingOp == CalcOp.DIVIDE && calcState.waitingForNewInput
                    CalcOperatorKey(
                        symbol = CalcOp.DIVIDE.symbol,
                        isActive = divActive,
                        normalBg = opBg,
                        normalFg = opFg,
                        activeBg = opActiveBg,
                        activeFg = opActiveFg,
                        modifier = Modifier.weight(1f).testTag("calc_key_div"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.applyOperator(calcState, CalcOp.DIVIDE)
                        }
                    )
                }

                // Row 2: 7 8 9 ×
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    for (d in listOf("7", "8", "9")) {
                        CalcKey(
                            label = d,
                            containerColor = digitBg,
                            contentColor = digitFg,
                            borderColor = digitBorder,
                            modifier = Modifier.weight(1f).testTag("calc_key_$d"),
                            onClick = { handleDigit(d) }
                        )
                    }
                    val mulActive = calcState.pendingOp == CalcOp.MULTIPLY && calcState.waitingForNewInput
                    CalcOperatorKey(
                        symbol = CalcOp.MULTIPLY.symbol,
                        isActive = mulActive,
                        normalBg = opBg,
                        normalFg = opFg,
                        activeBg = opActiveBg,
                        activeFg = opActiveFg,
                        modifier = Modifier.weight(1f).testTag("calc_key_mul"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.applyOperator(calcState, CalcOp.MULTIPLY)
                        }
                    )
                }

                // Row 3: 4 5 6 −
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    for (d in listOf("4", "5", "6")) {
                        CalcKey(
                            label = d,
                            containerColor = digitBg,
                            contentColor = digitFg,
                            borderColor = digitBorder,
                            modifier = Modifier.weight(1f).testTag("calc_key_$d"),
                            onClick = { handleDigit(d) }
                        )
                    }
                    val subActive = calcState.pendingOp == CalcOp.SUBTRACT && calcState.waitingForNewInput
                    CalcOperatorKey(
                        symbol = CalcOp.SUBTRACT.symbol,
                        isActive = subActive,
                        normalBg = opBg,
                        normalFg = opFg,
                        activeBg = opActiveBg,
                        activeFg = opActiveFg,
                        modifier = Modifier.weight(1f).testTag("calc_key_sub"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.applyOperator(calcState, CalcOp.SUBTRACT)
                        }
                    )
                }

                // Row 4: 1 2 3 +
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    for (d in listOf("1", "2", "3")) {
                        CalcKey(
                            label = d,
                            containerColor = digitBg,
                            contentColor = digitFg,
                            borderColor = digitBorder,
                            modifier = Modifier.weight(1f).testTag("calc_key_$d"),
                            onClick = { handleDigit(d) }
                        )
                    }
                    val addActive = calcState.pendingOp == CalcOp.ADD && calcState.waitingForNewInput
                    CalcOperatorKey(
                        symbol = CalcOp.ADD.symbol,
                        isActive = addActive,
                        normalBg = opBg,
                        normalFg = opFg,
                        activeBg = opActiveBg,
                        activeFg = opActiveFg,
                        modifier = Modifier.weight(1f).testTag("calc_key_add"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.applyOperator(calcState, CalcOp.ADD)
                        }
                    )
                }

                // Row 5: ± 0 . =
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CalcKey(
                        label = "+/−",
                        fontSize = 21.sp,
                        containerColor = digitBg,
                        contentColor = digitFg,
                        borderColor = digitBorder,
                        modifier = Modifier.weight(1f).testTag("calc_key_sign"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.toggleSign(calcState)
                        }
                    )
                    CalcKey(
                        label = "0",
                        containerColor = digitBg,
                        contentColor = digitFg,
                        borderColor = digitBorder,
                        modifier = Modifier.weight(1f).testTag("calc_key_0"),
                        onClick = { handleDigit("0") }
                    )
                    CalcKey(
                        label = ".",
                        containerColor = digitBg,
                        contentColor = digitFg,
                        borderColor = digitBorder,
                        modifier = Modifier.weight(1f).testTag("calc_key_dot"),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            calcState = CalculatorEngine.inputDecimal(calcState)
                        }
                    )
                    CalcKey(
                        label = "=",
                        fontSize = 30.sp,
                        containerColor = opBg,
                        contentColor = opFg,
                        borderColor = Color.Transparent,
                        modifier = Modifier.weight(1f).testTag("calc_key_equals"),
                        onClick = { handleEquals() }
                    )
                }
            }
        }
    }
}

@Composable
private fun CalcOperatorKey(
    symbol: String,
    isActive: Boolean,
    normalBg: Color,
    normalFg: Color,
    activeBg: Color,
    activeFg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (isActive) activeBg else normalBg,
        animationSpec = tween(160),
        label = "calc_op_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (isActive) activeFg else normalFg,
        animationSpec = tween(160),
        label = "calc_op_fg"
    )
    CalcKey(
        label = symbol,
        fontSize = 30.sp,
        containerColor = bg,
        contentColor = fg,
        borderColor = Color.Transparent,
        modifier = modifier,
        onClick = onClick
    )
}

@Composable
private fun CalcKey(
    label: String? = null,
    icon: ImageVector? = null,
    contentDesc: String? = null,
    fontSize: androidx.compose.ui.unit.TextUnit = 26.sp,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.91f else 1f,
        animationSpec = spring(
            dampingRatio = 0.65f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "calc_key_scale"
    )

    val shape = RoundedCornerShape(24.dp)
    Surface(
        modifier = modifier
            .aspectRatio(1.06f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        shape = shape,
        color = containerColor,
        border = if (borderColor != Color.Transparent) BorderStroke(0.8.dp, borderColor) else null
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDesc,
                    tint = contentColor,
                    modifier = Modifier.size(25.dp)
                )
            } else if (label != null) {
                Text(
                    text = label,
                    fontSize = fontSize,
                    fontWeight = FontWeight.Medium,
                    color = contentColor,
                    maxLines = 1
                )
            }
        }
    }
}

private fun Context.findHostActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return ctx as? Activity
}
