CREATE TABLE delivery_quote (
    id BIGSERIAL PRIMARY KEY,
    order_id TEXT NOT NULL,
    address TEXT NOT NULL,
    zone TEXT NULL,
    weight_kg NUMERIC(14, 3) NOT NULL,
    order_amount NUMERIC(14, 2) NOT NULL,
    cost NUMERIC(14, 2) NULL,
    reason TEXT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT delivery_quote_outcome_chk CHECK (
        (cost IS NOT NULL AND reason IS NULL AND zone IS NOT NULL)
        OR
        (cost IS NULL AND reason IS NOT NULL)
    )
);

CREATE INDEX delivery_quote_order_id_idx ON delivery_quote (order_id, id DESC);
