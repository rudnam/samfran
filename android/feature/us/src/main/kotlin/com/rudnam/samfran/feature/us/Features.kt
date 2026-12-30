package com.rudnam.samfran.feature.us

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.rudnam.samfran.core.data.InviteLinkMade
import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.data.SpaceRepository
import com.rudnam.samfran.core.designsystem.component.ErrorText
import com.rudnam.samfran.core.designsystem.component.Hint
import com.rudnam.samfran.core.designsystem.component.PageTitle
import com.rudnam.samfran.core.designsystem.component.PrimaryButton
import com.rudnam.samfran.core.designsystem.component.SamFranCard
import com.rudnam.samfran.core.designsystem.component.SecondaryButton
import com.rudnam.samfran.core.designsystem.component.Skeleton
import com.rudnam.samfran.core.designsystem.theme.SamFranTheme
import com.rudnam.samfran.core.model.Features
import com.rudnam.samfran.core.model.Space
import com.rudnam.samfran.core.ui.SubPage
import com.rudnam.samfran.core.ui.TabPage
import com.rudnam.samfran.core.ui.copyText
import com.rudnam.samfran.core.ui.problem
import com.rudnam.samfran.core.ui.shareText
import com.rudnam.samfran.feature.us.navigation.UsNavigation
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// What the two of you use besides Places (web/src/features/us/Features.tsx): picked once
// after signing up (SetupScreen), changed later from Us › Features. What's off is hidden.

data class FeaturesUiState(
    val space: Space? = null,
    val busy: Boolean = false,
    val problem: Outcome<Any>? = null,
    /** An invite link just made, in the setup: its address is shown only now. */
    val invite: InviteLinkMade? = null,
)

interface FeaturesActions {
    /** Turns features on or off (null: unchanged); then [after] with the space, if it worked. */
    fun setFeatures(shifts: Boolean? = null, ride: Boolean? = null, locks: Boolean? = null, after: (Space) -> Unit = {})
    fun createInviteLink()
    fun cancelInviteLink()
}

@HiltViewModel
class FeaturesViewModel @Inject constructor(private val spaces: SpaceRepository) : ViewModel(), FeaturesActions {
    private val local = MutableStateFlow(FeaturesUiState())

    val state: StateFlow<FeaturesUiState> = combine(local, spaces.space) { s, space -> s.copy(space = space) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

    init {
        viewModelScope.launch { spaces.refresh() }
    }

    private fun <T : Any> run(block: suspend () -> Outcome<T>, after: (T) -> Unit) {
        if (local.value.busy) return
        local.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            val r = block()
            local.update { it.copy(busy = false, problem = r.takeIf { r !is Outcome.Done }) }
            if (r is Outcome.Done) after(r.value)
        }
    }

    override fun setFeatures(shifts: Boolean?, ride: Boolean?, locks: Boolean?, after: (Space) -> Unit) =
        run({ spaces.setFeatures(shifts, ride, locks) }, after)

    override fun createInviteLink() = run({ spaces.createInviteLink() }) { made -> local.update { it.copy(invite = made) } }

    override fun cancelInviteLink() = run({ spaces.cancelInviteLink() }) { _ -> local.update { it.copy(invite = null) } }
}

/** The features in the order the tabs show them, e.g. "Places, Ride alarm". */
@Composable
internal fun featureSummary(f: Features): String = buildList {
    add(stringResource(R.string.places))
    if (f.shifts) add(stringResource(R.string.feature_shifts))
    if (f.ride) add(stringResource(R.string.feature_ride))
    if (f.locks) add(stringResource(R.string.locks))
}.joinToString(stringResource(R.string.list_separator))

/** Places, always on, then a switch for each of the others. */
@Composable
fun FeatureSwitches(features: Features, enabled: Boolean, onChange: (shifts: Boolean?, ride: Boolean?, locks: Boolean?) -> Unit) {
    SamFranCard(spacing = 0) {
        FeatureRow(stringResource(R.string.places), stringResource(R.string.feature_places_hint), on = true, enabled = false) {}
        HorizontalDivider(color = SamFranTheme.colors.divider)
        FeatureRow(stringResource(R.string.feature_shifts), stringResource(R.string.feature_shifts_hint), features.shifts, enabled) { onChange(it, null, null) }
        HorizontalDivider(color = SamFranTheme.colors.divider)
        FeatureRow(stringResource(R.string.feature_ride), stringResource(R.string.feature_ride_hint), features.ride, enabled) { onChange(null, it, null) }
        HorizontalDivider(color = SamFranTheme.colors.divider)
        FeatureRow(stringResource(R.string.locks), stringResource(R.string.feature_locks_hint), features.locks, enabled) { onChange(null, null, it) }
    }
}

@Composable
private fun FeatureRow(label: String, hint: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!on) }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            Hint(hint)
        }
        Switch(on, onCheckedChange = null, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = SamFranTheme.colors.accentInk))
    }
}

@Composable
internal fun FeaturesDestination(navigation: UsNavigation, viewModel: FeaturesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    FeaturesScreen(state, viewModel, onBack = navigation::back)
}

/** Us › Features. */
@Composable
fun FeaturesScreen(state: FeaturesUiState, actions: FeaturesActions, onBack: () -> Unit) {
    SubPage(onBack = onBack) {
        PageTitle(stringResource(R.string.features))
        Spacer(Modifier.height(16.dp))
        val space = state.space
        if (space == null) {
            Skeleton(rows = 3)
        } else {
            FeatureSwitches(space.features, enabled = !state.busy) { shifts, ride, locks -> actions.setFeatures(shifts, ride, locks) }
        }
        state.problem?.problem()?.let {
            Spacer(Modifier.height(12.dp))
            ErrorText(it)
        }
    }
}

/**
 * Right after the space is made: what you'll use, then inviting your partner
 * (skipped when they're in already). Shown over the app until [onDone].
 */
@Composable
fun SetupScreen(onDone: () -> Unit, modifier: Modifier = Modifier, viewModel: FeaturesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val join = stringResource(R.string.join_me)
    SetupContent(
        state,
        viewModel,
        onDone = onDone,
        onCopy = { context.copyText(it) },
        onShare = { context.shareText("$join\n$it", "SamFran") },
        modifier = modifier,
    )
}

@Composable
fun SetupContent(
    state: FeaturesUiState,
    actions: FeaturesActions,
    onDone: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    modifier: Modifier = Modifier,
    startOnInvite: Boolean = false,
) {
    var inviting by rememberSaveable { mutableStateOf(startOnInvite) }
    // Starts from what the space has now: a new one's Ride alarm on, the others off.
    var shifts by rememberSaveable { mutableStateOf(false) }
    var ride by rememberSaveable { mutableStateOf(true) }
    var locks by rememberSaveable { mutableStateOf(false) }
    var read by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.space) {
        val f = state.space?.features ?: return@LaunchedEffect
        if (!read) {
            shifts = f.shifts
            ride = f.ride
            locks = f.locks
            read = true
        }
    }
    TabPage(modifier) {
        item(key = "step") { Hint(stringResource(R.string.step_of, if (inviting) 2 else 1, 2)) }
        if (!inviting) {
            item(key = "title") { PageTitle(stringResource(R.string.features_setup_title)) }
            item(key = "switches") {
                FeatureSwitches(Features(shifts, ride, locks), enabled = true) { s, r, l ->
                    s?.let { shifts = it }
                    r?.let { ride = it }
                    l?.let { locks = it }
                }
            }
            state.problem?.let { p -> item(key = "problem") { p.problem()?.let { ErrorText(it) } } }
            item(key = "next") {
                PrimaryButton(
                    stringResource(R.string.next),
                    {
                        actions.setFeatures(shifts, ride, locks) { space ->
                            if (space.members.size < 2) inviting = true else onDone()
                        }
                    },
                    Modifier.fillMaxWidth(),
                    enabled = !state.busy,
                    big = true,
                )
            }
        } else {
            item(key = "title") { PageTitle(stringResource(R.string.invite_partner)) }
            item(key = "invite") {
                SamFranCard {
                    InviteLinkPanel(
                        made = state.invite,
                        open = state.space?.inviteLinkExpires != null,
                        busy = state.busy,
                        onCreate = actions::createInviteLink,
                        onCancel = actions::cancelInviteLink,
                        onCopy = onCopy,
                        onShare = onShare,
                        titled = false,
                    )
                }
            }
            state.problem?.let { p -> item(key = "problem") { p.problem()?.let { ErrorText(it) } } }
            item(key = "done") { SecondaryButton(stringResource(R.string.done), onDone, Modifier.fillMaxWidth()) }
        }
    }
}
