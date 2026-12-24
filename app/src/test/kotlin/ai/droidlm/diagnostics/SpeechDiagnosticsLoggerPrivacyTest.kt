package ai.droidlm.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SpeechDiagnosticsLoggerPrivacyTest {
    @Test
    fun removesGenericContentFieldsRecursively() {
        val sanitized = sanitizeDiagnosticFieldsForLog(
            mapOf(
                "event" to "screen_observed",
                "errorCode" to "NETWORK_ERROR",
                "message" to "乘客：张先生，南阳到镇平",
                "nested" to mapOf(
                    "detail" to "订单金额 28 元",
                    "provider" to "offline"
                ),
                "items" to listOf(
                    mapOf("body" to "完整订单卡片文字", "count" to 3)
                )
            )
        )

        assertEquals("screen_observed", sanitized["event"])
        assertEquals("NETWORK_ERROR", sanitized["errorCode"])
        assertFalse(sanitized.containsKey("message"))
        val nested = sanitized["nested"] as Map<*, *>
        assertFalse(nested.containsKey("detail"))
        assertEquals("offline", nested["provider"])
        val item = (sanitized["items"] as List<*>).single() as Map<*, *>
        assertFalse(item.containsKey("body"))
        assertEquals(3, item["count"])
    }
}
