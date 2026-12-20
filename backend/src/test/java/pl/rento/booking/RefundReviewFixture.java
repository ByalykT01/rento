package pl.rento.booking;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

final class RefundReviewFixture {
    private RefundReviewFixture() {}

    static int resume(JdbcClient jdbc, UUID booking, String action) throws IOException {
        // Execute the same CTE used by psql, binding its variables through JDBC.
        String script = Files.readString(Path.of("..", "ops", "refund-resume.sql"));
        String sql = script.substring(script.indexOf("WITH reviewed"), script.indexOf("RETURNING r.booking_id"));
        sql = sql.replace(":'booking_id'::uuid", "CAST(:bookingId AS uuid)")
                .replace(":'operator_name'", ":operator").replace(":'evidence'", ":evidence").replace(":'action'", ":action");
        return jdbc.sql(sql).param("bookingId", booking).param("operator", "test-operator")
                .param("evidence", "Provider order history checked").param("action", action).update();
    }
}
