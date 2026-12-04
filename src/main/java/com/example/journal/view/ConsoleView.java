package com.example.journal.view;

import java.sql.SQLException;
import java.util.List;
import java.util.Scanner;

import com.example.journal.controller.LabWorkController;
import com.example.journal.controller.StudentController;
import com.example.journal.model.AttendanceMark;
import com.example.journal.model.LabWork;
import com.example.journal.model.Student;
import com.example.journal.service.AttendanceService;
import com.example.journal.service.JournalService;

public class ConsoleView {

    private final StudentController studentController;
    private final LabWorkController labWorkController;
    private final AttendanceService attendanceService;
    private final JournalService journalService;
    private final Scanner scanner;

    public ConsoleView(
            StudentController studentController,
            LabWorkController labWorkController,
            AttendanceService attendanceService,
            JournalService journalService
    ) {
        this.studentController = studentController;
        this.labWorkController = labWorkController;
        this.attendanceService = attendanceService;
        this.journalService = journalService;
        this.scanner = new Scanner(System.in);
    }

    public void start() {
        while (true) {
            printMenu();
            String choice = scanner.nextLine().trim();

            try {
                switch (choice) {
                    case "1" -> handleAddStudent();
                    case "2" -> handleListStudents();
                    case "3" -> handleAddLabWork();
                    case "4" -> handleListLabWorksByStudent();
                    case "5" -> handleScanCard();
                    case "6" -> handleBindCard();
                    case "7" -> handleListAttendanceMarks();
                    case "8" -> handleStudentSummary();
                    case "0" -> {
                        System.out.println("Выход из консольного меню.");
                        return;
                    }
                    default -> System.out.println("Неизвестная команда, попробуйте снова.");
                }
            } catch (IllegalArgumentException | SQLException e) {
                System.out.println("Ошибка: " + e.getMessage());
            }
        }
    }

    private void printMenu() {
        System.out.println("\n=== ЖУРНАЛ УСПЕВАЕМОСТИ И ПОСЕЩАЕМОСТИ ===");
        System.out.println("1. Добавить студента");
        System.out.println("2. Показать всех студентов");
        System.out.println("3. Добавить лабораторную работу студенту");
        System.out.println("4. Показать лабораторные работы студента");
        System.out.println("5. Сканировать карту (отметить приход / привязать новую)");
        System.out.println("6. Привязать карту к студенту по ID");
        System.out.println("7. Показать журнал отметок посещений");
        System.out.println("8. Показать сводку по студенту");
        System.out.println("0. Выход");
        System.out.print("Выберите пункт: ");
    }

    private void handleAddStudent() throws SQLException {
        System.out.print("ФИО студента: ");
        String fullName = scanner.nextLine();

        System.out.print("Группа: ");
        String groupName = scanner.nextLine();

        System.out.print("ID карты (можно оставить пустым): ");
        String cardId = scanner.nextLine().trim();
        if (cardId.isEmpty()) {
            cardId = null;
        }

        studentController.addStudent(fullName, groupName, cardId);
        System.out.println("Студент успешно добавлен.");
    }

    private void handleListStudents() throws SQLException {
        List<Student> students = studentController.getAllStudents();
        if (students.isEmpty()) {
            System.out.println("Список студентов пуст.");
            return;
        }
        System.out.println("\n--- Список студентов ---");
        for (Student s : students) {
            System.out.printf("ID: %d | ФИО: %s | Группа: %s | Карта: %s%n",
                    s.getId(), s.getFullName(), s.getGroupName(),
                    s.getCardId() != null ? s.getCardId() : "не привязана");
        }
    }

    private void handleAddLabWork() throws SQLException {
        System.out.print("ID студента: ");
        Long studentId = Long.parseLong(scanner.nextLine().trim());

        System.out.print("Название лабораторной работы: ");
        String title = scanner.nextLine();

        System.out.print("Оценка (0..5): ");
        int grade = Integer.parseInt(scanner.nextLine().trim());

        System.out.print("Присутствовал на занятии? (y/n): ");
        boolean isAttended = scanner.nextLine().trim().equalsIgnoreCase("y");

        labWorkController.addLabWork(title, grade, isAttended, studentId);
        System.out.println("Лабораторная работа сохранена.");
    }

    private void handleListLabWorksByStudent() throws SQLException {
        System.out.print("ID студента: ");
        Long studentId = Long.parseLong(scanner.nextLine().trim());

        List<LabWork> labs = labWorkController.getLabWorksByStudentId(studentId);
        if (labs.isEmpty()) {
            System.out.println("У студента пока нет записей о лабораторных работах.");
            return;
        }
        System.out.println("\n--- Лабораторные работы студента #" + studentId + " ---");
        for (LabWork lab : labs) {
            System.out.printf("ID: %d | %s | Оценка: %d | Посещение: %s%n",
                    lab.getId(), lab.getTitle(), lab.getGrade(),
                    lab.isAttended() ? "да" : "нет");
        }
    }

    private void handleScanCard() throws SQLException {
        System.out.print("Приложите карту / введите ID карты: ");
        String cardId = scanner.nextLine().trim();

        AttendanceService.ScanResult result = attendanceService.processCardScan(cardId, null);
        System.out.println(result.message());

        if (result.status() == AttendanceService.ScanStatus.UNBOUND_CARD) {
            System.out.print("Привязать карту к студенту сейчас? (y/n): ");
            if (scanner.nextLine().trim().equalsIgnoreCase("y")) {
                System.out.print("Введите ID студента: ");
                Long studentId = Long.parseLong(scanner.nextLine().trim());
                AttendanceService.ScanResult bound = attendanceService.bindCardAndMarkAttendance(studentId, cardId, null);
                System.out.println(bound.message());
            }
        }
    }

    private void handleBindCard() throws SQLException {
        System.out.print("ID студента: ");
        Long studentId = Long.parseLong(scanner.nextLine().trim());

        System.out.print("ID карты: ");
        String cardId = scanner.nextLine().trim();

        AttendanceService.ScanResult bound = attendanceService.bindCardAndMarkAttendance(studentId, cardId, null);
        System.out.println(bound.message());
    }

    private void handleListAttendanceMarks() throws SQLException {
        List<AttendanceMark> marks = attendanceService.getAllMarks();
        if (marks.isEmpty()) {
            System.out.println("Отметок посещений пока нет.");
            return;
        }
        System.out.println("\n--- Журнал отметок посещений ---");
        for (AttendanceMark m : marks) {
            System.out.printf("ID: %d | Студент ID: %d | Карта: %s | Присутствовал: %s | Время: %s%n",
                    m.getId(), m.getStudentId(), m.getCardId(),
                    m.isPresent() ? "да" : "нет", m.getMarkedAt());
        }
    }

    private void handleStudentSummary() throws SQLException {
        System.out.print("ID студента: ");
        Long studentId = Long.parseLong(scanner.nextLine().trim());

        JournalService.StudentSummary summary = journalService.getStudentSummary(studentId);
        Student s = summary.student();
        System.out.println("\n--- Сводка по студенту ---");
        System.out.printf("Студент: %s (%s), карта: %s%n",
                s.getFullName(), s.getGroupName(),
                s.getCardId() != null ? s.getCardId() : "не привязана");
        System.out.printf("Средний балл по лабам: %.2f | Лаб: %d (посещено: %d) | Отметок по карте: %d%n",
                summary.averageGrade(), summary.labWorksCount(),
                summary.attendedLabsCount(), summary.attendanceMarksCount());
    }
}