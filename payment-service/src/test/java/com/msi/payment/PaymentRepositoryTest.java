package com.msi.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.msi.payment.domain.PaymentStatus;
import com.msi.payment.domain.PaymentTransaction;
import com.msi.payment.domain.PaymentTransactionRepository;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class PaymentRepositoryTest {

    @Autowired
    PaymentTransactionRepository repo;

    private static PaymentTransaction tx(String orderId) {
        return PaymentTransaction.of(orderId, 1001L, new BigDecimal("150.00"), "SGD", PaymentStatus.COMPLETED, null);
    }

    @Test
    void savesAndFindsByOrderId() {
        repo.saveAndFlush(tx("ORD-1"));

        var found = repo.findByOrderId("ORD-1").orElseThrow();
        assertThat(found.getTransactionId()).startsWith("TXN-");
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();
        assertThat(repo.existsByOrderId("ORD-1")).isTrue();
    }

    @Test
    void databaseRejectsSecondPaymentForSameOrder() {
        repo.saveAndFlush(tx("ORD-2"));

        assertThatThrownBy(() -> repo.saveAndFlush(tx("ORD-2")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
