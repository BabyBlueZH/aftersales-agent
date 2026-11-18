INSERT INTO sales_order (id, customer, status) VALUES
    (1001, 'customer-a', 'DELIVERED'),
    (1002, 'customer-b', 'DELIVERED'),
    (1003, 'customer-a', 'SHIPPED')
ON DUPLICATE KEY UPDATE status = sales_order.status;

INSERT INTO order_item (order_id, id, product_name, purchased_quantity) VALUES
    (1001, 101, 'USB-C 数据线', 3),
    (1001, 102, '桌面理线夹', 2),
    (1002, 201, '便携插座', 1),
    (1003, 301, '笔记本支架', 1)
ON DUPLICATE KEY UPDATE product_name = order_item.product_name;
