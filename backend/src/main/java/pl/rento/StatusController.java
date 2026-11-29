package pl.rento;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StatusController {
    private final JdbcTemplate jdbc;

    StatusController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/status")
    Status status() {
        String postgisVersion = jdbc.queryForObject("SELECT postgis_version()", String.class);
        return new Status("ok", postgisVersion);
    }

    record Status(String status, String postgisVersion) {}
}
