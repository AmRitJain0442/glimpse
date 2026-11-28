package ai.glimpse.assist.navigation

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WalkingNavigationTest {
    // Start, walk ~200 m north on Janpath, turn right, ~100 m east on Rajpath to the destination.
    private val start = 28.6200 to 77.2200
    private val corner = 28.6218 to 77.2200
    private val end = 28.6218 to 77.2210
    private val dest = Place("India Gate", "Rajpath, New Delhi", end.first, end.second)
    private val route = WalkingRoute(
        destination = dest,
        steps = listOf(
            RouteStep("depart", null, "Janpath", start.first, start.second, 200.0),
            RouteStep("turn", "right", "Rajpath", corner.first, corner.second, 98.0),
            RouteStep("arrive", null, "", end.first, end.second, 0.0),
        ),
        path = listOf(start, corner, end),
        distanceM = 298.0,
        durationS = 298.0,
    )

    private fun between(a: Pair<Double, Double>, b: Pair<Double, Double>, f: Double) =
        NavFix(a.first + (b.first - a.first) * f, a.second + (b.second - a.second) * f, 5.0, headingDeg = 0.0)

    @Test
    fun `start states distance, time, first direction and the safety line`() {
        val s = RouteGuide(route).start(NavFix(start.first, start.second, 5.0, headingDeg = 0.0))
        assertTrue(s.startsWith("Walking to India Gate: 300 metres, about 5 minutes. Head at 12 o'clock along Janpath for 200 metres."), s)
        assertTrue(s.contains("not a replacement for your cane"))
        assertTrue(s.contains("can't tell when it's safe to cross"))
    }

    @Test
    fun `turns are announced ahead, near and now, each once, then arrival`() {
        val g = RouteGuide(route)
        val said = mutableListOf<String>()
        for (f in listOf(0.2, 0.5, 0.62, 0.66, 0.88, 0.9, 0.96, 1.0)) said += g.update(between(start, corner, f)).say
        for (f in listOf(0.3, 0.6, 0.9)) {
            val u = g.update(between(corner, end, f).copy(headingDeg = 90.0))
            said += u.say
            if (u.arrived) break
        }
        assertEquals(1, said.count { it.startsWith("In ") && it.contains("metres, turn right onto Rajpath") && !it.startsWith("In 2") && !it.startsWith("In 1") }, said.toString())
        assertEquals(1, said.count { it.startsWith("In 2") || it.startsWith("In 1") }, said.toString())
        assertEquals(1, said.count { it == "Turn right onto Rajpath now." }, said.toString())
        assertTrue(said.last().startsWith("You've arrived at India Gate."), said.toString())
        assertTrue(g.finished)
    }

    @Test
    fun `going off the route twice asks for a new route`() {
        val g = RouteGuide(route)
        val off = NavFix(28.6205, 77.2210, 5.0) // ~100 m east of Janpath
        assertFalse(g.update(off).reroute)
        val u = g.update(off)
        assertTrue(u.reroute)
        assertEquals(listOf("You're off the route. Finding a new way."), u.say)
    }

    @Test
    fun `status gives the next turn, distance left and direction`() {
        val s = RouteGuide(route).status(between(start, corner, 0.5))
        assertTrue(s.startsWith("Next: in 100 metres, turn right onto Rajpath."), s)
        assertTrue(s.contains("to India Gate"), s)
    }

    @Test
    fun `no compass means compass directions, never a guessed clock face`() {
        assertEquals("to the east", NavPhrases.direction(90.0, null))
        assertEquals("at 3 o'clock", NavPhrases.direction(90.0, 0.0))
    }

    @Test
    fun `footpath jogs are folded into the walk`() {
        val steps = listOf(
            RouteStep("depart", null, "", 0.0, 0.0, 38.0),
            RouteStep("turn", "left", "", 0.0, 0.0, 12.0),
            RouteStep("turn", "right", "Janpath", 0.0, 0.0, 18.0),
            RouteStep("turn", "left", "", 0.0, 0.0, 10.0),
            RouteStep("turn", "right", "Janpath", 0.0, 0.0, 410.0),
            RouteStep("turn", "left", "Rajpath", 0.0, 0.0, 300.0),
            RouteStep("arrive", null, "", 0.0, 0.0, 0.0),
        )
        val s = OsmParsers.simplify(steps)
        assertEquals(listOf("depart", "turn", "turn", "arrive"), s.map { it.type })
        assertEquals(78.0, s[0].distanceM)
        assertEquals("Janpath", s[1].street)
    }

    @Test
    fun `parses Nominatim and OSRM, and the client sends only a generic user agent`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse.Builder().body("""[{"name":"India Gate","lat":"28.6129332","lon":"77.2294928","display_name":"India Gate, Shahjahan Road, Pandara Park, New Delhi"}]""").build())
            server.enqueue(
                MockResponse.Builder().body(
                    """{"code":"Ok","routes":[{"distance":250.0,"duration":200.0,"geometry":{"coordinates":[[77.2200,28.6200],[77.2200,28.6218],[77.2210,28.6218]]},
                   "legs":[{"steps":[{"distance":200.0,"name":"Janpath","maneuver":{"type":"depart","location":[77.2200,28.6200]}},
                                     {"distance":50.0,"name":"Rajpath","maneuver":{"type":"turn","modifier":"right","location":[77.2200,28.6218]}},
                                     {"distance":0.0,"name":"","maneuver":{"type":"arrive","location":[77.2210,28.6218]}}]}]}]}""",
                ).build(),
            )
            val c = OsmNavigationClient(searchBase = server.url("/nominatim").toString().trimEnd('/'), routeBase = server.url("/osrm").toString().trimEnd('/'))
            val here = NavFix(28.6200, 77.2200)
            val p = c.search("India Gate", here).single()
            assertEquals("India Gate", p.name)
            assertEquals("Shahjahan Road, Pandara Park", p.address)
            val r = c.walkingRoute(here, p)!!
            assertEquals(3, r.steps.size)
            assertEquals("right", r.steps[1].modifier)
            val search = server.takeRequest()
            assertEquals("Glimpse-Accessibility-Navigation/1.0", search.headers["User-Agent"])
            assertTrue(search.url.toString().contains("viewbox="))
            assertTrue(server.takeRequest().url.toString().contains("/route/v1/foot/77.22,28.62;77.2294928,28.6129332"))
        } finally {
            server.close()
        }
    }
}
