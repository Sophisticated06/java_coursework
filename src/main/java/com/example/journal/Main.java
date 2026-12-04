package com.example.journal;

import java.io.IOException;

import com.example.journal.api.ApiServer;
import com.example.journal.config.ConfigLoader;
import com.example.journal.controller.LabWorkController;
import com.example.journal.controller.StudentController;
import com.example.journal.dao.AttendanceDao;
import com.example.journal.dao.LabWorkDao;
import com.example.journal.dao.StudentDao;
import com.example.journal.service.AttendanceService;
import com.example.journal.service.JournalService;
import com.example.journal.view.ConsoleView;

public class Main {

    public static void main(String[] args) {
        StudentDao studentDao = new StudentDao();
        LabWorkDao labWorkDao = new LabWorkDao();
        AttendanceDao attendanceDao = new AttendanceDao();

        AttendanceService attendanceService = new AttendanceService(studentDao, attendanceDao);
        JournalService journalService = new JournalService(studentDao, labWorkDao, attendanceDao);

        StudentController studentController = new StudentController(studentDao);
        LabWorkController labWorkController = new LabWorkController(labWorkDao);

        int apiPort = resolveApiPort();

        try (ApiServer apiServer = new ApiServer(apiPort, studentDao, labWorkDao, attendanceService, journalService)) {
            apiServer.start();
            System.out.println("REST API запущен на порту " + apiPort);

            ConsoleView consoleView = new ConsoleView(
                    studentController,
                    labWorkController,
                    attendanceService,
                    journalService
            );
            consoleView.start();
        } catch (IOException e) {
            System.err.println("Не удалось запустить REST API на порту " + apiPort + ": " + e.getMessage());
        }
    }

    private static int resolveApiPort() {
        String rawPort = ConfigLoader.getProperty("api.port");
        if (rawPort == null || rawPort.isBlank()) {
            return 8080;
        }
        try {
            return Integer.parseInt(rawPort.trim());
        } catch (NumberFormatException e) {
            return 8080;
        }
    }
}