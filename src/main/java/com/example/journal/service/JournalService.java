package com.example.journal.service;

import java.sql.SQLException;
import java.util.List;

import com.example.journal.dao.AttendanceDao;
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
}