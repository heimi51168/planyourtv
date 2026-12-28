package app.orchard.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHONE-SEAM: pure tests for the 负一屏 <-> 时钟页 boundary swipe (option B, 2026-12-27).
 *
 * While the finger drags the destination page must stay hidden at every progress; the origin
 * follows with damping only. On release a committed swipe plays one coherent exit -> pop-in
 * animation (origin slides out and fades, destination slides in with a fast alpha ramp and a
 * scale pop that never overshoots); an uncommitted swipe returns the origin and never shows the
 * destination. Both directions are exact mirrors; non-boundary drags, app pages, programmatic
 * page changes and reduced motion stay the pager's identity layout.
 */
class PhoneBoundarySwipeTest {
    private val eps = 1e-4f
    private val neg = PhoneLayout.NegativePage
    private val home = PhoneLayout.HomePage
    private val app = PhoneLayout.FirstAppPage

    private fun dragPos(origin: Int, progress: Float): Float =
        if (origin == neg) progress else 1f - progress

    private fun style(
        page: Int,
        pos: Float,
        origin: Int,
        dragged: Boolean = false,
        settle: PhoneBoundarySettle? = null,
        t: Float = 0f,
        reduced: Boolean = false,
    ): PhonePageStyle = PhoneBoundarySwipe.pageStyle(
        page = page,
        pos = pos,
        origin = origin,
        dragged = dragged,
        settle = settle,
        settleProgress = t,
        reducedMotion = reduced,
    )

    private fun veil(
        pos: Float,
        origin: Int,
        dragged: Boolean = false,
        settle: PhoneBoundarySettle? = null,
        t: Float = 0f,
        reduced: Boolean = false,
    ): Float = PhoneBoundarySwipe.veilAlpha(pos, origin, dragged, settle, t, reduced)

    /** The extra graphicsLayer translation (page-width fractions) applied inside the pager. */
    private fun layerTranslation(page: Int, pos: Float, style: PhonePageStyle): Float =
        style.translation - (page - pos)

    private fun easeOutCubic(t: Float): Float {
        val u = 1f - t
        return 1f - u * u * u
    }

    private fun smoothstep(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun commitSettle(origin: Int, progress: Float): PhoneBoundarySettle {
        val fling = PhoneBoundarySwipe.flingDecision(
            origin = origin,
            pos = dragPos(origin, progress),
            velocityDpPerSec = 0f,
            reducedMotion = false,
        )
        assertNotNull(fling)
        assertTrue(fling!!.commit)
        return PhoneBoundarySwipe.settleFor(fling)
    }

    private fun cancelSettle(origin: Int, progress: Float): PhoneBoundarySettle {
        val fling = PhoneBoundarySwipe.flingDecision(
            origin = origin,
            pos = dragPos(origin, progress),
            velocityDpPerSec = 0f,
            reducedMotion = false,
        )
        assertNotNull(fling)
        assertFalse(fling!!.commit)
        return PhoneBoundarySwipe.settleFor(fling)
    }

    // ---------------------------------------------------------------------------------------
    // Drag curve and thresholds
    // ---------------------------------------------------------------------------------------

    @Test
    fun dragOffsetAndAlphaFollowFingerContinuouslyAndClamp() {
        assertEquals(0f, PhoneBoundarySwipe.dragOffset(0f), eps)
        assertEquals(0.1f, PhoneBoundarySwipe.dragOffset(0.1f), eps)
        assertEquals(0.3f, PhoneBoundarySwipe.dragOffset(0.3f), eps)
        assertEquals(1f, PhoneBoundarySwipe.dragOffset(1f), eps)
        assertEquals(1f, PhoneBoundarySwipe.dragOffset(4f), eps)
        assertEquals(0f, PhoneBoundarySwipe.dragOffset(-2f), eps)

        assertEquals(1f, PhoneBoundarySwipe.dragAlpha(0f), eps)
        assertEquals(0.7f, PhoneBoundarySwipe.dragAlpha(0.3f), eps)
        assertEquals(0f, PhoneBoundarySwipe.dragAlpha(1f), eps)
        assertEquals(0f, PhoneBoundarySwipe.dragAlpha(4f), eps)
        assertEquals(1f, PhoneBoundarySwipe.dragAlpha(-2f), eps)

        var prevOffset = -1f
        var prevAlpha = 2f
        for (i in 0..1000) {
            val p = i / 1000f
            val d = PhoneBoundarySwipe.dragOffset(p)
            val a = PhoneBoundarySwipe.dragAlpha(p)
            assertTrue("offset monotonic at $p ($prevOffset -> $d)", d >= prevOffset - eps)
            assertTrue("alpha monotonic at $p ($prevAlpha -> $a)", a <= prevAlpha + eps)
            assertEquals("offset follows finger at $p", p, d, eps)
            assertEquals("alpha complements progress at $p", 1f - p, a, eps)
            assertEquals("offset + alpha stays 1 at $p", 1f, d + a, eps)
            prevOffset = d
            prevAlpha = a
        }
    }

    @Test
    fun commitUsesDistanceOrFlickAndAStrongReverseFlickCancels() {
        assertFalse(PhoneBoundarySwipe.commit(0.29f, 0f))
        assertTrue(PhoneBoundarySwipe.commit(0.30f, 0f))
        assertTrue(PhoneBoundarySwipe.commit(0.0f, 600f))
        assertFalse(PhoneBoundarySwipe.commit(0.0f, 599.9f))
        assertFalse(PhoneBoundarySwipe.commit(0.9f, -600f))
        assertTrue(PhoneBoundarySwipe.commit(0.9f, -599.9f))
        assertFalse(PhoneBoundarySwipe.commit(1f, -2000f))
        assertTrue(PhoneBoundarySwipe.commit(0.30f, 600f))
    }

    @Test
    fun dragProgressOnlyCoversBoundaryDirections() {
        assertNull("settled negative page", PhoneBoundarySwipe.dragProgress(neg, 0f))
        val towardHome = PhoneBoundarySwipe.dragProgress(neg, 0.35f)!!
        assertEquals(neg, towardHome.origin)
        assertEquals(home, towardHome.target)
        assertEquals(1, towardHome.swipe)
        assertEquals(0.35f, towardHome.progress, eps)
        assertEquals(1f, PhoneBoundarySwipe.dragProgress(neg, 1f)!!.progress, eps)
        assertEquals(1f, PhoneBoundarySwipe.dragProgress(neg, 1.8f)!!.progress, eps)

        assertNull("settled home page", PhoneBoundarySwipe.dragProgress(home, 1f))
        val towardNegative = PhoneBoundarySwipe.dragProgress(home, 0.8f)!!
        assertEquals(home, towardNegative.origin)
        assertEquals(neg, towardNegative.target)
        assertEquals(-1, towardNegative.swipe)
        assertEquals(0.2f, towardNegative.progress, eps)
        assertEquals(1f, PhoneBoundarySwipe.dragProgress(home, 0f)!!.progress, eps)
        assertEquals(1f, PhoneBoundarySwipe.dragProgress(home, -0.5f)!!.progress, eps)

        // Home -> app page (left swipe) and app page -> home (right swipe) are normal pager drags.
        assertNull(PhoneBoundarySwipe.dragProgress(home, 1.2f))
        assertNull(PhoneBoundarySwipe.dragProgress(home, 2f))
        assertNull(PhoneBoundarySwipe.dragProgress(app, 1.5f))
        assertNull(PhoneBoundarySwipe.dragProgress(app, 2.5f))
        assertNull(PhoneBoundarySwipe.dragProgress(app, 0.5f))
        assertNull(PhoneBoundarySwipe.dragProgress(-1, 0.5f))
    }

    @Test
    fun flingDecisionResolvesBothDirectionsAndDelegatesEverythingElse() {
        val commitTowardHome = PhoneBoundarySwipe.flingDecision(neg, 0.4f, 0f, false)!!
        assertTrue(commitTowardHome.commit)
        assertEquals(neg, commitTowardHome.origin)
        assertEquals(home, commitTowardHome.target)
        assertEquals(1, commitTowardHome.swipe)
        assertEquals(PhoneBoundarySwipe.dragOffset(0.4f), commitTowardHome.startOffset, eps)
        assertEquals(PhoneBoundarySwipe.dragAlpha(0.4f), commitTowardHome.startAlpha, eps)

        val cancelTowardHome = PhoneBoundarySwipe.flingDecision(neg, 0.1f, 0f, false)!!
        assertFalse(cancelTowardHome.commit)
        assertEquals(neg, cancelTowardHome.target)

        // Positive pager velocity moves toward higher page indices (负一屏 -> 时钟页).
        val flickTowardHome = PhoneBoundarySwipe.flingDecision(neg, 0.05f, 800f, false)!!
        assertTrue(flickTowardHome.commit)
        assertEquals(home, flickTowardHome.target)

        // Clock page -> negative uses a negative pager velocity for a committing flick.
        val commitTowardNegative = PhoneBoundarySwipe.flingDecision(home, 0.9f, -800f, false)!!
        assertTrue(commitTowardNegative.commit)
        assertEquals(neg, commitTowardNegative.target)
        assertEquals(-1, commitTowardNegative.swipe)

        // A strong flick back toward the page just left cancels even after a large drag.
        val reverseCancel = PhoneBoundarySwipe.flingDecision(home, 0.2f, 800f, false)!!
        assertFalse(reverseCancel.commit)
        assertEquals(home, reverseCancel.target)

        // Non-boundary drags delegate to the stock pager behavior.
        assertNull(PhoneBoundarySwipe.flingDecision(home, 1.3f, -1000f, false))
        assertNull(PhoneBoundarySwipe.flingDecision(app, 1.4f, 1000f, false))
        assertNull(PhoneBoundarySwipe.flingDecision(neg, 0f, 1000f, false))
        assertNull(PhoneBoundarySwipe.flingDecision(home, 1f, -1000f, false))
        // Reduced motion delegates everything.
        assertNull(PhoneBoundarySwipe.flingDecision(neg, 0.4f, 0f, true))
        assertNull(PhoneBoundarySwipe.flingDecision(home, 0.4f, -1000f, true))
    }

    @Test
    fun settleForCarriesDecisionAndCancelFlag() {
        val committed = PhoneBoundarySwipe.settleFor(
            PhoneBoundarySwipe.flingDecision(neg, 0.4f, 0f, false)!!,
        )
        assertFalse(committed.cancelled)
        assertEquals(neg, committed.origin)
        assertEquals(home, committed.target)
        assertEquals(1, committed.swipe)
        assertEquals(PhoneBoundarySwipe.dragOffset(0.4f), committed.startOffset, eps)
        assertEquals(PhoneBoundarySwipe.dragAlpha(0.4f), committed.startAlpha, eps)

        val cancelled = PhoneBoundarySwipe.settleFor(
            PhoneBoundarySwipe.flingDecision(neg, 0.1f, 0f, false)!!,
        )
        assertTrue(cancelled.cancelled)
        assertEquals(neg, cancelled.origin)
        assertEquals(neg, cancelled.target)
        assertEquals(1, cancelled.swipe)
        assertEquals(PhoneBoundarySwipe.dragOffset(0.1f), cancelled.startOffset, eps)
        assertEquals(PhoneBoundarySwipe.dragAlpha(0.1f), cancelled.startAlpha, eps)
    }

    // ---------------------------------------------------------------------------------------
    // Finger drag: destination hidden, origin slides and fades continuously
    // ---------------------------------------------------------------------------------------

    @Test
    fun dragHidesDestinationAndSlidesAndFadesOriginOutInBothDirections() {
        for (origin in listOf(neg, home)) {
            val dest = if (origin == neg) home else neg
            val swipe = if (origin == neg) 1 else -1
            for (i in 0..100) {
                val p = i / 100f
                val pos = dragPos(origin, p)
                val originStyle = style(origin, pos, origin, dragged = true)
                val destStyle = style(dest, pos, origin, dragged = true)

                assertEquals(
                    "origin alpha fades with progress (origin=$origin p=$p)",
                    PhoneBoundarySwipe.dragAlpha(p),
                    originStyle.alpha,
                    eps,
                )
                assertEquals("origin scale", 1f, originStyle.scale, eps)
                assertEquals(
                    "origin follows finger without stalling (origin=$origin p=$p)",
                    -swipe * p,
                    originStyle.translation,
                    eps,
                )
                // Origin travels exactly with the pager (no counter-translation) and its alpha
                // carries the fade; at p=1 it is fully off-screen and transparent.
                assertEquals(
                    "origin layer adds nothing beyond the pager travel (origin=$origin p=$p)",
                    0f,
                    layerTranslation(origin, pos, originStyle),
                    eps,
                )
                // The destination is fully hidden even past half a page (no pop-in while held).
                // At progress 0 the pager is still at rest and the destination is already a full
                // page off-screen; from any drag progress on it is explicitly alpha 0.
                if (p > 0f) {
                    assertEquals("destination hidden at p=$p (origin=$origin)", 0f, destStyle.alpha, 0f)
                }
                assertEquals(1f, destStyle.scale, eps)
                assertEquals(
                    "destination parked off-screen while hidden",
                    swipe.toFloat(),
                    destStyle.translation,
                    eps,
                )
                assertEquals(
                    "layer counter-translation cancels the pager's travel",
                    swipe * p,
                    layerTranslation(dest, pos, destStyle),
                    eps,
                )
            }
            // Full drag: the origin has completely slid off its side and faded to nothing.
            val endPos = dragPos(origin, 1f)
            val endOrigin = style(origin, endPos, origin, dragged = true)
            assertEquals(0f, endOrigin.alpha, 0f)
            assertEquals(-swipe.toFloat(), endOrigin.translation, eps)
        }
    }

    @Test
    fun dragAppPageAndNonBoundaryDirectionsKeepIdentity() {
        // 时钟页 -> 应用页 left drag.
        for (pos in listOf(1.05f, 1.4f, 1.8f, 2f)) {
            for (page in listOf(neg, home, app, 3)) {
                val s = style(page, pos, origin = home, dragged = true)
                assertEquals(1f, s.alpha, eps)
                assertEquals(1f, s.scale, eps)
                assertEquals("page $page pos $pos", page - pos, s.translation, eps)
                assertEquals(0f, layerTranslation(page, pos, s), eps)
            }
        }
        // 应用页 -> 时钟页 right drag (origin is the app page).
        for (pos in listOf(1.2f, 1.5f, 1.9f)) {
            val homeStyle = style(home, pos, origin = app, dragged = true)
            assertEquals(1f, homeStyle.alpha, eps)
            assertEquals(1 - pos, homeStyle.translation, eps)
            assertEquals(0f, layerTranslation(home, pos, homeStyle), eps)
            val appStyle = style(app, pos, origin = app, dragged = true)
            assertEquals(1f, appStyle.alpha, eps)
            assertEquals(2 - pos, appStyle.translation, eps)
        }
        // Negative page edge pull.
        val edge = style(neg, 0f, origin = neg, dragged = true)
        assertEquals(1f, edge.alpha, eps)
        assertEquals(0f, edge.translation, eps)
        assertEquals(0f, layerTranslation(neg, 0f, edge), eps)
    }

    // ---------------------------------------------------------------------------------------
    // Release commit: exit -> pop-in, no overshoot
    // ---------------------------------------------------------------------------------------

    @Test
    fun committedSettleExitsOriginAndPopsDestinationWithoutOvershoot() {
        for (origin in listOf(neg, home)) {
            val dest = if (origin == neg) home else neg
            val swipe = if (origin == neg) 1 else -1
            val settle = commitSettle(origin, 0.35f)
            val targetPos = settle.target.toFloat()

            // t=0 continues the drag frame exactly (no pop at release).
            val dragAtReleaseOrigin = style(origin, dragPos(origin, 0.35f), origin, dragged = true)
            val origin0 = style(origin, targetPos, origin, settle = settle, t = 0f)
            assertEquals(dragAtReleaseOrigin.alpha, origin0.alpha, eps)
            assertEquals(dragAtReleaseOrigin.translation, origin0.translation, eps)
            assertEquals(dragAtReleaseOrigin.scale, origin0.scale, eps)
            val dest0 = style(dest, targetPos, origin, settle = settle, t = 0f)
            assertEquals("destination starts hidden", 0f, dest0.alpha, 0f)
            assertEquals("destination starts off-screen on its side", swipe.toFloat(), dest0.translation, eps)

            var prevOriginTranslation = origin0.translation
            var prevOriginAlpha = origin0.alpha
            var prevDestTranslation = dest0.translation
            var prevDestAlpha = dest0.alpha
            var prevDestScale = dest0.scale
            var midBothVisible = false
            for (i in 1..100) {
                val t = i / 100f
                val o = style(origin, targetPos, origin, settle = settle, t = t)
                val d = style(dest, targetPos, origin, settle = settle, t = t)

                assertEquals("origin scale stays 1", 1f, o.scale, eps)
                assertTrue("origin alpha in range", o.alpha in 0f..1f)
                assertTrue("origin alpha non-increasing (origin=$origin t=$t)", o.alpha <= prevOriginAlpha + eps)
                assertTrue(
                    "origin slides out monotonically (origin=$origin t=$t)",
                    kotlin.math.abs(o.translation) >= kotlin.math.abs(prevOriginTranslation) - eps,
                )
                assertTrue(
                    "origin moves outward only (origin=$origin t=$t)",
                    (o.translation - prevOriginTranslation) * -swipe >= -eps,
                )

                assertTrue("destination alpha in range", d.alpha in 0f..1f)
                assertTrue("destination alpha non-decreasing", d.alpha >= prevDestAlpha - eps)
                assertTrue("destination scale never overshoots 1", d.scale <= 1f + eps)
                assertTrue("destination scale non-decreasing", d.scale >= prevDestScale - eps)
                assertTrue("destination scale starts at 0.88", d.scale >= 0.88f - eps)
                assertTrue(
                    "destination slides in monotonically (origin=$origin t=$t)",
                    kotlin.math.abs(d.translation) <= kotlin.math.abs(prevDestTranslation) + eps,
                )
                assertTrue(
                    "destination moves inward only (origin=$origin t=$t)",
                    (d.translation - prevDestTranslation) * swipe <= eps,
                )
                if (o.alpha > 0.05f && d.alpha > 0.05f) midBothVisible = true

                prevOriginTranslation = o.translation
                prevOriginAlpha = o.alpha
                prevDestTranslation = d.translation
                prevDestAlpha = d.alpha
                prevDestScale = d.scale
            }
            assertTrue("exit and pop-in overlap in time (both visible)", midBothVisible)

            // Destination alpha finishes its ramp by the configured early share.
            assertEquals(1f, style(dest, targetPos, origin, settle = settle, t = 0.35f).alpha, eps)
            assertTrue(style(dest, targetPos, origin, settle = settle, t = 0.34f).alpha < 1f)

            assertEquals("origin fully off-screen", -swipe.toFloat(), prevOriginTranslation, eps)
            assertEquals("origin faded out", 0f, prevOriginAlpha, eps)
            assertEquals("destination at rest", 0f, prevDestTranslation, eps)
            assertEquals("destination visible", 1f, prevDestAlpha, eps)
            assertEquals("destination scale settled", 1f, prevDestScale, eps)

            // At t=1 the layer compensation is zero for both pages (identity/offscreen at target).
            val oEnd = style(origin, targetPos, origin, settle = settle, t = 1f)
            val dEnd = style(dest, targetPos, origin, settle = settle, t = 1f)
            assertEquals(0f, layerTranslation(origin, targetPos, oEnd), eps)
            assertEquals(0f, layerTranslation(dest, targetPos, dEnd), eps)
        }
    }

    @Test
    fun committedSettleDirectionsMirrorEachOther() {
        val settleTowardHome = commitSettle(neg, 0.35f)
        val settleTowardNegative = commitSettle(home, 0.35f)
        val posHome = settleTowardHome.target.toFloat()
        val posNeg = settleTowardNegative.target.toFloat()
        for (i in 0..100) {
            val t = i / 100f
            val negOrigin = style(neg, posHome, neg, settle = settleTowardHome, t = t)
            val homeOrigin = style(home, posNeg, home, settle = settleTowardNegative, t = t)
            assertEquals(negOrigin.alpha, homeOrigin.alpha, eps)
            assertEquals(negOrigin.scale, homeOrigin.scale, eps)
            assertEquals(0f, negOrigin.translation + homeOrigin.translation, eps)

            val homeDest = style(home, posHome, neg, settle = settleTowardHome, t = t)
            val negDest = style(neg, posNeg, home, settle = settleTowardNegative, t = t)
            assertEquals(homeDest.alpha, negDest.alpha, eps)
            assertEquals(homeDest.scale, negDest.scale, eps)
            assertEquals(0f, homeDest.translation + negDest.translation, eps)
        }
    }

    @Test
    fun settleIgnoresUnrelatedPagesAndKeepsTheirLayoutIdentity() {
        val settle = commitSettle(neg, 0.35f) // target = home (page 1)
        val targetPos = settle.target.toFloat()
        for (page in listOf(2, 3, 4)) {
            val s = style(page, targetPos, neg, settle = settle, t = 0.5f)
            assertEquals(1f, s.alpha, eps)
            assertEquals(1f, s.scale, eps)
            assertEquals(page - targetPos, s.translation, eps)
            assertEquals(0f, layerTranslation(page, targetPos, s), eps)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Release cancel: origin returns, destination never shows
    // ---------------------------------------------------------------------------------------

    @Test
    fun cancelledSettleReturnsOriginAndKeepsDestinationHiddenInBothDirections() {
        for (origin in listOf(neg, home)) {
            val dest = if (origin == neg) home else neg
            val swipe = if (origin == neg) 1 else -1
            val settle = cancelSettle(origin, 0.15f)
            val targetPos = settle.target.toFloat()
            assertEquals(origin, settle.target)
            val startOffset = PhoneBoundarySwipe.dragOffset(0.15f)
            val startAlpha = PhoneBoundarySwipe.dragAlpha(0.15f)
            assertEquals(startOffset, settle.startOffset, eps)
            assertEquals(startAlpha, settle.startAlpha, eps)

            val origin0 = style(origin, targetPos, origin, settle = settle, t = 0f)
            var prev = origin0.translation
            assertEquals(-swipe * startOffset, prev, eps)
            assertEquals(startAlpha, origin0.alpha, eps)
            var prevAlpha = origin0.alpha
            for (i in 1..100) {
                val t = i / 100f
                val o = style(origin, targetPos, origin, settle = settle, t = t)
                val d = style(dest, targetPos, origin, settle = settle, t = t)
                val eased = easeOutCubic(t)
                assertEquals(1f, o.scale, eps)
                val expectedAlpha = startAlpha + (1f - startAlpha) * eased
                assertEquals("cancel alpha returns (origin=$origin t=$t)", expectedAlpha, o.alpha, eps)
                assertTrue(
                    "origin alpha returns monotonically",
                    o.alpha >= prevAlpha - eps,
                )
                val expected = -swipe * startOffset * (1f - eased)
                assertEquals("cancel easing (origin=$origin t=$t)", expected, o.translation, eps)
                assertTrue(
                    "origin glides back monotonically",
                    kotlin.math.abs(o.translation) <= kotlin.math.abs(prev) + eps,
                )
                assertEquals("destination stays hidden", 0f, d.alpha, 0f)
                assertEquals("destination stays at its side", swipe.toFloat(), d.translation, eps)
                assertEquals(1f, d.scale, eps)
                prev = o.translation
                prevAlpha = o.alpha
            }
            val oEnd = style(origin, targetPos, origin, settle = settle, t = 1f)
            assertEquals(0f, oEnd.translation, eps)
            assertEquals(1f, oEnd.alpha, eps)
            assertEquals(0f, layerTranslation(origin, targetPos, oEnd), eps)
            val dEnd = style(dest, targetPos, origin, settle = settle, t = 1f)
            assertEquals(0f, dEnd.alpha, 0f)
            assertEquals(0f, layerTranslation(dest, targetPos, dEnd), eps)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Veil, stale settle, reduced motion
    // ---------------------------------------------------------------------------------------

    @Test
    fun veilMatchesPagerPositionAtRestAndOnAppPages() {
        assertEquals(1f, veil(0f, neg), eps)
        assertEquals(0.84375f, veil(0.25f, home), eps)
        assertEquals(0.5f, veil(0.5f, home), eps)
        assertEquals(0f, veil(1f, home), eps)
        assertEquals(0f, veil(1.5f, home), eps)
        assertEquals(0f, veil(2f, home), eps)
        assertEquals(0f, veil(3f, app), eps)
        assertEquals(1f, PhoneBoundarySwipe.veilAlphaForCoordinate(0f), eps)
        assertEquals(0f, PhoneBoundarySwipe.veilAlphaForCoordinate(1f), eps)
    }

    @Test
    fun veilFollowsDragProgressContinuouslyAndIsMirrored() {
        var prevTowardHome = 2f
        for (i in 0..100) {
            val p = i / 100f
            val towardHomePos = dragPos(neg, p)
            val towardNegPos = dragPos(home, p)
            val vHome = veil(towardHomePos, neg, dragged = true)
            val vNeg = veil(towardNegPos, home, dragged = true)
            val d = PhoneBoundarySwipe.dragOffset(p)
            assertEquals(smoothstep(1f - d), vHome, eps)
            assertEquals(smoothstep(d), vNeg, eps)
            assertEquals("mirrored veil", 1f, vHome + vNeg, eps)
            assertTrue("heading to home lightens", vHome <= prevTowardHome + eps)
            prevTowardHome = vHome
        }
        assertEquals(1f, veil(0f, neg, dragged = true), eps)
        assertEquals(0f, veil(1f, neg, dragged = true), eps)
        assertEquals(1f, veil(0f, home, dragged = true), eps)
        assertEquals(0f, veil(1f, home, dragged = true), eps)
    }

    @Test
    fun veilIsContinuousAtReleaseAndSettlesToTheTarget() {
        for (origin in listOf(neg, home)) {
            val settle = commitSettle(origin, 0.35f)
            val dragPos = dragPos(origin, 0.35f)
            val atRelease = veil(dragPos, origin, dragged = true)
            assertEquals("continuous at t=0 (origin=$origin)", atRelease, veil(settle.target.toFloat(), origin, settle = settle, t = 0f), eps)
            val targetVeil = if (settle.target == neg) 1f else 0f
            assertEquals(targetVeil, veil(settle.target.toFloat(), origin, settle = settle, t = 1f), eps)
            var prev = atRelease
            for (i in 1..100) {
                val v = veil(settle.target.toFloat(), origin, settle = settle, t = i / 100f)
                if (settle.target == home) {
                    assertTrue("commit to home monotonically lightens", v <= prev + eps)
                } else {
                    assertTrue("commit to negative monotonically darkens", v >= prev - eps)
                }
                prev = v
            }
        }
        // Cancel returns to the origin veil.
        for (origin in listOf(neg, home)) {
            val settle = cancelSettle(origin, 0.15f)
            val dragPos = dragPos(origin, 0.15f)
            val atRelease = veil(dragPos, origin, dragged = true)
            assertEquals(atRelease, veil(settle.target.toFloat(), origin, settle = settle, t = 0f), eps)
            val originVeil = if (origin == neg) 1f else 0f
            assertEquals(originVeil, veil(settle.target.toFloat(), origin, settle = settle, t = 1f), eps)
            var prev = atRelease
            for (i in 1..100) {
                val v = veil(settle.target.toFloat(), origin, settle = settle, t = i / 100f)
                if (origin == neg) {
                    assertTrue("cancel to negative darkens back", v >= prev - eps)
                } else {
                    assertTrue("cancel to home lightens back", v <= prev + eps)
                }
                prev = v
            }
        }
    }

    @Test
    fun staleSettleIsIgnoredOnceThePagerLeavesItsTarget() {
        val settle = commitSettle(neg, 0.35f) // target = home (1)
        // Pager moved away (a new drag took over): the old settle must not paint its styles.
        val pos = 0.7f
        val homeIdle = style(home, pos, origin = home, settle = settle, t = 0.5f)
        assertEquals(1f, homeIdle.alpha, eps)
        assertEquals(1f, homeIdle.scale, eps)
        assertEquals(1f - pos, homeIdle.translation, eps)
        val negIdle = style(neg, pos, origin = home, settle = settle, t = 0.5f)
        assertEquals(1f, negIdle.alpha, eps)
        assertEquals(0f - pos, negIdle.translation, eps)

        // With an active new drag the drag mapping wins instead: the origin (home) follows the
        // finger and fades while the destination (负一屏) stays hidden.
        val progress = 1f - pos
        val negDrag = style(neg, pos, origin = home, dragged = true, settle = settle, t = 0.5f)
        assertEquals(0f, negDrag.alpha, 0f)
        assertEquals(-1f, negDrag.translation, eps)
        val homeDrag = style(home, pos, origin = home, dragged = true, settle = settle, t = 0.5f)
        assertEquals(PhoneBoundarySwipe.dragAlpha(progress), homeDrag.alpha, eps)
        assertEquals(PhoneBoundarySwipe.dragOffset(progress), homeDrag.translation, eps)

        assertEquals(smoothstep(1f - pos), veil(pos, origin = home, settle = settle, t = 0.5f), eps)
    }

    @Test
    fun reducedMotionKeepsIdentityAndRawVeilThroughout() {
        val settle = commitSettle(neg, 0.35f)
        for (pos in listOf(0f, 0.3f, 0.5f, 1f, 1.5f, 2f)) {
            for (page in listOf(neg, home, app, 3)) {
                val s = style(
                    page = page,
                    pos = pos,
                    origin = neg,
                    dragged = true,
                    settle = settle,
                    t = 0.5f,
                    reduced = true,
                )
                assertEquals(1f, s.alpha, eps)
                assertEquals(1f, s.scale, eps)
                assertEquals(page - pos, s.translation, eps)
                assertEquals(0f, layerTranslation(page, pos, s), eps)
            }
            assertEquals(smoothstep(1f - pos.coerceIn(0f, 1f)), veil(pos, neg, dragged = true, settle = settle, t = 0.5f, reduced = true), eps)
        }
    }
}
