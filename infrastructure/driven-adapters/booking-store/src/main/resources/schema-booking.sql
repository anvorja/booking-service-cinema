-- El mismo esquema que deja la versión en Python. Se puede ejecutar cuantas veces haga falta.
DO $$ BEGIN CREATE TYPE purchasestatus AS ENUM ('PENDING', 'CONFIRMED', 'CANCELLED', 'REFUNDED'); EXCEPTION WHEN duplicate_object THEN NULL; END $$;
DO $$ BEGIN CREATE TYPE ticketstatus AS ENUM ('ACTIVE', 'USED', 'CANCELLED'); EXCEPTION WHEN duplicate_object THEN NULL; END $$;
DO $$ BEGIN CREATE TYPE purchaselinekind AS ENUM ('ticket', 'concession', 'service_fee'); EXCEPTION WHEN duplicate_object THEN NULL; END $$;

CREATE TABLE IF NOT EXISTS users (
    id serial PRIMARY KEY,
    email varchar(255) NOT NULL UNIQUE,
    first_name varchar(100) NOT NULL,
    last_name varchar(100) NOT NULL,
    phone varchar(20) NOT NULL,
    role varchar(20) NOT NULL,
    is_active boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS movies (
    id serial PRIMARY KEY,
    title varchar(200) NOT NULL,
    genre varchar(100),
    duration integer,
    rating varchar(10),
    price double precision NOT NULL,
    available_tickets integer NOT NULL,
    max_capacity integer NOT NULL,
    poster_url varchar(1000),
    is_active boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS concession_items (
    id serial PRIMARY KEY,
    code varchar(20) NOT NULL UNIQUE,
    category varchar(40) NOT NULL,
    name varchar(100) NOT NULL,
    description varchar(255) NOT NULL,
    price integer NOT NULL CONSTRAINT ck_concession_items_price CHECK (price > 0),
    sort_order integer NOT NULL,
    is_active boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS purchases (
    id serial PRIMARY KEY,
    user_id integer NOT NULL REFERENCES users (id),
    movie_id integer NOT NULL REFERENCES movies (id),
    quantity integer NOT NULL,
    total_amount double precision NOT NULL,
    payment_info json,
    status purchasestatus NOT NULL,
    show_date date,
    show_time varchar(10),
    showtime_id integer,
    idempotency_key varchar(64),
    is_active boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE purchases ADD COLUMN IF NOT EXISTS idempotency_key varchar(64);

CREATE TABLE IF NOT EXISTS purchase_lines (
    id serial PRIMARY KEY,
    purchase_id integer NOT NULL REFERENCES purchases (id),
    kind purchaselinekind NOT NULL,
    code varchar(20) NOT NULL,
    description varchar(150) NOT NULL,
    unit_price integer NOT NULL CONSTRAINT ck_purchase_lines_unit_price CHECK (unit_price >= 0),
    quantity integer NOT NULL CONSTRAINT ck_purchase_lines_quantity CHECK (quantity > 0),
    line_total integer NOT NULL,
    is_active boolean NOT NULL,
    CONSTRAINT ck_purchase_lines_total CHECK (line_total = unit_price * quantity),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS tickets (
    id serial PRIMARY KEY,
    purchase_id integer NOT NULL REFERENCES purchases (id),
    ticket_code varchar(20) NOT NULL,
    seat_number varchar(20) NOT NULL,
    status ticketstatus NOT NULL,
    showtime_id integer,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS booking_outbox (
    id bigserial PRIMARY KEY,
    topic varchar(120) NOT NULL,
    payload json NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz
);
-- La traza de quien generó el evento (traceparent): sale como encabezado de Kafka y el consumidor la continúa.
ALTER TABLE booking_outbox ADD COLUMN IF NOT EXISTS trace_context json;

CREATE INDEX IF NOT EXISTS ix_booking_outbox_pending ON booking_outbox (id) WHERE published_at IS NULL;
CREATE INDEX IF NOT EXISTS ix_purchase_lines_purchase_id ON purchase_lines (purchase_id);
CREATE INDEX IF NOT EXISTS ix_purchases_movie_id ON purchases (movie_id);
CREATE INDEX IF NOT EXISTS ix_purchases_showtime_id ON purchases (showtime_id);
CREATE INDEX IF NOT EXISTS ix_purchases_status ON purchases (status);
CREATE INDEX IF NOT EXISTS ix_purchases_user_id ON purchases (user_id);
CREATE INDEX IF NOT EXISTS ix_tickets_purchase_id ON tickets (purchase_id);
CREATE INDEX IF NOT EXISTS ix_tickets_showtime_id ON tickets (showtime_id);
CREATE INDEX IF NOT EXISTS ix_tickets_status ON tickets (status);
CREATE UNIQUE INDEX IF NOT EXISTS ix_tickets_ticket_code ON tickets (ticket_code);
CREATE UNIQUE INDEX IF NOT EXISTS ux_purchases_idempotency_key ON purchases (user_id, idempotency_key);
-- Una silla no se vende dos veces. Las reembolsadas se pueden volver a vender.
CREATE UNIQUE INDEX IF NOT EXISTS ix_ticket_showtime_seat ON tickets (showtime_id, seat_number)
    WHERE showtime_id IS NOT NULL AND status <> 'CANCELLED';

INSERT INTO concession_items (code, category, name, description, price, sort_order, is_active) VALUES
    ('f1', 'Confitería', 'Combo Fan Junior', '1 Caja crispetas de sal 55 g + 1 Gaseosa pequeña 640 ml', 19900, 0, true),
    ('f2', 'Confitería', 'Combo Fan', '1 Crispeta pequeña de sal 100 g + 1 Gaseosa mediana 960 ml', 24900, 1, true),
    ('f3', 'Confitería', 'Combo Pro', '1 Crispeta de sal 100 gr + 1 Gaseosa mediana 960 ml + 1 Perro caliente o sandwich', 39900, 2, true),
    ('f4', 'Confitería', 'Combo Deli', '1 Crispeta pequeña 100 g + 1 Gaseosa mediana 960 ml + 1 Queso cheddar + 1 galleta', 29900, 3, true),
    ('f5', 'Confitería', 'Combo Fan Para Dos', '1 Crispeta grande de sal 150 g + 2 Gaseosas medianas 960 ml', 43900, 4, true),
    ('f6', 'Confitería', 'Combo Pro Para Dos', '1 Crispeta mediana de sal 120 g + 2 Gaseosas medianas 960 ml + 2 Perros calientes o sandwich', 62900, 5, true),
    ('f7', 'Confitería', 'Crispeta Sal Grande 150 g', '', 26900, 6, true),
    ('f8', 'Confitería', 'Crispeta Sal Mediana 120 g', '', 24900, 7, true),
    ('f9', 'Confitería', 'Adición Completa Caramelo', 'Esta adición no incluye las crispetas', 4700, 8, true),
    ('f10', 'Confitería', 'Adición Media Caramelo', 'Esta adición no incluye las crispetas', 3700, 9, true),
    ('f11', 'Confitería', 'Porción Queso Cheddar 100 g', '', 9500, 10, true),
    ('f12', 'Confitería', 'Nachos Con Queso Cheddar', '', 17900, 11, true),
    ('s1', 'Sushi', 'Roll California (8 piezas)', 'Pepino, aguacate, cangrejo y sésamo', 32900, 12, true),
    ('s2', 'Sushi', 'Roll Spicy Tuna (8 piezas)', 'Atún, espinaca, aguacate, salsa picante', 36900, 13, true),
    ('s3', 'Sushi', 'Sashimi Mix (12 piezas)', 'Salmón, atún y pescado blanco', 48900, 14, true),
    ('s4', 'Sushi', 'Combo Sushi Dúo', '2 rolls a elección + 2 gaseosas', 64900, 15, true),
    ('c1', 'Cinepolitana', 'Pizza Personal Queso', 'Base de tomate, mozzarella', 22900, 16, true),
    ('c2', 'Cinepolitana', 'Pizza Personal Pepperoni', 'Base de tomate, mozzarella, pepperoni', 26900, 17, true),
    ('c3', 'Cinepolitana', 'Perro Caliente', 'Salchicha, papas de palillo, salsas', 14900, 18, true),
    ('c4', 'Cinepolitana', 'Sandwich Especial', 'Jamón, queso, lechuga, tomate', 18900, 19, true),
    ('jv1', 'Juan Valdez', 'Café Americano', 'Taza 250 ml', 7900, 20, true),
    ('jv2', 'Juan Valdez', 'Cappuccino', 'Espresso + leche espumada', 9900, 21, true),
    ('jv3', 'Juan Valdez', 'Latte Vainilla', 'Espresso + leche + sirope de vainilla', 10900, 22, true),
    ('jv4', 'Juan Valdez', 'Brownie Choco', 'Con chips de chocolate', 8500, 23, true)
ON CONFLICT (code) DO NOTHING;
