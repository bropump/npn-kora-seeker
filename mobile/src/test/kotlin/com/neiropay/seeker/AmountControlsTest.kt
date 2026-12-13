package com.neiropay.seeker

import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger

class AmountControlsTest {
    @Test fun validatesTheExactAmountBeforeReview() {
        for (input in listOf("", " ", "0", "0.0000001", "1e9", "2..2", "-2", "1,000", "9223372036855")) {
            assertEquals(null, enteredUnits(input, 6))
        }
        assertEquals(1L, enteredUnits("0.000000001", 9))
        assertEquals(1234567L, enteredUnits(" 1.234567 ", 6))
        assertEquals(Long.MAX_VALUE, enteredUnits("9223372036854.775807", 6))
    }

    @Test fun fractionsNeverRoundUpOrOverflow() {
        for (raw in listOf(0L, 1L, 2L, 3L, 4L, 1234567L, Long.MAX_VALUE)) {
            for (i in 1..4) {
                val expected = BigInteger.valueOf(raw).multiply(BigInteger.valueOf(i.toLong())).shiftRight(2)
                assertEquals(expected.toLong(), quarterAmount(raw, i))
            }
        }
        assertEquals(0L, quarterAmount(-1, 4))
    }
}
