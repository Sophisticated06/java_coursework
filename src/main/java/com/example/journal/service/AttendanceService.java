package com.example.journal.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.journal.dao.AttendanceDao;
import com.example.journal.dao.DatabaseConnection;
import com.example.journal.dao.StudentDao;
import com.example.journal.model.AttendanceMark;
import com.example.journal.model.Student;

public class AttendanceService {

    public enum ScanStatus {
        MARKED_PRESENT,
        DUPLICATE_IGNORED,
        UNBOUND_CARD,
        FIRST_SCAN_ADDED
    }

    public record ScanResult(
            ScanStatus status,
            String cardId,
            Student student,
            AttendanceMark mark,
            String message
    ) {}

    private static final long DEBOUNCE_SECONDS = 3;

    private final StudentDao studentDao;
    private final AttendanceDao attendanceDao;

    public AttendanceService(StudentDao studentDao, AttendanceDao attendanceDao) {
        this.studentDao = studentDao;
        this.attendanceDao = attendanceDao;
    }

    public ScanResult processCardScan(String rawCardId, Long labWorkId) throws SQLException {
        return processCardScan(rawCardId, labWorkId, null);
    }

    public ScanResult processCardScan(String rawCardId, Long labWorkId, Long targetStudentIdForBinding) throws SQLException {
        String cardId = normalizeCardId(rawCardId);

        if (targetStudentIdForBinding != null && targetStudentIdForBinding > 0) {
            return bindCardAndMarkAttendance(targetStudentIdForBinding, cardId, labWorkId);
        }

        Optional<Student> studentOpt = studentDao.findByCardId(cardId);
        if (studentOpt.isEmpty()) {
            return new ScanResult(
                    ScanStatus.UNBOUND_CARD,
                    cardId,
                    null,
                    null,
                    "Карта " + cardId + " не привязана ни к одному ученику. Откройте карточку ученика и привяжите карту."
            );
        }

        Student student = studentOpt.get();
        if (isRecentDuplicate(cardId)) {
            return new ScanResult(
                    ScanStatus.DUPLICATE_IGNORED,
                    cardId,
                    student,
                    null,
                    "Повторное считывание проигнорировано (антидребезг " + DEBOUNCE_SECONDS + " сек)."
            );
        }

        AttendanceMark mark = new AttendanceMark(student.getId(), cardId, labWorkId, true);
        attendanceDao.save(mark);

        return new ScanResult(
                ScanStatus.MARKED_PRESENT,
                cardId,
                student,
                mark,
                "Отмечен приход: " + student.getFullName()
        );
    }

    public ScanResult bindCardAndMarkAttendance(Long studentId, String rawCardId, Long labWorkId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new IllegalArgumentException("Некорректный ID студента");
        }
        String cardId = normalizeCardId(rawCardId);

        Student student = studentDao.findById(studentId)
                .orElseThrow(() -> new IllegalArgumentException("Студент с ID " + studentId + " не найден"));

        Optional<Student> existingOwner = studentDao.findByCardId(cardId);
        if (existingOwner.isPresent() && !existingOwner.get().getId().equals(studentId)) {
            throw new IllegalArgumentException("Карта уже привязана к другому студенту: "
                    + existingOwner.get().getFullName());
        }

        studentDao.updateCardId(studentId, cardId);
        removePendingCard(cardId);
        student.setCardId(cardId);

        AttendanceMark mark = new AttendanceMark(student.getId(), cardId, labWorkId, true);
        attendanceDao.save(mark);

        return new ScanResult(
                ScanStatus.MARKED_PRESENT,
                cardId,
                student,
                mark,
                "Карта привязана к ученику " + student.getFullName()
        );
    }

    public void markAttendanceForSession(Long sessionId, Long studentId) throws SQLException {
        if (sessionId == null || sessionId <= 0) {
            throw new IllegalArgumentException("Некорректный ID занятия");
        }
        if (studentId == null || studentId <= 0) {
            throw new IllegalArgumentException("Некорректный ID студента");
        }
        String sql = """
                INSERT INTO session_attendance (session_id, student_id, present)
                VALUES (?, ?, 1)
                ON CONFLICT(session_id, student_id) DO UPDATE SET present = 1
                """;
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, sessionId);
            ps.setLong(2, studentId);
            ps.executeUpdate();
        }
    }

    public List<AttendanceMark> getMarksByStudentId(Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new IllegalArgumentException("Некорректный ID студента");
        }
        return attendanceDao.findByStudentId(studentId);
    }

    public List<AttendanceMark> getAllMarks() throws SQLException {
        return attendanceDao.findAll();
    }

    private void removePendingCard(String cardId) throws SQLException {
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM pending_cards WHERE card_id = ?")) {
            ps.setString(1, cardId);
            ps.executeUpdate();
        }
    }

    private boolean isRecentDuplicate(String cardId) throws SQLException {
        Optional<AttendanceMark> lastOpt = attendanceDao.findLastByCardId(cardId);
        if (lastOpt.isEmpty() || lastOpt.get().getMarkedAt() == null) {
            return false;
        }
        try {
            Instant lastTime = Instant.parse(lastOpt.get().getMarkedAt());
            long seconds = Duration.between(lastTime, Instant.now()).getSeconds();
            return seconds >= 0 && seconds < DEBOUNCE_SECONDS;
        } catch (Exception ignored) {
            return false;
        }
    }

    private String normalizeCardId(String rawCardId) {
        if (rawCardId == null || rawCardId.isBlank()) {
            throw new IllegalArgumentException("Номер карты не может быть пустым");
        }
        return rawCardId.trim();
    }
}