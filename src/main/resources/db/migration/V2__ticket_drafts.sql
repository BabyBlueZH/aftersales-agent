CREATE TABLE ticket_draft (
    id VARCHAR(36) PRIMARY KEY,
    customer VARCHAR(64) NOT NULL,
    order_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    missing_quantity INT NOT NULL,
    description VARCHAR(500) NOT NULL,
    version INT NOT NULL DEFAULT 1,
    FOREIGN KEY (order_id, item_id) REFERENCES order_item (order_id, id),
    CONSTRAINT chk_draft_version CHECK (version > 0),
    CONSTRAINT chk_draft_quantity CHECK (missing_quantity > 0)
) ENGINE=InnoDB;

ALTER TABLE aftersales_ticket
    ADD COLUMN draft_id VARCHAR(36),
    ADD COLUMN draft_version INT,
    ADD FOREIGN KEY (draft_id) REFERENCES ticket_draft (id),
    ADD CONSTRAINT uq_ticket_draft_version UNIQUE (draft_id, draft_version),
    ADD CONSTRAINT chk_ticket_draft_pair CHECK ((draft_id IS NULL) = (draft_version IS NULL));
