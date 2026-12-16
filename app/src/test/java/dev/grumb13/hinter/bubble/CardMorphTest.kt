package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardMorphTest {

    /** Where a point of the laid-out card ends up on screen under [t] (pivot top-left). */
    private fun map(card: Box, t: CardTransform, x: Float, y: Float): Pair<Float, Float> =
        (card.left + t.translationX + (x - card.left) * t.scaleX) to
            (card.top + t.translationY + (y - card.top) * t.scaleY)

    private fun assertCovers(card: Box, t: CardTransform, target: Box) {
        val (l, top) = map(card, t, card.left, card.top)
        val (r, b) = map(card, t, card.left + card.width, card.top + card.height)
        assertEquals("left", target.left, l, 0.01f)
        assertEquals("top", target.top, top, 0.01f)
        assertEquals("right", target.left + target.width, r, 0.01f)
        assertEquals("bottom", target.top + target.height, b, 0.01f)
    }

    @Test
    fun toBox_drawsTheCardExactlyOverTheTarget() {
        val card = Box(20f, 300f, 1000f, 1600f)
        val bubble = Box(1000f, 700f, 105f, 105f)
        assertCovers(card, CardMorph.toBox(card, bubble), bubble)
    }

    @Test
    fun ringInRowUsesTheConfiguredSizeAndRemainsCentered() {
        val item = Box(10f, 20f, 64f, 66f)
        for (size in listOf(40f, 46f, 52f)) {
            val ring = CardMorph.ringInRow(item, size)
            assertEquals(item.left + item.width / 2f, ring.left + ring.width / 2f, 0.01f)
            assertEquals(item.top, ring.top, 0.01f)
            assertEquals(size, ring.width, 0.01f)
            assertEquals(size, ring.height, 0.01f)
        }
    }

    @Test
    fun toBox_ofItself_isIdentity() {
        val card = Box(20f, 300f, 1000f, 1600f)
        assertEquals(CardTransform.IDENTITY, CardMorph.toBox(card, card))
    }

    @Test
    fun lerp_endsAndMiddle() {
        val a = CardTransform(0.1f, 0.2f, 500f, -40f)
        val b = CardTransform.IDENTITY
        assertEquals(a, CardMorph.lerp(a, b, 0f))
        assertEquals(b, CardMorph.lerp(a, b, 1f))
        val m = CardMorph.lerp(a, b, 0.5f)
        assertEquals(0.55f, m.scaleX, 1e-5f)
        assertEquals(0.6f, m.scaleY, 1e-5f)
        assertEquals(250f, m.translationX, 1e-3f)
        assertEquals(-20f, m.translationY, 1e-3f)
    }

    @Test
    fun lerp_overshootOfASpring_keepsTheAnchorCornerStill() {
        // A card opening out of a bubble at its top-right corner: when the
        // spring overshoots, the card grows past its size but its right edge
        // (where the bubble was) hardly moves.
        val card = Box(20f, 300f, 1000f, 1600f)
        val bubble = Box(915f, 300f, 105f, 105f)
        val from = CardMorph.toBox(card, bubble)
        val over = CardMorph.lerp(from, CardTransform.IDENTITY, 1.05f)
        assertTrue(over.scaleX > 1f)
        val (right, _) = map(card, over, card.left + card.width, card.top)
        assertEquals(card.left + card.width, right, 1f)
    }

    @Test
    fun contentFill_putsThePictureOnTheWholeScreen() {
        // Card 980x1900 with a 980x1742 picture on top and the bar below.
        val card = Box(50f, 260f, 980f, 1900f)
        val content = Box(0f, 0f, 980f, 1742f) // inside the card
        val screen = Box(0f, 0f, 1080f, 1920f)
        val full = CardMorph.contentFill(card, content, screen)
        val t = CardMorph.toBox(card, full)
        // The picture's corners land on the screen's corners.
        val (pl, pt) = map(card, t, card.left + content.left, card.top + content.top)
        val (pr, pb) = map(card, t, card.left + content.left + content.width, card.top + content.top + content.height)
        assertEquals(0f, pl, 0.01f)
        assertEquals(0f, pt, 0.01f)
        assertEquals(1080f, pr, 0.01f)
        assertEquals(1920f, pb, 0.01f)
        // The bar is pushed below the screen.
        val (_, barTop) = map(card, t, card.left, card.top + content.height)
        assertTrue(barTop >= 1920f - 0.01f)
    }

    @Test
    fun contentFill_withCentredNarrowPicture() {
        // A card kept at its minimum width: the picture sits centred inside it.
        val card = Box(400f, 260f, 600f, 900f)
        val content = Box(150f, 0f, 300f, 533f)
        val screen = Box(0f, 0f, 1080f, 1920f)
        val full = CardMorph.contentFill(card, content, screen)
        val t = CardMorph.toBox(card, full)
        val (pl, pt) = map(card, t, card.left + content.left, card.top)
        val (pr, _) = map(card, t, card.left + content.left + content.width, card.top)
        assertEquals(0f, pl, 0.01f)
        assertEquals(0f, pt, 0.01f)
        assertEquals(1080f, pr, 0.01f)
    }

    @Test
    fun nearCorner_keepsTheAlignedTopCorner() {
        val card = Box(20f, 300f, 1000f, 1600f)
        val right = CardMorph.nearCorner(card, 0.94f, right = true)
        assertEquals(card.left + card.width, right.left + right.width, 0.01f)
        assertEquals(card.top, right.top, 0.01f)
        assertEquals(940f, right.width, 0.01f)
        val left = CardMorph.nearCorner(card, 0.94f, right = false)
        assertEquals(card.left, left.left, 0.01f)
    }

    @Test
    fun centred_keepsTheCentre_andScalesAroundIt() {
        val card = Box(20f, 300f, 1000f, 1600f)
        val c = CardMorph.centred(card, 0.9f)
        assertEquals(900f, c.width, 0.01f)
        assertEquals(1440f, c.height, 0.01f)
        assertEquals(card.left + card.width / 2f, c.left + c.width / 2f, 0.01f)
        assertEquals(card.top + card.height / 2f, c.top + c.height / 2f, 0.01f)
        // Drawn through toBox: the card's centre does not move.
        val t = CardMorph.toBox(card, c)
        val (mx, my) = map(card, t, card.left + card.width / 2f, card.top + card.height / 2f)
        assertEquals(card.left + card.width / 2f, mx, 0.01f)
        assertEquals(card.top + card.height / 2f, my, 0.01f)
        assertEquals(card, CardMorph.centred(card, 1f))
    }

    @Test
    fun sameShape_onlyForThePhonesOwnShape() {
        assertTrue(CardMorph.sameShape(1080, 2404, 1080, 2404))
        assertTrue(CardMorph.sameShape(540, 1202, 1080, 2404))
        assertFalse(CardMorph.sameShape(2404, 1080, 1080, 2404)) // landscape app, portrait phone
        assertFalse(CardMorph.sameShape(1080, 1920, 1080, 2404))
        assertFalse(CardMorph.sameShape(0, 0, 1080, 2404))
    }

    @Test
    fun fades_areClampedAndReachTheirEnds() {
        assertEquals(0f, CardMorph.openAlpha(0f), 0f)
        assertEquals(1f, CardMorph.openAlpha(1f), 0f)
        assertEquals(1f, CardMorph.openAlpha(1.08f), 0f) // spring overshoot
        assertEquals(1f, CardMorph.closeAlpha(0f), 0f)
        assertEquals(1f, CardMorph.closeAlpha(0.5f), 0f) // still fully visible halfway
        assertEquals(0f, CardMorph.closeAlpha(1f), 0f)
    }

    @Test
    fun cornerRadius_showsTheVisualRadius_cappedAtHalfTheShorterSide() {
        // Unscaled: the radius is what it looks like.
        assertEquals(70f, CardMorph.cornerRadius(70f, 1f, 1f, 1000f, 1600f), 0.01f)
        // At half size it must be set twice as large to look the same.
        assertEquals(140f, CardMorph.cornerRadius(70f, 0.5f, 0.5f, 1000f, 1600f), 0.01f)
        // Never more than half the shorter side (a pill, not a broken shape).
        assertEquals(500f, CardMorph.cornerRadius(52f, 0.05f, 0.03f, 1000f, 1600f), 0.01f)
        assertEquals(0f, CardMorph.cornerRadius(0f, 1.1f, 1.1f, 1000f, 1600f), 0.01f)
    }

    @Test
    fun anchoredUnfurl_startsTuckedNearSidebarEdge() {
        val card = Box(20f, 200f, 900f, 1600f)
        val anchor = Box(940f, 500f, 48f, 48f)
        val right = CardMorph.anchoredUnfurl(card, anchor, right = true, edgeOffsetPx = 14f)
        assertTrue(right.width < card.width && right.height < card.height)
        assertEquals(card.left + card.width + 14f, right.left + right.width, 0.01f)

        val left = CardMorph.anchoredUnfurl(card, anchor, right = false, edgeOffsetPx = 14f)
        assertEquals(card.left - 14f, left.left, 0.01f)
    }

    @Test
    fun liquidOpen_startsAtBubbleAndSettlesOnCardWithStaggeredBridge() {
        val card = Box(20f, 100f, 800f, 1600f)
        val bubble = Box(860f, 700f, 84f, 84f)
        val f0 = CardMorph.liquidOpen(card, bubble, 0f, 56f)
        assertEquals(bubble.width, f0.box.width, 0.5f)
        assertEquals(bubble.height, f0.box.height, 0.5f)
        assertEquals(0f, f0.shellAlpha, 0.001f)
        assertEquals(0f, f0.contentAlpha, 0.001f)
        assertEquals(0f, f0.bridgeStrength, 0.001f)

        val fMid = CardMorph.liquidOpen(card, bubble, 0.25f, 56f)
        assertTrue("liquid bridge appears during mid-pull", fMid.bridgeStrength > 0.5f)
        assertTrue("width leads height on opening", (fMid.box.width / card.width) > (fMid.box.height / card.height))

        val f1 = CardMorph.liquidOpen(card, bubble, 1f, 56f)
        assertEquals(card.left, f1.box.left, 0.5f)
        assertEquals(card.top, f1.box.top, 0.5f)
        assertEquals(card.width, f1.box.width, 0.5f)
        assertEquals(card.height, f1.box.height, 0.5f)
        assertEquals(56f, f1.visualRadius, 0.5f)
        assertEquals(1f, f1.shellAlpha, 0.001f)
        assertEquals(1f, f1.contentAlpha, 0.001f)
        assertEquals(0f, f1.bridgeStrength, 0.001f)
    }

    @Test
    fun liquidClose_gathersIntoBubbleWithBridgeAndFadesAtEnd() {
        val card = Box(20f, 100f, 800f, 1600f)
        val bubble = Box(860f, 700f, 84f, 84f)
        val f0 = CardMorph.liquidClose(card, bubble, 0f, 56f)
        assertEquals(card.width, f0.box.width, 0.5f)
        assertEquals(1f, f0.shellAlpha, 0.001f)
        assertEquals(1f, f0.contentAlpha, 0.001f)

        val fMid = CardMorph.liquidClose(card, bubble, 0.5f, 56f)
        assertTrue("liquid bridge appears while pulling into bubble", fMid.bridgeStrength > 0.7f)
        assertTrue("shell stays visible while merging", fMid.shellAlpha > 0.9f)

        val f1 = CardMorph.liquidClose(card, bubble, 1f, 56f)
        assertEquals(bubble.width, f1.box.width, 0.5f)
        assertEquals(bubble.height, f1.box.height, 0.5f)
        assertEquals(0f, f1.shellAlpha, 0.001f)
        assertEquals(0f, f1.contentAlpha, 0.001f)
        assertEquals(0f, f1.bridgeStrength, 0.001f)
    }

    @Test
    fun irisMaxRadius_reachesFarthestCorner() {
        val r = CardMorph.irisMaxRadius(300f, 400f, 300f, 0f)
        assertEquals(500f, r, 0.01f)
        assertEquals(0f, CardMorph.irisMaxRadius(0f, 400f, 0f, 0f), 0.01f)
    }
}
