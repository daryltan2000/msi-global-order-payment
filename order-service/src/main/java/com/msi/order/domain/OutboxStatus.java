package com.msi.order.domain;

public enum OutboxStatus {
    /** Committed, waiting to be published to the broker. */
    NEW,
    /** Handed to the broker. */
    SENT,
    /** Never published because the aggregate was cancelled first. */
    SKIPPED
}
