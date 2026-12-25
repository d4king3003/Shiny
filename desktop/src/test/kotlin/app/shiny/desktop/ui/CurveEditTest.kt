package app.shiny.desktop.ui

import app.aether.mix.EqMove
import app.aether.mix.FilterMove
import app.aether.mix.Transition
import app.aether.mix.VolumeCurve
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the touches on the lanes do to a curve: a point made, moved, kept in order, and taken away. */
class CurveEditTest {
    private val t = Transition(100_000, 0, 10_000, VolumeCurve.Smooth, EqMove.BassSwapMiddle, FilterMove.None)

    @Test fun aTouchMakesAPointAndTheCurveBecomesOwn() {
        val (made, i) = addPoint(t, Curve.Volume, 1, 0.4f, 0.9f)
        assertEquals(VolumeCurve.Custom, made.volume)
        val pts = points(made, Curve.Volume, 1)
        assertEquals(6, pts.size) // the five it started from, and the new one
        assertEquals(0.4f, pts[i].p); assertEquals(0.9f, pts[i].v)
        assertEquals(0.9f, made.gains(0.4f).second, 1e-5f)
    }

    @Test fun aPointMovesWhereItsTakenButNotPastItsNeighbours() {
        val (made, i) = addPoint(t, Curve.Volume, 0, 0.4f, 0.5f)
        val moved = movePoint(made, Curve.Volume, 0, i, 0.95f, 0.2f)
        val pts = points(moved, Curve.Volume, 0)
        assertTrue(pts[i].p < pts[i + 1].p, "kept before its right neighbour")
        assertEquals(0.2f, pts[i].v)
    }

    @Test fun theEndsMoveOnlyUpAndDown() {
        val own = t.ownBass()
        val moved = movePoint(own, Curve.Bass, 0, 0, 0.3f, 0.6f)
        val first = points(moved, Curve.Bass, 0).first()
        assertEquals(0f, first.p); assertEquals(0.6f, first.v)
    }

    @Test fun aDoubleClickTakesAPointAwayButNeverAnEnd() {
        val (made, i) = addPoint(t, Curve.Filter, 1, 0.6f, 0.3f)
        val n = points(made, Curve.Filter, 1).size
        assertEquals(n - 1, points(removePoint(made, Curve.Filter, 1, i), Curve.Filter, 1).size)
        assertEquals(n, points(removePoint(made, Curve.Filter, 1, 0), Curve.Filter, 1).size)
    }

    @Test fun editingOneSongLeavesTheOtherAlone() {
        val (made, _) = addPoint(t, Curve.Volume, 1, 0.5f, 0.1f)
        // Within 2%: made own, a smooth curve is copied as five points with straight lines between (1% off at most, unheard).
        for (p in listOf(0f, 0.3f, 0.7f, 1f)) assertEquals(t.gains(p).first, made.gains(p).first, 0.02f)
    }
}
