package to.spora.android.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import to.spora.android.OsKills
import to.spora.android.R
import to.spora.android.ui.theme.TextMuted
import to.spora.android.ui.theme.TextPrimary

/**
 * The system ended Spora while it was sharing or connected (see [OsKills]):
 * when, and how to keep it from happening again on this phone.
 */
@Composable
fun OsKillNoticeContent(
    kill: OsKills.Kill,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val xiaomi = isXiaomi()
    val time = DateUtils.formatDateTime(
        context,
        kill.timestampMs,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )
    Column {
        Column {
            Text(
                text = stringResource(R.string.os_kill_header),
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(
                    if (kill.sharing) R.string.os_kill_title_share else R.string.os_kill_title_use,
                ),
                style = MaterialTheme.typography.headlineLarge,
                color = TextPrimary,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(
                    if (kill.sharing) R.string.os_kill_message_share else R.string.os_kill_message_use,
                    time,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(
                    if (xiaomi) R.string.os_kill_advice_xiaomi else R.string.os_kill_advice,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted,
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        if (xiaomi) {
            // The fix is in the recent apps, not in any settings page
            PrimaryButton(
                text = stringResource(R.string.os_kill_got_it),
                onClick = onDismiss,
            )
        } else {
            PrimaryButton(
                text = stringResource(R.string.os_kill_open_app_settings),
                onClick = {
                    onDismiss()
                    openAppSettings(context)
                },
            )
            TextActionButton(
                text = stringResource(R.string.os_kill_got_it),
                onClick = onDismiss,
            )
        }
    }
}

// Xiaomi, Redmi and POCO phones all name Xiaomi as their maker. MIUI and
// HyperOS spare an app locked in the recent apps from their screen-off
// kills, which is read from MIUI 14's ProcessManagerService: no battery
// setting is consulted there.
private fun isXiaomi(): Boolean = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

// The app's own page in the system settings, where phone makers put its
// battery restrictions
private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        .setData(Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: Throwable) {
        // No such page on this phone: the notice has said where to look
    }
}
