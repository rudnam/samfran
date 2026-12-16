package com.rudnam.samfran.feature.places

import com.rudnam.samfran.core.data.Outcome
import com.rudnam.samfran.core.testing.FakeWrappedRepository
import com.rudnam.samfran.core.testing.MainDispatcherRule
import com.rudnam.samfran.core.testing.SampleWrapped
import com.rudnam.samfran.feature.places.wrapped.Leaf
import com.rudnam.samfran.feature.places.wrapped.WrappedCardViewModel
import com.rudnam.samfran.feature.places.wrapped.leaves
import com.rudnam.samfran.feature.places.wrapped.routeTimes
import com.rudnam.samfran.feature.places.wrapped.located
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class WrappedTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun at(instant: String) = Clock.fixed(Instant.parse(instant), ZoneId.of("UTC"))

    @Test
    fun `nothing shows before New Year's Day in Japan`() = runTest {
        val repo = FakeWrappedRepository()
        // 23:30 on Dec 31 in Japan.
        val vm = WrappedCardViewModel(repo, at("2026-12-31T14:30:00Z"))
        assertNull(vm.state.value.year)
        assertTrue(repo.asked.isEmpty())
    }

    @Test
    fun `on New Year's Day the year opens by itself once, then waits on its card`() = runTest {
        val repo = FakeWrappedRepository()
        // 00:10 on Jan 1 in Japan, still Dec 31 in UTC.
        val vm = WrappedCardViewModel(repo, at("2026-12-31T15:10:00Z"))
        assertEquals(2026, vm.state.value.year)
        assertTrue(vm.state.value.opensItself)
        vm.opened()
        assertFalse(vm.state.value.opensItself)
        assertEquals(2026, repo.openedYear.value)

        val later = WrappedCardViewModel(repo, at("2027-01-20T03:00:00Z"))
        assertEquals(2026, later.state.value.year)
        assertFalse(later.state.value.opensItself)
    }

    @Test
    fun `the card goes in February, and with no places`() = runTest {
        assertNull(WrappedCardViewModel(FakeWrappedRepository(), at("2027-02-01T03:00:00Z")).state.value.year)
        val empty = FakeWrappedRepository(Outcome.Done(SampleWrapped.year.copy(places = 0)))
        assertNull(WrappedCardViewModel(empty, at("2027-01-02T03:00:00Z")).state.value.year)
    }

    @Test
    fun `before New Year's Day only the one who uploaded the song can look`() = runTest {
        val song = com.rudnam.samfran.core.model.WrappedMusic("https://example.com/song", 0, 1)
        val opened = mutableListOf<Int>()

        val hers = WrappedCardViewModel(FakeWrappedRepository(Outcome.Done(SampleWrapped.year.copy(music = song))), at("2026-12-13T03:00:00Z"))
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { hers.peek.collect { opened += it } }
        hers.peek(2026)
        assertEquals(emptyList<Int>(), opened)

        val his = WrappedCardViewModel(FakeWrappedRepository(Outcome.Done(SampleWrapped.year.copy(music = song.copy(mine = true)))), at("2026-12-13T03:00:00Z"))
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { his.peek.collect { opened += it } }
        his.peek(2026)
        assertEquals(listOf(2026), opened)
    }

    @Test
    fun `pages with nothing to show are left out`() {
        assertEquals(Leaf.entries.toList(), SampleWrapped.year.leaves())
        val bare = SampleWrapped.year.copy(stops = emptyList(), biggestDay = null, photos = 0, collage = emptyList(), loved = emptyList(), words = emptyList())
        assertEquals(listOf(Leaf.Cover, Leaf.Count, Leaf.Months, Leaf.Outro), bare.leaves())
    }

    @Test
    fun `the line reaches every place in order`() {
        val times = routeTimes(SampleWrapped.year.located, 900)
        assertEquals(900, times.arrivals.first())
        assertEquals(SampleWrapped.stops.size, times.arrivals.size)
        assertTrue(times.arrivals.zipWithNext().all { (a, b) -> b > a })
        assertTrue(times.drawn in 7_000..14_000)
    }
}
