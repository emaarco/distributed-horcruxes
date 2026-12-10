package io.miragon.example.domain

data class OperationId(val value: String) {

    companion object {
        /**
         * Identifies one execution of a process task. Redelivered jobs keep their element instance key,
         * while every new execution of the task, such as each reminder of a recurring timer, gets a new one.
         * Membership and element id keep the key readable in `processed_operations`.
         */
        fun of(membershipId: MembershipId, elementId: String, elementInstanceKey: Long) =
            OperationId("${membershipId.value}-$elementId-$elementInstanceKey")
    }
}
