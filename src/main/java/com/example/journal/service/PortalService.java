package com.example.journal.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import javax.sql.DataSource;

public class PortalService {
    private final DataSource dataSource;

    public PortalService(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public long createAssignment(
            long groupId,
            String workType,
            int workNumber,
            String title,
            String checkMode,
            String attachmentName,
            String attachmentBase64
    ) throws SQLException {
        String normalizedMode = normalizeCheckMode(checkMode);
        String sql = """
                INSERT INTO assignments
                    (group_id, work_type, work_number, title, check_mode, split_theory_practice, attachment_name, attachment_base64)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, groupId);
            ps.setString(2, workType);
            ps.setInt(3, workNumber);
            ps.setString(4, title);
            ps.setString(5, normalizedMode);
            ps.setInt(6, "BOTH".equals(normalizedMode) ? 1 : 0);
            ps.setString(7, attachmentName);
            ps.setString(8, attachmentBase64);
            ps.executeUpdate();

            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        }
        throw new SQLException("Не удалось получить ID созданной работы");
    }

    public void deleteAssignment(long assignmentId) throws SQLException {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psMarks = conn.prepareStatement(
                        "DELETE FROM assignment_marks WHERE assignment_id = ?")) {
                    psMarks.setLong(1, assignmentId);
                    psMarks.executeUpdate();
                }
                try (PreparedStatement psWork = conn.prepareStatement(
                        "DELETE FROM assignments WHERE id = ?")) {
                    psWork.setLong(1, assignmentId);
                    int affected = psWork.executeUpdate();
                    if (affected == 0) {
                        throw new SQLException("Работа с ID " + assignmentId + " не найдена");
                    }
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public void markAttendanceForSession(long sessionId, long studentId) throws SQLException {
        String sql = """
                INSERT INTO session_attendance (session_id, student_id, present)
                VALUES (?, ?, 1)
                ON CONFLICT(session_id, student_id) DO UPDATE SET present = 1
                """;
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, sessionId);
            ps.setLong(2, studentId);
            ps.executeUpdate();
        }
    }

    private String normalizeCheckMode(String checkMode) {
        if (checkMode == null || checkMode.isBlank()) {
            return "BOTH";
        }
        return switch (checkMode.trim().toUpperCase()) {
            case "THEORY_ONLY", "THEORY" -> "THEORY_ONLY";
            case "PRACTICE_ONLY", "PRACTICE" -> "PRACTICE_ONLY";
            default -> "BOTH";
        };
    }
}