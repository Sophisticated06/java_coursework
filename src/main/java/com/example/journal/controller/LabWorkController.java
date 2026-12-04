package com.example.journal.controller;

import java.sql.SQLException;
import java.util.List;

import com.example.journal.dao.LabWorkDao;
import com.example.journal.model.LabWork;

public class LabWorkController {

    private final LabWorkDao labWorkDao;

    public LabWorkController(LabWorkDao labWorkDao) {
        this.labWorkDao = labWorkDao;
    }

    public void addLabWork(String title, int grade, boolean isAttended, Long studentId) throws SQLException {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Название лабораторной работы не может быть пустым");
        }
        if (studentId == null || studentId <= 0) {
            throw new IllegalArgumentException("Некорректный идентификатор студента");
        }
        if (grade < 0 || grade > 5) {
            throw new IllegalArgumentException("Оценка должна быть в диапазоне от 0 до 5");
        }

        LabWork labWork = new LabWork(title.trim(), grade, isAttended, studentId);
        labWorkDao.save(labWork);
    }

    public List<LabWork> getLabWorksByStudentId(Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new IllegalArgumentException("Некорректный идентификатор студента");
        }
        return labWorkDao.findByStudentId(studentId);
    }
}