package dev.boy.finboy.app

import dev.boy.finboy.app.FinboyDeepLinks.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FinboyDeepLinksTest {
    @Test fun acceptsFiveTabsAndConstrainedItemIds() {
        val tabs = mapOf("home" to AppRoute.HOME, "library" to AppRoute.LIBRARY,
            "requests" to AppRoute.REQUESTS, "downloads" to AppRoute.DOWNLOADS, "search" to AppRoute.SEARCH)
        tabs.forEach { (host, route) -> assertEquals(Destination.Tab(route), FinboyDeepLinks.parse("finboy://$host")) }
        listOf("a", "Episode-087", "F".repeat(64)).forEach { id ->
            assertEquals(Destination.Item(id), FinboyDeepLinks.parse("finboy://item/$id"))
        }
    }

    @Test fun rejectsMalformedUrisAndUnrecognizedDestinations() {
        val invalid = listOf(
            "", "finboy:home", "https://home", "finboy:///home", "finboy://settings", "finboy://download/abc",
            "finboy://downloads/", "finboy://home?", "finboy://home#", "finboy://home:80", "finboy://user@home",
            "finboy://item", "finboy://item/", "finboy://item/a/b", "finboy://item/abc/", "finboy://item/ab_cd",
            "finboy://item/../a", "finboy://item/a b", "finboy://item/%61", "finboy://item/a%2Fb",
            "finboy://item/a?owner=other", "finboy://item/a#part", "finboy://item/${"a".repeat(65)}",
        )
        invalid.forEach { assertNull(it, FinboyDeepLinks.parse(it)) }
    }
}
