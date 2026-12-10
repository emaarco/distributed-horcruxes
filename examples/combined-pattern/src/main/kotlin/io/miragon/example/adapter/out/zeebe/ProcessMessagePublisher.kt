package io.miragon.example.adapter.out.zeebe

import io.camunda.client.CamundaClient
import io.camunda.client.api.command.ClientStatusException
import io.grpc.Status
import io.miragon.example.adapter.out.outbox.ProcessMessage
import io.namastack.outbox.annotation.OutboxHandler
import mu.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * Publishes outbox messages to Zeebe once the business transaction has committed.
 * A thrown exception makes the outbox retry the message with backoff.
 */
@Component
class ProcessMessagePublisher(
    private val camundaClient: CamundaClient,
) {

    private val log = KotlinLogging.logger {}

    @OutboxHandler(id = "zeebe.publish-process-message")
    fun publish(message: ProcessMessage) {
        val messageId = "${message.correlationKey}-${message.messageName}"
        try {
            camundaClient.newPublishMessageCommand()
                .messageName(message.messageName)
                .correlationKey(message.correlationKey)
                .messageId(messageId)
                .variables(message.variables)
                .timeToLive(MESSAGE_TIME_TO_LIVE)
                .send()
                .join()
            log.info { "Published message ${message.messageName} with messageId $messageId" }
        } catch (e: ClientStatusException) {
            // A retry after a publish whose outcome was lost: Zeebe already holds the message.
            if (e.statusCode != Status.Code.ALREADY_EXISTS) throw e
            log.info { "Message $messageId was already published, treating it as delivered" }
        }
    }

    private companion object {
        val MESSAGE_TIME_TO_LIVE: Duration = Duration.ofSeconds(10)
    }
}
