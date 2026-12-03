package win.haya.doko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapProjectionTest {

    @Test
    fun offsetMeters_northIsPositiveAndEastIsZero() {
        val center = Coordinates(35.0, 139.0)
        val target = Coordinates(35.001, 139.0)

        val (east, north) = MapProjection.offsetMeters(center, target)

        assertEquals(0.0, east, 0.001)
        assertEquals(111.32, north, 0.5)
    }

    @Test
    fun offsetMeters_longitudeShrinksWithLatitude() {
        val (eastAtEquator, _) = MapProjection.offsetMeters(
            Coordinates(0.0, 139.0),
            Coordinates(0.0, 139.001)
        )
        val (eastInTokyo, _) = MapProjection.offsetMeters(
            Coordinates(35.0, 139.0),
            Coordinates(35.0, 139.001)
        )

        assertEquals(111.32, eastAtEquator, 0.5)
        assertEquals(111.32 * Math.cos(Math.toRadians(35.0)), eastInTokyo, 0.5)
        assertTrue(eastInTokyo < eastAtEquator)
    }

    @Test
    fun fromOffset_isInverseOfOffsetMeters() {
        val center = Coordinates(43.068664, 141.350755)
        val target = Coordinates(43.0751, 141.3622)

        val (east, north) = MapProjection.offsetMeters(center, target)
        val restored = MapProjection.fromOffset(center, east, north)

        assertEquals(target.lat, restored.lat, 1e-9)
        assertEquals(target.lon, restored.lon, 1e-9)
    }

    @Test
    fun fromOffset_largeOffsetMatchesKnownDistance() {
        val center = Coordinates(35.681236, 139.767125)
        val moved = MapProjection.fromOffset(center, 0.0, 1_000.0)

        val (_, north) = MapProjection.offsetMeters(center, moved)
        assertEquals(1_000.0, north, 1.0)
    }
}
