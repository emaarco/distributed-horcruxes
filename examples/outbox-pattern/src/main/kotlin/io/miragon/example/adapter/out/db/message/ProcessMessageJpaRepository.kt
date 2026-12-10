package io.miragon.example.adapter.out.db.message

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock

interface ProcessMessageJpaRepository : JpaRepository<ProcessMessageEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findFirstByStatusAndCorrelationIdNotInOrderByCreatedAtAsc(
        status: MessageStatus,
        excludedCorrelationIds: Collection<String>,
    ): ProcessMessageEntity?

}
