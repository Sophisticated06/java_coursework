package com.example.journal.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import com.example.journal.dao.AttendanceDao;
import com.example.journal.dao.DatabaseConnection;
import com.example.journal.dao.LabWorkDao;
import com.example.journal.dao.StudentDao;
import com.example.journal.model.AttendanceMark;
import com.example.journal.model.LabWork;
import com.example.journal.model.Student;

public class JournalService {

    public record StudentSummary(
            Student student,
            double averageGrade,
            int labWorksCount,
            int attendedLabsCount,
            int attendanceMarksCount
    ) {}

    private final StudentDao studentDao;
    private final LabWorkDao labWorkDao;
    private final AttendanceDao attendanceDao;

    public JournalService(StudentDao studentDao, LabWorkDao labWorkDao, AttendanceDao attendanceDao) {
        this.studentDao = studentDao;
        this.labWorkDao = labWorkDao;
        this.attendanceDao = attendanceDao;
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
        String sql = "INSERT INTO assignments (group_id, work_type, work_number, title, check_mode, split_theory_practice, attachment_name, attachment_base64) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = DatabaseConnection.getConnection();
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
        try (Connection conn = DatabaseConnection.getConnection()) {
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

    public StudentSummary getStudentSummary(Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new IllegalArgumentException("Некорректный ID студента");
        }

        Student student = studentDao.findById(studentId)
                .orElseThrow(() -> new IllegalArgumentException("Студент с ID " + studentId + " не найден"));

        List<LabWork> labs = labWorkDao.findByStudentId(studentId);
        List<AttendanceMark> marks = attendanceDao.findByStudentId(studentId);

        double avgGrade = labs.isEmpty()
                ? 0.0
                : labs.stream().mapToInt(LabWork::getGrade).average().orElse(0.0);

        int attendedLabs = (int) labs.stream().filter(LabWork::isAttended).count();
        int presentMarks = (int) marks.stream().filter(AttendanceMark::isPresent).count();

        return new StudentSummary(
                student,
                Math.round(avgGrade * 100.0) / 100.0,
                labs.size(),
                attendedLabs,
                presentMarks
        );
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