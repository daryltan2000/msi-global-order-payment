package com.msi.payment.service;

import com.msi.payment.domain.OutboxEvent;
import com.msi.payment.domain.OutboxEventRepository;
import com.msi.payment.domain.OutboxStatus;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxService {

    private final OutboxEventRepository outboxRepository;

    public OutboxService(OutboxEventRepository outboxRepository) {
        this.outboxRepository = outboxRepository;
    }

    @Transactional(readOnly = true)
    public List<OutboxEvent> fetchPending(int batchSize) {
        return outboxRepository.findByStatusOrderByIdAsc(OutboxStatus.NEW, PageRequest.of(0, batchSize));
    }

    @Transactional
    public void markSent(Long outboxId) {
        outboxRepository.findById(outboxId)
                .filter(e -> e.getStatus() == OutboxStatus.NEW)
                .ifPresent(OutboxEvent::markSent);
    }

    @Transactional
    public void markFailedAttempt(Long outboxId, String error) {
        outboxRepository.findById(outboxId).ifPresent(e -> e.markFailedAttempt(error));
    }
}
