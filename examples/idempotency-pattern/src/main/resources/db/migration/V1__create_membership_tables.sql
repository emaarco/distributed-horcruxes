CREATE TABLE membership
(
    membership_id     UUID         NOT NULL,
    member_name       VARCHAR(255) NOT NULL,
    member_mail       VARCHAR(255) NOT NULL,
    registration_date TIMESTAMP(6) NOT NULL,
    membership_status VARCHAR(255) NOT NULL CHECK (membership_status IN ('PENDING', 'CLAIMED', 'CONFIRMED', 'REJECTED')),
    PRIMARY KEY (membership_id)
);

CREATE TABLE processed_operations
(
    operation_id VARCHAR(255)                NOT NULL,
    processed_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    PRIMARY KEY (operation_id)
);
