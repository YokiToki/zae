package io.github.yokitoki.zae.shared.ipc

import io.github.yokitoki.zae.shared.engine.toTunnelState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки кодирования и разбора кадров протокола.
 */
class IpcFrameTest {

    @Test
    fun `кадр без полей кодируется и разбирается`() {
        val frame = IpcFrame(type = IpcFrameType.REQUEST, sequence = 7)

        val decoded = IpcFrame.decode(frame.encode())

        assertNotNull(decoded)
        assertEquals(IpcFrameType.REQUEST, decoded.type)
        assertEquals(7, decoded.sequence)
        assertTrue(decoded.fields.isEmpty())
    }

    @Test
    fun `строковое поле сохраняется без изменений`() {
        val frame = IpcFrame(
            type = IpcFrameType.REQUEST,
            sequence = 1,
            fields = listOf(IpcField(IpcFieldId.PROFILE_ID, "рабочий-сервер".encodeToByteArray())),
        )

        val decoded = IpcFrame.decode(frame.encode())

        assertEquals("рабочий-сервер", decoded?.string(IpcFieldId.PROFILE_ID))
    }

    @Test
    fun `числовые поля сохраняют значения`() {
        val frame = IpcFrame(
            type = IpcFrameType.RESPONSE,
            sequence = 2,
            fields = listOf(
                IpcField(IpcFieldId.SESSION_STATE, byteArrayOf(0, 0, 0, 2)),
                IpcField(IpcFieldId.BYTES_IN, byteArrayOf(0, 0, 0, 0, 0, 0, 0x10, 0x00)),
            ),
        )

        val decoded = IpcFrame.decode(frame.encode())

        assertEquals(2L, decoded?.uint32(IpcFieldId.SESSION_STATE))
        assertEquals(4096L, decoded?.uint64(IpcFieldId.BYTES_IN))
    }

    @Test
    fun `несколько сессий разбираются из одного кадра`() {
        val frame = IpcFrame(
            type = IpcFrameType.RESPONSE,
            sequence = 3,
            fields = listOf(
                IpcField(IpcFieldId.SESSION_ID, "s1".encodeToByteArray()),
                IpcField(IpcFieldId.SESSION_PROFILE_ID, "p1".encodeToByteArray()),
                IpcField(IpcFieldId.SESSION_STATE, byteArrayOf(0, 0, 0, 2)),
                IpcField(IpcFieldId.SESSION_ID, "s2".encodeToByteArray()),
                IpcField(IpcFieldId.SESSION_PROFILE_ID, "p2".encodeToByteArray()),
                IpcField(IpcFieldId.SESSION_STATE, byteArrayOf(0, 0, 0, 1)),
            ),
        )

        val decoded = IpcFrame.decode(frame.encode())

        assertNotNull(decoded)
        assertEquals(2, decoded.fields.size / 3)
        assertEquals("s1", decoded.fields.first { it.id == IpcFieldId.SESSION_ID }.value.decodeToString())
    }

    @Test
    fun `повреждённое магическое число отвергается`() {
        val bytes = IpcFrame(IpcFrameType.REQUEST, sequence = 1).encode()
        bytes[0] = 0x00

        assertNull(IpcFrame.decode(bytes))
    }

    @Test
    fun `обрезанный кадр отвергается`() {
        val bytes = IpcFrame(IpcFrameType.REQUEST, sequence = 1).encode()

        assertNull(IpcFrame.decode(bytes.copyOf(8)))
    }

    @Test
    fun `неподдерживаемая версия отвергается`() {
        val bytes = IpcFrame(IpcFrameType.REQUEST, sequence = 1).encode()
        // Версия в заголовке: байты 4..5.
        bytes[4] = 0x00
        bytes[5] = 0x09

        assertNull(IpcFrame.decode(bytes))
    }

    @Test
    fun `размер заголовка совпадает с нативной реализацией`() {
        assertEquals(16, IpcFrame.HEADER_SIZE)
        assertEquals(0x5A414546, IpcFrame.FRAME_MAGIC)
        assertEquals(1, IpcFrame.PROTOCOL_VERSION)
    }

    @Test
    fun `состояние протокола переводится в состояние приложения`() {
        assertEquals(
            io.github.yokitoki.zae.shared.domain.TunnelState.IDLE,
            0L.toInt().toTunnelState(),
        )
        assertEquals(
            io.github.yokitoki.zae.shared.domain.TunnelState.CONNECTING,
            1L.toInt().toTunnelState(),
        )
        assertEquals(
            io.github.yokitoki.zae.shared.domain.TunnelState.CONNECTED,
            2L.toInt().toTunnelState(),
        )
        assertEquals(
            io.github.yokitoki.zae.shared.domain.TunnelState.DISCONNECTING,
            3L.toInt().toTunnelState(),
        )
        assertEquals(
            io.github.yokitoki.zae.shared.domain.TunnelState.ERROR,
            4L.toInt().toTunnelState(),
        )
    }
}
