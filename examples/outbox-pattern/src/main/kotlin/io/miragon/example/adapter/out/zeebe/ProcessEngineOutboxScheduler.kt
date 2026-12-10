package io.miragon.example.adapter.out.zeebe

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import io.miragon.example.adapter.out.db.message.MessageStatus
import io.miragon.example.adapter.out.db.message.ProcessMessageEntity
import io.miragon.example.adapter.out.db.message.ProcessMessageJpaRepository
import io.camunda.client.CamundaClient
import mu.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.temporal.ChronoUnit

/**
 * Sends outbox messages to Zeebe every 200 ms, oldest first.
 *
 * Messages that share a correlation id (one membership) must arrive in order: a confirmation is useless before the
 * registration that starts its process instance. So when a message fails, the remaining messages of its correlation
 * id are held back until the next run, while messages of other correlation ids are still sent.
 *
 * Built for a single scheduler instance. For several instances, see the combined-pattern example.
 */
@Component
class ProcessEngineOutboxScheduler(
    private val camundaClient: CamundaClient,
    private val transactionManager: PlatformTransactionManager,
    private val repository: ProcessMessageJpaRepository,
) {

    private val log = KotlinLogging.logger {}
    private val objectMapper = ObjectMapper()

    @Scheduled(fixedDelay = 200)
    fun sendMessages() {
        var blockedCorrelationIds = emptySet<String>()
        var messagesSent = 0
        while (true) {
            val attempt = attemptNextMessage(blockedCorrelationIds) ?: break
            if (attempt.sent) messagesSent++ else blockedCorrelationIds = blockedCorrelationIds + attempt.correlationId
        }
        log.debug { "Sent $messagesSent messages to zeebe, held back correlation ids $blockedCorrelationIds" }
    }

    /**
     * Locks and sends the oldest pending message whose correlation id is not blocked, in its own transaction.
     * Returns null when no such message is left.
     */
    private fun attemptNextMessage(blockedCorrelationIds: Set<String>): SendAttempt? = performInTransaction {
        repository.findFirstByStatusAndCorrelationIdNotInOrderByCreatedAtAsc(MessageStatus.PENDING, blockedCorrelationIds)
            ?.let { message -> SendAttempt(message.correlationId, sent = trySendMessage(message)) }
    }

    private fun trySendMessage(message: ProcessMessageEntity): Boolean {
        return try {
            sendMessage(message)
            val sentMessage = message.copy(status = MessageStatus.SENT)
            repository.save(sentMessage)
            log.info { "Successfully sent message ${message.messageName} with correlationId ${message.correlationId}" }
            true
        } catch (e: Exception) {
            val retryCount = message.retryCount + 1
            val retryMessage = message.copy(retryCount = retryCount)
            repository.save(retryMessage)
            log.warn(e) { "Retrying to send message ${message.messageName} (attempt $retryCount) in the next run" }
            false
        }
    }

    private fun sendMessage(message: ProcessMessageEntity) {
        val variables = objectMapper.readValue(message.variables, object : TypeReference<Map<String, Any>>() {})
        val messageId = "${message.correlationId}-${message.messageName}"
        log.info { "Sending message ${message.messageName} with messageId $messageId and variables $variables" }
        camundaClient.newPublishMessageCommand()
            .messageName(message.messageName)
            .correlationKey(message.correlationId)
            .messageId(messageId)
            .variables(variables)
            .timeToLive(Duration.of(10, ChronoUnit.SECONDS))
            .send()
            .join()
    }

    private fun <T> performInTransaction(block: () -> T?): T? =
        TransactionTemplate(transactionManager).execute { block() }

    private data class SendAttempt(val correlationId: String, val sent: Boolean)
}
