package com.msi.order.domain;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    List<OutboxEvent> findByStatusOrderByIdAsc(OutboxStatus status, Pageable pageable);

    List<OutboxEvent> findByAggregateIdOrderByIdAsc(String aggregateId);

    @Modifying
    @Query("update OutboxEvent e set e.status = com.msi.order.domain.OutboxStatus.SKIPPED "
            + "where e.aggregateId = :aggregateId and e.status = com.msi.order.domain.OutboxStatus.NEW")
    int skipPendingForAggregate(@Param("aggregateId") String aggregateId);
}
