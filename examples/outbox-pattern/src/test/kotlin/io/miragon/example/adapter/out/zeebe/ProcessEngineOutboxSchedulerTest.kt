package io.miragon.example.adapter.out.zeebe

import io.miragon.example.adapter.out.db.message.MessageStatus
import io.miragon.example.adapter.out.db.message.ProcessMessageEntity
import io.miragon.example.adapter.out.db.message.ProcessMessageJpaRepository
import io.camunda.client.CamundaClient
import io.mockk.*
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus

class ProcessEngineOutboxSchedulerTest {

    private val camundaClient = mockk<CamundaClient>(relaxed = true)
    private val repository = mockk<ProcessMessageJpaRepository>()
    private val underTest = ProcessEngineOutboxScheduler(camundaClient, txManager, repository)

    @Test
    fun `should do nothing when no pending messages exist`() {
        // Given
        givenNextPending(excluding = emptySet(), returns = listOf(null))

        // When
        underTest.sendMessages()

        // Then
        verify(exactly = 1) { repository.findFirstByStatusAndCorrelationIdNotInOrderByCreatedAtAsc(MessageStatus.PENDING, emptySet()) }
        verify(exactly = 0) { camundaClient.newPublishMessageCommand() }
        confirmVerified(repository)
    }

    @Test
    fun `should send pending message to zeebe and mark it as sent`() {
        // Given
        val message = pendingMessage(correlationId = "member-123")
        val sentMessage = message.copy(status = MessageStatus.SENT)
        givenNextPending(excluding = emptySet(), returns = listOf(message, null))
        every { repository.save(sentMessage) } returns sentMessage
        givenPublishSucceeds()

        // When
        underTest.sendMessages()

        // Then
        verify(exactly = 1) { repository.save(sentMessage) }
    }

    @Test
    fun `should increment retry count when zeebe send fails`() {
        // Given
        val message = pendingMessage(correlationId = "member-456")
        val retryMessage = message.copy(retryCount = 1)
        givenNextPending(excluding = emptySet(), returns = listOf(message))
        givenNextPending(excluding = setOf("member-456"), returns = listOf(null))
        every { repository.save(retryMessage) } returns retryMessage
        givenPublishFails()

        // When
        underTest.sendMessages()

        // Then
        verify(exactly = 1) { repository.save(retryMessage) }
    }

    @Test
    fun `should hold back a failing correlation id and keep sending the others`() {
        // Given
        val failing = pendingMessage(correlationId = "member-failing")
        val other = pendingMessage(correlationId = "member-other")
        givenNextPending(excluding = emptySet(), returns = listOf(failing))
        givenNextPending(excluding = setOf("member-failing"), returns = listOf(other, null))
        every { repository.save(any()) } answers { firstArg() }
        every { publish(correlationKey = "member-failing") } throws RuntimeException("Zeebe rejected the message")
        every { publish(correlationKey = "member-other") } returns mockk()

        // When
        underTest.sendMessages()

        // Then
        verify(exactly = 1) { repository.save(failing.copy(retryCount = 1)) }
        verify(exactly = 1) { repository.save(other.copy(status = MessageStatus.SENT)) }
        verify(exactly = 2) {
            repository.findFirstByStatusAndCorrelationIdNotInOrderByCreatedAtAsc(MessageStatus.PENDING, setOf("member-failing"))
        }
    }

    private fun pendingMessage(correlationId: String) = ProcessMessageEntity(
        messageName = "miravelo.registrationSubmitted",
        correlationId = correlationId,
        variables = """{"membershipId":"$correlationId"}""",
    )

    private fun givenNextPending(excluding: Set<String>, returns: List<ProcessMessageEntity?>) {
        every {
            repository.findFirstByStatusAndCorrelationIdNotInOrderByCreatedAtAsc(MessageStatus.PENDING, excluding)
        } returnsMany returns
    }

    private fun givenPublishSucceeds() {
        every { publish(correlationKey = any()) } returns mockk()
    }

    private fun givenPublishFails() {
        every { publish(correlationKey = any()) } throws RuntimeException("Zeebe unavailable")
    }

    private fun MockKMatcherScope.publish(correlationKey: String) =
        camundaClient.newPublishMessageCommand()
            .messageName(any())
            .correlationKey(correlationKey)
            .messageId(any())
            .variables(any<Map<String, Any>>())
            .timeToLive(any())
            .send()
            .join()

    companion object {
        private val txManager = object : AbstractPlatformTransactionManager() {
            override fun doGetTransaction() = Any()
            override fun doBegin(transaction: Any, definition: org.springframework.transaction.TransactionDefinition) {}
            override fun doCommit(status: DefaultTransactionStatus) {}
            override fun doRollback(status: DefaultTransactionStatus) {}
        }
    }
}
