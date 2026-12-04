package com.example.journal;

import com.example.journal.controller.LabWorkController;
import com.example.journal.controller.StudentController;
import com.example.journal.dao.LabWorkDao;
import com.example.journal.dao.StudentDao;
import com.example.journal.view.ConsoleView;

public class Main {

    public static void main(String[] args) {
        StudentDao studentDao = new StudentDao();
        LabWorkDao labWorkDao = new LabWorkDao();

        StudentController studentController = new StudentController(studentDao);
        LabWorkController labWorkController = new LabWorkController(labWorkDao);

        ConsoleView consoleView = new ConsoleView(studentController, labWorkController);
        consoleView.start();
    }
}