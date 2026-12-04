package com.example.journal.dao;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import com.example.journal.config.ConfigLoader;

public class DatabaseConnection {

    private static volatile boolean schemaInitialized = false;
    private static volatile boolean driverLoaded = false;

    private DatabaseConnection() {
    }

    private static void ensureDriverLoaded() throws SQLException {
        if (driverLoaded) {
            return;
        }
        synchronized (DatabaseConnection.class) {
            if (driverLoaded) {
                return;
            }
            try {
                Class<?> driverClass = Class.forName("org.sqlite.JDBC");
                Object instance = driverClass.getDeclaredConstructor().newInstance();
                if (instance instanceof java.sql.Driver driver) {
                    try {
                        DriverManager.registerDriver(driver);
                    } catch (SQLException ignored) {
                        // Уже зарегистрирован через ServiceLoader
                    }
                }
                driverLoaded = true;
            } catch (ReflectiveOperationException e) {
                throw new SQLException("Не найден драйвер SQLite (org.sqlite.JDBC) в classpath", e);
            }
        }
    }

    public static Connection getConnection() throws SQLException {
        ensureDriverLoaded();
        initializeSchema();
        return openRawConnection();
    }

    private static Connection openRawConnection() throws SQLException {
        ensureDriverLoaded();
        String url = ConfigLoader.getProperty("db.url");
        if (url == null || url.isBlank()) {
            throw new SQLException("Не задан параметр db.url в config.properties");
        }
        return DriverManager.getConnection(url.trim());
    }

    public static void initializeSchema() throws SQLException {
        if (schemaInitialized) {
            return;
        }

        synchronized (DatabaseConnection.class) {
            if (schemaInitialized) {
                return;
            }

            String createStudentsTable = """
                    CREATE TABLE IF NOT EXISTS students (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        full_name TEXT NOT NULL,
                        group_name TEXT NOT NULL,
                        card_id TEXT UNIQUE
                    );
                    """;

            String createLabWorksTable = """
                    CREATE TABLE IF NOT EXISTS lab_works (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        title TEXT NOT NULL,
                        grade INTEGER NOT NULL,
                        is_attended INTEGER NOT NULL,
                        student_id INTEGER NOT NULL,
                        FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
                    );
                    """;

            String createAttendanceMarksTable = """
                    CREATE TABLE IF NOT EXISTS attendance_marks (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        student_id INTEGER NOT NULL,
                        card_id TEXT NOT NULL,
                        lab_work_id INTEGER,
                        present INTEGER NOT NULL DEFAULT 1,
                        marked_at TEXT NOT NULL,
                        FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
                        FOREIGN KEY (lab_work_id) REFERENCES lab_works(id) ON DELETE SET NULL
                    );
                    """;

            String createTeachersTable = """
                    CREATE TABLE IF NOT EXISTS teachers (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        login TEXT NOT NULL UNIQUE,
                        password_hash TEXT NOT NULL,
                        email TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    );
                    """;

            String createStudyGroupsTable = """
                    CREATE TABLE IF NOT EXISTS study_groups (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        teacher_id INTEGER NOT NULL,
                        name TEXT NOT NULL,
                        created_at TEXT NOT NULL,
                        FOREIGN KEY (teacher_id) REFERENCES teachers(id) ON DELETE CASCADE
                    );
                    """;

            String createClassSessionsTable = """
                    CREATE TABLE IF NOT EXISTS class_sessions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        group_id INTEGER NOT NULL,
                        session_date TEXT NOT NULL,
                        session_type TEXT NOT NULL,
                        title TEXT NOT NULL,
                        FOREIGN KEY (group_id) REFERENCES study_groups(id) ON DELETE CASCADE
                    );
                    """;

            String createSessionAttendanceTable = """
                    CREATE TABLE IF NOT EXISTS session_attendance (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        session_id INTEGER NOT NULL,
                        student_id INTEGER NOT NULL,
                        present INTEGER NOT NULL DEFAULT 0,
                        UNIQUE(session_id, student_id),
                        FOREIGN KEY (session_id) REFERENCES class_sessions(id) ON DELETE CASCADE,
                        FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
                    );
                    """;

            String createAssignmentsTable = """
                    CREATE TABLE IF NOT EXISTS assignments (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        group_id INTEGER NOT NULL,
                        work_type TEXT NOT NULL,
                        work_number INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        split_theory_practice INTEGER NOT NULL DEFAULT 0,
                        attachment_name TEXT,
                        attachment_base64 TEXT,
                        FOREIGN KEY (group_id) REFERENCES study_groups(id) ON DELETE CASCADE
                    );
                    """;

            String createAssignmentMarksTable = """
                    CREATE TABLE IF NOT EXISTS assignment_marks (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        assignment_id INTEGER NOT NULL,
                        student_id INTEGER NOT NULL,
                        theory_passed INTEGER NOT NULL DEFAULT 0,
                        practice_passed INTEGER NOT NULL DEFAULT 0,
                        grade INTEGER,
                        UNIQUE(assignment_id, student_id),
                        FOREIGN KEY (assignment_id) REFERENCES assignments(id) ON DELETE CASCADE,
                        FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
                    );
                    """;

            String createPendingCardsTable = """
                    CREATE TABLE IF NOT EXISTS pending_cards (
                        card_id TEXT PRIMARY KEY,
                        first_seen_at TEXT NOT NULL,
                        scan_count INTEGER NOT NULL DEFAULT 1
                    );
                    """;

            try (Connection connection = openRawConnection();
                 Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON;");
                statement.execute(createStudentsTable);
                statement.execute(createLabWorksTable);
                statement.execute(createAttendanceMarksTable);
                statement.execute(createTeachersTable);
                statement.execute(createStudyGroupsTable);
                statement.execute(createClassSessionsTable);
                statement.execute(createSessionAttendanceTable);
                statement.execute(createAssignmentsTable);
                statement.execute(createAssignmentMarksTable);
                statement.execute(createPendingCardsTable);
                ensureColumnExists(connection, "students", "group_id", "INTEGER");
                schemaInitialized = true;
            }
        }
    }

    private static void ensureColumnExists(Connection connection, String table, String column, String typeDef) {
        try (Statement st = connection.createStatement()) {
            st.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + typeDef);
        } catch (SQLException ignored) {
            // Колонка уже существует
        }
    }
}