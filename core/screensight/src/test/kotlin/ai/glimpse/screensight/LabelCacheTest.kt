package ai.glimpse.screensight

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

@DisplayName("LabelCache")
class LabelCacheTest {

    @Test
    fun `prefers viewIdResourceName when available and ignores bounds changes`() = runTest {
        val cache = InMemoryLabelCache()
        val node1 = IndexedScreenNode(
            node = ScreenNode(
                bounds = ScreenRect(100, 100, 180, 180),
                className = "android.widget.ImageButton",
                isClickable = true,
                viewIdResourceName = "com.zepto:id/add_btn",
            ),
            pathIndexes = listOf(0, 1),
            siblingLabels = emptyList(),
            effectiveLabel = null,
            isActionableControl = true,
            isUnlabelled = true,
        )
        val node2Moved = node1.copy(
            node = node1.node.copy(bounds = ScreenRect(100, 500, 180, 580)),
            pathIndexes = listOf(0, 3),
        )

        val key1 = LabelCacheKey.fromNode("com.zepto", 104L, node1)
        val key2 = LabelCacheKey.fromNode("com.zepto", 104L, node2Moved)

        assertEquals(key1, key2)
        cache.put(key1, CachedLabel(label = "Add to cart", role = "button", confidence = 0.94))
        assertEquals("Add to cart", cache.get(key2)?.label)
    }

    @Test
    fun `structural fingerprint survives minor bounds jitter within bucket`() {
        val base = IndexedScreenNode(
            node = ScreenNode(
                bounds = ScreenRect(100, 200, 172, 272), // cx=136, cy=236, w=72, h=72
                className = "android.widget.ImageButton",
                isClickable = true,
            ),
            pathIndexes = listOf(0, 2, 1),
            siblingLabels = listOf("Milk"),
            effectiveLabel = null,
            isActionableControl = true,
            isUnlabelled = true,
        )
        val jittered = base.copy(
            node = base.node.copy(
                bounds = ScreenRect(104, 205, 176, 277), // cx=140, cy=241, w=72, h=72 -> same 32px buckets
            ),
        )
        val differentRow = base.copy(
            pathIndexes = listOf(0, 3, 1),
            node = base.node.copy(bounds = ScreenRect(100, 520, 172, 592)),
        )

        val keyBase = LabelCacheKey.fromNode("com.zepto", 42L, base)
        val keyJittered = LabelCacheKey.fromNode("com.zepto", 42L, jittered)
        val keyOther = LabelCacheKey.fromNode("com.zepto", 42L, differentRow)

        assertEquals(keyBase, keyJittered)
        assertNotEquals(keyBase, keyOther)
    }

    @Test
    fun `invalidates entries when appVersionCode changes`() = runTest {
        val cache = InMemoryLabelCache()
        val node = IndexedScreenNode(
            node = ScreenNode(
                bounds = ScreenRect(100, 200, 180, 280),
                className = "android.widget.ImageButton",
                isClickable = true,
                viewIdResourceName = "com.app:id/btn_x",
            ),
            pathIndexes = listOf(0),
            siblingLabels = emptyList(),
            effectiveLabel = null,
            isActionableControl = true,
            isUnlabelled = true,
        )

        val v1Key = LabelCacheKey.fromNode("com.app", 10L, node)
        val v2Key = LabelCacheKey.fromNode("com.app", 11L, node)

        cache.put(v1Key, CachedLabel("Search", "button", 0.91))
        assertEquals("Search", cache.get(v1Key)?.label)
        assertNull(cache.get(v2Key))
    }

    @Test
    fun `FileLabelCache persists across instances and clears by package`(@TempDir tempDir: Path) = runTest {
        val cacheFile = File(tempDir.toFile(), "screen_sight_labels.json")
        val node = IndexedScreenNode(
            node = ScreenNode(
                bounds = ScreenRect(10, 10, 90, 90),
                className = "android.widget.ImageButton",
                isClickable = true,
                viewIdResourceName = "com.shop:id/cart",
            ),
            pathIndexes = listOf(1),
            siblingLabels = emptyList(),
            effectiveLabel = null,
            isActionableControl = true,
            isUnlabelled = true,
        )
        val keyShop = LabelCacheKey.fromNode("com.shop", 7L, node)
        val keyOther = LabelCacheKey.fromNode("com.other", 1L, node)

        val writer = FileLabelCache(cacheFile)
        writer.put(keyShop, CachedLabel("Open cart", "button", 0.95, cachedAtEpochMs = 1234L))
        writer.put(keyOther, CachedLabel("Menu", "button", 0.90, cachedAtEpochMs = 1235L))

        val reader = FileLabelCache(cacheFile)
        assertEquals("Open cart", reader.get(keyShop)?.label)
        assertEquals("Menu", reader.get(keyOther)?.label)

        reader.clearPackage("com.shop")
        val afterClear = FileLabelCache(cacheFile)
        assertNull(afterClear.get(keyShop))
        assertEquals("Menu", afterClear.get(keyOther)?.label)
    }
}
