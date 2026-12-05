package io.github.gurmilansdev.bankingsim;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.output.MigrateResult;
import org.flywaydb.core.api.output.ValidateResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import io.github.gurmilansdev.bankingsim.support.IntegrationTest;
import io.github.gurmilansdev.bankingsim.support.TestDatabase;

/**
 * The schema produced by the Flyway migrations, checked on the PostgreSQL catalogs.
 *
 * <p>The test database is created empty for every run (a new container, never reused), and the
 * application context migrates it at startup exactly as in production: these tests check the
 * result of that migration. Flyway is inspected through its public API only.
 */
@IntegrationTest
class MigrationsIT {

    private static final List<String> MODULE_SCHEMAS =
            List.of("analytics", "audit", "identity", "ledger", "notifications", "platform");
    private static final String HISTORY_SCHEMA = "flyway";

    // Application schemas: everything except PostgreSQL's own catalogs.
    private static final String APPLICATION_SCHEMAS_SQL = """
            SELECT nspname, pg_get_userbyid(nspowner)
            FROM pg_namespace
            WHERE nspname !~ '^pg_' AND nspname <> 'information_schema'
            ORDER BY nspname
            """;

    @Autowired
    private Flyway flyway;

    @Autowired
    private TestDatabase database;

    @Test
    void createsExactlyTheModuleSchemasAndTheHistorySchema() throws SQLException {
        Map<String, String> owners = schemaOwners();

        List<String> expected = new ArrayList<>(MODULE_SCHEMAS);
        expected.add(HISTORY_SCHEMA);
        expected.add("public"); // created by PostgreSQL with every database
        assertThat(owners.keySet()).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void theOwnerOwnsTheDatabaseAndEveryApplicationSchema() throws SQLException {
        Map<String, String> owners = schemaOwners();
        for (String schema : MODULE_SCHEMAS) {
            assertThat(owners.get(schema)).as("owner of schema %s", schema).isEqualTo(TestDatabase.OWNER);
        }
        assertThat(owners.get(HISTORY_SCHEMA)).as("owner of schema %s", HISTORY_SCHEMA).isEqualTo(TestDatabase.OWNER);

        try (Connection owner = database.connectAsOwner()) {
            assertThat(singleValue(owner, "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()"))
                    .isEqualTo(TestDatabase.OWNER);
        }
    }

    @Test
    void flywayMigratesAsTheOwner() throws SQLException {
        // The DataSource Spring Boot built for Flyway (same URL as the application, other user).
        try (Connection migration = flyway.getConfiguration().getDataSource().getConnection()) {
            assertThat(singleValue(migration, "SELECT current_user")).isEqualTo(TestDatabase.OWNER);
        }
        assertThat(migrations(flyway.info().applied()))
                .isNotEmpty()
                .extracting(MigrationInfo::getInstalledBy)
                .containsOnly(TestDatabase.OWNER);
    }

    @Test
    void migratesTheEmptyDatabaseUpToTheLastScriptOnTheClasspath() throws IOException, SQLException {
        List<String> scriptVersions = scriptVersionsOnTheClasspath();
        assertThat(scriptVersions).isNotEmpty().doesNotHaveDuplicates();

        List<MigrationInfo> migrations = migrations(flyway.info().all());
        // SUCCESS excludes pending, failed, ignored, out-of-order and "missing" (applied, file gone).
        assertThat(migrations).allSatisfy(migration ->
                assertThat(migration.getState()).as(migration.getScript()).isEqualTo(MigrationState.SUCCESS));
        // A baseline would mean Flyway was told to start from a database that already had a schema.
        assertThat(migrations).noneMatch(migration -> migration.getType().isBaseline());
        assertThat(migrations)
                .extracting(migration -> migration.getVersion().getVersion())
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(scriptVersions);

        // The same property read straight from the history table: no version recorded twice.
        try (Connection owner = database.connectAsOwner()) {
            assertThat(column(owner, """
                    SELECT version FROM flyway.flyway_schema_history
                    WHERE version IS NOT NULL
                    GROUP BY version HAVING count(*) > 1
                    """)).isEmpty();
        }
    }

    @Test
    void theHistoryValidatesAgainstTheScriptsOnTheClasspath() {
        ValidateResult result = flyway.validateWithResult();

        assertThat(result.invalidMigrations).isEmpty();
        assertThat(result.validationSuccessful).isTrue();
    }

    @Test
    void migratingAgainAppliesNothing() throws SQLException {
        int rowsBefore = historyRows();

        MigrateResult result = flyway.migrate();

        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isZero();
        assertThat(historyRows()).isEqualTo(rowsBefore);
    }

    // Real migrations only: excludes Flyway's synthetic entries, such as the record of the schema it created.
    private static List<MigrationInfo> migrations(MigrationInfo[] infos) {
        return Arrays.stream(infos).filter(info -> !info.getType().isSynthetic()).toList();
    }

    // Versions from the file names (V1__create_schemas.sql -> "1", V1_2__x.sql -> "1.2").
    private static List<String> scriptVersionsOnTheClasspath() throws IOException {
        Resource[] scripts = new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/V*__*.sql");
        return Arrays.stream(scripts)
                .map(Resource::getFilename)
                .map(name -> name.substring(1, name.indexOf("__")).replace('_', '.'))
                .toList();
    }

    private Map<String, String> schemaOwners() throws SQLException {
        Map<String, String> owners = new LinkedHashMap<>();
        try (Connection owner = database.connectAsOwner();
             Statement statement = owner.createStatement();
             ResultSet rows = statement.executeQuery(APPLICATION_SCHEMAS_SQL)) {
            while (rows.next()) {
                owners.put(rows.getString(1), rows.getString(2));
            }
        }
        return owners;
    }

    private int historyRows() throws SQLException {
        try (Connection owner = database.connectAsOwner()) {
            return Integer.parseInt(singleValue(owner, "SELECT count(*) FROM flyway.flyway_schema_history"));
        }
    }

    private static String singleValue(Connection connection, String sql) throws SQLException {
        List<String> values = column(connection, sql);
        assertThat(values).as(sql).hasSize(1);
        return values.getFirst();
    }

    private static List<String> column(Connection connection, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                values.add(rows.getString(1));
            }
        }
        return values;
    }
}
