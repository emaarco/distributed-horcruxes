package io.miragon.example.adapter.`in`.zeebe

import io.camunda.client.api.response.ActivatedJob
import io.miragon.example.domain.OperationId
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class JobOperationIdTest {

    private val membershipId = "123e4567-e89b-12d3-a456-426614174000"

    @Test
    fun `should combine membership, element and element instance`() {
        val job = job(elementId = "serviceTask_claimMembership", elementInstanceKey = 2251799813685374)

        assertEquals(
            OperationId("$membershipId-serviceTask_claimMembership-2251799813685374"),
            job.operationId(membershipId),
        )
    }

    @Test
    fun `should give each execution of the same task its own operation`() {
        val firstReminder = job(elementId = "serviceTask_resendConfirmationMail", elementInstanceKey = 2251799813685400)
        val secondReminder = job(elementId = "serviceTask_resendConfirmationMail", elementInstanceKey = 2251799813685455)

        assertNotEquals(firstReminder.operationId(membershipId), secondReminder.operationId(membershipId))
    }

    @Test
    fun `should keep the operation when the same job is delivered again`() {
        val delivery = job(elementId = "serviceTask_sendWelcomeMail", elementInstanceKey = 2251799813685500)
        val redelivery = job(elementId = "serviceTask_sendWelcomeMail", elementInstanceKey = 2251799813685500)

        assertEquals(delivery.operationId(membershipId), redelivery.operationId(membershipId))
    }

    private fun job(elementId: String, elementInstanceKey: Long) = mockk<ActivatedJob> {
        every { this@mockk.elementId } returns elementId
        every { this@mockk.elementInstanceKey } returns elementInstanceKey
    }
}
