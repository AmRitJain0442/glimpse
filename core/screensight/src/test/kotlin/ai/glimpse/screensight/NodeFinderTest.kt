package ai.glimpse.screensight

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("NodeFinder")
class NodeFinderTest {

    @Test
    fun `finds control by label and reports region, clock face, and swipe offset`() = runTest {
        val root = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(
                ScreenNode(bounds = ScreenRect(40, 100, 300, 180), text = "Back", isClickable = true),
                ScreenNode(bounds = ScreenRect(40, 300, 700, 380), text = "Amul Taaza 1L", isFocusable = true),
                ScreenNode(bounds = ScreenRect(40, 500, 700, 580), text = "Bread", isFocusable = true),
                ScreenNode(bounds = ScreenRect(760, 2000, 1040, 2200), text = "Checkout", isClickable = true),
            ),
        )

        val finder = NodeFinder()
        val result = finder.find(
            NodeFindInput(
                query = "checkout",
                packageName = "com.zeptoconsumerapp",
                appVersionCode = 1L,
                rootNode = root,
                screenWidth = 1080,
                screenHeight = 2400,
                focusedPathIndexes = listOf(1),
            ),
        )

        assertTrue(result.found)
        assertEquals("Checkout", result.matchedLabel)
        assertEquals("bottom right", result.regionDescription)
        assertEquals(2, result.swipeDelta)
        assertTrue(result.spokenReply.contains("bottom right"))
        assertTrue(result.spokenReply.contains("2 swipes ahead"))
    }

    @Test
    fun `a label starting with a separator is spoken cleanly`() = runTest {
        val root = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(ScreenNode(bounds = ScreenRect(200, 100, 880, 200), contentDescription = "​, Search \"stationery\"", isClickable = true)),
        )
        val result = NodeFinder().find(NodeFindInput("search", "com.grofers.customerapp", 1L, root, 1080, 2400, emptyList()))
        assertTrue(result.found)
        assertTrue(result.spokenReply.startsWith("Search"), result.spokenReply)
    }

    @Test
    fun `finds unlabelled control via cached label`() = runTest {
        val cache = InMemoryLabelCache()
        val addBtn = ScreenNode(
            bounds = ScreenRect(820, 420, 940, 520),
            className = "android.widget.ImageButton",
            isClickable = true,
            viewIdResourceName = "com.zepto:id/add_cart",
        )
        val root = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(
                ScreenNode(bounds = ScreenRect(40, 100, 300, 180), text = "Search", isClickable = true),
                addBtn,
            ),
        )
        val indexedAdd = ScreenNodeDetector.findUnlabelledControls(root).single()
        cache.put(
            LabelCacheKey.fromNode("com.zepto", 9L, indexedAdd),
            CachedLabel("Add to cart", "icon_button", 0.93),
        )

        val finder = NodeFinder(cache)
        val result = finder.find(
            NodeFindInput(
                query = "add to cart",
                packageName = "com.zepto",
                appVersionCode = 9L,
                rootNode = root,
                screenWidth = 1080,
                screenHeight = 2400,
                focusedPathIndexes = listOf(0),
            ),
        )

        assertTrue(result.found)
        assertEquals("Add to cart", result.matchedLabel)
        assertEquals(1, result.swipeDelta)
        assertTrue(result.spokenReply.contains("1 swipe ahead"))
    }

    @Test
    fun `reports swipes back when target is earlier in focus order and not found for missing element`() = runTest {
        val root = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            children = listOf(
                ScreenNode(bounds = ScreenRect(60, 80, 220, 160), text = "Close", isClickable = true),
                ScreenNode(bounds = ScreenRect(60, 300, 800, 400), text = "Item 1", isFocusable = true),
                ScreenNode(bounds = ScreenRect(60, 500, 800, 600), text = "Item 2", isFocusable = true),
            ),
        )

        val finder = NodeFinder()
        val backResult = finder.find(
            NodeFindInput(
                query = "close",
                packageName = "com.app",
                appVersionCode = 1L,
                rootNode = root,
                screenWidth = 1080,
                screenHeight = 2400,
                focusedPathIndexes = listOf(2),
            ),
        )
        assertTrue(backResult.found)
        assertEquals("top left", backResult.regionDescription)
        assertEquals(-2, backResult.swipeDelta)
        assertTrue(backResult.spokenReply.contains("2 swipes back"))

        val missing = finder.find(
            NodeFindInput(
                query = "apply coupon",
                packageName = "com.app",
                appVersionCode = 1L,
                rootNode = root,
                screenWidth = 1080,
                screenHeight = 2400,
            ),
        )
        assertFalse(missing.found)
        assertTrue(missing.spokenReply.contains("can't find apply coupon"))
    }
}
