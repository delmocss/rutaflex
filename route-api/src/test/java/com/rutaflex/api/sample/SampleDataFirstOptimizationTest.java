package com.rutaflex.api.sample;

import static org.assertj.core.api.Assertions.assertThat;

import com.rutaflex.api.AbstractApiTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** Con {@code optimize-on-start}, la demo arranca con una primera optimizacion ya pedida (para que «Mi ruta» tenga contenido). */
@TestPropertySource(properties = {
        "rutaflex.sample-data.enabled=true",
        "rutaflex.sample-data.delivery-date=2026-12-14",
        "rutaflex.sample-data.optimize-on-start=true"})
class SampleDataFirstOptimizationTest extends AbstractApiTest {

    @Autowired
    SampleDataSeeder seeder;

    @Test
    void seedingAnEmptyDatabaseAlsoRequestsTheFirstOptimization() {
        seeder.run(null);

        List<String> jobs = jdbc.queryForList(
                "SELECT status FROM optimization_job WHERE delivery_date = '2026-12-14'", String.class);
        assertThat(jobs).hasSize(1);
        assertThat(jobs.get(0)).isIn("QUEUED", "RUNNING");
    }

    @Test
    void aDatabaseThatAlreadyHasDataIsLeftAlone() {
        seeder.run(null);
        seeder.run(null);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM optimization_job", Integer.class)).isEqualTo(1);
    }
}
