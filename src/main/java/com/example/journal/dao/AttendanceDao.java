package com.example.journal.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.example.journal.model.AttendanceMark;

public class AttendanceDao {

    public void save(AttendanceMark mark) throws SQLException {
        String sql = """
                INSERT INTO attendance_marks (student_id, card_id, lab_work_id, present, marked_at)
                VALUES (?, ?, ?, ?, ?)
                """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setLong(1, mark.getStudentId());
            statement.setString(2, mark.getCardId());
            if (mark.getLabWorkId() != null) {
                statement.setLong(3, mark.getLabWorkId());
            } else {
                statement.setNull(3, Types.INTEGER);
            }
            statement.setBoolean(4, mark.isPresent());
            statement.setString(5, mark.getMarkedAt());

            statement.executeUpdate();
        }
    }

    public Optional<AttendanceMark> findLastByCardId(String cardId) throws SQLException {
        String sql = """
                SELECT id, student_id, card_id, lab_work_id, present, marked_at
                FROM attendance_marks
                WHERE card_id = ?
                ORDER BY id DESC
                LIMIT 1
                """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setString(1, cardId);
            try (ResultSet rs = statement.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
            }
        }
        return Optional.empty();
    }

    public List<AttendanceMark> findByStudentId(Long studentId) throws SQLException {
        List<AttendanceMark> result = new ArrayList<>();
        String sql = """
                SELECT id, student_id, card_id, lab_work_id, present, marked_at
                FROM attendance_marks
                WHERE student_id = ?
                ORDER BY id DESC
                """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setLong(1, studentId);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.add(mapRow(rs));
                }
            }
        }
        return result;
    }

    public List<AttendanceMark> findAll() throws SQLException {
        List<AttendanceMark> result = new ArrayList<>();
        String sql = """
                SELECT id, student_id, card_id, lab_work_id, present, marked_at
                FROM attendance_marks
                ORDER BY id DESC
                """;

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rs = statement.executeQuery()) {

            while (rs.next()) {
                result.add(mapRow(rs));
            }
        }
        return result;
    }

    private AttendanceMark mapRow(ResultSet rs) throws SQLException {
        Long id = rs.getLong("id");
        Long studentId = rs.getLong("student_id");
        String cardId = rs.getString("card_id");
        long labRaw = rs.getLong("lab_work_id");
        Long labWorkId = rs.wasNull() ? null : labRaw;
        boolean present = rs.getBoolean("present");
        String markedAt = rs.getString("marked_at");
        return new AttendanceMark(id, studentId, cardId, labWorkId, present, markedAt);
    }
}