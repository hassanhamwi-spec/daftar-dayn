package org.daftardayn.app.core

import org.junit.Assert.assertTrue
import org.junit.Test

/** يشغّل كل فحوص النواة أثناء البناء على GitHub: أي فشل يوقف بناء الـAPK. */
class CoreSuiteTest {
    @Test
    fun allCoreChecksPass() {
        val failures = CoreSuite.runAll()
        println("PASSED: ${CoreSuite.passed}  FAILED: ${failures.size}")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
