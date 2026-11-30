package com.rutaflex.api.common;

import java.util.UUID;

public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }

    public NotFoundException(String resource, UUID id) {
        super(resource + " " + id + " not found");
    }
}
