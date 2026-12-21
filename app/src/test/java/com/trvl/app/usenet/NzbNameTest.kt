package com.trvl.app.usenet

import org.junit.Assert.assertEquals
import org.junit.Test

class NzbNameTest {
    @Test fun aVideoIsFoundEvenWithoutItsExtension() {
        for ((name, kind) in listOf(
            "Film.2019.2160p.mkv" to NzbName.VIDEO, "2vc4t4us" to NzbName.UNNAMED, "a.b.2vc4t4us" to NzbName.UNNAMED,
            "Film.mkv.vol00+01.par2" to NzbName.OTHER, "Film.nfo" to NzbName.OTHER, "Film.part01.rar" to NzbName.OTHER,
            "Film.sample.mkv" to NzbName.OTHER, "" to NzbName.OTHER,
        )) assertEquals(name, kind, nzbName(name))
    }
}
