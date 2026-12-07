package com.github.avbox.osc.util

import org.junit.Assert.assertEquals
import org.junit.Test

class HttpUrlNormalizerTest {
    @Test
    fun unicodeHost_usesStandardPunycode() {
        assertEquals(
            "http://tvbox.xn--4kq62z5rby2qupq9ub.top",
            HttpUrlNormalizer.normalize("http://tvbox.王二小放牛娃.top"),
        )
    }

    @Test
    fun unicodeHost_preservesPortPathAndQuery() {
        assertEquals(
            "https://tvbox.xn--4kq62z5rby2qupq9ub.top:8080/config.json?a=1#home",
            HttpUrlNormalizer.normalize("https://tvbox.王二小放牛娃.top:8080/config.json?a=1#home"),
        )
    }

    @Test
    fun asciiAndNonHttpValues_areUnchanged() {
        assertEquals("http://example.com/a", HttpUrlNormalizer.normalize("http://example.com/a"))
        assertEquals("clan://localhost/a", HttpUrlNormalizer.normalize("clan://localhost/a"))
    }
}
