package dev.aftersales;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"aftersales.assistant.mode=off", "AFTERSALES_DEMO_PASSWORD=local-integration-test-only"})
@ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "AFTERSALES_DB_TEST", matches = "1")
class DatabaseSmokeTest {
    @Autowired
    private SmokeMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void queriesActualMysqlAndRollsBackAnInsert() {
        assertThat(mapper.version()).startsWith("8.");
        assertThat(mapper.currentDatabase()).isEqualTo("aftersales_test");
        jdbc.execute("CREATE TABLE IF NOT EXISTS smoke_probe (id VARCHAR(36) PRIMARY KEY) ENGINE=InnoDB");
        String probeId = UUID.randomUUID().toString();

        transactions.executeWithoutResult(status -> {
            assertThat(mapper.insertProbe(probeId)).isEqualTo(1);
            assertThat(mapper.countProbe(probeId)).isEqualTo(1);
            status.setRollbackOnly();
        });

        assertThat(mapper.countProbe(probeId)).isZero();
    }
}
