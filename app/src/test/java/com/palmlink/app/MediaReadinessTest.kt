package com.palmlink.app

import org.junit.Assert.*
import org.junit.Test

class MediaReadinessTest {
    @Test fun allThreeEventsMustOccurInAnyOrder() {
        val permutations=listOf(
            listOf(0,1,2),listOf(0,2,1),listOf(1,0,2),
            listOf(1,2,0),listOf(2,0,1),listOf(2,1,0)
        )
        for(order in permutations) {
            val state=MediaReadiness()
            order.forEachIndexed { index,event ->
                when(event) {
                    0 -> state.dtlsConnected()
                    1 -> state.pathVerified(true)
                    2 -> state.frame(720,1280)
                }
                assertEquals("Order $order: only the third event may complete",index==2,state.ready)
            }
        }
    }

    @Test fun invalidFrameAndUnauthenticatedPathCannotConnect() {
        val state=MediaReadiness()
        state.dtlsConnected()
        state.pathVerified(false)
        state.frame(720,1280)
        assertFalse(state.ready)
        assertEquals(MediaFailure.PATH,state.timeout())
        val fresh=MediaReadiness()
        fresh.dtlsConnected();fresh.pathVerified(true);fresh.frame(0,1280)
        assertFalse(fresh.ready)
        assertEquals(MediaFailure.NO_FRAME,fresh.timeout())
        fresh.frame(720,1280)
        assertTrue(fresh.ready)
    }

    @Test fun timeoutDistinguishesTransportPathAndFrame() {
        val state=MediaReadiness()
        assertEquals(MediaFailure.TRANSPORT,state.timeout())
        state.dtlsConnected()
        assertEquals(MediaFailure.PATH,state.timeout())
        state.pathVerified(true)
        assertEquals(MediaFailure.NO_FRAME,state.timeout())
        state.frame(1,1)
        assertNull(state.timeout())
    }
}
