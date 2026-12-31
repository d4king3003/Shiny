package app.aether.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeadphoneMatchTest {
    private fun p(brand: String, name: String) = EqProfile("phones:$brand $name", name, EqKind.Headphones, emptyList(), group = brand)
    private val all = listOf(
        p("Apple", "AirPods Pro"), p("Apple", "AirPods Pro 2"), p("Sony", "WH-1000XM4"), p("Sony", "WH-1000XM5"),
        p("Marshall", "Major II"), p("Marshall", "Major III"), p("Nothing", "Ear"), p("Samsung", "Galaxy Buds2 Pro"),
    )

    @Test fun bluetoothNames() {
        assertEquals("WH-1000XM4", HeadphoneMatch.find("WH-1000XM4", all)?.name)
        assertEquals("Galaxy Buds2 Pro", HeadphoneMatch.find("Galaxy Buds2 Pro (4F2A)", all)?.name)
        assertEquals("Major III", HeadphoneMatch.find("MAJOR III BLUETOOTH", all)?.name)
    }

    @Test fun theLongestWins() {
        assertEquals("AirPods Pro 2", HeadphoneMatch.find("AirPods Pro 2 de Ana", all)?.name)
        assertEquals("AirPods Pro", HeadphoneMatch.find("AirPods Pro", all)?.name)
    }

    @Test fun aShortModelNeedsItsMaker() {
        assertNull(HeadphoneMatch.find("Car Ear Speaker", all))
        assertEquals("Ear", HeadphoneMatch.find("Nothing Ear (2)", all)?.name)
    }

    @Test fun unknownIsNone() {
        assertNull(HeadphoneMatch.find("JBL Tune 510BT", all))
        assertNull(HeadphoneMatch.find("", all))
    }
}
