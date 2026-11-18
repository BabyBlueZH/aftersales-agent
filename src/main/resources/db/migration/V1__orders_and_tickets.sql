CREATE TABLE sales_order (
    id BIGINT PRIMARY KEY,
    customer VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL,
    CONSTRAINT chk_sales_order_status CHECK (status IN ('SHIPPED', 'DELIVERED')),
    INDEX idx_sales_order_customer (customer, id)
) ENGINE=InnoDB;

CREATE TABLE order_item (
    order_id BIGINT NOT NULL,
    id BIGINT NOT NULL,
    product_name VARCHAR(120) NOT NULL,
    purchased_quantity INT NOT NULL,
    PRIMARY KEY (order_id, id),
    FOREIGN KEY (order_id) REFERENCES sales_order (id),
    CONSTRAINT chk_purchased_quantity CHECK (purchased_quantity > 0)
) ENGINE=InnoDB;

CREATE TABLE aftersales_ticket (
    id VARCHAR(36) PRIMARY KEY,
    customer VARCHAR(64) NOT NULL,
    order_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    missing_quantity INT NOT NULL,
    description VARCHAR(500) NOT NULL,
    status VARCHAR(24) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (order_id, item_id) REFERENCES order_item (order_id, id),
    CONSTRAINT chk_missing_quantity CHECK (missing_quantity > 0),
    CONSTRAINT chk_ticket_status CHECK (status IN ('SUBMITTED', 'IN_PROGRESS', 'RESOLVED')),
    INDEX idx_ticket_customer_created (customer, created_at, id),
    INDEX idx_ticket_status_created (status, created_at, id)
) ENGINE=InnoDB;

CREATE TABLE ticket_history (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    ticket_id VARCHAR(36) NOT NULL,
    status VARCHAR(24) NOT NULL,
    actor VARCHAR(64) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (ticket_id) REFERENCES aftersales_ticket (id),
    INDEX idx_ticket_history_ticket (ticket_id, id)
) ENGINE=InnoDB;
