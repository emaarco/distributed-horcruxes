# 📦 Outbox Pattern Example

This example demonstrates how to reliably send messages to the Zeebe process engine by using an **outbox pattern**.
Messages are stored in a database during the main transaction, and a scheduler periodically processes the outbox to send
the messages to Zeebe.

By decoupling message creation from message sending, this approach introduces a **retry mechanism** to handle transient
failures and ensures message delivery consistency.

## **The Problem It Solves** 🧩

Your service writes to its database and talks to Zeebe, two systems with their own commits and no coordinator
between them. That is the distributed transaction problem described in [CHALLENGES.md](../../CHALLENGES.md). When the service messages Zeebe inside its transaction, the process can start on data that is rolled back
([phantom instances](../../CHALLENGES.md#1-phantom-instance-process-runs-without-data-)) or not committed yet ([stale reads](../../CHALLENGES.md#2-premature-execution-reading-stale-data-)), and messages can overtake each other ([overwritten data](../../CHALLENGES.md#3-premature-execution-overwriting-data-)). This example stores
the message in the same transaction and sends it after the commit, with retries and in creation order per membership:
a failing message holds back the later messages of its membership, never those of other memberships. The order holds
only with a single scheduler, see the note below. Retries deliver at least once, so the receiving side needs
the [Idempotency Pattern](../idempotency-pattern/README.md) against [duplicate delivery](../../CHALLENGES.md#4-duplicate-delivery-).

## **Overview** 🛠️

The outbox pattern consists of two main components:

1. **Message Storage**: Messages are stored in a database table with `status=PENDING` as part of the same transaction
   that triggers the event.
2. **Message Sender (Scheduler)**: A fast periodic scheduler (200ms interval) processes messages one-at-a-time using
   pessimistic locking, sending them to Zeebe and marking them as `SENT`.

**Key Features:**

- **Status Tracking**: Messages transition from `PENDING` → `SENT`
- **Automatic Retries**: Failed messages are retried in the next scheduler run, with retry count tracking
- **Ordered per Membership**: A failing message holds back the later messages of its membership; other memberships keep
  flowing
- **Audit Trail**: Sent messages remain in the database for historical tracking

> **📘 Please note:** This pattern provides **at-least-once delivery** semantics. Messages may be sent multiple times
> if a failure occurs after sending but before marking as SENT. Your process must be idempotent to handle duplicate
> messages safely.
>
> The order holds for a single scheduler instance. With several instances, one instance could send the second message
> of a membership while another is still sending the first. The [Combined Pattern](../combined-pattern/README.md) uses
> an outbox library that keeps the order across instances.

## **Code Example** 💻

### **Storing Messages in the Outbox**

The `ProcessMessagePersistenceAdapter` implements the `MembershipProcess` port and stores the messages
`miravelo.registrationSubmitted`, `miravelo.membershipConfirmed` and `miravelo.confirmationRejected` in the outbox table
during the transaction:

```kotlin
@Component
class ProcessMessagePersistenceAdapter(
    private val repository: ProcessMessageJpaRepository,
) : MembershipProcess {

    private val objectMapper = ObjectMapper()

    override fun submitRegistration(id: MembershipId) {
        val processMessage = toProcessMessage(MIRAVELO_REGISTRATION_SUBMITTED.value, id)
        repository.save(processMessage)
    }

    override fun confirmMembership(id: MembershipId) {
        val processMessage = toProcessMessage(MIRAVELO_MEMBERSHIP_CONFIRMED.value, id)
        repository.save(processMessage)
    }

    override fun rejectConfirmation(id: MembershipId) {
        val processMessage = toProcessMessage(MIRAVELO_CONFIRMATION_REJECTED.value, id)
        repository.save(processMessage)
    }

    private fun toProcessMessage(messageName: String, id: MembershipId): ProcessMessageEntity {
        val variables = mapOf("membershipId" to id.value.toString())
        return ProcessMessageEntity(
            messageName = messageName,
            correlationId = id.value.toString(),
            variables = objectMapper.writeValueAsString(variables),
        )
    }
}
```

Here:

- **`ProcessMessageEntity`** represents the outbox table entry, which includes:
    - `messageName`: The name of the message to be sent to Zeebe.
    - `correlationId`: The `membershipId` used as correlation key for Zeebe.
    - `variables`: Process variables serialized as JSON.
    - `status`: Current message status (PENDING or SENT).
    - `retryCount`: Number of send attempts (for retry tracking).
    - `createdAt`/`updatedAt`: Timestamps for ordering and tracking.

Messages are saved to the database with `status = PENDING` as part of the service's transaction, ensuring they are only
created if the transaction succeeds.

### **Sending Messages with the Scheduler**

The `ProcessEngineOutboxScheduler` processes messages from the outbox using a **one-at-a-time** approach with
pessimistic locking:

```kotlin
@Component
class ProcessEngineOutboxScheduler(
    private val camundaClient: CamundaClient,
    private val transactionManager: PlatformTransactionManager,
    private val repository: ProcessMessageJpaRepository,
) {

    private val log = KotlinLogging.logger {}
    private val objectMapper = ObjectMapper()

    @Scheduled(fixedDelay = 200) // Runs every 200ms
    fun sendMessages() {
        var blockedCorrelationIds = emptySet<String>()
        var messagesSent = 0
        while (true) {
            val attempt = attemptNextMessage(blockedCorrelationIds) ?: break
            if (attempt.sent) messagesSent++ else blockedCorrelationIds = blockedCorrelationIds + attempt.correlationId
        }
        log.debug { "Sent $messagesSent messages to zeebe, held back correlation ids $blockedCorrelationIds" }
    }

    private fun attemptNextMessage(blockedCorrelationIds: Set<String>): SendAttempt? = performInTransaction {
        repository.findFirstByStatusAndCorrelationIdNotInOrderByCreatedAtAsc(MessageStatus.PENDING, blockedCorrelationIds)
            ?.let { message -> SendAttempt(message.correlationId, sent = trySendMessage(message)) }
    }

    private fun trySendMessage(message: ProcessMessageEntity): Boolean {
        return try {
            sendMessage(message)
            repository.save(message.copy(status = MessageStatus.SENT))
            true
        } catch (e: Exception) {
            repository.save(message.copy(retryCount = message.retryCount + 1))
            false
        }
    }

    private fun sendMessage(message: ProcessMessageEntity) {
        val variables = objectMapper.readValue(message.variables, object : TypeReference<Map<String, Any>>() {})
        val messageId = "${message.correlationId}-${message.messageName}"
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
```

**Key Implementation Details:**

- **Scheduler Frequency**: Runs every **200ms** using `fixedDelay` (ensures previous run completes before next starts).
- **One-at-a-Time Processing**: Uses a `while` loop to process messages one by one, oldest first, stopping when no
  PENDING message of an unblocked membership is left.
- **Per-Membership Blocking**: When a send fails, the scheduler adds the message's `correlationId` to
  `blockedCorrelationIds` and skips that membership for the rest of the run. Later messages of the membership wait, so
  a `membershipConfirmed` never overtakes the `registrationSubmitted` that starts its process instance. Other
  memberships are still sent, and the failed message is retried in the next run. Spring Data derives the query from
  the method name, so there is no hand-written SQL:
  ```kotlin
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  fun findFirstByStatusAndCorrelationIdNotInOrderByCreatedAtAsc(
      status: MessageStatus,
      excludedCorrelationIds: Collection<String>,
  ): ProcessMessageEntity?
  ```
- **Direct Zeebe Client Usage**: The scheduler uses `CamundaClient` directly without an intermediate API layer,
  providing
  direct control over message publishing.
- **Message Deduplication via messageId**: Each message is sent with a unique `messageId` (combination of
  `correlationId`
  and `messageName`) to enable Zeebe's built-in deduplication within the message TTL window (10 seconds). This prevents
  duplicate message processing if the scheduler retries a message that was already successfully sent to Zeebe.
- **Transaction Per Message**: Each message is processed in its own transaction, preventing one failure from blocking
  others.
- **Status Tracking**: Messages transition from `PENDING` → `SENT` (not deleted, for audit trail).
- **Retry Mechanism**: Failed sends increment `retryCount` and keep status as `PENDING` for automatic retry on next run.

## **Idempotency Requirements** 🔁

This pattern provides **at-least-once delivery** semantics. Messages may be sent multiple times if a failure occurs
after sending to Zeebe but before marking the message as SENT in the database.

**Built-in Deduplication:**

- Each message is sent with a unique `messageId` (combination of `correlationId` and `messageName`)
- Zeebe provides automatic deduplication for messages with the same `messageId` within the TTL window (10 seconds)
- This prevents duplicate message processing if the scheduler retries a message that was already successfully sent

**Design your entire system with idempotency in mind:**

- **Process Definitions**: Use correlation keys and message names that allow Zeebe to deduplicate messages within its
  TTL window
- **Job Workers**: Implement workers that can safely handle the same job multiple times without side effects
- **External Systems**: Ensure any external API calls (email, notifications, etc.) are idempotent or use idempotency
  keys

By designing for idempotency from the start, you ensure the system remains consistent even when messages are delivered
multiple times.

## **Sequence Flow** 📊

Here's how the outbox pattern works:

```mermaid
sequenceDiagram
    participant Service
    participant DB
    participant Scheduler
    participant Zeebe

    Service ->> DB: 1. Save business data
    Service ->> DB: 2. Save message to outbox (status=PENDING)
    Service ->> DB: 3. Commit transaction
    Scheduler ->> DB: 4. SELECT FOR UPDATE oldest PENDING, skipping blocked memberships
    DB -->> Scheduler: 5. Return locked message

    alt Message sent successfully (SUCCESS)
        Scheduler ->> Zeebe: 6a. Send message (with messageId)
        Zeebe -->> Scheduler: 6b. Success
        Scheduler ->> DB: 7. Update status=SENT
        Scheduler ->> DB: 8. Commit transaction
    else Message send fails (RETRY)
        Scheduler ->> Zeebe: 6a. Send message (with messageId)
        Zeebe -->> Scheduler: 6b. Failure (network/unavailable)
        Scheduler ->> DB: 7. Increment retryCount, keep status=PENDING
        Scheduler ->> DB: 8. Commit transaction
        Note over Scheduler: Membership blocked for this run, retried on next run
    end
```

## **Advantages** 🎉

- **Consistency**: Decouples message creation and sending, ensuring messages are stored reliably as part of the main
  transaction.
- **Automatic Retry Logic**: Failed messages are automatically retried with retry count tracking.
- **Ordered per Membership**: A message never overtakes an earlier, still failing message of the same membership.
- **Decoupling**: Sending messages is not tied to the main service logic, reducing coupling and improving scalability.
- **Fast Processing**: 200ms polling interval ensures low latency for message delivery.
- **Audit Trail**: Messages are marked as SENT rather than deleted, providing a history of all process interactions.
- **Isolation**: Each message is processed in its own transaction, and a failing membership does not hold back the
  others.

## **Downsides** ⚠️

- **Single Scheduler Instance**:
  The order per membership holds only with one scheduler instance. Several instances need the ordering rule in the
  database, as the outbox library in the [Combined Pattern](../combined-pattern/README.md) does.

- **Minimal Latency**:
  While the 200ms polling interval is fast, there's still a delay between message creation and processing (up to 200ms).

- **Unbounded Retries**:
  Messages that consistently fail are retried in every run and hold back the later messages of their membership until
  they succeed. Consider implementing a max retry count or dead-letter queue for production use.

- **Database Growth**:
  SENT messages remain in the database for audit purposes. You'll need a cleanup strategy to archive or delete old
  messages.

- **No Message Priority**:
  All messages are processed in creation order. If you need priority-based processing, additional logic would be
  required.

## **When to Use This Pattern?**

- **Message Reliability**: When ensuring that every message is reliably sent to Zeebe is a top priority, even in the
  event of temporary failures.
- **Retry Requirements**: When transient failures are expected, and a retry mechanism is needed to handle them.
- **Loosely Coupled Systems**: When decoupling the service's main logic from Zeebe interaction is desired.
- **Time-Insensitive Scenarios**: When a slight delay in message processing (due to the scheduler) is acceptable.

## **Conclusion**

The outbox pattern provides a robust mechanism for ensuring reliable message delivery to Zeebe. It introduces retry
logic, decouples message creation from processing, and provides flexibility for handling transient failures. While it
has limitations like potential latency and a single scheduler instance, it is a solid choice for many distributed
systems.
