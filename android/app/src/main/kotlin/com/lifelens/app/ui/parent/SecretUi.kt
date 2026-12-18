package com.lifelens.app.ui.parent

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.lifelens.app.R
import com.lifelens.core.security.auth.AuthMethod
import com.lifelens.core.security.auth.AuthResult
import com.lifelens.core.security.pin.PinProblem
import com.lifelens.core.security.store.StoredVerifier
import java.util.WeakHashMap

/**
 * Blocks screenshots, screen recording and the recent-apps thumbnail while a screen that shows
 * or takes a secret is visible.
 *
 * Counted per activity: when one secret screen replaces another, the new one enters before the
 * old one leaves, so a plain add/clear would switch protection OFF on the new screen.
 */
@Composable
fun SecureWindow() {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(activity) {
        secureScreens[activity] = (secureScreens[activity] ?: 0) + 1
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            val left = (secureScreens[activity] ?: 1) - 1
            if (left > 0) {
                secureScreens[activity] = left
            } else {
                secureScreens.remove(activity)
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

/** Secret screens currently shown, per activity. Main thread only. */
private val secureScreens = WeakHashMap<Activity, Int>()

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Masked input for a PIN or recovery code. The caller keeps the text in plain `remember`
 * (never `rememberSaveable`, which would write it into the saved-state bundle) and clears it
 * right after submitting.
 */
@Composable
fun SecretField(value: String, onValueChange: (String) -> Unit, label: String, method: AuthMethod, enabled: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = { new ->
            onValueChange(if (method == AuthMethod.PIN) new.filter(Char::isDigit).take(12) else new.take(32))
        },
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = if (method == AuthMethod.PIN) {
            KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false)
        } else {
            KeyboardOptions(keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false)
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Shown while PBKDF2 runs (about a second, longer on old phones). */
@Composable
fun CheckingIndicator() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(24.dp))
        Text(stringResource(R.string.parent_checking))
    }
}

@Composable
fun formatDuration(millis: Long): String {
    val seconds = (millis + 999) / 1000
    return when {
        seconds < 60 -> stringResource(R.string.duration_seconds, seconds.toInt())
        seconds < 3600 -> stringResource(R.string.duration_minutes, ((seconds + 59) / 60).toInt())
        else -> stringResource(R.string.duration_hours, ((seconds + 3599) / 3600).toInt())
    }
}

@Composable
fun authFailureText(result: AuthResult, method: AuthMethod): String {
    val secret = stringResource(if (method == AuthMethod.PIN) R.string.secret_pin else R.string.secret_recovery_code_in_text)
    return when (result) {
        is AuthResult.Wrong ->
            if (result.lockoutMillis > 0) stringResource(R.string.auth_wrong_wait, secret, formatDuration(result.lockoutMillis))
            else stringResource(R.string.auth_wrong, secret)
        is AuthResult.LockedOut -> stringResource(R.string.auth_locked_out, formatDuration(result.remainingMillis))
        AuthResult.NotSetUp -> stringResource(R.string.auth_not_set_up)
        is AuthResult.Unavailable -> when (result.reason) {
            StoredVerifier.Reason.KEY_UNAVAILABLE -> stringResource(R.string.auth_unavailable_key, secret)
            StoredVerifier.Reason.CORRUPT -> stringResource(R.string.auth_unavailable_corrupt, secret)
        }
        AuthResult.Malformed -> stringResource(R.string.auth_malformed)
        is AuthResult.Success -> ""
    }
}

@Composable
fun pinProblemText(problem: PinProblem): String = stringResource(
    when (problem) {
        PinProblem.TOO_SHORT -> R.string.pin_too_short
        PinProblem.TOO_LONG -> R.string.pin_too_long
        PinProblem.NOT_DIGITS -> R.string.pin_not_digits
        PinProblem.REPEATED_DIGIT -> R.string.pin_repeated
        PinProblem.SEQUENCE -> R.string.pin_sequence
    },
)
