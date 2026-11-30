-- Usuarios de la aplicacion. Dos roles: COORDINADOR (crea y lanza) y REPARTIDOR (ve su ruta).
-- Un repartidor esta ligado a una furgoneta, que es la ruta que ve; si se borra la furgoneta, el usuario sigue
-- existiendo pero sin ruta asignada.
CREATE TABLE app_user (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    username      text        NOT NULL,
    password_hash text        NOT NULL,
    role          text        NOT NULL CHECK (role IN ('COORDINADOR', 'REPARTIDOR')),
    vehicle_id    uuid        REFERENCES vehicle (id) ON DELETE SET NULL,
    created_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT app_user_username_lowercase CHECK (username = lower(username)),
    CONSTRAINT app_user_vehicle_only_for_drivers CHECK (role = 'REPARTIDOR' OR vehicle_id IS NULL)
);

-- El nombre de usuario es unico (sin distinguir mayusculas: se guarda siempre en minusculas) y una furgoneta
-- tiene como mucho un repartidor.
CREATE UNIQUE INDEX uq_app_user_username ON app_user (username);
CREATE UNIQUE INDEX uq_app_user_vehicle ON app_user (vehicle_id) WHERE vehicle_id IS NOT NULL;
