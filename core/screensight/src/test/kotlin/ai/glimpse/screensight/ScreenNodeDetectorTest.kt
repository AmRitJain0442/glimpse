package ai.glimpse.screensight

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ScreenNodeDetector")
class ScreenNodeDetectorTest {

    private val rect = ScreenRect(10, 10, 110, 110)

    @Test
    fun `detects icon-only clickable button as unlabelled`() {
        val root = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2400),
            className = "android.widget.FrameLayout",
            isFocusable = true,
            children = listOf(
                ScreenNode(
                    bounds = rect,
                    className = "android.widget.ImageButton",
                    isClickable = true,
                    isFocusable = true,
                    viewIdResourceName = "com.app:id/cart_icon",
                ),
            ),
        )

        val unlabelled = ScreenNodeDetector.findUnlabelledControls(root)
        assertEquals(1, unlabelled.size)
        assertEquals("com.app:id/cart_icon", unlabelled.first().node.viewIdResourceName)
    }

    @Test
    fun `detects image button with blank or whitespace contentDescription as unlabelled`() {
        val blankDesc = ScreenNode(
            bounds = rect,
            className = "android.widget.ImageButton",
            contentDescription = "   ",
            isClickable = true,
        )
        val emptyDesc = ScreenNode(
            bounds = rect,
            className = "android.widget.ImageView",
            contentDescription = "",
            isFocusable = true,
        )

        assertTrue(ScreenNodeDetector.isUnlabelledControl(blankDesc))
        assertTrue(ScreenNodeDetector.isUnlabelledControl(emptyDesc))
    }

    @Test
    fun `labelled parent with non-actionable unlabelled icon child has zero unlabelled controls`() {
        val root = ScreenNode(
            bounds = ScreenRect(0, 0, 400, 120),
            className = "android.widget.LinearLayout",
            contentDescription = "Open menu",
            isClickable = true,
            isFocusable = true,
            children = listOf(
                ScreenNode(
                    bounds = ScreenRect(16, 16, 64, 64),
                    className = "android.widget.ImageView",
                    isClickable = false,
                    isFocusable = false,
                ),
            ),
        )

        assertEquals(emptyList<IndexedScreenNode>(), ScreenNodeDetector.findUnlabelledControls(root))
    }

    @Test
    fun `labelled parent containing independently clickable unlabelled child flags the child`() {
        val root = ScreenNode(
            bounds = ScreenRect(0, 0, 1000, 300),
            className = "android.widget.LinearLayout",
            contentDescription = "Amul Taaza 1L",
            isClickable = true,
            isFocusable = true,
            children = listOf(
                ScreenNode(
                    bounds = ScreenRect(880, 40, 960, 120),
                    className = "android.widget.ImageButton",
                    isClickable = true,
                    isFocusable = true,
                    viewIdResourceName = "com.zepto:id/wishlist_btn",
                ),
            ),
        )

        val unlabelled = ScreenNodeDetector.findUnlabelledControls(root)
        assertEquals(1, unlabelled.size)
        assertEquals("com.zepto:id/wishlist_btn", unlabelled.first().node.viewIdResourceName)
    }

    @Test
    fun `Compose-style merged semantics merges child text into clickable parent`() {
        val composeButton = ScreenNode(
            bounds = ScreenRect(40, 200, 1040, 320),
            className = "android.view.View",
            isClickable = true,
            isFocusable = true,
            children = listOf(
                ScreenNode(
                    bounds = ScreenRect(48, 216, 112, 280),
                    className = "android.widget.ImageView",
                    isClickable = false,
                ),
                ScreenNode(
                    bounds = ScreenRect(128, 216, 400, 280),
                    className = "android.widget.TextView",
                    text = "Add to cart",
                    isClickable = false,
                ),
            ),
        )

        assertFalse(ScreenNodeDetector.isUnlabelledControl(composeButton))
        assertEquals("Add to cart", ScreenNodeDetector.effectiveLabel(composeButton))
        assertEquals(emptyList<IndexedScreenNode>(), ScreenNodeDetector.findUnlabelledControls(composeButton))
    }

    @Test
    fun `hint and labeledBy count as valid labels and invisible nodes are ignored`() {
        val editWithHint = ScreenNode(
            bounds = rect,
            className = "android.widget.EditText",
            hint = "Search groceries",
            isEditable = true,
            isFocusable = true,
        )
        val switchWithLabeledBy = ScreenNode(
            bounds = rect,
            className = "android.widget.Switch",
            labeledByText = "Push to talk",
            isClickable = true,
        )
        val hiddenButton = ScreenNode(
            bounds = rect,
            className = "android.widget.ImageButton",
            isClickable = true,
            isVisibleToUser = false,
        )

        assertFalse(ScreenNodeDetector.isUnlabelledControl(editWithHint))
        assertFalse(ScreenNodeDetector.isUnlabelledControl(switchWithLabeledBy))
        assertFalse(ScreenNodeDetector.isUnlabelledControl(hiddenButton))
    }

    @Test
    fun `non-clickable RecyclerView container is not flagged as an unlabelled control`() {
        val recycler = ScreenNode(
            bounds = ScreenRect(0, 0, 1080, 2000),
            className = "androidx.recyclerview.widget.RecyclerView",
            isFocusable = true,
            isClickable = false,
            children = listOf(
                ScreenNode(
                    bounds = ScreenRect(0, 0, 1080, 200),
                    className = "android.widget.TextView",
                    text = "Milk ₹54",
                    isClickable = true,
                ),
            ),
        )

        assertEquals(emptyList<IndexedScreenNode>(), ScreenNodeDetector.findUnlabelledControls(recycler))
    }
}
