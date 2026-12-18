package com.tx.report;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.system.CapturedOutput;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static com.tx.report.run.ExitCode.INVALID;
import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.TEMPORARY_FAILURE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A data source that logs in with a user name and password instead of integrated security. */
class DatabaseLoginTest extends EngineFixture {

    private static final String USER = "reader";
    private static final String PASSWORD = "Secret-Pw-4711";
    /** Where the password comes from, as on a server. Spring reads system properties like environment variables. */
    private static final String PASSWORD_VARIABLE = "POLICY_DB_PASSWORD";
    private static final String FROM_VARIABLE = "${" + PASSWORD_VARIABLE + "}";
    private static final String SQL_SERVER = "jdbc:sqlserver://db;databaseName=policy";

    @BeforeEach
    void createUser() throws Exception {
        execute("CREATE USER " + USER + " PASSWORD '" + PASSWORD + "'");
        execute("GRANT SELECT ON premium TO " + USER);
        execute("GRANT SELECT ON surcharge TO " + USER);
    }

    @AfterEach
    void clearPassword() {
        System.clearProperty(PASSWORD_VARIABLE);
    }

    @Test
    void aDataSourceLogsInWithItsUserAndThePasswordFromAVariable(CapturedOutput console) throws Exception {
        login(USER, FROM_VARIABLE);
        System.setProperty(PASSWORD_VARIABLE, PASSWORD);
        assertExit(SUCCESS, runAll7(), console.getAll());
        assertOut(console, "user " + USER);
        assertEquals(List.of(ALL7_FILE), reports());
        assertPasswordIsNotShown(console);
    }

    @Test
    void theCheckLogsInToo(CapturedOutput console) throws Exception {
        login(USER, FROM_VARIABLE);
        System.setProperty(PASSWORD_VARIABLE, PASSWORD);
        assertExit(SUCCESS, checkConfig(), console.getAll());
        assertPasswordIsNotShown(console);
    }

    @Test
    void aWrongPasswordFailsWithoutShowingIt(CapturedOutput console) throws Exception {
        String wrong = PASSWORD + "-wrong";
        login(USER, wrong);
        // A refused login is retried until the connection timeout: the shortest allowed keeps the test quick.
        appendSettings("""
                  database:
                    connection-timeout: 1s
                """);
        assertExit(TEMPORARY_FAILURE, runAll7(), console.getAll());
        assertFalse(console.getAll().contains(wrong), "the password must not be printed");
        assertFalse(log().toString().contains(wrong), "the password must not be logged");
        assertNoReport();
    }

    @Test
    void aMissingVariableStopsTheEngine(CapturedOutput console) throws Exception {
        login(USER, FROM_VARIABLE);
        assertExit(INVALID, runAll7(), console.getAll());
        assertConsole(console, "report.datasources." + POLICY_DB + ".password uses the variable " + PASSWORD_VARIABLE
                + ", which is not set");
    }

    @Test
    void aUserNeedsAPassword(CapturedOutput console) throws Exception {
        login(USER, "");
        assertExit(INVALID, runAll7(), console.getAll());
        assertConsole(console, "report.datasources." + POLICY_DB + ": set both username and password, or neither");
    }

    @Test
    void aLoginAndIntegratedSecurityAreNotBoth() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> settingsWith(new EngineSettings.Database(SQL_SERVER + ";integratedSecurity=true", USER, PASSWORD)));
        assertTrue(refused.getMessage().contains("not both"), refused.getMessage());
    }

    @Test
    void aPasswordInTheAddressPointsToThePasswordSetting() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> settingsWith(new EngineSettings.Database(SQL_SERVER + ";password=" + PASSWORD, null, null)));
        assertTrue(refused.getMessage().endsWith("use report.datasources." + POLICY_DB + ".password"), refused.getMessage());
        assertFalse(refused.getMessage().contains(PASSWORD));
    }

    @Test
    void printedSettingsHideThePassword() {
        String printed = settingsWith(new EngineSettings.Database(SQL_SERVER, USER, PASSWORD)).toString();
        assertTrue(printed.contains(USER), printed);
        assertFalse(printed.contains(PASSWORD), printed);
    }

    /** Returns settings with only this database. */
    private static EngineSettings settingsWith(EngineSettings.Database database) {
        return new EngineSettings(TestSettings.ENVIRONMENT, null, Map.of(POLICY_DB, database), Map.of(), List.of(), Map.of(),
                TestSettings.DATABASE, Map.of());
    }

    /** Asserts that the password is neither on the console nor in the log. */
    private void assertPasswordIsNotShown(CapturedOutput console) throws IOException {
        assertFalse(console.getAll().contains(PASSWORD), "the password must not be printed");
        assertFalse(log().toString().contains(PASSWORD), "the password must not be logged");
    }
}
