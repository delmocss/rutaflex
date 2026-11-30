package com.rutaflex.api.auth;

/** COORDINADOR crea datos y lanza optimizaciones; REPARTIDOR solo ve su ruta. */
public enum Role {
    COORDINADOR, REPARTIDOR;

    /** El nombre que usa Spring Security para las autoridades. */
    public String authority() {
        return "ROLE_" + name();
    }
}
