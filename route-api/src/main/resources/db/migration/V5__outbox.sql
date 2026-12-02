-- Patron outbox: el mensaje a publicar se guarda en la MISMA transaccion que el cambio que lo origina, y un
-- proceso aparte (OutboxRelay) lo entrega a Kafka. Asi no puede haber un trabajo guardado sin mensaje ni al reves.
CREATE TABLE outbox_event (
    id          BIGSERIAL PRIMARY KEY,
    topic       TEXT        NOT NULL,
    message_key TEXT        NOT NULL,
    payload     TEXT        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    attempts    INTEGER     NOT NULL DEFAULT 0,
    last_error  TEXT,
    sent_at     TIMESTAMPTZ
);

-- Pendientes (lo que lee el relay en cada vuelta) y enviados (lo que borra la limpieza), cada uno con su indice
-- parcial para que ninguna de las dos consultas recorra la tabla entera.
CREATE INDEX outbox_event_pending ON outbox_event (id) WHERE sent_at IS NULL;
CREATE INDEX outbox_event_sent ON outbox_event (sent_at) WHERE sent_at IS NOT NULL;
