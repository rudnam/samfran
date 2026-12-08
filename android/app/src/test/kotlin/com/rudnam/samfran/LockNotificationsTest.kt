package com.rudnam.samfran

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun `Allow and Deny answer at once, and Reply opens the popup to answer with a reply`() {
        LockNotifications.show(context, request)
        val n = shown()
        assertEquals(listOf("Allow", "Deny", "Reply"), n.actions.map { it.title.toString() })
        // No box on the notification itself: the reply is typed in the popup.
        n.actions.forEach { assertNull(it.remoteInputs) }

        val allow = shadowOf(n.actions[0].actionIntent).savedIntent
        val deny = shadowOf(n.actions[1].actionIntent).savedIntent
        assertEquals(7L, allow.getLongExtra("id", 0))
        assertEquals(true, allow.getBooleanExtra("allow", false))
        assertEquals(false, deny.getBooleanExtra("allow", true))

        val reply = shadowOf(n.actions[2].actionIntent)
        assertEquals(true, reply.isActivityIntent)
        assertEquals(LockReplyActivity::class.java.name, reply.savedIntent.component?.className)
        assertEquals("Sam asks to open YouTube for 15 min", reply.savedIntent.getStringExtra("title"))
        assertEquals("one video", reply.savedIntent.getStringExtra("message"))
        assertEquals(true, reply.savedIntent.getBooleanExtra("typing", false))

        // A tap on the notification opens the same popup, without the keyboard.
        val tap = shadowOf(n.contentIntent).savedIntent
        assertEquals(LockReplyActivity::class.java.name, tap.component?.className)
        assertEquals(false, tap.getBooleanExtra("typing", true))
    }
}
