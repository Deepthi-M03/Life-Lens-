package com.lifelens.app.ui.parent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifelens.app.R
import com.lifelens.core.security.pin.PinPolicy

/**
 * Digits typed on the in-app PIN pad. Held in a [CharArray] so they can be zeroed, never in a
 * String; only the count is observable state.
 */
class PinBuffer(private val max: Int = PinPolicy.MAX_LENGTH) {
    private val digits = CharArray(max)

    var length by mutableIntStateOf(0)
        private set

    val isFull: Boolean get() = length >= max

    /** Enough digits to be a valid PIN length (the full rules are checked on submit). */
    val canSubmit: Boolean get() = length >= PinPolicy.MIN_LENGTH

    fun add(digit: Char) {
        require(digit in '0'..'9') { "not a digit" }
        if (isFull) return
        digits[length] = digit
        length++
    }

    fun backspace() {
        if (length == 0) return
        length--
        digits[length] = '\u0000'
    }

    fun clear() {
        digits.fill('\u0000')
        length = 0
    }

    /** Returns the digits and clears the pad. The caller zeroes the returned array. */
    fun take(): CharArray = digits.copyOf(length).also { clear() }

    override fun toString() = "PinBuffer(length=$length)"
}

/**
 * PIN entry on LifeLens's own number pad, so the PIN never passes through a keyboard app
 * (a third-party keyboard could record it). Asks for each of [prompts] in turn, e.g. "New PIN",
 * then "New PIN again", and hands all of them to [onDone] at the end; [onDone] owns the arrays
 * and must zero them. Leaving the screen zeroes anything typed. Give a new `key` to start over
 * when the purpose changes.
 */
@Composable
fun PinEntry(
    prompts: List<String>,
    submitLabel: String,
    enabled: Boolean,
    onDone: (List<CharArray>) -> Unit,
) {
    require(prompts.isNotEmpty())
    val buffer = remember { PinBuffer() }
    val collected = remember { ArrayList<CharArray>(prompts.size) }
    var step by remember { mutableIntStateOf(0) }

    fun startOver() {
        buffer.clear()
        collected.forEach { it.fill('\u0000') }
        collected.clear()
        step = 0
    }
    DisposableEffect(Unit) { onDispose { startOver() } }

    val last = step == prompts.lastIndex
    val entered = pluralStringResource(R.plurals.pin_pad_entered, buffer.length, buffer.length)

    Column(
        Modifier.widthIn(max = 360.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(prompts[step], style = MaterialTheme.typography.titleSmall)
        Text(
            if (buffer.length == 0) "–" else "●".repeat(buffer.length),
            fontSize = 24.sp,
            letterSpacing = 4.sp,
            modifier = Modifier.semantics { contentDescription = entered },
        )
        listOf("123", "456", "789").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { d -> DigitKey(d, enabled && !buffer.isFull) { buffer.add(d) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.widthIn(min = KEY_WIDTH).height(KEY_HEIGHT))
            DigitKey('0', enabled && !buffer.isFull) { buffer.add('0') }
            val delete = stringResource(R.string.pin_pad_delete)
            OutlinedButton(
                onClick = buffer::backspace,
                enabled = enabled && buffer.length > 0,
                modifier = Modifier.widthIn(min = KEY_WIDTH).height(KEY_HEIGHT).semantics { contentDescription = delete },
            ) { Text("⌫", fontSize = 20.sp) }
        }
        Button(
            enabled = enabled && buffer.canSubmit,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                collected += buffer.take()
                if (last) {
                    val all = collected.toList()
                    collected.clear()
                    step = 0
                    onDone(all)
                } else {
                    step++
                }
            },
        ) { Text(if (last) submitLabel else stringResource(R.string.pin_pad_next)) }
        if (step > 0) {
            TextButton(onClick = ::startOver, enabled = enabled) { Text(stringResource(R.string.pin_pad_start_over)) }
        }
    }
}

@Composable
private fun DigitKey(digit: Char, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled, modifier = Modifier.widthIn(min = KEY_WIDTH).height(KEY_HEIGHT)) {
        Text(digit.toString(), fontSize = 22.sp)
    }
}

private val KEY_WIDTH = 88.dp
private val KEY_HEIGHT = 56.dp
