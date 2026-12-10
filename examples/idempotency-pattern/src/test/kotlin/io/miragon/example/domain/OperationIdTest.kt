package io.miragon.example.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import java.util.*

class OperationIdTest {

    private val membershipId = MembershipId(UUID.fromString("123e4567-e89b-12d3-a456-426614174000"))

    @Test
    fun `should combine membership, element and element instance`() {
        assertEquals(
            OperationId("123e4567-e89b-12d3-a456-426614174000-serviceTask_claimMembership-2251799813685374"),
            OperationId.of(membershipId, "serviceTask_claimMembership", 2251799813685374),
        )
    }

    @Test
    fun `should give each execution of the same task its own operation`() {
        val firstReminder = OperationId.of(membershipId, "serviceTask_resendConfirmationMail", 2251799813685400)
        val secondReminder = OperationId.of(membershipId, "serviceTask_resendConfirmationMail", 2251799813685455)

        assertNotEquals(firstReminder, secondReminder)
    }

    @Test
    fun `should keep the operation when the same job is delivered again`() {
        val delivery = OperationId.of(membershipId, "serviceTask_sendWelcomeMail", 2251799813685500)
        val redelivery = OperationId.of(membershipId, "serviceTask_sendWelcomeMail", 2251799813685500)

        assertEquals(delivery, redelivery)
    }
}
