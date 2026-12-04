package com.example.journal.api;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.journal.dao.DatabaseConnection;
import com.example.journal.dao.LabWorkDao;
import com.example.journal.dao.StudentDao;
import com.example.journal.service.AttendanceService;
import com.example.journal.service.JournalService;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

public class ApiServer implements AutoCloseable {
    private static final Pattern P_GROUP = Pattern.compile("^/api/groups/(\\d+)$");
    private static final Pattern P_STUDENTS = Pattern.compile("^/api/groups/(\\d+)/students$");
    private static final Pattern P_STUDENT = Pattern.compile("^/api/groups/(\\d+)/students/(\\d+)$");
    private static final Pattern P_SESSIONS = Pattern.compile("^/api/groups/(\\d+)/sessions$");
    private static final Pattern P_ASSIGNMENTS = Pattern.compile("^/api/groups/(\\d+)/assignments$");
    private static final Pattern P_BOARD = Pattern.compile("^/api/groups/(\\d+)/board$");
    private static final Pattern P_STATS = Pattern.compile("^/api/groups/(\\d+)/stats$");
    private static final Pattern P_ST_STATS = Pattern.compile("^/api/groups/(\\d+)/students/(\\d+)/stats$");
    private static final Pattern P_EXPORT = Pattern.compile("^/api/groups/(\\d+)/export/(csv|xlsx)$");
    private static final Pattern P_ATT = Pattern.compile("^/api/sessions/(\\d+)/attendance$");
    private static final Pattern P_MARKS = Pattern.compile("^/api/assignments/(\\d+)/marks$");
    private static final Pattern P_WORK = Pattern.compile("^/api/assignments/(\\d+)$");

    private record StudentRow(long id, String name, String card) {}
    private record SessionRow(long id, String date, String type, String title, String mode) {}
    private record WorkRow(long id, String type, int num, String title, String mode, String file, String sessionDate) {}
    private record StatWorkRow(long id, String type, String mode) {}

    private final HttpServer server;
    private final AttendanceService attendanceService;
    private final JournalService journalService;

    public ApiServer(int port, StudentDao studentDao, LabWorkDao labWorkDao,
                     AttendanceService attendanceService, JournalService journalService) throws IOException {
        this.attendanceService = attendanceService;
        this.journalService = journalService;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.createContext("/api/auth", this::handleAuth);
        this.server.createContext("/api/groups", this::handleGroups);
        this.server.createContext("/api/groups/", this::handleGroupSub);
        this.server.createContext("/api/sessions/", this::handleSession);
        this.server.createContext("/api/assignments", this::handleAssignment);
        this.server.createContext("/api/attendance/scan", this::handleScan);
    }

    public void start() { server.start(); }
    public void stop(int delay) { server.stop(delay); }
    @Override public void close() { stop(0); }

    private void handleAuth(HttpExchange ex) throws IOException {
        if (preflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) { json(ex, 405, "{\"error\":\"Method not allowed\"}"); return; }
        String body = readBody(ex);
        String mode = str(body, "mode", "login").toLowerCase();
        String login = str(body, "login", "").trim();
        String pass = str(body, "password", "");
        String email = str(body, "email", "").trim();
        if (login.isBlank() || pass.isBlank()) { json(ex, 400, "{\"error\":\"Укажите логин и пароль\"}"); return; }
        try (Connection c = DatabaseConnection.getConnection()) {
            ensureCols(c);
            String hash = sha256(pass);
            if ("register".equals(mode)) {
                if (email.isBlank()) { json(ex, 400, "{\"error\":\"Укажите почту\"}"); return; }
                try (PreparedStatement chk = c.prepareStatement("SELECT id FROM teachers WHERE login = ?")) {
                    chk.setString(1, login);
                    if (chk.executeQuery().next()) { json(ex, 400, "{\"error\":\"Логин уже занят\"}"); return; }
                }
                long id = insertId(c, "INSERT INTO teachers (login, password_hash, email, created_at) VALUES (?, ?, ?, ?)",
                        login, hash, email, Instant.now().toString());
                json(ex, 200, teacherJson(id, login, email));
            } else {
                try (PreparedStatement ps = c.prepareStatement("SELECT id, login, email FROM teachers WHERE login = ? AND password_hash = ?")) {
                    ps.setString(1, login); ps.setString(2, hash);
                    ResultSet rs = ps.executeQuery();
                    if (!rs.next()) { json(ex, 401, "{\"error\":\"Неверный логин или пароль\"}"); return; }
                    json(ex, 200, teacherJson(rs.getLong(1), rs.getString(2), rs.getString(3)));
                }
            }
        } catch (SQLException e) { json(ex, 500, errJson(e)); }
    }

    private void handleGroups(HttpExchange ex) throws IOException {
        if (preflight(ex)) return;
        String path = ex.getRequestURI().getPath();
        String m = ex.getRequestMethod();
        Matcher mg = P_GROUP.matcher(path);
        if (mg.matches()) {
            if ("DELETE".equalsIgnoreCase(m)) deleteGroupCascade(ex, Long.parseLong(mg.group(1)));
            else json(ex, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        try (Connection c = DatabaseConnection.getConnection()) {
            ensureCols(c);
            if ("GET".equalsIgnoreCase(m)) {
                String sql = "SELECT id, name FROM study_groups ORDER BY id";
                List<String> rows = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    ResultSet rs = ps.executeQuery();
                    while (rs.next()) {
                        long gid = rs.getLong(1);
                        String gName = rs.getString(2);
                        int cnt = countInt(c, "SELECT COUNT(*) FROM students s WHERE " + stCond(), gid, gName);
                        rows.add("{\"id\":" + gid + ",\"name\":\"" + esc(gName) + "\",\"studentCount\":" + cnt + "}");
                    }
                }
                json(ex, 200, "[" + String.join(",", rows) + "]");
            } else if ("POST".equalsIgnoreCase(m)) {
                String body = readBody(ex);
                long tid = num(body, "teacherId", 1L);
                if (tid <= 0) tid = 1L;
                String name = str(body, "name", "").trim();
                if (name.isBlank()) { json(ex, 400, "{\"error\":\"Укажите название группы\"}"); return; }
                long existing = findGroupId(c, tid, name);
                long gid = existing > 0 ? existing : createGroupRow(c, tid, name);
                int added = 0;
                for (String n : splitLines(str(body, "studentsText", ""))) {
                    if (!studentExists(c, gid, name, n)) {
                        insertStudentRow(c, gid, name, n);
                        added++;
                    }
                }
                int cnt = countInt(c, "SELECT COUNT(*) FROM students s WHERE " + stCond(), gid, name);
                json(ex, existing > 0 ? 200 : 201,
                        "{\"id\":" + gid + ",\"name\":\"" + esc(name) + "\",\"studentCount\":" + cnt + ",\"addedCount\":" + added + "}");
            } else json(ex, 405, "{\"error\":\"Method not allowed\"}");
        } catch (SQLException e) { json(ex, 500, errJson(e)); }
    }

    private long createGroupRow(Connection c, long tid, String name) throws SQLException {
        String now = Instant.now().toString();
        if (hasCol(c, "study_groups", "teacher_id")) {
            try {
                return insertId(c, "INSERT INTO study_groups (teacher_id, name, created_at) VALUES (?, ?, ?)", tid, name, now);
            } catch (SQLException ignored) {
                return insertId(c, "INSERT INTO study_groups (name, created_at) VALUES (?, ?)", name, now);
            }
        }
        return insertId(c, "INSERT INTO study_groups (name, created_at) VALUES (?, ?)", name, now);
    }

    private void insertStudentRow(Connection c, long gid, String gName, String fullName) throws SQLException {
        if (hasCol(c, "students", "group_id")) {
            insertId(c, "INSERT INTO students (full_name, group_name, card_id, group_id) VALUES (?, ?, NULL, ?)", fullName, gName, gid);
        } else {
            insertId(c, "INSERT INTO students (full_name, group_name, card_id) VALUES (?, ?, NULL)", fullName, gName);
        }
    }

    private void deleteGroupCascade(HttpExchange ex, long gid) throws IOException {
        try (Connection c = DatabaseConnection.getConnection()) {
            ensureCols(c);
            String gName;
            try (PreparedStatement chk = c.prepareStatement("SELECT name FROM study_groups WHERE id = ?")) {
                chk.setLong(1, gid);
                ResultSet rs = chk.executeQuery();
                if (!rs.next()) { json(ex, 404, "{\"error\":\"Группа не найдена\"}"); return; }
                gName = rs.getString(1);
            }
            c.setAutoCommit(false);
            try {
                String delStCond = stPlainCond();
                exec(c, "DELETE FROM session_attendance WHERE session_id IN (SELECT id FROM class_sessions WHERE group_id = ?) OR student_id IN (SELECT id FROM students WHERE " + delStCond + ")", gid, gid, gName);
                exec(c, "DELETE FROM assignment_marks WHERE assignment_id IN (SELECT id FROM assignments WHERE group_id = ?) OR student_id IN (SELECT id FROM students WHERE " + delStCond + ")", gid, gid, gName);
                exec(c, "DELETE FROM assignments WHERE group_id = ?", gid);
                exec(c, "DELETE FROM class_sessions WHERE group_id = ?", gid);
                exec(c, "DELETE FROM students WHERE " + delStCond, gid, gName);
                exec(c, "DELETE FROM study_groups WHERE id = ?", gid);
                c.commit();
            } catch (SQLException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(true); }
            json(ex, 200, "{\"deleted\":true,\"id\":" + gid + "}");
        } catch (SQLException e) { json(ex, 500, errJson(e)); }
    }

    private void handleGroupSub(HttpExchange ex) throws IOException {
        if (preflight(ex)) return;
        String path = ex.getRequestURI().getPath();
        String m = ex.getRequestMethod();
        Matcher mg = P_GROUP.matcher(path);
        if (mg.matches()) {
            if ("DELETE".equalsIgnoreCase(m)) deleteGroupCascade(ex, Long.parseLong(mg.group(1)));
            else json(ex, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        try (Connection c = DatabaseConnection.getConnection()) {
            ensureCols(c);
            Matcher matcher;
            if ((matcher = P_STUDENT.matcher(path)).matches() && "DELETE".equalsIgnoreCase(m)) {
                long gid = Long.parseLong(matcher.group(1)), sid = Long.parseLong(matcher.group(2));
                int n = exec(c, "DELETE FROM students WHERE id = ? AND (" + stPlainCond() + ")", sid, gid, groupName(c, gid));
                if (n == 0) json(ex, 404, "{\"error\":\"Студент не найден в группе\"}");
                else json(ex, 200, "{\"deleted\":true,\"id\":" + sid + "}");
            } else if ((matcher = P_STUDENTS.matcher(path)).matches() && "POST".equalsIgnoreCase(m)) {
                long gid = Long.parseLong(matcher.group(1));
                String name = str(readBody(ex), "fullName", "").trim();
                if (name.isBlank()) { json(ex, 400, "{\"error\":\"Укажите ФИО\"}"); return; }
                String gName = groupName(c, gid);
                if (studentExists(c, gid, gName, name)) { json(ex, 400, "{\"error\":\"Такой студент уже есть в группе\"}"); return; }
                insertStudentRow(c, gid, gName, name);
                long sid = lastId(c);
                json(ex, 201, "{\"id\":" + sid + ",\"fullName\":\"" + esc(name) + "\"}");
            } else if ((matcher = P_SESSIONS.matcher(path)).matches() && "POST".equalsIgnoreCase(m)) {
                long gid = Long.parseLong(matcher.group(1));
                String body = readBody(ex);
                long id = insertId(c, "INSERT INTO class_sessions (group_id, session_date, session_type, title, split_mode) VALUES (?, ?, ?, ?, ?)",
                        gid, str(body, "sessionDate", today()), str(body, "sessionType", "LAB"), str(body, "title", ""), str(body, "splitMode", "BOTH"));
                json(ex, 201, "{\"id\":" + id + "}");
            } else if ((matcher = P_ASSIGNMENTS.matcher(path)).matches() && "POST".equalsIgnoreCase(m)) {
                long gid = Long.parseLong(matcher.group(1));
                String body = readBody(ex);
                String type = str(body, "workType", "LAB");
                int num = (int) num(body, "workNumber", 1L);
                String title = str(body, "title", "Работа");
                String date = str(body, "sessionDate", today());
                String mode = nullableStr(body, "checkMode");
                if (mode == null) mode = bool(body, "splitTheoryPractice", true) ? "BOTH" : "THEORY_ONLY";
                long id = journalService.createAssignment(gid, type, num, title, mode, nullableStr(body, "attachmentName"), nullableStr(body, "attachmentBase64"));
                try { exec(c, "UPDATE assignments SET session_date = ? WHERE id = ?", date, id); } catch (SQLException ignored) {}
                json(ex, 201, "{\"id\":" + id + ",\"sessionDate\":\"" + esc(date) + "\",\"checkMode\":\"" + esc(mode) + "\"}");
            } else if ((matcher = P_BOARD.matcher(path)).matches() && "GET".equalsIgnoreCase(m)) {
                json(ex, 200, boardJson(c, Long.parseLong(matcher.group(1))));
            } else if ((matcher = P_ST_STATS.matcher(path)).matches() && "GET".equalsIgnoreCase(m)) {
                json(ex, 200, studentStatsJson(c, Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2))));
            } else if ((matcher = P_STATS.matcher(path)).matches() && "GET".equalsIgnoreCase(m)) {
                json(ex, 200, groupStatsJson(c, Long.parseLong(matcher.group(1))));
            } else if ((matcher = P_EXPORT.matcher(path)).matches() && "GET".equalsIgnoreCase(m)) {
                long gid = Long.parseLong(matcher.group(1));
                byte[] bytes = groupCsv(c, gid).getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "text/csv; charset=UTF-8");
                ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"group_" + gid + ".csv\"");
                ex.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
            } else json(ex, 404, "{\"error\":\"Not found\"}");
        } catch (SQLException e) { json(ex, 500, errJson(e)); }
    }

    private void handleSession(HttpExchange ex) throws IOException {
        if (preflight(ex)) return;
        Matcher m = P_ATT.matcher(ex.getRequestURI().getPath());
        if (!m.matches() || !"POST".equalsIgnoreCase(ex.getRequestMethod())) { json(ex, 404, "{\"error\":\"Not found\"}"); return; }
        String body = readBody(ex);
        long sid = num(body, "studentId", -1L);
        if (sid <= 0) { json(ex, 400, "{\"error\":\"Некорректный ID студента\"}"); return; }
        try (Connection c = DatabaseConnection.getConnection()) {
            exec(c, "INSERT INTO session_attendance (session_id, student_id, present) VALUES (?, ?, ?) ON CONFLICT(session_id, student_id) DO UPDATE SET present = excluded.present",
                    Long.parseLong(m.group(1)), sid, bool(body, "present", true) ? 1 : 0);
            json(ex, 200, "{\"ok\":true}");
        } catch (SQLException e) { json(ex, 500, errJson(e)); }
    }

    private void handleAssignment(HttpExchange ex) throws IOException {
        if (preflight(ex)) return;
        String path = ex.getRequestURI().getPath(), method = ex.getRequestMethod();
        Matcher mm = P_MARKS.matcher(path);
        if (mm.matches() && "POST".equalsIgnoreCase(method)) {
            String body = readBody(ex);
            long aid = Long.parseLong(mm.group(1)), sid = num(body, "studentId", -1L);
            if (sid <= 0) { json(ex, 400, "{\"error\":\"Некорректный ID студента\"}"); return; }
            boolean t = bool(body, "theoryPassed", false), p = bool(body, "practicePassed", false);
            boolean att = bool(body, "attended", false);
            Integer g = nullableInt(body, "grade");
            try (Connection c = DatabaseConnection.getConnection()) {
                ensureCols(c);
                int updated = 0;
                try (PreparedStatement upd = c.prepareStatement(
                        "UPDATE assignment_marks SET theory_passed = ?, practice_passed = ?, attended = ?, grade = ? WHERE assignment_id = ? AND student_id = ?")) {
                    upd.setInt(1, t ? 1 : 0);
                    upd.setInt(2, p ? 1 : 0);
                    upd.setInt(3, att ? 1 : 0);
                    if (g != null) upd.setInt(4, g); else upd.setNull(4, Types.INTEGER);
                    upd.setLong(5, aid);
                    upd.setLong(6, sid);
                    updated = upd.executeUpdate();
                }
                if (updated == 0) {
                    try (PreparedStatement ins = c.prepareStatement(
                            "INSERT INTO assignment_marks (assignment_id, student_id, theory_passed, practice_passed, attended, grade) VALUES (?, ?, ?, ?, ?, ?)")) {
                        ins.setLong(1, aid);
                        ins.setLong(2, sid);
                        ins.setInt(3, t ? 1 : 0);
                        ins.setInt(4, p ? 1 : 0);
                        ins.setInt(5, att ? 1 : 0);
                        if (g != null) ins.setInt(6, g); else ins.setNull(6, Types.INTEGER);
                        ins.executeUpdate();
                    }
                }
                json(ex, 200, "{\"ok\":true}");
            } catch (SQLException e) { json(ex, 500, errJson(e)); }
            return;
        }
        Matcher md = P_WORK.matcher(path);
        if (md.matches() && "DELETE".equalsIgnoreCase(method)) {
            long wid = Long.parseLong(md.group(1));
            try { journalService.deleteAssignment(wid); json(ex, 200, "{\"deleted\":true,\"id\":" + wid + "}"); }
            catch (SQLException e) { json(ex, 400, errJson(e)); }
            return;
        }
        json(ex, 404, "{\"error\":\"Not found\"}");
    }

    private void handleScan(HttpExchange ex) throws IOException {
        if (preflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) { json(ex, 405, "{\"error\":\"Method not allowed\"}"); return; }
        String body = readBody(ex);
        long sessionId = num(body, "sessionId", -1L), pendingId = num(body, "studentId", -1L);
        String rawCard = nullableStr(body, "cardId");
        try {
            var res = attendanceService.processCardScan(rawCard, null, pendingId > 0 ? pendingId : null);
            Long stId = res.student() != null ? res.student().getId() : null;
            if (res.status() == AttendanceService.ScanStatus.MARKED_PRESENT && stId != null) {
                try (Connection c = DatabaseConnection.getConnection()) {
                    if (rawCard != null && !rawCard.isBlank()) exec(c, "UPDATE students SET card_id = ? WHERE id = ?", rawCard.trim(), stId);
                    if (sessionId > 0) attendanceService.markAttendanceForSession(sessionId, stId);
                }
            }
            json(ex, 200, "{\"status\":\"" + res.status().name() + "\"," + (stId != null ? "\"studentId\":" + stId + "," : "") + "\"message\":\"" + esc(res.message()) + "\"}");
        } catch (IllegalArgumentException e) { json(ex, 400, errJson(e));
        } catch (SQLException e) { json(ex, 500, errJson(e)); }
    }

    private String boardJson(Connection c, long gid) throws SQLException {
        String gName = groupName(c, gid);
        List<StudentRow> sts = rows(c, "SELECT id, full_name, card_id FROM students s WHERE " + stCond() + " ORDER BY id", List.of(gid, gName),
                rs -> new StudentRow(rs.getLong(1), rs.getString(2), rs.getString(3) == null ? "" : rs.getString(3)));
        List<SessionRow> ses = rows(c, "SELECT id, session_date, session_type, title, COALESCE(split_mode,'BOTH') FROM class_sessions WHERE group_id = ? AND LOWER(COALESCE(title,'')) NOT LIKE '%проверка%' ORDER BY session_date, id", List.of(gid),
                rs -> new SessionRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
        String wSql = hasCol(c, "assignments", "session_date")
                ? "SELECT id, work_type, work_number, title, COALESCE(check_mode,'BOTH'), attachment_name, COALESCE(session_date,'') FROM assignments WHERE group_id = ? ORDER BY work_type, work_number, id"
                : "SELECT id, work_type, work_number, title, COALESCE(check_mode,'BOTH'), attachment_name, '' FROM assignments WHERE group_id = ? ORDER BY work_type, work_number, id";
        List<WorkRow> wks = rows(c, wSql, List.of(gid),
                rs -> new WorkRow(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                        rs.getString(6) == null ? "" : rs.getString(6), rs.getString(7) == null ? "" : rs.getString(7)));

        Map<Long, Map<Long, Boolean>> att = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT sa.student_id, sa.session_id, sa.present FROM session_attendance sa JOIN class_sessions cs ON cs.id = sa.session_id WHERE cs.group_id = ? AND LOWER(COALESCE(cs.title,'')) NOT LIKE '%проверка%'")) {
            ps.setLong(1, gid); ResultSet rs = ps.executeQuery();
            while (rs.next()) att.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>()).put(rs.getLong(2), rs.getInt(3) == 1);
        }
        Map<Long, Map<Long, String>> marks = new LinkedHashMap<>();
        boolean hasAttCol = hasCol(c, "assignment_marks", "attended");
        String mSql = hasAttCol
                ? "SELECT am.student_id, am.assignment_id, am.theory_passed, am.practice_passed, am.grade, COALESCE(am.attended, 0) FROM assignment_marks am JOIN assignments a ON a.id = am.assignment_id WHERE a.group_id = ?"
                : "SELECT am.student_id, am.assignment_id, am.theory_passed, am.practice_passed, am.grade, 0 FROM assignment_marks am JOIN assignments a ON a.id = am.assignment_id WHERE a.group_id = ?";
        try (PreparedStatement ps = c.prepareStatement(mSql)) {
            ps.setLong(1, gid); ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                boolean t = rs.getInt(3) == 1;
                boolean p = rs.getInt(4) == 1;
                boolean aFlag = rs.getInt(6) == 1;
                Object g = rs.getObject(5);
                marks.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>()).put(rs.getLong(2),
                        "{\"theoryPassed\":" + t + ",\"practicePassed\":" + p + ",\"attended\":" + aFlag + ",\"grade\":" + (g == null ? "null" : ((Number) g).intValue()) + "}");
            }
        }
        String stJ = "[" + String.join(",", sts.stream().map(s -> "{\"id\":" + s.id() + ",\"fullName\":\"" + esc(s.name()) + "\",\"cardId\":" + (s.card().isEmpty() ? "null" : "\"" + esc(s.card()) + "\"") + "}").toList()) + "]";
        String seJ = "[" + String.join(",", ses.stream().map(s -> "{\"id\":" + s.id() + ",\"sessionDate\":\"" + esc(s.date()) + "\",\"sessionType\":\"" + esc(s.type()) + "\",\"title\":\"" + esc(s.title()) + "\",\"splitMode\":\"" + esc(s.mode()) + "\"}").toList()) + "]";
        String woJ = "[" + String.join(",", wks.stream().map(w -> "{\"id\":" + w.id() + ",\"workType\":\"" + esc(w.type()) + "\",\"workNumber\":" + w.num() + ",\"title\":\"" + esc(w.title()) + "\",\"sessionDate\":\"" + esc(w.sessionDate()) + "\",\"checkMode\":\"" + esc(w.mode()) + "\",\"attachmentName\":" + (w.file().isEmpty() ? "null" : "\"" + esc(w.file()) + "\"") + "}").toList()) + "]";
        return "{\"group\":{\"id\":" + gid + ",\"name\":\"" + esc(gName) + "\"},\"students\":" + stJ + ",\"sessions\":" + seJ + ",\"assignments\":" + woJ + ",\"attendance\":" + mapJson(att, String::valueOf) + ",\"assignmentMarks\":" + mapJson(marks, v -> v) + "}";
    }

    private String groupStatsJson(Connection c, long gid) throws SQLException {
        String gName = groupName(c, gid);
        List<StudentRow> sts = rows(c, "SELECT id, full_name, '' FROM students s WHERE " + stCond() + " ORDER BY id", List.of(gid, gName),
                rs -> new StudentRow(rs.getLong(1), rs.getString(2), ""));
        int totalSess = countInt(c, "SELECT COUNT(*) FROM class_sessions WHERE group_id = ? AND LOWER(COALESCE(title,'')) NOT LIKE '%проверка%'", gid);
        List<StatWorkRow> wks = rows(c, "SELECT id, work_type, COALESCE(check_mode,'BOTH') FROM assignments WHERE group_id = ?", List.of(gid),
                rs -> new StatWorkRow(rs.getLong(1), rs.getString(2), rs.getString(3)));
        var labs = wks.stream().filter(w -> !"PRACTICE".equalsIgnoreCase(w.type())).toList();
        var pracs = wks.stream().filter(w -> "PRACTICE".equalsIgnoreCase(w.type())).toList();

        double sumAtt = 0, sumGrade = 0; int graded = 0;
        List<String> out = new ArrayList<>();
        for (StudentRow s : sts) {
            long sid = s.id();
            int pres = countInt(c, "SELECT COUNT(*) FROM session_attendance sa JOIN class_sessions cs ON cs.id = sa.session_id WHERE cs.group_id = ? AND LOWER(COALESCE(cs.title,'')) NOT LIKE '%проверка%' AND sa.student_id = ? AND sa.present = 1", gid, sid);
            double attPct = totalSess > 0 ? pres * 100.0 / totalSess : 0.0;
            double avgG = avgGrade(c, gid, sid);
            sumAtt += attPct;
            if (avgG > 0) { sumGrade += avgG; graded++; }
            out.add("{\"id\":" + sid + ",\"fullName\":\"" + esc(s.name()) + "\",\"labsCompleted\":" + doneCount(c, sid, labs) + ",\"labsTotal\":" + labs.size() + ",\"practicesCompleted\":" + doneCount(c, sid, pracs) + ",\"practicesTotal\":" + pracs.size() + ",\"attendancePercent\":" + attPct + ",\"averageGrade\":" + avgG + "}");
        }
        double gAtt = sts.isEmpty() ? 0.0 : sumAtt / sts.size();
        double gGrade = graded == 0 ? 0.0 : sumGrade / graded;
        return "{\"groupId\":" + gid + ",\"groupName\":\"" + esc(gName) + "\",\"totalStudents\":" + sts.size() + ",\"totalSessions\":" + totalSess + ",\"groupAttendancePercent\":" + gAtt + ",\"groupAverageGrade\":" + gGrade + ",\"students\":[" + String.join(",", out) + "]}";
    }

    private String studentStatsJson(Connection c, long gid, long sid) throws SQLException {
        String gStats = groupStatsJson(c, gid);
        String name = "Студент";
        try (PreparedStatement ps = c.prepareStatement("SELECT full_name FROM students WHERE id = ?")) {
            ps.setLong(1, sid); ResultSet rs = ps.executeQuery(); if (rs.next()) name = rs.getString(1);
        }
        int totalSess = countInt(c, "SELECT COUNT(*) FROM class_sessions WHERE group_id = ? AND LOWER(COALESCE(title,'')) NOT LIKE '%проверка%'", gid);
        int pres = countInt(c, "SELECT COUNT(*) FROM session_attendance sa JOIN class_sessions cs ON cs.id = sa.session_id WHERE cs.group_id = ? AND LOWER(COALESCE(cs.title,'')) NOT LIKE '%проверка%' AND sa.student_id = ? AND sa.present = 1", gid, sid);
        List<StatWorkRow> wks = rows(c, "SELECT id, work_type, COALESCE(check_mode,'BOTH') FROM assignments WHERE group_id = ?", List.of(gid),
                rs -> new StatWorkRow(rs.getLong(1), rs.getString(2), rs.getString(3)));
        var labs = wks.stream().filter(w -> !"PRACTICE".equalsIgnoreCase(w.type())).toList();
        var pracs = wks.stream().filter(w -> "PRACTICE".equalsIgnoreCase(w.type())).toList();
        return "{\"studentId\":" + sid + ",\"fullName\":\"" + esc(name) + "\",\"groupName\":\"" + esc(groupName(c, gid)) + "\",\"labsCompleted\":" + doneCount(c, sid, labs) + ",\"labsTotal\":" + labs.size() + ",\"practicesCompleted\":" + doneCount(c, sid, pracs) + ",\"practicesTotal\":" + pracs.size() + ",\"attendancePercent\":" + (totalSess > 0 ? pres * 100.0 / totalSess : 0.0) + ",\"averageGrade\":" + avgGrade(c, gid, sid) + ",\"groupAttendancePercent\":" + dbl(gStats, "groupAttendancePercent", 0.0) + ",\"groupAverageGrade\":" + dbl(gStats, "groupAverageGrade", 0.0) + "}";
    }

    private int doneCount(Connection c, long sid, List<StatWorkRow> wks) throws SQLException {
        int n = 0;
        for (StatWorkRow w : wks) {
            try (PreparedStatement ps = c.prepareStatement("SELECT theory_passed, practice_passed FROM assignment_marks WHERE assignment_id = ? AND student_id = ?")) {
                ps.setLong(1, w.id()); ps.setLong(2, sid);
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    boolean t = rs.getInt(1) == 1, p = rs.getInt(2) == 1;
                    boolean ok = switch (w.mode()) { case "THEORY_ONLY" -> t; case "PRACTICE_ONLY" -> p; default -> t && p; };
                    if (ok) n++;
                }
            }
        }
        return n;
    }

    private double avgGrade(Connection c, long gid, long sid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT AVG(am.grade) FROM assignment_marks am JOIN assignments a ON a.id = am.assignment_id WHERE a.group_id = ? AND am.student_id = ? AND am.grade IS NOT NULL")) {
            ps.setLong(1, gid); ps.setLong(2, sid);
            ResultSet rs = ps.executeQuery();
            return rs.next() && rs.getObject(1) != null ? rs.getDouble(1) : 0.0;
        }
    }

    private String groupCsv(Connection c, long gid) throws SQLException {
        String gName = groupName(c, gid);
        List<String> out = new ArrayList<>(List.of("Группа;\"" + gName.replace("\"", "\"\"") + "\"", "№;Студент;Карта"));
        try (PreparedStatement ps = c.prepareStatement("SELECT full_name, COALESCE(card_id,'') FROM students s WHERE " + stCond() + " ORDER BY id")) {
            ps.setLong(1, gid); ps.setString(2, gName);
            ResultSet rs = ps.executeQuery(); int idx = 1;
            while (rs.next()) out.add((idx++) + ";\"" + rs.getString(1).replace("\"", "\"\"") + "\";\"" + rs.getString(2).replace("\"", "\"\"") + "\"");
        }
        return "\uFEFF" + String.join("\n", out);
    }

    private String stCond() { return "s.group_id = ? OR (s.group_id IS NULL AND s.group_name = ?)"; }
    private String stPlainCond() { return "group_id = ? OR (group_id IS NULL AND group_name = ?)"; }
    private String today() { return Instant.now().toString().substring(0, 10); }
    private String errJson(Exception e) { return "{\"error\":\"" + esc(e.getMessage()) + "\"}"; }
    private String teacherJson(long id, String login, String email) { return "{\"id\":" + id + ",\"login\":\"" + esc(login) + "\",\"email\":\"" + esc(email) + "\"}"; }
    private List<String> splitLines(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        return raw.replace("\\r\\n", "\n").replace("\\n", "\n").replace("\\r", "\n")
                .replace("\r\n", "\n").replace("\r", "\n").lines().map(String::trim).filter(s -> !s.isBlank()).toList();
    }
    private long findGroupId(Connection c, long tid, String name) throws SQLException {
        if (hasCol(c, "study_groups", "teacher_id")) {
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM study_groups WHERE teacher_id = ? AND LOWER(TRIM(name)) = LOWER(TRIM(?)) ORDER BY id LIMIT 1")) {
                ps.setLong(1, tid); ps.setString(2, name);
                ResultSet rs = ps.executeQuery();
                if (rs.next()) return rs.getLong(1);
            }
            if (tid == 1L) {
                try (PreparedStatement ps = c.prepareStatement("SELECT id FROM study_groups WHERE teacher_id IS NULL AND LOWER(TRIM(name)) = LOWER(TRIM(?)) ORDER BY id LIMIT 1")) {
                    ps.setString(1, name);
                    ResultSet rs = ps.executeQuery();
                    if (rs.next()) return rs.getLong(1);
                }
            }
            return -1L;
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT id FROM study_groups WHERE LOWER(TRIM(name)) = LOWER(TRIM(?)) ORDER BY id LIMIT 1")) {
            ps.setString(1, name); ResultSet rs = ps.executeQuery(); return rs.next() ? rs.getLong(1) : -1L;
        }
    }
    private boolean studentExists(Connection c, long gid, String gName, String fullName) throws SQLException {
        return countInt(c, "SELECT COUNT(*) FROM students s WHERE (" + stCond() + ") AND LOWER(TRIM(s.full_name)) = LOWER(TRIM(?))", gid, gName, fullName) > 0;
    }
    private String groupName(Connection c, long gid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT name FROM study_groups WHERE id = ?")) {
            ps.setLong(1, gid); ResultSet rs = ps.executeQuery(); return rs.next() ? rs.getString(1) : "Группа " + gid;
        }
    }
    private boolean hasCol(Connection c, String t, String col) {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("PRAGMA table_info(" + t + ")")) {
            while (rs.next()) if (col.equalsIgnoreCase(rs.getString("name"))) return true;
        } catch (SQLException ignored) {}
        return false;
    }
    private void ensureCols(Connection c) {
        for (String s : List.of(
                "ALTER TABLE students ADD COLUMN group_id INTEGER",
                "ALTER TABLE class_sessions ADD COLUMN split_mode TEXT DEFAULT 'BOTH'",
                "ALTER TABLE assignments ADD COLUMN check_mode TEXT DEFAULT 'BOTH'",
                "ALTER TABLE assignments ADD COLUMN session_id INTEGER",
                "ALTER TABLE assignments ADD COLUMN session_date TEXT",
                "ALTER TABLE assignment_marks ADD COLUMN attended INTEGER DEFAULT 0",
                "CREATE UNIQUE INDEX IF NOT EXISTS idx_assignment_marks_pair ON assignment_marks(assignment_id, student_id)",
                "DELETE FROM session_attendance WHERE session_id IN (SELECT id FROM class_sessions WHERE LOWER(COALESCE(title,'')) LIKE '%проверка%')",
                "DELETE FROM class_sessions WHERE LOWER(COALESCE(title,'')) LIKE '%проверка%'"
        )) {
            try (Statement st = c.createStatement()) { st.execute(s); } catch (SQLException ignored) {}
        }
    }
    private int exec(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) { bind(ps, args); return ps.executeUpdate(); }
    }
    private int countInt(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) { bind(ps, args); ResultSet rs = ps.executeQuery(); return rs.next() ? rs.getInt(1) : 0; }
    }
    private long insertId(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, args); ps.executeUpdate(); ResultSet k = ps.getGeneratedKeys();
            if (k.next()) return k.getLong(1);
        }
        return lastId(c);
    }
    private long lastId(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT last_insert_rowid()")) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }
    private void bind(PreparedStatement ps, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
    }
    @FunctionalInterface interface RowMapper<T> { T map(ResultSet rs) throws SQLException; }
    private <T> List<T> rows(Connection c, String sql, List<Object> args, RowMapper<T> m) throws SQLException {
        List<T> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
            ResultSet rs = ps.executeQuery(); while (rs.next()) out.add(m.map(rs));
        }
        return out;
    }
    private <V> String mapJson(Map<Long, Map<Long, V>> map, java.util.function.Function<V, String> fmt) {
        List<String> outer = new ArrayList<>();
        for (var e : map.entrySet()) {
            List<String> inner = new ArrayList<>();
            for (var ie : e.getValue().entrySet()) inner.add("\"" + ie.getKey() + "\":" + fmt.apply(ie.getValue()));
            outer.add("\"" + e.getKey() + "\":{" + String.join(",", inner) + "}");
        }
        return "{" + String.join(",", outer) + "}";
    }
    private boolean preflight(HttpExchange ex) throws IOException {
        Headers h = ex.getResponseHeaders();
        h.set("Access-Control-Allow-Origin", "*"); h.set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS"); h.set("Access-Control-Allow-Headers", "Content-Type, Authorization");
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) { ex.sendResponseHeaders(204, -1); ex.close(); return true; }
        return false;
    }
    private String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) { return new String(is.readAllBytes(), StandardCharsets.UTF_8); }
    }
    private void json(HttpExchange ex, int code, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }
    private String str(String j, String k, String def) { String v = nullableStr(j, k); return v != null ? v : def; }
    private String nullableStr(String j, String k) {
        if (j == null) return null;
        Matcher m = Pattern.compile("\"" + Pattern.quote(k) + "\"\\s*:\\s*(null|\\\"(?:\\\\.|[^\\\"\\\\])*\\\")").matcher(j);
        if (!m.find() || "null".equals(m.group(1))) return null;
        String raw = m.group(1).substring(1, m.group(1).length() - 1);
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\\' && i + 1 < raw.length()) {
                char nxt = raw.charAt(++i);
                out.append(switch (nxt) { case 'n' -> '\n'; case 'r' -> '\r'; case 't' -> '\t'; default -> nxt; });
            } else out.append(ch);
        }
        return out.toString();
    }
    private long num(String j, String k, long def) {
        if (j == null) return def;
        Matcher m = Pattern.compile("\"" + Pattern.quote(k) + "\"\\s*:\\s*(-?\\d+)").matcher(j);
        return m.find() ? Long.parseLong(m.group(1)) : def;
    }
    private Integer nullableInt(String j, String k) {
        if (j == null) return null;
        Matcher m = Pattern.compile("\"" + Pattern.quote(k) + "\"\\s*:\\s*(null|-?\\d+)").matcher(j);
        return (!m.find() || "null".equals(m.group(1))) ? null : Integer.parseInt(m.group(1));
    }
    private double dbl(String j, String k, double def) {
        if (j == null) return def;
        Matcher m = Pattern.compile("\"" + Pattern.quote(k) + "\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").matcher(j);
        return m.find() ? Double.parseDouble(m.group(1)) : def;
    }
    private boolean bool(String j, String k, boolean def) {
        if (j == null) return def;
        Matcher m = Pattern.compile("\"" + Pattern.quote(k) + "\"\\s*:\\s*(true|false)").matcher(j);
        return m.find() ? Boolean.parseBoolean(m.group(1)) : def;
    }
    private String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(); for (byte b : d) sb.append(String.format("%02x", b)); return sb.toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    private String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }
}