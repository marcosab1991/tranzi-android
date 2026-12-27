package eu.ofab.tranzi

import eu.ofab.tranzi.data.RecentStopsStore
import eu.ofab.tranzi.data.Stop
import eu.ofab.tranzi.ui.SheetAnchor
import eu.ofab.tranzi.ui.settleAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Lógica pura do redesign v1.26: folha arrastável e recentes. */
class DesignMotionTest {

    private val anchors = mapOf(
        SheetAnchor.Peek to 400f,
        SheetAnchor.Half to 1200f,
        SheetAnchor.Expanded to 2000f
    )

    private fun stop(id: String, type: String = "bus") =
        Stop(id, type, "Parada $id", 39.4699, -0.3763, emptyList())

    @Test
    fun `sem flick assenta na altura estavel mais proxima`() {
        assertEquals(SheetAnchor.Peek, settleAnchor(500f, anchors, 0f))
        assertEquals(SheetAnchor.Half, settleAnchor(1100f, anchors, 0f))
        assertEquals(SheetAnchor.Expanded, settleAnchor(1900f, anchors, 0f))
    }

    @Test
    fun `flick para cima sobe uma altura`() {
        assertEquals(SheetAnchor.Half, settleAnchor(450f, anchors, 2000f))
        assertEquals(SheetAnchor.Expanded, settleAnchor(1250f, anchors, 2000f))
    }

    @Test
    fun `flick para baixo desce e fecha a partir de espreitar`() {
        assertEquals(SheetAnchor.Half, settleAnchor(1950f, anchors, -2000f))
        assertEquals(SheetAnchor.Peek, settleAnchor(1150f, anchors, -2000f))
        assertNull(settleAnchor(420f, anchors, -2000f))
    }

    @Test
    fun `arrastar bem abaixo de espreitar fecha, sem dismiss fica`() {
        assertNull(settleAnchor(150f, anchors, 0f))
        assertEquals(
            SheetAnchor.Peek,
            settleAnchor(150f, anchors, 0f, allowDismiss = false)
        )
        assertEquals(
            SheetAnchor.Peek,
            settleAnchor(420f, anchors, -2000f, allowDismiss = false)
        )
    }

    @Test
    fun `recentes primeiro sem duplicados e com teto`() {
        val existing = listOf(stop("1"), stop("2"), stop("3"))
        val merged = RecentStopsStore.mergeRecents(existing, stop("2"), max = 6)
        assertEquals(listOf("2", "1", "3"), merged.map { it.id })

        val capped = RecentStopsStore.mergeRecents(
            (1..6).map { stop(it.toString()) }, stop("7"), max = 6
        )
        assertEquals(listOf("7", "1", "2", "3", "4", "5"), capped.map { it.id })
    }

    @Test
    fun `recentes distinguem operador com o mesmo id`() {
        val existing = listOf(stop("1", "bus"), stop("1", "metro"))
        val merged = RecentStopsStore.mergeRecents(
            existing, stop("1", "metro"), max = 6
        )
        assertEquals(2, merged.size)
        assertEquals("metro", merged.first().type)
    }
}
