package io.github.soichi11208.zinna.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyboardAlignmentTest {

    @Test
    fun bodyShrinksUnderTotalHeightCap() {
        // Cap 475 = strip 79 + keys 396. Default strip: keys keep natural.
        assertEquals(396, cappedBodyHeight(396, 79, 0, 475))
        // Taller strip: keys give up the difference, total stays at cap.
        assertEquals(317, cappedBodyHeight(396, 158, 0, 475))
        // Preview field also comes out of the key area.
        assertEquals(342, cappedBodyHeight(396, 79, 54, 475))
        // Thinner strip does not stretch the keys past natural.
        assertEquals(396, cappedBodyHeight(396, 40, 0, 475))
        // No cap, and an impossible cap floors at zero rather than negative.
        assertEquals(396, cappedBodyHeight(396, 158, 54, 0))
        assertEquals(0, cappedBodyHeight(396, 500, 54, 475))
    }

    @Test
    fun totalHeightCapIsFourRowsRegardlessOfPlane() {
        // Key height 99, strip 0.75 keys: cap is strip + 4 rows.
        // A five-row plane shares this budget instead of raising it
        // by a key height — the raised cap was the sinking keyboard
        // after a rebuild on the qwerty + number-row plane.
        assertEquals(470, totalHeightCapPx(99f, 0.75f))
        assertEquals(4, BASE_KEY_ROWS)
    }

    @Test
    fun windowOfferedHeightBindsBody() {
        // Cap 470, but the window only offered 400: preview 54 +
        // strip 74 leave 272 for the body, not the cap's 342.
        assertEquals(272, windowBodyHeight(396, 74, 54, 470, 400))
        // Offered more than the cap: the cap binds as before.
        assertEquals(342, windowBodyHeight(396, 74, 54, 470, 900))
        // Unspecified offer: cap alone.
        assertEquals(
            342, windowBodyHeight(396, 74, 54, 470, Int.MAX_VALUE),
        )
        // No cap, small offer: the offer binds.
        assertEquals(272, windowBodyHeight(396, 74, 54, 0, 400))
        // Offer smaller than preview + strip: body floors at zero.
        assertEquals(0, windowBodyHeight(396, 74, 54, 470, 100))
    }

    @Test
    fun windowOfferedHeightAboveCapIsFilledNotLeftAsGap() {
        // Cap 470, preview 54 + strip 74 + natural body 396 = 524
        // natural total, fill limit cap + preview = 524. An offer
        // of 500 — a panel a little taller than the cap — is filled
        // exactly (body 372, total 500) instead of leaving the
        // 30px difference as a transparent gap above the panel.
        // The body is still squeezed below natural, as with the cap.
        assertEquals(
            372,
            windowBodyHeight(396, 74, 54, 470, 500, fillLimitHeight = 524),
        )
        // Offer at the natural total: keys reach natural height.
        assertEquals(
            396,
            windowBodyHeight(396, 74, 54, 470, 524, fillLimitHeight = 524),
        )
        // A far larger offer is a display-height limit, not a panel
        // to fill: the cap binds and the total stays 470.
        assertEquals(
            342,
            windowBodyHeight(396, 74, 54, 470, 900, fillLimitHeight = 524),
        )
        // Preview hidden: natural total is the cap itself (470), so
        // filling a 500 offer stretches the body past natural
        // (426) up to the fill limit, and no further.
        assertEquals(
            426,
            windowBodyHeight(396, 74, 0, 470, 500, fillLimitHeight = 524),
        )
        assertEquals(
            396,
            windowBodyHeight(396, 74, 0, 470, 600, fillLimitHeight = 524),
        )
        // Five-row plane (natural 495) under a 500 offer: filled to
        // the offer, rows still squeezed well below natural.
        assertEquals(
            372,
            windowBodyHeight(495, 74, 54, 470, 500, fillLimitHeight = 524),
        )
        // No body (minimised bar) never grows to fill an offer.
        assertEquals(
            0,
            windowBodyHeight(0, 74, 0, 470, 500, fillLimitHeight = 524),
        )
    }

    @Test
    fun exactWindowHeightIsFilledExactly() {
        // EXACTLY is the view's actual height: the body fills it
        // whether it is above the cap and natural height alike...
        assertEquals(
            472,
            windowBodyHeight(
                396, 74, 54, 470, 600,
                exactHeight = true, fillLimitHeight = 524,
            ),
        )
        // ...or below the cap, where it shrinks as before.
        assertEquals(
            272,
            windowBodyHeight(
                396, 74, 54, 470, 400,
                exactHeight = true, fillLimitHeight = 524,
            ),
        )
        // The minimised bar stays strip-only even under EXACTLY.
        assertEquals(
            0,
            windowBodyHeight(
                0, 74, 0, 470, 600,
                exactHeight = true, fillLimitHeight = 524,
            ),
        )
    }

    @Test
    fun leftCentreRight() {
        assertEquals(0, alignedChildLeft(1000, 750, KeyboardAlignment.LEFT))
        assertEquals(125, alignedChildLeft(1000, 750, KeyboardAlignment.CENTER))
        assertEquals(250, alignedChildLeft(1000, 750, KeyboardAlignment.RIGHT))
    }

    @Test
    fun fullWidthIsTheSameEverywhere() {
        for (alignment in KeyboardAlignment.entries) {
            assertEquals(0, alignedChildLeft(1000, 1000, alignment))
        }
    }

    @Test
    fun storedValueFallsBackToCentre() {
        assertEquals(KeyboardAlignment.LEFT, KeyboardAlignment.of("LEFT"))
        assertEquals(KeyboardAlignment.RIGHT, KeyboardAlignment.of("RIGHT"))
        assertEquals(KeyboardAlignment.CENTER, KeyboardAlignment.of(null))
        assertEquals(KeyboardAlignment.CENTER, KeyboardAlignment.of("NONSENSE"))
    }

    @Test
    fun placementCycleIsLeftRightFull() {
        assertEquals(KeyboardPlacement.RIGHT, KeyboardPlacement.LEFT.next())
        assertEquals(KeyboardPlacement.FULL, KeyboardPlacement.RIGHT.next())
        assertEquals(KeyboardPlacement.LEFT, KeyboardPlacement.FULL.next())
    }

    @Test
    fun placementMigrationFromAlignmentAndWidthScale() {
        assertEquals(
            KeyboardPlacement.LEFT,
            KeyboardPlacement.migrate(KeyboardAlignment.LEFT, 0.6f),
        )
        assertEquals(
            KeyboardPlacement.RIGHT,
            KeyboardPlacement.migrate(KeyboardAlignment.RIGHT, 1f),
        )
        assertEquals(
            KeyboardPlacement.FULL,
            KeyboardPlacement.migrate(KeyboardAlignment.CENTER, 1f),
        )
        assertEquals(
            KeyboardPlacement.LEFT,
            KeyboardPlacement.migrate(KeyboardAlignment.CENTER, 0.75f),
        )
        assertNull(KeyboardPlacement.of("CENTER"))
    }
}
