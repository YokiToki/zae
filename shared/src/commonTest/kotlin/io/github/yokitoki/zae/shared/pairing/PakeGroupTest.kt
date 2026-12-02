package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверка параметров группы, в которой работает PAKE.
 *
 * Точки `M` и `N` взяты из `draft-irtf-cfrg-spake2-03`, раздел «Table of
 * points». Их дискретные логарифмы никому не известны — это и требуется
 * для стойкости SPAKE2, поэтому обе точки должны лежать на кривой и в
 * подгруппе простого порядка.
 */
class PakeGroupTest {

    @Test
    fun `параметры группы корректны`() {
        val problems = spake2GroupSelfCheck()
        assertTrue(problems.isEmpty(), "Проблемы с параметрами группы: $problems")
    }

    @Test
    fun `метки ролей различны`() {
        assertTrue(PakeRole.Initiator.confirmationLabel != PakeRole.Responder.confirmationLabel)
        assertEquals("zae/spake2/v1/initiator", PakeRole.Initiator.confirmationLabel)
        assertEquals("zae/spake2/v1/responder", PakeRole.Responder.confirmationLabel)
    }
}
