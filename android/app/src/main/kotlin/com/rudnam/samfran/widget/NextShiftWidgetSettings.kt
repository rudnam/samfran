package com.rudnam.samfran.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import com.rudnam.samfran.R
import com.rudnam.samfran.core.datastore.Appearance
import com.rudnam.samfran.core.datastore.UserPreferencesRepository
import com.rudnam.samfran.core.designsystem.component.CardTitle
import com.rudnam.samfran.core.designsystem.component.Hint
import com.rudnam.samfran.core.designsystem.component.Page
import com.rudnam.samfran.core.designsystem.component.PrimaryButton
import com.rudnam.samfran.core.designsystem.component.SamFranCard
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Each Next shift widget's own settings, kept with the widget (Glance's state for it). */
object NextShiftWidgetPrefs {
    /** Everyone at work during the shift, not only those on the same one. Off unless turned on. */
    val everyone = booleanPreferencesKey("everyone")

    suspend fun everyone(context: Context, id: GlanceId): Boolean =
        getAppWidgetState<Preferences>(context, PreferencesGlanceStateDefinition, id)[everyone] ?: false

    suspend fun setEveryone(context: Context, id: GlanceId, on: Boolean) {
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { it[everyone] = on }
        NextShiftWidget().update(context, id)
    }
}

/**
 * The Next shift widget's settings: long-press it, then its settings (the
 * launcher's pencil, Android 12 and later). Each widget has its own. Placing
 * a widget doesn't open it (configuration_optional): it starts as it was.
 */
@AndroidEntryPoint
class NextShiftWidgetSettings : AppCompatActivity() {
    @Inject lateinit var preferences: UserPreferencesRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widget = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widget == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        // Leaving without a change keeps the widget as it is (and, placing one on older Android, places it).
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget))
        enableEdgeToEdge()
        val id = GlanceAppWidgetManager(this).getGlanceIdBy(widget)
        var everyone by mutableStateOf<Boolean?>(null)
        lifecycleScope.launch { everyone = NextShiftWidgetPrefs.everyone(this@NextShiftWidgetSettings, id) }
        setContent {
            val prefs by preferences.preferences.collectAsState(initial = null)
            val dark = when (prefs?.appearance) {
                Appearance.Light -> false
                Appearance.Dark -> true
                else -> isSystemInDarkTheme()
            }
            SamFranTheme(darkTheme = dark) {
                Page {
                    everyone?.let { on ->
                        WidgetSettings(
                            everyone = on,
                            onEveryone = {
                                everyone = it
                                lifecycleScope.launch { NextShiftWidgetPrefs.setEveryone(this@NextShiftWidgetSettings, id, it) }
                            },
                            onDone = ::finish,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun WidgetSettings(everyone: Boolean, onEveryone: (Boolean) -> Unit, onDone: () -> Unit) {
    val colors = SamFranTheme.colors
    Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SamFranCard {
            CardTitle(stringResource(R.string.widget_settings_title))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Switch) { onEveryone(!everyone) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.widget_everyone), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(everyone, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = colors.accentInk))
                }
                Hint(stringResource(R.string.widget_everyone_hint))
            }
        }
        PrimaryButton(stringResource(R.string.widget_done), onClick = onDone, modifier = Modifier.fillMaxWidth())
    }
}
