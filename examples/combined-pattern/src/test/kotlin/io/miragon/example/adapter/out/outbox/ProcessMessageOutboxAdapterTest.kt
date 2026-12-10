package io.miragon.example.adapter.out.outbox

import io.miragon.example.adapter.process.Messages.MIRAVELO_CONFIRMATION_REJECTED
import io.miragon.example.adapter.process.Messages.MIRAVELO_MEMBERSHIP_CONFIRMED
import io.miragon.example.adapter.process.Messages.MIRAVELO_REGISTRATION_SUBMITTED
import io.miragon.example.domain.MembershipId
import io.mockk.mockk
import io.mockk.verify
import io.namastack.outbox.Outbox
import org.junit.jupiter.api.Test
import java.util.*

class ProcessMessageOutboxAdapterTest {

    private val outbox = mockk<Outbox>(relaxed = true)
    private val underTest = ProcessMessageOutboxAdapter(outbox)

    private val membershipId = MembershipId(UUID.randomUUID())
    private val key = membershipId.value.toString()

    @Test
    fun `should schedule registration-submitted keyed by membership`() {
        underTest.submitRegistration(membershipId)

        verify(exactly = 1) { outbox.schedule(expectedMessage(MIRAVELO_REGISTRATION_SUBMITTED.value), key) }
    }

    @Test
    fun `should schedule membership-confirmed keyed by membership`() {
        underTest.confirmMembership(membershipId)

        verify(exactly = 1) { outbox.schedule(expectedMessage(MIRAVELO_MEMBERSHIP_CONFIRMED.value), key) }
    }

    @Test
    fun `should schedule confirmation-rejected keyed by membership`() {
        underTest.rejectConfirmation(membershipId)

        verify(exactly = 1) { outbox.schedule(expectedMessage(MIRAVELO_CONFIRMATION_REJECTED.value), key) }
    }

    private fun expectedMessage(messageName: String) = ProcessMessage(
        messageName = messageName,
        correlationKey = key,
        variables = mapOf("membershipId" to key),
    )
}
