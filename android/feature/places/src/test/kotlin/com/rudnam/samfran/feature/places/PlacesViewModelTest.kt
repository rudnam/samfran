package com.rudnam.samfran.feature.places

import androidx.lifecycle.SavedStateHandle
import androidx.navigation.testing.invoke
import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.data.Photos
import com.rudnam.samfran.core.model.PlaceCategory
import com.rudnam.samfran.core.testing.FakeBusAlarm
import com.rudnam.samfran.core.testing.FakeBusRepository
import com.rudnam.samfran.core.testing.FakePlacesRepository
import com.rudnam.samfran.core.testing.FakeSpaceRepository
import com.rudnam.samfran.core.testing.MainDispatcherRule
import com.rudnam.samfran.core.testing.TestPreferences
import com.rudnam.samfran.feature.places.navigation.PlaceFormRoute
import com.rudnam.samfran.feature.places.navigation.PlaceRoute
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PlacesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val clock = Clock.fixed(Instant.parse("2026-11-16T03:00:00Z"), ZoneId.of("Asia/Tokyo"))
    private val places = FakePlacesRepository()
    private val photos = com.rudnam.samfran.core.testing.FakePhotos()
    private val space = FakeSpaceRepository()
    private val bus = FakeBusRepository()
    private val preferences = TestPreferences.repository()
    private val alarm = FakeBusAlarm()

    /** Keeps a StateFlow collected, as the screen does. */
    private fun <T> TestScope.watch(flow: kotlinx.coroutines.flow.StateFlow<T>) = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect {} }

    @Test
    fun `the list splits into been there and want to go, and searches both`() = runTest {
        val vm = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(vm.state)
        val s = vm.state.value
        assertEquals(listOf(12L, 9L, 20L, 7L, 5L), s.been.map { it.id })
        assertEquals(listOf(23L, 22L, 21L, 15L, 14L), s.want.map { it.id })
        assertEquals(2, s.thisMonth)
        assertTrue(s.searchable)
        vm.setQuery("ramen")
        assertEquals(listOf(9L), vm.state.value.shown.map { it.id })
        vm.setQuery("miso") // only in a visit's note: "where did we have that?"
        assertEquals(listOf(9L), vm.state.value.shown.map { it.id })
        vm.setTab(PlacesTab.Want)
        vm.setQuery("")
        assertEquals(listOf(23L, 22L, 21L, 15L, 14L), vm.state.value.shown.map { it.id })
    }

    @Test
    fun `the list filters by category, and the phone remembers which`() = runTest {
        val vm = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(vm.state)
        vm.setTab(PlacesTab.Want)
        val s = vm.state.value
        assertTrue(s.filterable)
        assertEquals(listOf(PlaceCategory.Eat, PlaceCategory.Nature, PlaceCategory.Culture, PlaceCategory.Relax), s.chips)
        assertEquals(2, s.counts[PlaceCategory.Eat])
        vm.setFilter(PlaceCategory.Nature)
        assertEquals(listOf(22L), vm.state.value.shown.map { it.id })
        // Been there, the same filter.
        vm.setTab(PlacesTab.Been)
        assertEquals(listOf(20L), vm.state.value.shown.map { it.id })
        // Opened again later, it's still on Nature.
        val later = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(later.state)
        assertEquals(PlaceCategory.Nature, later.state.value.activeFilter)
        later.setFilter(null)
        assertEquals(5, later.state.value.shown.size)
    }

    @Test
    fun `nearby sorts by distance from the phone, and is remembered`() = runTest {
        val vm = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(vm.state)
        vm.setTab(PlacesTab.Want)
        alarm.here = 34.975 to 138.385 // by Shizuoka Station
        vm.setOrder(PlaceOrder.Nearby)
        // Nearest first; those without a position last, newest first.
        assertEquals(listOf(22L, 21L, 15L, 23L, 14L), vm.state.value.shown.map { it.id })
        assertEquals(Locating.No, vm.state.value.locating)
        // Opened again later: still nearby.
        val later = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(later.state)
        assertTrue(later.state.value.nearby)
    }

    @Test
    fun `top rated puts the best first and the unrated last, A to Z by name, both remembered`() = runTest {
        val vm = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(vm.state)
        // Hanabi and Menya both average 4.5: they keep their newest-first order.
        vm.setOrder(PlaceOrder.TopRated)
        assertEquals(listOf(12L, 9L, 20L, 5L, 7L), vm.state.value.shown.map { it.id })
        vm.setTab(PlacesTab.Want) // nobody's rated these: newest first
        assertEquals(listOf(23L, 22L, 21L, 15L, 14L), vm.state.value.shown.map { it.id })
        vm.setOrder(PlaceOrder.Oldest) // the other way round
        assertEquals(listOf(14L, 15L, 21L, 22L, 23L), vm.state.value.shown.map { it.id })
        vm.setTab(PlacesTab.Been)
        vm.setOrder(PlaceOrder.Name)
        assertEquals(listOf("Cafe Lune", "Hanabi Grill", "Menya Kaze", "Sumpu Castle Park", "Trattoria Sole"), vm.state.value.shown.map { it.name })
        val later = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(later.state)
        assertEquals(PlaceOrder.Name, later.state.value.order)
    }

    @Test
    fun `nearby without the phone's location stays newest first, and says so`() = runTest {
        alarm.here = null
        val vm = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(vm.state)
        vm.setTab(PlacesTab.Want)
        vm.setOrder(PlaceOrder.Nearby)
        assertEquals(Locating.Failed, vm.state.value.locating)
        assertEquals(listOf(23L, 22L, 21L, 15L, 14L), vm.state.value.shown.map { it.id })
    }

    @Test
    fun `with only one category there's nothing to filter, but a remembered filter can still be undone`() = runTest {
        places.list.value = places.list.value!!.filter { it.category == PlaceCategory.Eat }
        val vm = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(vm.state)
        assertFalse(vm.state.value.filterable)
        assertEquals(4, vm.state.value.shown.size)

        // Nature, remembered from before the parks were deleted: its chip stays, with nothing in it, so it can be switched off.
        preferences.setPlacesCategory("nature")
        assertTrue(vm.state.value.filterable)
        assertEquals(listOf(PlaceCategory.Eat, PlaceCategory.Nature), vm.state.value.chips)
        assertTrue(vm.state.value.shown.isEmpty())
        vm.setFilter(null)
        assertFalse(vm.state.value.filterable)
        assertNull(vm.state.value.activeFilter)
        assertEquals(4, vm.state.value.shown.size)
    }

    @Test
    fun `offline, the phone's copy stays and says so`() = runTest {
        places.next = Outcome.Offline
        val vm = PlacesListViewModel(places, space, preferences, alarm, clock)
        watch(vm.state)
        assertEquals(Outcome.Offline, vm.state.value.problem)
        assertEquals(10, vm.state.value.all?.size)
    }

    @Test
    fun `went again adds a visit with its note, a visit's date and note change, and the last one deleted is not been yet`() = runTest {
        val vm = PlaceViewModel(SavedStateHandle(PlaceRoute(12)), places, photos, space, clock, backgroundScope)
        watch(vm.state)
        assertEquals(LocalDate.of(2026, 11, 14), vm.state.value.beenOn)
        assertEquals(4, vm.state.value.place?.visits?.size)
        // Went again: today unless changed, never in the future, with a note.
        vm.startAdding()
        assertEquals(LocalDate.of(2026, 11, 16), vm.state.value.adding)
        vm.setAdding(LocalDate.of(2027, 1, 1))
        assertEquals(LocalDate.of(2026, 11, 16), vm.state.value.adding)
        vm.setAddNote("  Shio this time ")
        vm.saveAdding()
        assertNull(vm.state.value.adding)
        assertEquals(5, vm.state.value.place?.visits?.size)
        assertEquals("Shio this time", vm.state.value.place?.visits?.first()?.note)
        assertEquals(LocalDate.of(2026, 11, 16), vm.state.value.beenOn)

        // A visit's Edit opens its date and note; saving moves it.
        val newest = vm.state.value.place!!.visits!!.first()
        vm.startEditing(newest.id)
        assertEquals(VisitEdit(newest.id, newest.visitedOn, "Shio this time"), vm.state.value.editing)
        vm.setEditing(vm.state.value.editing!!.copy(date = LocalDate.of(2026, 11, 15), note = "Shio"))
        vm.saveEditing()
        assertNull(vm.state.value.editing)
        assertEquals(LocalDate.of(2026, 11, 15), vm.state.value.beenOn)
        assertEquals("Shio", vm.state.value.place?.visits?.first()?.note)
        vm.rate(3)
        assertEquals(3, vm.state.value.place?.myStars)

        // Deleting every visit puts it back on want to go.
        for (v in vm.state.value.place!!.visits!!) vm.deleteVisit(v.id)
        assertNull(vm.state.value.beenOn)
        assertFalse(places.list.value!!.first { it.id == 12L }.been)
    }

    @Test
    fun `a photo is saved to the phone as it was taken, and a phone that won't keep it says so`() = runTest {
        val vm = PlaceViewModel(SavedStateHandle(PlaceRoute(12)), places, photos, space, clock, backgroundScope)
        watch(vm.state)
        val photo = vm.state.value.place!!.visits!!.first().photos.first()
        vm.savePhoto(photo)
        testScheduler.runCurrent()
        assertEquals(listOf(photo), photos.saved)
        assertEquals(setOf(photo.id), vm.state.value.savedPhotos)
        assertTrue(vm.state.value.saving.isEmpty())

        photos.nextSave = Outcome.Refused(Photos.COULD_NOT_SAVE)
        val other = vm.state.value.place!!.visits!!.first().photos[1]
        vm.savePhoto(other)
        testScheduler.runCurrent()
        assertEquals(Outcome.Refused(Photos.COULD_NOT_SAVE), vm.state.value.saveProblem)
        assertEquals(setOf(photo.id), vm.state.value.savedPhotos)
    }

    @Test
    fun `photos picked go up as they were taken, one after another, and a photo the phone can't open says so`() = runTest {
        val vm = PlaceViewModel(SavedStateHandle(PlaceRoute(12)), places, photos, space, clock, backgroundScope)
        watch(vm.state)
        val visit = vm.state.value.place!!.visits!!.first().id
        val before = vm.state.value.place!!.visits!!.first().photos.size // the sample's
        vm.addPhotos(visit, listOf("content://media/picker/1", "content://media/picker/2"))
        testScheduler.runCurrent() // they go in the app's scope, past the page
        assertEquals(2, places.sentPhotos.size)
        assertEquals("image/jpeg", places.sentPhotos.first().contentType)
        val place = vm.state.value.place!!
        val added = place.visits!!.first().photos.drop(before)
        assertEquals(2, added.size)
        assertEquals(4000, added.first().width)
        assertEquals(added.last().thumbUrl, place.cover) // the newest is the place's picture
        assertTrue(vm.state.value.sending.isEmpty())

        // Any photo can be the cover instead; deleting it goes back to the newest.
        vm.setCover(added.first().id)
        assertEquals(added.first().thumbUrl, vm.state.value.place!!.cover)
        assertEquals(added.first().id, vm.state.value.place!!.coverPhotoId)
        assertEquals(50, vm.state.value.place!!.coverX)
        assertEquals(50, vm.state.value.place!!.coverY)

        // Cover position can be adjusted; switching cover or deleting it resets to 50/50.
        vm.setCoverPosition(20, 80)
        assertEquals(20, vm.state.value.place!!.coverX)
        assertEquals(80, vm.state.value.place!!.coverY)

        vm.deletePhoto(added.first().id)
        assertEquals(before + 1, vm.state.value.place!!.visits!!.first().photos.size)
        assertEquals(added.last().id, vm.state.value.place!!.coverPhotoId)
        assertEquals(50, vm.state.value.place!!.coverX)
        assertEquals(50, vm.state.value.place!!.coverY)

        vm.addPhotos(visit, listOf("content://unreadable/3"))
        testScheduler.runCurrent()
        assertEquals(Outcome.Refused(PlaceViewModel.UNREADABLE), vm.state.value.photoProblem[visit])
        assertEquals(before + 1, vm.state.value.place!!.visits!!.first().photos.size)
    }

    @Test
    fun `mark as been asks when, today unless changed, and not in the future`() = runTest {
        val vm = PlaceViewModel(SavedStateHandle(PlaceRoute(15)), places, photos, space, clock, backgroundScope)
        watch(vm.state)
        assertNull(vm.state.value.beenOn)
        vm.startPicking()
        assertEquals(LocalDate.of(2026, 11, 16), vm.state.value.picking)
        vm.setPicking(LocalDate.of(2027, 1, 1))
        assertEquals(LocalDate.of(2026, 11, 16), vm.state.value.picking)
        vm.cancelPicking()
        assertNull(vm.state.value.picking)
        vm.startPicking()
        vm.saveBeen()
        assertEquals(LocalDate.of(2026, 11, 16), vm.state.value.beenOn)
        assertEquals(1, vm.state.value.place?.visitCount)
    }

    @Test
    fun `a comment is posted, the box empties, and your own can be deleted`() = runTest {
        val vm = PlaceViewModel(SavedStateHandle(PlaceRoute(12)), places, photos, space, clock, backgroundScope)
        watch(vm.state)
        vm.setDraft("   ")
        vm.postComment() // nothing to say: nothing sent
        assertTrue(vm.state.value.place!!.comments.isEmpty())
        vm.setDraft("  The harami was perfect  ")
        vm.postComment()
        assertEquals(listOf("The harami was perfect"), vm.state.value.place!!.comments.map { it.body })
        assertEquals("", vm.state.value.draft)
        vm.deleteComment(vm.state.value.place!!.comments.single().id)
        assertTrue(vm.state.value.place!!.comments.isEmpty())
        vm.setDraft("x".repeat(MAX_COMMENT + 5))
        assertEquals(MAX_COMMENT, vm.state.value.draft.length)
    }

    @Test
    fun `a visit comment is posted and deleted, and a want-to-go place can also be commented on`() = runTest {
        val vm = PlaceViewModel(SavedStateHandle(PlaceRoute(12)), places, photos, space, clock, backgroundScope)
        watch(vm.state)
        val visitId = vm.state.value.place!!.visits!!.first().id
        vm.startVisitComment(visitId)
        assertEquals(visitId, vm.state.value.commentingVisit)
        vm.setVisitDraft("  Great yakiniku  ")
        vm.postVisitComment()
        assertNull(vm.state.value.commentingVisit)
        assertEquals("", vm.state.value.visitDraft)
        val visitComments = vm.state.value.place!!.visits!!.first().comments
        assertEquals(listOf("Great yakiniku"), visitComments.map { it.body })
        assertTrue(vm.state.value.place!!.comments.isEmpty())
        vm.deleteComment(visitComments.single().id)
        assertTrue(vm.state.value.place!!.visits!!.first().comments.isEmpty())

        // Want-to-go place (id 15, no visits) can still be commented on.
        val wantVm = PlaceViewModel(SavedStateHandle(PlaceRoute(15)), places, photos, space, clock, backgroundScope)
        watch(wantVm.state)
        assertNull(wantVm.state.value.beenOn)
        wantVm.setDraft("Want to try the matcha")
        wantVm.postComment()
        assertEquals(listOf("Want to try the matcha"), wantVm.state.value.place!!.comments.map { it.body })
    }

    @Test
    fun `deleting a place closes its page`() = runTest {
        val vm = PlaceViewModel(SavedStateHandle(PlaceRoute(15)), places, photos, space, clock, backgroundScope)
        watch(vm.state)
        vm.delete()
        assertTrue(vm.state.value.deleted)
        assertFalse(places.list.value!!.any { it.id == 15L })
    }

    @Test
    fun `a place shared from Maps fills the form on want to go, and a link alone looks up the name`() = runTest {
        places.lookupArea = "Hamamatsu"
        places.lookupCategory = PlaceCategory.Eat
        places.lookupFood = "Yakiniku"
        val shared = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute(shared = "Hanabi Grill\nhttps://maps.app.goo.gl/AbC")), places, bus, alarm, clock)
        assertFalse(shared.state.value.been)
        assertEquals("Hanabi Grill", shared.state.value.fields?.name)
        assertEquals("https://maps.app.goo.gl/AbC", shared.state.value.fields?.mapUrl)
        assertEquals("Hamamatsu", shared.state.value.fields?.area)
        assertEquals("Yakiniku", shared.state.value.fields?.cuisine)

        places.lookupName = "Menya Kaze"
        places.lookupFood = "Ramen"
        val linkOnly = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute(shared = "https://maps.app.goo.gl/xyz")), places, bus, alarm, clock)
        assertEquals("Menya Kaze", linkOnly.state.value.fields?.name)
        assertEquals("Ramen", linkOnly.state.value.fields?.cuisine)
    }

    @Test
    fun `adding a place you've been to logs the visit and the rating, then opens it`() = runTest {
        val vm = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        assertFalse(vm.state.value.ready)
        vm.set(vm.state.value.fields!!.copy(name = "Gyoza Ou"))
        vm.setStars(5)
        vm.save()
        val id = vm.state.value.savedId!!
        val added = places.list.value!!.first { it.id == id }
        assertEquals(1, added.visitCount)
        assertEquals(5, added.myStars)
    }

    @Test
    fun `want to go adds no visit`() = runTest {
        val vm = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute(want = true)), places, bus, alarm, clock)
        vm.set(vm.state.value.fields!!.copy(name = "Later Place"))
        vm.setStars(4) // ignored: no visit, no rating
        vm.save()
        val added = places.list.value!!.first { it.id == vm.state.value.savedId }
        assertEquals(0, added.visitCount)
        assertTrue(added.ratings.isEmpty())
    }

    @Test
    fun `typing a name searches, picking fills in the area and food and links to that branch, and a place on the list says so`() = runTest {
        val vm = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        vm.setName("すき")
        advanceTimeBy(300)
        assertEquals(2, vm.state.value.found?.size)
        vm.pick(vm.state.value.found!!.first(), "Fast food")
        assertEquals("すき家 静岡駅南店", vm.state.value.fields?.name)
        assertEquals("静岡市駿河区", vm.state.value.fields?.area)
        assertEquals("Fast food", vm.state.value.fields?.cuisine)
        assertEquals("", vm.state.value.query)
        vm.save()
        val added = places.list.value!!.first { it.id == vm.state.value.savedId }
        assertEquals("https://www.google.com/maps/search/%E3%81%99%E3%81%8D%E5%AE%B6%20%E9%9D%99%E5%B2%A1%E9%A7%85%E5%8D%97%E5%BA%97/@34.968,138.389,17z", added.mapUrl)

        // What they typed in Kind stays when they pick a place.
        val typed = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        typed.set(com.rudnam.samfran.core.model.PlaceFields(cuisine = "Gyudon"))
        typed.pick(com.rudnam.samfran.core.testing.Samples.foundPlaces[1], "Fast food")
        assertEquals("Gyudon", typed.state.value.fields?.cuisine)

        val again = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        again.setName("hanabi grill ")
        assertEquals(12L, again.state.value.duplicate?.id)
    }

    @Test
    fun `one name in two towns - the saved one is the same only where it is, and the search is asked from where the phone is`() = runTest {
        // Saved in Hamamatsu; the search finds the one in Shizuoka.
        val hamamatsu = com.rudnam.samfran.core.model.Place(50, "すき家 静岡駅南店", area = "浜松市 中央区", lat = 34.70, lng = 137.73)
        places.list.value = places.list.value!! + hamamatsu
        alarm.here = 34.97 to 138.38
        val vm = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        vm.setName("すき")
        advanceTimeBy(300)
        assertEquals(34.97 to 138.38, places.searchedNear)
        val shizuoka = vm.state.value.found!!.first()
        assertNull(vm.state.value.savedFor(shizuoka).same)
        assertEquals(50L, vm.state.value.savedFor(shizuoka).elsewhere?.id)
        vm.pick(shizuoka, "Fast food")
        assertNull(vm.state.value.duplicate)
        assertEquals(50L, vm.state.value.elsewhere?.id)

        // Saved where the search puts it (a few metres off): the same place.
        val here = com.rudnam.samfran.core.model.Place(51, "すき家 静岡駅南店", area = "静岡市駿河区", lat = 34.9681, lng = 138.3891)
        places.list.value = places.list.value!! + here
        assertEquals(51L, vm.state.value.savedFor(shizuoka).same?.id)
        assertEquals(51L, vm.state.value.duplicate?.id)

        // Typed in by hand: another town is another place; no town, maybe the same, as before.
        val typed = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        typed.set(com.rudnam.samfran.core.model.PlaceFields(name = "すき家 静岡駅南店", area = "豊橋市"))
        assertNull(typed.state.value.duplicate)
        assertTrue(typed.state.value.elsewhere != null)
        typed.set(com.rudnam.samfran.core.model.PlaceFields(name = "すき家 静岡駅南店"))
        assertTrue(typed.state.value.duplicate != null)

        // Without location permission: from the bus stop.
        alarm.here = null
        val noLocation = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        noLocation.setName("すき")
        advanceTimeBy(300)
        assertEquals(bus.stops.first()?.last?.let { it.lat to it.lng }, places.searchedNear)
    }

    @Test
    fun `a picked place sets the category, unless one was picked by hand, and it's saved`() = runTest {
        val park = com.rudnam.samfran.core.testing.Samples.foundPlaces.first { it.category == PlaceCategory.Nature }
        val vm = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute(want = true)), places, bus, alarm, clock)
        assertEquals(PlaceCategory.Eat, vm.state.value.fields?.category)
        vm.pick(park, "Park")
        assertEquals(PlaceCategory.Nature, vm.state.value.fields?.category)
        vm.save()
        assertEquals(PlaceCategory.Nature, places.list.value!!.first { it.id == vm.state.value.savedId }.category)

        val byHand = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute(want = true)), places, bus, alarm, clock)
        byHand.setCategory(PlaceCategory.Fun)
        byHand.pick(park, "Park")
        assertEquals(PlaceCategory.Fun, byHand.state.value.fields?.category)

        // Editing keeps the category, and can change it.
        val edit = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute(id = 21)), places, bus, alarm, clock)
        edit.state.first { it.fields != null }
        assertEquals(PlaceCategory.Culture, edit.state.value.fields?.category)
        edit.setCategory(PlaceCategory.Nature)
        edit.save()
        assertEquals(PlaceCategory.Nature, places.list.value!!.first { it.id == 21L }.category)
    }

    @Test
    fun `picking a place Google suggested asks for its details, in the session the search was in`() = runTest {
        places.found = listOf(com.rudnam.samfran.core.model.FoundPlace("石松 JR浜松駅店", "", "静岡県浜松市中央区砂山町", "chinese_restaurant", 0.0, 0.0, placeId = "ChIJ1"))
        places.details = mapOf(
            "ChIJ1" to com.rudnam.samfran.core.model.FoundPlace(
                "石松 JR浜松駅店", "浜松市 中央区", "砂山町", "chinese_restaurant", 34.7036, 137.7352,
                placeId = "ChIJ1", food = "中華料理店", googleMapUrl = "https://maps.google.com/?cid=123",
            ),
        )
        val vm = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        vm.setName("石松")
        advanceTimeBy(300)
        vm.pick(vm.state.value.found!!.single(), "")
        assertEquals("浜松市 中央区", vm.state.value.fields?.area)
        assertEquals("中華料理店", vm.state.value.fields?.cuisine)
        assertFalse(vm.state.value.lookingUp)
        assertEquals(2, places.sessions.size)
        assertEquals(places.sessions[0], places.sessions[1])
        vm.save()
        val added = places.list.value!!.first { it.id == vm.state.value.savedId }
        assertEquals("https://maps.google.com/?cid=123", added.mapUrl)

        // Details that don't come: the name stays, and it says why.
        val failing = PlaceFormViewModel(SavedStateHandle(PlaceFormRoute()), places, bus, alarm, clock)
        failing.pick(com.rudnam.samfran.core.model.FoundPlace("どこか", "", "", "restaurant", 0.0, 0.0, placeId = "ChIJunknown"), "")
        assertEquals("どこか", failing.state.value.fields?.name)
        assertTrue(failing.state.value.problem is Outcome.Refused)
    }
}
