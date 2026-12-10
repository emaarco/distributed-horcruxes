package io.miragon.example.adapter.`in`.zeebe

import io.camunda.client.api.response.ActivatedJob
import io.miragon.example.domain.OperationId

/**
 * Identifies one execution of this job's task. Retries and timeouts of the job keep its element instance key,
 * while every new execution of the task, such as each reminder of a recurring timer, gets a new one.
 * Membership and element id keep the key readable in `processed_operations`.
 */
internal fun ActivatedJob.operationId(membershipId: String) =
    OperationId("$membershipId-$elementId-$elementInstanceKey")
