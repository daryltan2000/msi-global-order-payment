-- One database (schema) per service: neither service may read the other's tables.
CREATE DATABASE IF NOT EXISTS orders_db;
CREATE DATABASE IF NOT EXISTS payments_db;

CREATE USER IF NOT EXISTS 'order_app'@'%' IDENTIFIED BY 'order_app';
CREATE USER IF NOT EXISTS 'payment_app'@'%' IDENTIFIED BY 'payment_app';
GRANT ALL PRIVILEGES ON orders_db.*   TO 'order_app'@'%';
GRANT ALL PRIVILEGES ON payments_db.* TO 'payment_app'@'%';
FLUSH PRIVILEGES;
