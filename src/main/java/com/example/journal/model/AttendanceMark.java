package com.example.journal.model;

import java.time.Instant;

public class AttendanceMark {
    private Long id;
    private Long studentId;
    private String cardId;
    private Long labWorkId;
    private boolean present;
    private String markedAt;

    public AttendanceMark() {
    }

    public AttendanceMark(Long studentId, String cardId, Long labWorkId, boolean present) {
        this.studentId = studentId;
        this.cardId = cardId;
        this.labWorkId = labWorkId;
        this.present = present;
        this.markedAt = Instant.now().toString();
    }

    public AttendanceMark(Long id, Long studentId, String cardId, Long labWorkId, boolean present, String markedAt) {
        this.id = id;
        this.studentId = studentId;
        this.cardId = cardId;
        this.labWorkId = labWorkId;
        this.present = present;
        this.markedAt = markedAt;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getStudentId() {
        return studentId;
    }

    public void setStudentId(Long studentId) {
        this.studentId = studentId;
    }

    public String getCardId() {
        return cardId;
    }

    public void setCardId(String cardId) {
        this.cardId = cardId;
    }

    public Long getLabWorkId() {
        return labWorkId;
    }

    public void setLabWorkId(Long labWorkId) {
        this.labWorkId = labWorkId;
    }

    public boolean isPresent() {
        return present;
    }

    public void setPresent(boolean present) {
        this.present = present;
    }

    public String getMarkedAt() {
        return markedAt;
    }

    public void setMarkedAt(String markedAt) {
        this.markedAt = markedAt;
    }
}