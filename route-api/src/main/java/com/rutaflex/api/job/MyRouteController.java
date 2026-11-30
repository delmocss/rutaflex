package com.rutaflex.api.job;

import com.rutaflex.api.auth.AppUser;
import com.rutaflex.api.auth.UserService;
import com.rutaflex.api.common.ConflictException;
import com.rutaflex.api.common.NotFoundException;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** La ruta del repartidor que ha iniciado sesión: solo la de su furgoneta, nunca la de otras. */
@RestController
class MyRouteController {

    private final UserService users;
    private final OptimizationJobService jobs;

    MyRouteController(UserService users, OptimizationJobService jobs) {
        this.users = users;
        this.jobs = jobs;
    }

    @GetMapping("/api/me/route")
    DriverRoute myRoute(JwtAuthenticationToken authentication,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        UUID userId = UUID.fromString(authentication.getToken().getSubject());
        AppUser user = users.find(userId).orElseThrow(() -> new NotFoundException("User", userId));
        if (user.vehicleId() == null) {
            throw new ConflictException("No vehicle is assigned to your account");
        }
        return jobs.driverRoute(user.vehicleId(), date)
                .orElseThrow(() -> new NotFoundException("There is no route for your vehicle yet"));
    }
}
