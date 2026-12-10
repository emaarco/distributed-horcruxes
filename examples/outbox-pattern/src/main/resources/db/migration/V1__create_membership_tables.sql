CREATE TABLE membership
(
    membership_id     UUID         NOT NULL,
    member_name       VARCHAR(255) NOT NULL,
    member_mail       VARCHAR(255) NOT NULL,
    registration_date TIMESTAMP(6) NOT NULL,
    membership_status VARCHAR(255) NOT NULL CHECK (membership_status IN ('PENDING', 'CLAIMED', 'CONFIRMED', 'REJECTED')),
    PRIMARY KEY (membership_id)
);

CREATE TABLE process_message
(
    message_id     UUID         NOT NULL,
    message_name   VARCHAR(255) NOT NULL,
    correlation_id VARCHAR(255) NOT NULL,
    variables      VARCHAR(255) NOT NULL,
    created_at     TIMESTAMP(6) NOT NULL,
    updated_at     TIMESTAMP(6) NOT NULL,
    retry_count    INTEGER      NOT NULL,
    status         VARCHAR(255) NOT NULL CHECK (status IN ('PENDING', 'SENT')),
    PRIMARY KEY (message_id)
);
