package com.example.journal.api;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.journal.dao.LabWorkDao;
import com.example.journal.dao.StudentDao;
import com.example.journal.model.AttendanceMark;
import com.example.journal.model.LabWork;
import com.example.journal.model.Student;
import com.example.journal.service.AttendanceService;
import com.example.journal.service.JournalService;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

public class ApiServer implements AutoCloseable {

    private static final Pattern STUDENT_BY_ID = Pattern.compile("^/api/students/(\\d+)$");
    private static final Pattern STUDENT_LABS = Pattern.compile("^/api/students/(\\d+)/labs$");

    private final HttpServer server;
    private final StudentDao studentDao;
    private final LabWorkDao labWorkDao;
    private final AttendanceService attendanceService;
    private final JournalService journalService;

    public ApiServer(
            int port,
            StudentDao studentDao,
            LabWorkDao labWorkDao,
            AttendanceService attendanceService,
            JournalService journalService
    ) throws IOException {
        this.studentDao = Objects.requireNonNull(studentDao, "studentDao не может быть null");
        this.labWorkDao = Objects.requireNonNull(labWorkDao, "labWorkDao не может быть null");
        this.attendanceService = Objects.requireNonNull(attendanceService, "attendanceService не может быть null");
        this.journalService = Objects.requireNonNull(journalService, "journalService не может быть null");

        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.setExecutor(Executors.newCachedThreadPool());
        registerRoutes();
    }

    private void registerRoutes() {
        server.createContext("/api/students", this::handleStudentsCollectionOrItem);
        server.createContext("/api/attendance/scan", this::handleAttendanceScan);
        server.createContext("/api/attendance/bind", this::handleAttendanceBind);
        server.createContext("/api/attendance", this::handleAttendanceList);
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    @Override
    public void close() {
        stop();
    }

    private void handleStudentsCollectionOrItem(HttpExchange exchange) throws IOException {
        if (handleCorsPreflight(exchange)) {
            return;
        }
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();

        try {
            if ("/api/students".equals(path)) {
                if ("GET".equals(method)) {
                    List<Student> students = studentDao.findAll();
                    sendJson(exchange, 200, studentsToJson(students));
                } else if ("POST".equals(method)) {
                    String body = readBody(exchange);
                    String fullName = extractString(body, "fullName");
                    String groupName = extractString(body, "groupName");
                    String cardId = extractString(body, "cardId");

                    if (fullName == null || fullName.isBlank()) {
                        sendError(exchange, 400, "Поле fullName обязательно");
                        return;
                    }
                    if (groupName == null || groupName.isBlank()) {
                        sendError(exchange, 400, "Поле groupName обязательно");
                        return;
                    }

                    String normalizedCard = (cardId == null || cardId.isBlank()) ? null : cardId.trim();
                    studentDao.save(new Student(fullName.trim(), groupName.trim(), normalizedCard));
                    sendJson(exchange, 201, "{\"status\":\"created\"}");
                } else {
                    sendError(exchange, 405, "Метод не поддерживается");
                }
                return;
            }

            Matcher itemMatcher = STUDENT_BY_ID.matcher(path);
            if (itemMatcher.matches()) {
                if (!"GET".equals(method)) {
                    sendError(exchange, 405, "Метод не поддерживается");
                    return;
                }
                Long studentId = Long.parseLong(itemMatcher.group(1));
                JournalService.StudentSummary summary = journalService.getStudentSummary(studentId);
                sendJson(exchange, 200, summaryToJson(summary));
                return;
            }

            Matcher labsMatcher = STUDENT_LABS.matcher(path);
            if (labsMatcher.matches()) {
                Long studentId = Long.parseLong(labsMatcher.group(1));
                if ("GET".equals(method)) {
                    List<LabWork> labs = labWorkDao.findByStudentId(studentId);
                    sendJson(exchange, 200, labsToJson(labs));
                } else if ("POST".equals(method)) {
                    String body = readBody(exchange);
                    String title = extractString(body, "title");
                    Integer grade = extractInt(body, "grade");
                    Boolean attended = extractBoolean(body, "attended");

                    if (title == null || title.isBlank()) {
                        sendError(exchange, 400, "Поле title обязательно");
                        return;
                    }
                    if (grade == null || grade < 0 || grade > 5) {
                        sendError(exchange, 400, "Поле grade должно быть от 0 до 5");
                        return;
                    }
                    boolean isAttended = attended != null && attended;
                    labWorkDao.save(new LabWork(title.trim(), grade, isAttended, studentId));
                    sendJson(exchange, 201, "{\"status\":\"created\"}");
                } else {
                    sendError(exchange, 405, "Метод не поддерживается");
                }
                return;
            }

            sendError(exchange, 404, "Эндпоинт не найден");
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (SQLException e) {
            sendError(exchange, 500, "Ошибка БД: " + e.getMessage());
        }
    }

    private void handleAttendanceScan(HttpExchange exchange) throws IOException {
        if (handleCorsPreflight(exchange)) {
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Ожидается POST-запрос");
            return;
        }
        try {
            String body = readBody(exchange);
            String cardId = extractString(body, "cardId");
            Long labWorkId = extractLong(body, "labWorkId");

            AttendanceService.ScanResult result = attendanceService.processCardScan(cardId, labWorkId);
            sendJson(exchange, 200, scanResultToJson(result));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (SQLException e) {
            sendError(exchange, 500, "Ошибка БД: " + e.getMessage());
        }
    }

    private void handleAttendanceBind(HttpExchange exchange) throws IOException {
        if (handleCorsPreflight(exchange)) {
            return;
        }
        if (!"POST".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Ожидается POST-запрос");
            return;
        }
        try {
            String body = readBody(exchange);
            Long studentId = extractLong(body, "studentId");
            String cardId = extractString(body, "cardId");
            Long labWorkId = extractLong(body, "labWorkId");

            AttendanceService.ScanResult result = attendanceService.bindCardAndMarkAttendance(studentId, cardId, labWorkId);
            sendJson(exchange, 200, scanResultToJson(result));
        } catch (IllegalArgumentException e) {
            sendError(exchange, 400, e.getMessage());
        } catch (SQLException e) {
            sendError(exchange, 500, "Ошибка БД: " + e.getMessage());
        }
    }

    private void handleAttendanceList(HttpExchange exchange) throws IOException {
        if (handleCorsPreflight(exchange)) {
            return;
        }
        if (!"GET".equals(exchange.getRequestMethod())) {
            sendError(exchange, 405, "Ожидается GET-запрос");
            return;
        }
        try {
            List<AttendanceMark> marks = attendanceService.getAllMarks();
            sendJson(exchange, 200, marksToJson(marks));
        } catch (SQLException e) {
            sendError(exchange, 500, "Ошибка БД: " + e.getMessage());
        }
    }

    private boolean handleCorsPreflight(HttpExchange exchange) throws IOException {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        headers.set("Access-Control-Allow-Headers", "Content-Type");
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return true;
        }
        return false;
    }

    private String readBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void sendJson(HttpExchange exchange, int statusCode, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void sendError(HttpExchange exchange, int statusCode, String message) throws IOException {
        sendJson(exchange, statusCode, "{\"error\":\"" + escapeJson(message) + "\"}");
    }

    private String extractString(String json, String key) {
        if (json == null) {
            return null;
        }
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(null|\"((?:\\\\.|[^\"\\\\])*)\")").matcher(json);
        if (!m.find()) {
            return null;
        }
        if ("null".equals(m.group(1))) {
            return null;
        }
        return unescapeJson(m.group(2));
    }

    private Integer extractInt(String json, String key) {
        String raw = extractNumberToken(json, key);
        return raw == null ? null : Integer.parseInt(raw);
    }

    private Long extractLong(String json, String key) {
        String raw = extractNumberToken(json, key);
        return raw == null ? null : Long.parseLong(raw);
    }

    private Boolean extractBoolean(String json, String key) {
        if (json == null) {
            return null;
        }
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(true|false)").matcher(json);
        return m.find() ? Boolean.parseBoolean(m.group(1)) : null;
    }

    private String extractNumberToken(String json, String key) {
        if (json == null) {
            return null;
        }
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(null|-?\\d+)").matcher(json);
        if (!m.find() || "null".equals(m.group(1))) {
            return null;
        }
        return m.group(1);
    }

    private String studentsToJson(List<Student> students) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < students.size(); i++) {
            if (i > 0) sb.append(",");
            Student s = students.get(i);
            sb.append("{")
              .append("\"id\":").append(s.getId()).append(",")
              .append("\"fullName\":\"").append(escapeJson(s.getFullName())).append("\",")
              .append("\"groupName\":\"").append(escapeJson(s.getGroupName())).append("\",")
              .append("\"cardId\":").append(s.getCardId() == null ? "null" : "\"" + escapeJson(s.getCardId()) + "\"")
              .append("}");
        }
        return sb.append("]").toString();
    }

    private String labsToJson(List<LabWork> labs) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < labs.size(); i++) {
            if (i > 0) sb.append(",");
            LabWork l = labs.get(i);
            sb.append("{")
              .append("\"id\":").append(l.getId()).append(",")
              .append("\"title\":\"").append(escapeJson(l.getTitle())).append("\",")
              .append("\"grade\":").append(l.getGrade()).append(",")
              .append("\"attended\":").append(l.isAttended()).append(",")
              .append("\"studentId\":").append(l.getStudentId())
              .append("}");
        }
        return sb.append("]").toString();
    }

    private String marksToJson(List<AttendanceMark> marks) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < marks.size(); i++) {
            if (i > 0) sb.append(",");
            AttendanceMark m = marks.get(i);
            sb.append("{")
              .append("\"id\":").append(m.getId()).append(",")
              .append("\"studentId\":").append(m.getStudentId()).append(",")
              .append("\"cardId\":\"").append(escapeJson(m.getCardId())).append("\",")
              .append("\"labWorkId\":").append(m.getLabWorkId() == null ? "null" : m.getLabWorkId()).append(",")
              .append("\"present\":").append(m.isPresent()).append(",")
              .append("\"markedAt\":\"").append(escapeJson(m.getMarkedAt())).append("\"")
              .append("}");
        }
        return sb.append("]").toString();
    }

    private String summaryToJson(JournalService.StudentSummary s) {
        Student st = s.student();
        return "{"
                + "\"student\":{"
                + "\"id\":" + st.getId() + ","
                + "\"fullName\":\"" + escapeJson(st.getFullName()) + "\","
                + "\"groupName\":\"" + escapeJson(st.getGroupName()) + "\","
                + "\"cardId\":" + (st.getCardId() == null ? "null" : "\"" + escapeJson(st.getCardId()) + "\"")
                + "},"
                + "\"averageGrade\":" + s.averageGrade() + ","
                + "\"labWorksCount\":" + s.labWorksCount() + ","
                + "\"attendedLabsCount\":" + s.attendedLabsCount() + ","
                + "\"attendanceMarksCount\":" + s.attendanceMarksCount()
                + "}";
    }

    private String scanResultToJson(AttendanceService.ScanResult r) {
        Student st = r.student();
        String studentJson = st == null ? "null" : "{"
                + "\"id\":" + st.getId() + ","
                + "\"fullName\":\"" + escapeJson(st.getFullName()) + "\","
                + "\"groupName\":\"" + escapeJson(st.getGroupName()) + "\","
                + "\"cardId\":" + (st.getCardId() == null ? "null" : "\"" + escapeJson(st.getCardId()) + "\"")
                + "}";

        AttendanceMark mark = r.mark();
        String markJson = mark == null ? "null" : "{"
                + "\"id\":" + mark.getId() + ","
                + "\"studentId\":" + mark.getStudentId() + ","
                + "\"cardId\":\"" + escapeJson(mark.getCardId()) + "\","
                + "\"labWorkId\":" + (mark.getLabWorkId() == null ? "null" : mark.getLabWorkId()) + ","
                + "\"present\":" + mark.isPresent() + ","
                + "\"markedAt\":\"" + escapeJson(mark.getMarkedAt()) + "\""
                + "}";

        return "{"
                + "\"status\":\"" + r.status().name() + "\","
                + "\"cardId\":\"" + escapeJson(r.cardId()) + "\","
                + "\"student\":" + studentJson + ","
                + "\"mark\":" + markJson + ","
                + "\"message\":\"" + escapeJson(r.message()) + "\""
                + "}";
    }

    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    private String unescapeJson(String s) {
        if (s == null) return null;
        return s.replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t");
    }
}