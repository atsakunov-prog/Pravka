package ru.zf.slushalka

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.zf.slushalka.data.ParentGate

/**
 * Родительский код сверяется так же, как PIN настроек в Genius (Python:
 * hashlib.pbkdf2_hmac("sha256", pin.encode(), salt, iter)). Код и соль здесь
 * выдуманные.
 */
class ParentGateTest {
    private val stored =
        "pbkdf2:1000:a1b2c3d4e5f60718:dcdaa94aae2c865080f24f0632e2ad00909acad9dc4b228b75d65ef38c3ebb3b"

    @Test fun rightPinPasses() = assertTrue(ParentGate.check(stored, "4821"))

    @Test fun wrongPinFails() {
        assertFalse(ParentGate.check(stored, "4822"))
        assertFalse(ParentGate.check(stored, ""))
        assertFalse(ParentGate.check(stored, "48210"))
    }

    @Test fun brokenStoredFails() {
        assertFalse(ParentGate.check("", "4821"))
        assertFalse(ParentGate.check("pbkdf2:x:a1:b2", "4821"))
        assertFalse(ParentGate.check("pbkdf2:1000:a1b:dc", "4821"))
        assertFalse(ParentGate.check("sha1:1000:a1b2:dcda", "4821"))
    }
}
