# 🛡️ Combined Pattern Example (Outbox + Idempotency)

This example combines the [**Outbox Pattern**](../outbox-pattern/README.md) and the
[**Idempotency Pattern**](../idempotency-pattern/README.md) into a single, production-grade setup. Each pattern
on its own only covers one direction of the boundary between your application and Zeebe. Together they make the
whole round-trip safe:

- **Outbox** secures the **outgoing** path (service → Zeebe): messages are written to a database table inside the
  business transaction and delivered reliably with retries and `messageId` deduplication. Unlike the hand-written
  [Outbox example](../outbox-pattern/README.md), this one uses the [namastack-outbox](https://github.com/namastack/namastack-outbox)
  library instead of its own table and scheduler.
- **Idempotency** secures the **incoming** path (Zeebe → service): job workers record completed operations so that
  Zeebe's at-least-once retries never execute the same work twice.

## **The Problem It Solves** 🧩

Your service writes to its database and talks to Zeebe, two systems with their own commits and no coordinator
between them. That is the distributed transaction problem described in [CHALLENGES.md](../../CHALLENGES.md). The challenges show up on both sides: when the service messages Zeebe ([phantom instances](../../CHALLENGES.md#1-phantom-instance-process-runs-without-data-), [stale reads](../../CHALLENGES.md#2-premature-execution-reading-stale-data-), [overwritten data](../../CHALLENGES.md#3-premature-execution-overwriting-data-)) and when a
worker completes a job ([duplicate delivery](../../CHALLENGES.md#4-duplicate-delivery-), [lost job completions](../../CHALLENGES.md#5-job-completion-failure-connectivity-issues-)). This example covers challenges 1 to 5. The sixth, [cancelled jobs](../../CHALLENGES.md#6-job-completion-failure-task-no-longer-available-), needs
process modeling and compensation as in the [Saga Pattern](../saga-pattern/README.md).

## **Why Combine Them?** 🤔

A remote process engine like Zeebe manages its own state, independent of your database. Keeping the two in sync
requires solving problems on **both** sides of the boundary:

| Direction | Problem | Solved by |
|-----------|---------|-----------|
| Service → Zeebe | Phantom instances, stale reads, overwritten data (#1, #2, #3) | **Outbox** |
| Zeebe → Service | Duplicate delivery, lost job completions (#4, #5) | **Idempotency** |
| Service → Zeebe | Failed or repeated message sends | **Outbox retries + `messageId` dedup** |

Neither pattern alone is enough for a real system. The outbox guarantees a message *eventually* reaches Zeebe even
if delivery fails; idempotency guarantees that the worker triggered by that message runs its side effects exactly
once even if it is retried.

## **Overview** 🛠️

The example uses the same Inner Circle membership process as the other examples and wires the two mechanisms
together:

1. **Outbound (Outbox)** — `ProcessMessageOutboxAdapter` implements the `MembershipProcess` port and schedules a
   `ProcessMessage` in the namastack outbox inside the service transaction, keyed by the `membershipId`. The library
   polls every 200ms and hands each record to `ProcessMessagePublisher`, which publishes it to Zeebe with a unique
   `messageId`. Failed publishes are retried with exponential backoff.
2. **Inbound (Idempotency)** — every job worker builds a composite `OperationId` (`membershipId-elementId-elementInstanceKey`) and
   the services wrap their business logic in a central `IdempotentOperationExecutor` that applies the
   **Check → Execute → Record** pattern against the `processed_operations` table, all inside one
   `@Transactional` boundary.

Because both the business data **and** the outbox message are persisted in the same transaction, they commit
atomically — the engine is never notified about data that was rolled back.

## **Code Example** 💻

### **Outbound: Writing to the Outbox in the Service Transaction**

The service stores the membership and the outbox message in a single transaction:

```kotlin
@Service
@Transactional
class RegisterMembershipService(
    private val repository: MembershipRepository,
    private val processPort: MembershipProcess, // -> ProcessMessageOutboxAdapter
) : RegisterMembershipUseCase {

    override fun register(command: RegisterMembershipUseCase.Command): MembershipId {
        val membership = Membership(email = command.email, name = command.name)
        repository.save(membership)                     // business data
        processPort.submitRegistration(membership.id)   // outbox record - same transaction
        return membership.id
    }
}
```

The adapter schedules the message with the `membershipId` as its outbox key:

```kotlin
outbox.schedule(message, membershipId)
```

The key decides the order. Messages of one membership are published one after another, and a message that keeps
failing holds back the later messages of that membership instead of being skipped: a `membershipConfirmed` never
overtakes the `registrationSubmitted` that starts its process instance. Other memberships are not held back.

Once the transaction has committed, the library hands the record to the publisher. It uses a `messageId` so Zeebe
deduplicates retries within the TTL, and treats `ALREADY_EXISTS` as delivered:

```kotlin
@OutboxHandler(id = "zeebe.publish-process-message")
fun publish(message: ProcessMessage) {
    val messageId = "${message.correlationKey}-${message.messageName}"
    try {
        camundaClient.newPublishMessageCommand()
            .messageName(message.messageName)
            .correlationKey(message.correlationKey)
            .messageId(messageId)                   // engine-level deduplication
            .variables(message.variables)
            .timeToLive(MESSAGE_TIME_TO_LIVE)
            .send()
            .join()
    } catch (e: ClientStatusException) {
        if (e.statusCode != Status.Code.ALREADY_EXISTS) throw e // anything else: retry with backoff
    }
}
```

Polling and retries are configured in `application.yml` under `namastack.outbox`. The outbox tables are created by a
Flyway migration (a copy of the library's Postgres script), not by the library itself, so one mechanism owns the whole
schema. A unit test compares the library's script with a snapshot and fails when a namastack upgrade changes it: add a
new migration with the difference, then update the snapshot.

### **Inbound: Idempotent Workers**

Workers construct the composite `OperationId`; the service wraps its business logic in the central
`IdempotentOperationExecutor`, which performs the **Check → Execute → Record** cycle in one place:

```kotlin
@JobWorker(type = ServiceTasks.MEMBERSHIP_SEND_WELCOME_MAIL)
fun sendWelcomeMail(job: ActivatedJob, @Variable("membershipId") membershipId: String) {
    useCase.sendWelcomeMail(
        MembershipId(UUID.fromString(membershipId)),
        job.operationId(membershipId), // membershipId-elementId-elementInstanceKey
    )
}
```

```kotlin
@Component
class IdempotentOperationExecutor(
    private val processedOperationRepository: ProcessedOperationRepository
) {
    fun runOnce(operationId: OperationId, block: () -> Unit) {
        if (processedOperationRepository.existsById(operationId)) return // already done -> skip
        block()                                                          // execute
        processedOperationRepository.save(operationId)                   // record
    }
}
```

```kotlin
@Service
@Transactional
class SendWelcomeMailService(
    private val repository: MembershipRepository,
    private val idempotencyGuard: IdempotentOperationExecutor,
) : SendWelcomeMailUseCase {

    override fun sendWelcomeMail(membershipId: MembershipId, operationId: OperationId) {
        idempotencyGuard.runOnce(operationId) {
            val membership = repository.find(membershipId)
            log.info { "Sending welcome mail to ${membership.email.value}" }
        }
    }
}
```

Because `runOnce` is called inside the service's `@Transactional` boundary, check, business logic and record
still commit atomically.

## **Sequence Flow** 📊

```mermaid
sequenceDiagram
    participant Service
    participant DB
    participant Outbox as Outbox (namastack)
    participant Zeebe
    participant Worker

    Note over Service,DB: Outbound path (Outbox)
    Service ->> DB: 1. Save business data + outbox record (key = membershipId)
    Service ->> DB: 2. Commit transaction (atomic)
    Outbox ->> DB: 3. Poll the oldest open record per key
    Outbox ->> Zeebe: 4. Publish message (with messageId)
    Outbox ->> DB: 5. Mark COMPLETED (or schedule a retry with backoff)

    Note over Zeebe,DB: Inbound path (Idempotency)
    Zeebe ->> Worker: 6. Trigger job (may be a retry)
    Worker ->> Worker: 7. Build operationId (membershipId-elementId-elementInstanceKey)
    Worker ->> DB: 8. Check processed_operations
    alt Already processed
        Worker -->> Zeebe: 9a. Skip side effect, complete job
    else Not processed
        Worker ->> DB: 9b. Execute + record operationId (one transaction)
        Worker -->> Zeebe: 10b. Complete job
    end
```

## **Advantages** 🎉

- **Guaranteed delivery**: Messages survive failures via the outbox and are retried with backoff.
- **Ordered per membership**: A message never overtakes an earlier, still failing message of the same membership.
- **No duplicate execution**: Idempotency checks plus `messageId` deduplication prevent double side effects.
- **Transactional consistency**: Business data and outbox message commit all-or-nothing.
- **Resilience**: Tolerates database failures, network issues, and Zeebe retries on both sides of the boundary.

## **Downsides** ⚠️

- **More moving parts**: An outbox library with its own tables, and a `processed_operations` table to operate and
  monitor.
- **Latency**: The 200ms polling interval adds a small delay before messages reach Zeebe.
- **Table growth**: Both `outbox_record` (completed records) and `processed_operations` grow over time and need a
  cleanup strategy.
- **Failed messages need a human**: After 10 retries (about 5 minutes) a record is marked `FAILED`. Until someone
  resolves it, the later messages of that membership wait.

## **When to Use This Pattern?**

Use the combined pattern for **production systems** that need end-to-end safety: reliable delivery to Zeebe *and*
protection against duplicate job execution. If you only need one side of the guarantee, the standalone
[Outbox](../outbox-pattern/README.md) or [Idempotency](../idempotency-pattern/README.md) examples are simpler.

## **Conclusion**

The combined pattern is the natural production setup: the **Outbox** guarantees that every message reliably reaches
Zeebe as part of the business transaction, while **Idempotency** guarantees that the work triggered by those
messages happens exactly once. Together they close challenges 1 to 5 in a single, consistent example; the sixth needs process
modeling and compensation.
