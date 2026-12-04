package com.example.journal.service;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.journal.dao.AttendanceDao;
import com.example.journal.dao.StudentDao;
import com.example.journal.model.AttendanceMark;
import com.example.journal.model.Student;

public class AttendanceService {

    public enum ScanStatus {
        MARKED_PRESENT,
        DUPLICATE_IGNORED,
        UNBOUND_CARD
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
        String cardId = normalizeCardId(rawCardId);
        Optional<Student> studentOpt = studentDao.findByCardId(cardId);

        if (studentOpt.isEmpty()) {
            return new ScanResult(
                    ScanStatus.UNBOUND_CARD,
                    cardId,
                    null,
                    null,
                    "Карта '" + cardId + "' ещё не привязана ни к одному студенту."
            );
        }

        Student student = studentOpt.get();
        if (isRecentDuplicate(cardId)) {
            return new ScanResult(
                    ScanStatus.DUPLICATE_IGNORED,
                    cardId,
                    student,
                    null,
                    "Повторное считывание карты '" + cardId + "' проигнорировано (антидребезг " + DEBOUNCE_SECONDS + " сек)."
            );
        }

        AttendanceMark mark = new AttendanceMark(student.getId(), cardId, labWorkId, true);
        attendanceDao.save(mark);

        return new ScanResult(
                ScanStatus.MARKED_PRESENT,
                cardId,
                student,
                mark,
                "Отмечен приход студента: " + student.getFullName() + " (" + student.getGroupName() + ")"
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
            throw new IllegalArgumentException("Карта '" + cardId + "' уже привязана к другому студенту: "
                    + existingOwner.get().getFullName());
        }

        studentDao.updateCardId(studentId, cardId);
        student.setCardId(cardId);

        AttendanceMark mark = new AttendanceMark(student.getId(), cardId, labWorkId, true);
        attendanceDao.save(mark);

        return new ScanResult(
                ScanStatus.MARKED_PRESENT,
                cardId,
                student,
                mark,
                "Карта '" + cardId + "' привязана к студенту " + student.getFullName() + ", приход отмечен."
        );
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