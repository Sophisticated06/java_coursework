package com.example.journal.dao;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import com.example.journal.config.ConfigLoader;

public class DatabaseConnection {

    private static volatile boolean schemaInitialized = false;

    private DatabaseConnection() {
    }

    public static Connection getConnection() throws SQLException {
        initializeSchema();
        return openRawConnection();
    }

    private static Connection openRawConnection() throws SQLException {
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

            try (Connection connection = openRawConnection();
                 Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON;");
                statement.execute(createStudentsTable);
                statement.execute(createLabWorksTable);
                statement.execute(createAttendanceMarksTable);
                schemaInitialized = true;
            }
        }
    }
}