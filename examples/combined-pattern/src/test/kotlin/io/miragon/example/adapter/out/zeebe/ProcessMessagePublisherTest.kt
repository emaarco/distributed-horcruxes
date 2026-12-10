package io.miragon.example.adapter.out.zeebe

import io.camunda.client.CamundaClient
import io.camunda.client.api.command.ClientStatusException
import io.grpc.Status
import io.miragon.example.adapter.out.outbox.ProcessMessage
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

class ProcessMessagePublisherTest {

    private val camundaClient = mockk<CamundaClient>(relaxed = true)
    private val underTest = ProcessMessagePublisher(camundaClient)

    private val message = ProcessMessage(
        messageName = "miravelo.membershipConfirmed",
        correlationKey = "member-123",
        variables = mapOf("membershipId" to "member-123"),
    )

    @Test
    fun `should publish message with a messageId derived from correlation key and name`() {
        underTest.publish(message)

        verify(exactly = 1) {
            camundaClient.newPublishMessageCommand()
                .messageName("miravelo.membershipConfirmed")
                .correlationKey("member-123")
                .messageId("member-123-miravelo.membershipConfirmed")
        }
    }

    @Test
    fun `should treat an already published message as delivered`() {
        givenPublishFailsWith(ClientStatusException(Status.ALREADY_EXISTS, null))

        assertDoesNotThrow { underTest.publish(message) }
    }

    @Test
    fun `should rethrow other failures so the outbox retries`() {
        givenPublishFailsWith(ClientStatusException(Status.UNAVAILABLE, null))

        assertThrows<ClientStatusException> { underTest.publish(message) }
    }

    private fun givenPublishFailsWith(exception: Exception) {
        every {
            camundaClient.newPublishMessageCommand()
                .messageName(any())
                .correlationKey(any())
                .messageId(any())
                .variables(any<Map<String, Any>>())
                .timeToLive(any())
                .send()
                .join()
        } throws exception
    }
}
