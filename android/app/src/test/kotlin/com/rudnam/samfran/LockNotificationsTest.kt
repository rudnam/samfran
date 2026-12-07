package com.rudnam.samfran

import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class LockNotificationsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val nm = context.getSystemService(NotificationManager::class.java)

    private val request = mapOf(
        "type" to "lock_request",
        "request_id" to "7",
        "kind" to "open",
        "who" to "Sam",
        "label" to "YouTube",
        "minutes" to "15",
        "message" to "one video",
    )

    private fun shown() = shadowOf(nm).allNotifications.single()

    @Test
    fun `a request can be answered with a reply typed on its notification`() {
        LockNotifications.show(context, request)
        val first = shown()
        assertEquals(3, first.actions.size)
        val replyAction = first.actions[2]
        assertNotNull(replyAction.remoteInputs?.single())

        // Typing a reply: the system fills in the Reply action's intent.
        val typed = Intent(shadowOf(replyAction.actionIntent).savedIntent)
        RemoteInput.addResultsToIntent(replyAction.remoteInputs, typed, Bundle().apply { putCharSequence(LockAnswerReceiver.KEY_REPLY, " Only 10 min ") })
        LockAnswerReceiver.reply(context, typed)

        val again = shown()
        val text = again.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains("one video") && text.contains("Only 10 min"))
        // Allow and Deny now send the reply with the answer.
        val allow = shadowOf(again.actions[0].actionIntent).savedIntent
        val deny = shadowOf(again.actions[1].actionIntent).savedIntent
        assertEquals("Only 10 min", allow.getStringExtra("reply_text"))
        assertEquals(true, allow.getBooleanExtra("allow", false))
        assertEquals("Only 10 min", deny.getStringExtra("reply_text"))
        assertEquals(false, deny.getBooleanExtra("allow", true))
    }
}
