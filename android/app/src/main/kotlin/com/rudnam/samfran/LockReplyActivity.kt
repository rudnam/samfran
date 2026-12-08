package com.rudnam.samfran

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import com.rudnam.samfran.core.data.LocksRepository
import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.datastore.Appearance
import com.rudnam.samfran.core.datastore.UserPreferencesRepository
import com.rudnam.samfran.core.designsystem.component.PrimaryButton
import com.rudnam.samfran.core.designsystem.component.SecondaryButton
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The popup over whatever is open, from a request's notification (its Reply,
 * or a tap on it): Allow or Deny, with an optional reply sent with the answer.
 * The window is see-through, in its own task and left out of the recent
 * apps, so closing it goes back to what was open.
 */
@AndroidEntryPoint
class LockReplyActivity : AppCompatActivity() {
    @Inject lateinit var locks: LocksRepository

    @Inject lateinit var preferences: UserPreferencesRepository

    private var request by mutableStateOf<LockReplyRequest?>(null)
    private var busy by mutableStateOf(false)
    private var failed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        read(intent)
        setContent {
            val prefs by preferences.preferences.collectAsState(initial = null)
            val dark = when (prefs?.appearance) {
                Appearance.Light -> false
                Appearance.Dark -> true
                else -> isSystemInDarkTheme()
            }
            val r = request ?: return@setContent
            SamFranTheme(darkTheme = dark) {
                LockReplyPopup(r, busy, failed, onAnswer = ::answer, onClose = { if (!busy) finish() })
            }
        }
    }

    /** Another request's Reply while this is open: that one instead. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        read(intent)
    }

    private fun read(i: Intent) {
        val id = i.getLongExtra(EXTRA_ID, 0)
        if (id == 0L) return finish()
        request = LockReplyRequest(id, i.getStringExtra(EXTRA_TITLE).orEmpty(), i.getStringExtra(EXTRA_MESSAGE).orEmpty(), i.getBooleanExtra(EXTRA_TYPING, false))
        busy = false
        failed = false
    }

    private fun answer(allow: Boolean, reply: String) {
        val r = request ?: return
        busy = true
        failed = false
        lifecycleScope.launch {
            val out = locks.answer(r.id, allow, reply = reply.trim())
            if (out is Outcome.Done) {
                LockNotifications.answered(this@LockReplyActivity, r.id, getString(if (allow) R.string.lock_answered_allow else R.string.lock_answered_deny))
                finish()
            } else {
                busy = false
                failed = true
            }
        }
    }

    companion object {
        private const val EXTRA_ID = "id"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_MESSAGE = "message"
        private const val EXTRA_TYPING = "typing"

        /** [typing]: from Reply, so the box has the keyboard at once. */
        fun intent(c: Context, id: Long, title: String, message: String, typing: Boolean): PendingIntent {
            val i = Intent(c, LockReplyActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_MESSAGE, message)
                .putExtra(EXTRA_TYPING, typing)
            // One for each request, and for Reply apart from a tap.
            val code = ((id % 100_000).toInt() * 2) + if (typing) 1 else 0
            return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}

/** What the popup shows: the notification's title and the other person's message. */
data class LockReplyRequest(val id: Long, val title: String, val message: String, val typing: Boolean)

@Composable
fun LockReplyPopup(r: LockReplyRequest, busy: Boolean, failed: Boolean, onAnswer: (allow: Boolean, reply: String) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(dismissOnClickOutside = !busy, dismissOnBackPress = !busy)) {
        LockReplyCard(r, busy, failed, onAnswer)
    }
}

/** The popup's card: the request, an optional reply, and Allow or Deny. */
@Composable
fun LockReplyCard(r: LockReplyRequest, busy: Boolean, failed: Boolean, onAnswer: (allow: Boolean, reply: String) -> Unit) {
    var reply by rememberSaveable(r.id) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(r.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (r.message.isNotBlank()) Text(stringResource(R.string.notify_quoted, r.message), style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(
                value = reply,
                onValueChange = { reply = it.take(200) },
                label = { Text(stringResource(R.string.lock_reply_label)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("lock-reply"),
            )
            if (failed) Text(stringResource(R.string.lock_reply_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(R.string.lock_allow), { onAnswer(true, reply) }, enabled = !busy)
                SecondaryButton(stringResource(R.string.lock_deny), { onAnswer(false, reply) }, enabled = !busy)
            }
            // From Reply: the keyboard comes up in the box.
            if (r.typing) LaunchedEffect(r.id) { runCatching { focus.requestFocus() } }
        }
    }
}
