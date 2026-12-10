package io.miragon.example.adapter.out.outbox

import io.miragon.bpmn.runtime.MessageName
import io.miragon.example.adapter.process.Messages.MIRAVELO_CONFIRMATION_REJECTED
import io.miragon.example.adapter.process.Messages.MIRAVELO_MEMBERSHIP_CONFIRMED
import io.miragon.example.adapter.process.Messages.MIRAVELO_REGISTRATION_SUBMITTED
import io.miragon.example.adapter.process.ProcessVariables
import io.miragon.example.application.port.out.MembershipProcess
import io.miragon.example.domain.MembershipId
import io.namastack.outbox.Outbox
import mu.KotlinLogging
import org.springframework.stereotype.Component

/**
 * Writes process messages to the outbox inside the caller's transaction.
 *
 * The membership id is the outbox key: messages of one membership are published in order, and a message
 * that cannot be published holds back the later ones of that membership instead of being skipped.
 */
@Component
class ProcessMessageOutboxAdapter(
    private val outbox: Outbox,
) : MembershipProcess {

    private val log = KotlinLogging.logger {}

    override fun submitRegistration(id: MembershipId) = schedule(MIRAVELO_REGISTRATION_SUBMITTED, id)

    override fun confirmMembership(id: MembershipId) = schedule(MIRAVELO_MEMBERSHIP_CONFIRMED, id)

    override fun rejectConfirmation(id: MembershipId) = schedule(MIRAVELO_CONFIRMATION_REJECTED, id)

    private fun schedule(messageName: MessageName, id: MembershipId) {
        val membershipId = id.value.toString()
        val message = ProcessMessage(
            messageName = messageName.value,
            correlationKey = membershipId,
            variables = mapOf(ProcessVariables.MEMBERSHIP_ID to membershipId),
        )
        outbox.schedule(message, membershipId)
        log.info { "Scheduled message ${messageName.value} for membership $membershipId" }
    }
}
