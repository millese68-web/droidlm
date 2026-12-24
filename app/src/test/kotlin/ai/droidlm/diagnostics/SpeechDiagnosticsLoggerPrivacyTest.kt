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
                ),
                "actionLabel" to "南阳到镇平，乘客两位",
                "expectedResult" to "订单金额 28 元",
                "lastMessage" to "完整页面识别结果",
                "lastWriteFailure" to "private path / raw exception details",
                "failureReason" to "原始错误内容",
                "summary" to "乘客联系电话",
                "action" to "南阳到镇平，两位乘客",
                "originalAction" to "订单卡片：28元",
                "requestedAppName" to "滴滴订单页面",
                "appName" to "包含乘客姓名的应用标签"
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
        assertFalse(sanitized.containsKey("actionLabel"))
        assertFalse(sanitized.containsKey("expectedResult"))
        assertFalse(sanitized.containsKey("lastMessage"))
        assertFalse(sanitized.containsKey("lastWriteFailure"))
        assertFalse(sanitized.containsKey("failureReason"))
        assertFalse(sanitized.containsKey("summary"))
        assertFalse(sanitized.containsKey("action"))
        assertFalse(sanitized.containsKey("originalAction"))
        assertFalse(sanitized.containsKey("requestedAppName"))
        assertFalse(sanitized.containsKey("appName"))
    }
}
