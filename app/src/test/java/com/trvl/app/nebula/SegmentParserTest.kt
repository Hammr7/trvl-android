package com.trvl.app.nebula

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SegmentParserTest {
    private fun parse(json: String) = SegmentParser.parse(json.toByteArray())

    @Test
    fun readsValuesOfEveryKind() {
        val s = parse("""{"t":1,"k":3,"x":{"skip":[1,2]},"r":[[7,"a",1.5,null,true,[{"n":1}],{"a":[2]}],[8,"b",2,null,false,[],{}]]}""")
        assertEquals(1, s.table)
        assertEquals(3L, s.k)
        assertArrayEquals(arrayOf<Any?>(7L, "a", 1.5, null, true, """[{"n":1}]""", """{"a":[2]}"""), s.rows[0])
        assertArrayEquals(arrayOf<Any?>(8L, "b", 2L, null, false, "[]", "{}"), s.rows[1])
    }

    @Test
    fun noRowsIsEmpty() {
        assertEquals(0, parse("""{"t":0,"k":0}""").rows.size)
    }

    @Test
    fun malformedSegmentsAreCorrupt() {
        for (bad in listOf("", "[]", """{"k":0,"r":[]}""", """{"t":0,"k":0,"r":[1]}""", """{"t":0,"k":0,"r":[[1""")) {
            try {
                parse(bad)
                fail("accepted $bad")
            } catch (e: NebulaException) {
                assertEquals(bad, NebulaError.CORRUPT, e.error)
            }
        }
    }
}
