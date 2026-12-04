package com.example.journal.api;

import java.io.ByteArrayOutputStream;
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
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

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
    private record WorkRow(long id, String type, int num, String title, String mode, boolean enableGrades, String file, String fileData, String sessionDate) {}
    private record StatWorkRow(long id, String type, String mode, boolean enableGrades) {}
    private record StudentStatItem(long id, String name, int labsDone, int labsTotal, int pracsDone, int pracsTotal, double attPct, double avgGrade) {}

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
                if (title.isBlank()) title = "Работа";
                String date = str(body, "sessionDate", today());
                String mode = nullableStr(body, "checkMode");
                if (mode == null) mode = bool(body, "splitTheoryPractice", true) ? "BOTH" : "THEORY_ONLY";
                boolean enableGrades = bool(body, "enableGrades", false);
                String attachmentName = nullableStr(body, "attachmentName");
                String attachmentBase64 = nullableStr(body, "attachmentBase64");

                long id;
                try {
                    id = journalService.createAssignment(gid, type, num, title, mode, attachmentName, attachmentBase64);
                } catch (Exception exCreate) {
                    id = insertAssignmentFallback(c, gid, type, num, title, mode, attachmentName, attachmentBase64);
                }
                try { exec(c, "UPDATE assignments SET session_date = ?, enable_grades = ?, attachment_name = COALESCE(attachment_name, ?), attachment_base64 = COALESCE(attachment_base64, ?) WHERE id = ?",
                        date, enableGrades ? 1 : 0, attachmentName, attachmentBase64, id); }
                catch (SQLException ignored) {
                    try { exec(c, "UPDATE assignments SET session_date = ? WHERE id = ?", date, id); } catch (SQLException ignored2) {}
                }
                json(ex, 201, "{\"id\":" + id + ",\"sessionDate\":\"" + esc(date) + "\",\"checkMode\":\"" + esc(mode) + "\",\"enableGrades\":" + enableGrades + "}");
            } else if ((matcher = P_BOARD.matcher(path)).matches() && "GET".equalsIgnoreCase(m)) {
                json(ex, 200, boardJson(c, Long.parseLong(matcher.group(1))));
            } else if ((matcher = P_ST_STATS.matcher(path)).matches() && "GET".equalsIgnoreCase(m)) {
                json(ex, 200, studentStatsJson(c, Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2))));
            } else if ((matcher = P_STATS.matcher(path)).matches() && "GET".equalsIgnoreCase(m)) {
                json(ex, 200, groupStatsJson(c, Long.parseLong(matcher.group(1))));
            } else if ((matcher = P_EXPORT.matcher(path)).matches() && "GET".equalsIgnoreCase(m)) {
                long gid = Long.parseLong(matcher.group(1));
                String format = matcher.group(2).toLowerCase(Locale.ROOT);
                if ("xlsx".equals(format)) {
                    byte[] bytes = groupXlsx(c, gid);
                    ex.getResponseHeaders().set("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
                    ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"group_" + gid + "_stats.xlsx\"");
                    ex.sendResponseHeaders(200, bytes.length);
                    try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
                } else {
                    byte[] bytes = groupCsv(c, gid).getBytes(StandardCharsets.UTF_8);
                    ex.getResponseHeaders().set("Content-Type", "text/csv; charset=UTF-8");
                    ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"group_" + gid + "_stats.csv\"");
                    ex.sendResponseHeaders(200, bytes.length);
                    try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
                }
            } else json(ex, 404, "{\"error\":\"Not found\"}");
        } catch (SQLException e) { json(ex, 500, errJson(e)); }
    }

    private long insertAssignmentFallback(Connection c, long gid, String type, int num, String title,
                                          String mode, String attachmentName, String attachmentBase64) throws SQLException {
        boolean hasSplit = hasCol(c, "assignments", "split_theory_practice");
        boolean hasCheck = hasCol(c, "assignments", "check_mode");
        boolean hasAttName = hasCol(c, "assignments", "attachment_name");
        boolean hasAttData = hasCol(c, "assignments", "attachment_base64");

        List<String> cols = new ArrayList<>(List.of("group_id", "work_type", "work_number", "title"));
        List<Object> vals = new ArrayList<>(List.of(gid, type, num, title));
        if (hasSplit) { cols.add("split_theory_practice"); vals.add("BOTH".equals(mode) ? 1 : 0); }
        if (hasCheck) { cols.add("check_mode"); vals.add(mode); }
        if (hasAttName) { cols.add("attachment_name"); vals.add(attachmentName); }
        if (hasAttData) { cols.add("attachment_base64"); vals.add(attachmentBase64); }

        String placeholders = String.join(", ", cols.stream().map(x -> "?").toList());
        String sql = "INSERT INTO assignments (" + String.join(", ", cols) + ") VALUES (" + placeholders + ")";
        return insertId(c, sql, vals.toArray());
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
            Integer tg = nullableInt(body, "theoryGrade");
            Integer pg = nullableInt(body, "practiceGrade");
            Integer g = nullableInt(body, "grade");
            if (g == null) {
                if (tg != null && pg != null) g = Math.round((tg + pg) / 2.0f);
                else if (tg != null) g = tg;
                else if (pg != null) g = pg;
            }
            try (Connection c = DatabaseConnection.getConnection()) {
                ensureCols(c);
                int updated = 0;
                try (PreparedStatement upd = c.prepareStatement(
                        "UPDATE assignment_marks SET theory_passed = ?, practice_passed = ?, attended = ?, theory_grade = ?, practice_grade = ?, grade = ? WHERE assignment_id = ? AND student_id = ?")) {
                    upd.setInt(1, t ? 1 : 0);
                    upd.setInt(2, p ? 1 : 0);
                    upd.setInt(3, att ? 1 : 0);
                    if (tg != null) upd.setInt(4, tg); else upd.setNull(4, Types.INTEGER);
                    if (pg != null) upd.setInt(5, pg); else upd.setNull(5, Types.INTEGER);
                    if (g != null) upd.setInt(6, g); else upd.setNull(6, Types.INTEGER);
                    upd.setLong(7, aid);
                    upd.setLong(8, sid);
                    updated = upd.executeUpdate();
                }
                if (updated == 0) {
                    try (PreparedStatement ins = c.prepareStatement(
                            "INSERT INTO assignment_marks (assignment_id, student_id, theory_passed, practice_passed, attended, theory_grade, practice_grade, grade) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                        ins.setLong(1, aid);
                        ins.setLong(2, sid);
                        ins.setInt(3, t ? 1 : 0);
                        ins.setInt(4, p ? 1 : 0);
                        ins.setInt(5, att ? 1 : 0);
                        if (tg != null) ins.setInt(6, tg); else ins.setNull(6, Types.INTEGER);
                        if (pg != null) ins.setInt(7, pg); else ins.setNull(7, Types.INTEGER);
                        if (g != null) ins.setInt(8, g); else ins.setNull(8, Types.INTEGER);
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

        String dateExpr = hasCol(c, "assignments", "session_date") ? "COALESCE(session_date,'')" : "''";
        String gradesExpr = hasCol(c, "assignments", "enable_grades") ? "COALESCE(enable_grades,0)" : "0";
        String attDataExpr = hasCol(c, "assignments", "attachment_base64") ? "COALESCE(attachment_base64,'')" : "''";
        String wSql = "SELECT id, work_type, work_number, title, COALESCE(check_mode,'BOTH'), " + gradesExpr + ", attachment_name, " + attDataExpr + ", " + dateExpr + " FROM assignments WHERE group_id = ? ORDER BY work_type, work_number, id";
        List<WorkRow> wks = rows(c, wSql, List.of(gid),
                rs -> new WorkRow(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                        rs.getInt(6) == 1,
                        rs.getString(7) == null ? "" : rs.getString(7),
                        rs.getString(8) == null ? "" : rs.getString(8),
                        rs.getString(9) == null ? "" : rs.getString(9)));

        Map<Long, Map<Long, Boolean>> att = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT sa.student_id, sa.session_id, sa.present FROM session_attendance sa JOIN class_sessions cs ON cs.id = sa.session_id WHERE cs.group_id = ? AND LOWER(COALESCE(cs.title,'')) NOT LIKE '%проверка%'")) {
            ps.setLong(1, gid); ResultSet rs = ps.executeQuery();
            while (rs.next()) att.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>()).put(rs.getLong(2), rs.getInt(3) == 1);
        }

        Map<Long, Map<Long, String>> marks = new LinkedHashMap<>();
        boolean hasAttCol = hasCol(c, "assignment_marks", "attended");
        boolean hasTgCol = hasCol(c, "assignment_marks", "theory_grade");
        boolean hasPgCol = hasCol(c, "assignment_marks", "practice_grade");
        String mSql = "SELECT am.student_id, am.assignment_id, am.theory_passed, am.practice_passed, am.grade, "
                + (hasAttCol ? "COALESCE(am.attended, 0)" : "0") + ", "
                + (hasTgCol ? "am.theory_grade" : "NULL") + ", "
                + (hasPgCol ? "am.practice_grade" : "NULL")
                + " FROM assignment_marks am JOIN assignments a ON a.id = am.assignment_id WHERE a.group_id = ?";
        try (PreparedStatement ps = c.prepareStatement(mSql)) {
            ps.setLong(1, gid); ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                boolean t = rs.getInt(3) == 1;
                boolean p = rs.getInt(4) == 1;
                boolean aFlag = rs.getInt(6) == 1;
                Object g = rs.getObject(5);
                Object tg = rs.getObject(7);
                Object pg = rs.getObject(8);
                marks.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>()).put(rs.getLong(2),
                        "{\"theoryPassed\":" + t
                                + ",\"practicePassed\":" + p
                                + ",\"attended\":" + aFlag
                                + ",\"theoryGrade\":" + (tg == null ? "null" : ((Number) tg).intValue())
                                + ",\"practiceGrade\":" + (pg == null ? "null" : ((Number) pg).intValue())
                                + ",\"grade\":" + (g == null ? "null" : ((Number) g).intValue()) + "}");
            }
        }
        String stJ = "[" + String.join(",", sts.stream().map(s -> "{\"id\":" + s.id() + ",\"fullName\":\"" + esc(s.name()) + "\",\"cardId\":" + (s.card().isEmpty() ? "null" : "\"" + esc(s.card()) + "\"") + "}").toList()) + "]";
        String seJ = "[" + String.join(",", ses.stream().map(s -> "{\"id\":" + s.id() + ",\"sessionDate\":\"" + esc(s.date()) + "\",\"sessionType\":\"" + esc(s.type()) + "\",\"title\":\"" + esc(s.title()) + "\",\"splitMode\":\"" + esc(s.mode()) + "\"}").toList()) + "]";
        String woJ = "[" + String.join(",", wks.stream().map(w -> "{\"id\":" + w.id() + ",\"workType\":\"" + esc(w.type()) + "\",\"workNumber\":" + w.num() + ",\"title\":\"" + esc(w.title()) + "\",\"sessionDate\":\"" + esc(w.sessionDate()) + "\",\"checkMode\":\"" + esc(w.mode()) + "\",\"enableGrades\":" + w.enableGrades() + ",\"attachmentName\":" + (w.file().isEmpty() ? "null" : "\"" + esc(w.file()) + "\"") + ",\"attachmentBase64\":" + (w.fileData().isEmpty() ? "null" : "\"" + esc(w.fileData()) + "\"") + "}").toList()) + "]";
        return "{\"group\":{\"id\":" + gid + ",\"name\":\"" + esc(gName) + "\"},\"students\":" + stJ + ",\"sessions\":" + seJ + ",\"assignments\":" + woJ + ",\"attendance\":" + mapJson(att, String::valueOf) + ",\"assignmentMarks\":" + mapJson(marks, v -> v) + "}";
    }

    private List<StudentStatItem> computeStudentStats(Connection c, long gid, String gName) throws SQLException {
        List<StudentRow> sts = rows(c, "SELECT id, full_name, '' FROM students s WHERE " + stCond() + " ORDER BY id", List.of(gid, gName),
                rs -> new StudentRow(rs.getLong(1), rs.getString(2), ""));
        int manualSess = countInt(c, "SELECT COUNT(*) FROM class_sessions WHERE group_id = ? AND LOWER(COALESCE(title,'')) NOT LIKE '%проверка%'", gid);
        String gradesExpr = hasCol(c, "assignments", "enable_grades") ? "COALESCE(enable_grades,0)" : "0";
        List<StatWorkRow> wks = rows(c, "SELECT id, work_type, COALESCE(check_mode,'BOTH'), " + gradesExpr + " FROM assignments WHERE group_id = ?", List.of(gid),
                rs -> new StatWorkRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4) == 1));
        var labs = wks.stream().filter(w -> !"PRACTICE".equalsIgnoreCase(w.type())).toList();
        var pracs = wks.stream().filter(w -> "PRACTICE".equalsIgnoreCase(w.type())).toList();
        int totalUnits = manualSess + wks.size();
        boolean hasAttCol = hasCol(c, "assignment_marks", "attended");

        List<StudentStatItem> list = new ArrayList<>();
        for (StudentRow s : sts) {
            long sid = s.id();
            int presSess = countInt(c, "SELECT COUNT(*) FROM session_attendance sa JOIN class_sessions cs ON cs.id = sa.session_id WHERE cs.group_id = ? AND LOWER(COALESCE(cs.title,'')) NOT LIKE '%проверка%' AND sa.student_id = ? AND sa.present = 1", gid, sid);
            int presWork = hasAttCol
                    ? countInt(c, "SELECT COUNT(*) FROM assignment_marks am JOIN assignments a ON a.id = am.assignment_id WHERE a.group_id = ? AND am.student_id = ? AND am.attended = 1", gid, sid)
                    : 0;
            double attPct = totalUnits > 0 ? (presSess + presWork) * 100.0 / totalUnits : 0.0;
            double avgG = avgGrade(c, gid, sid);
            list.add(new StudentStatItem(sid, s.name(), doneCount(c, sid, labs), labs.size(), doneCount(c, sid, pracs), pracs.size(), attPct, avgG));
        }
        return list;
    }

    private String groupStatsJson(Connection c, long gid) throws SQLException {
        String gName = groupName(c, gid);
        List<StudentStatItem> items = computeStudentStats(c, gid, gName);
        int manualSess = countInt(c, "SELECT COUNT(*) FROM class_sessions WHERE group_id = ? AND LOWER(COALESCE(title,'')) NOT LIKE '%проверка%'", gid);
        int totalWorks = countInt(c, "SELECT COUNT(*) FROM assignments WHERE group_id = ?", gid);
        int totalSessions = manualSess + totalWorks;

        double sumAtt = 0, sumGrade = 0;
        int graded = 0;
        List<String> out = new ArrayList<>();
        for (StudentStatItem st : items) {
            sumAtt += st.attPct();
            if (st.avgGrade() > 0) { sumGrade += st.avgGrade(); graded++; }
            out.add("{\"id\":" + st.id() + ",\"fullName\":\"" + esc(st.name()) + "\",\"labsCompleted\":" + st.labsDone()
                    + ",\"labsTotal\":" + st.labsTotal() + ",\"practicesCompleted\":" + st.pracsDone()
                    + ",\"practicesTotal\":" + st.pracsTotal() + ",\"attendancePercent\":" + st.attPct()
                    + ",\"averageGrade\":" + st.avgGrade() + "}");
        }
        double gAtt = items.isEmpty() ? 0.0 : sumAtt / items.size();
        double gGrade = graded == 0 ? 0.0 : sumGrade / graded;
        return "{\"groupId\":" + gid + ",\"groupName\":\"" + esc(gName) + "\",\"totalStudents\":" + items.size()
                + ",\"totalSessions\":" + totalSessions + ",\"groupAttendancePercent\":" + gAtt
                + ",\"groupAverageGrade\":" + gGrade + ",\"students\":[" + String.join(",", out) + "]}";
    }

    private String studentStatsJson(Connection c, long gid, long sid) throws SQLException {
        String gName = groupName(c, gid);
        List<StudentStatItem> items = computeStudentStats(c, gid, gName);
        double sumAtt = 0, sumGrade = 0; int graded = 0;
        StudentStatItem target = null;
        for (StudentStatItem st : items) {
            sumAtt += st.attPct();
            if (st.avgGrade() > 0) { sumGrade += st.avgGrade(); graded++; }
            if (st.id() == sid) target = st;
        }
        double gAtt = items.isEmpty() ? 0.0 : sumAtt / items.size();
        double gGrade = graded == 0 ? 0.0 : sumGrade / graded;
        if (target == null) {
            String name = "Студент";
            try (PreparedStatement ps = c.prepareStatement("SELECT full_name FROM students WHERE id = ?")) {
                ps.setLong(1, sid); ResultSet rs = ps.executeQuery(); if (rs.next()) name = rs.getString(1);
            }
            target = new StudentStatItem(sid, name, 0, 0, 0, 0, 0.0, 0.0);
        }
        return "{\"studentId\":" + sid + ",\"fullName\":\"" + esc(target.name()) + "\",\"groupName\":\"" + esc(gName)
                + "\",\"labsCompleted\":" + target.labsDone() + ",\"labsTotal\":" + target.labsTotal()
                + ",\"practicesCompleted\":" + target.pracsDone() + ",\"practicesTotal\":" + target.pracsTotal()
                + ",\"attendancePercent\":" + target.attPct() + ",\"averageGrade\":" + target.avgGrade()
                + ",\"groupAttendancePercent\":" + gAtt + ",\"groupAverageGrade\":" + gGrade + "}";
    }

    private int doneCount(Connection c, long sid, List<StatWorkRow> wks) throws SQLException {
        int n = 0;
        boolean hasTg = hasCol(c, "assignment_marks", "theory_grade");
        boolean hasPg = hasCol(c, "assignment_marks", "practice_grade");
        for (StatWorkRow w : wks) {
            String sql = "SELECT theory_passed, practice_passed, grade, "
                    + (hasTg ? "theory_grade" : "NULL") + ", "
                    + (hasPg ? "practice_grade" : "NULL")
                    + " FROM assignment_marks WHERE assignment_id = ? AND student_id = ?";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setLong(1, w.id()); ps.setLong(2, sid);
                ResultSet rs = ps.executeQuery();
                if (rs.next()) {
                    boolean t = rs.getInt(1) == 1;
                    boolean p = rs.getInt(2) == 1;
                    Integer g = rs.getObject(3) != null ? ((Number) rs.getObject(3)).intValue() : null;
                    Integer tg = rs.getObject(4) != null ? ((Number) rs.getObject(4)).intValue() : null;
                    Integer pg = rs.getObject(5) != null ? ((Number) rs.getObject(5)).intValue() : null;

                    boolean passedByCheck = switch (w.mode()) {
                        case "THEORY_ONLY" -> t;
                        case "PRACTICE_ONLY" -> p;
                        default -> t && p;
                    };

                    if (w.enableGrades()) {
                        boolean hasAnyGrade = (tg != null || pg != null || g != null);
                        if (hasAnyGrade) {
                            boolean okGrade = switch (w.mode()) {
                                case "THEORY_ONLY" -> (tg != null ? tg >= 3 : (g != null && g >= 3));
                                case "PRACTICE_ONLY" -> (pg != null ? pg >= 3 : (g != null && g >= 3));
                                default -> {
                                    boolean tOk = tg != null ? tg >= 3 : true;
                                    boolean pOk = pg != null ? pg >= 3 : true;
                                    boolean gOk = g != null ? g >= 3 : true;
                                    yield (tg != null || pg != null) ? (tOk && pOk) : gOk;
                                }
                            };
                            if (passedByCheck && okGrade) n++;
                        } else if (passedByCheck) {
                            n++;
                        }
                    } else if (passedByCheck) {
                        n++;
                    }
                }
            }
        }
        return n;
    }

    private double avgGrade(Connection c, long gid, long sid) throws SQLException {
        boolean hasTg = hasCol(c, "assignment_marks", "theory_grade");
        boolean hasPg = hasCol(c, "assignment_marks", "practice_grade");
        String sql = "SELECT grade, " + (hasTg ? "theory_grade" : "NULL") + ", " + (hasPg ? "practice_grade" : "NULL")
                + " FROM assignment_marks am JOIN assignments a ON a.id = am.assignment_id WHERE a.group_id = ? AND am.student_id = ?";
        double sum = 0.0;
        int cnt = 0;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, gid); ps.setLong(2, sid);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                Integer g = rs.getObject(1) != null ? ((Number) rs.getObject(1)).intValue() : null;
                Integer tg = rs.getObject(2) != null ? ((Number) rs.getObject(2)).intValue() : null;
                Integer pg = rs.getObject(3) != null ? ((Number) rs.getObject(3)).intValue() : null;
                if (tg != null || pg != null) {
                    if (tg != null) { sum += tg; cnt++; }
                    if (pg != null) { sum += pg; cnt++; }
                } else if (g != null) {
                    sum += g;
                    cnt++;
                }
            }
        }
        return cnt == 0 ? 0.0 : sum / cnt;
    }

    private String asciiBar(double pct) {
        int clamped = (int) Math.max(0, Math.min(100, Math.round(pct)));
        int blocks = clamped / 5;
        return "█".repeat(blocks) + "░".repeat(20 - blocks) + " " + clamped + "%";
    }

    private String groupCsv(Connection c, long gid) throws SQLException {
        String gName = groupName(c, gid);
        List<StudentStatItem> items = computeStudentStats(c, gid, gName);
        double sumAtt = 0, sumGrade = 0; int graded = 0;
        for (StudentStatItem st : items) {
            sumAtt += st.attPct();
            if (st.avgGrade() > 0) { sumGrade += st.avgGrade(); graded++; }
        }
        double gAtt = items.isEmpty() ? 0.0 : sumAtt / items.size();
        double gGrade = graded == 0 ? 0.0 : sumGrade / graded;

        List<String> out = new ArrayList<>();
        out.add("Общая статистика группы;\"" + gName.replace("\"", "\"\"") + "\"");
        out.add("Всего студентов;" + items.size());
        out.add("Средняя посещаемость группы (%);" + String.format(Locale.US, "%.1f", gAtt));
        out.add("Средний балл группы;" + String.format(Locale.US, "%.2f", gGrade));
        out.add("");
        out.add("№;Студент;Лабы сдано;Лабы всего;Практики сдано;Практики всего;Успешность (%);График успешности;Посещаемость (%);График посещаемости;Средний балл");
        int idx = 1;
        for (StudentStatItem st : items) {
            int totalDone = st.labsDone() + st.pracsDone();
            int totalAll = st.labsTotal() + st.pracsTotal();
            double successPct = totalAll > 0 ? totalDone * 100.0 / totalAll : 0.0;
            out.add((idx++) + ";\"" + st.name().replace("\"", "\"\"") + "\";"
                    + st.labsDone() + ";" + st.labsTotal() + ";"
                    + st.pracsDone() + ";" + st.pracsTotal() + ";"
                    + String.format(Locale.US, "%.1f", successPct) + ";\"" + asciiBar(successPct) + "\";"
                    + String.format(Locale.US, "%.1f", st.attPct()) + ";\"" + asciiBar(st.attPct()) + "\";"
                    + String.format(Locale.US, "%.2f", st.avgGrade()));
        }
        return "\uFEFF" + String.join("\n", out);
    }

    private byte[] groupXlsx(Connection c, long gid) throws SQLException, IOException {
        String gName = groupName(c, gid);
        List<StudentStatItem> items = computeStudentStats(c, gid, gName);
        double sumAtt = 0, sumGrade = 0; int graded = 0;
        for (StudentStatItem st : items) {
            sumAtt += st.attPct();
            if (st.avgGrade() > 0) { sumGrade += st.avgGrade(); graded++; }
        }
        double gAtt = items.isEmpty() ? 0.0 : sumAtt / items.size();
        double gGrade = graded == 0 ? 0.0 : sumGrade / graded;

        int startRow = 7;
        int endRow = Math.max(startRow, startRow + items.size() - 1);

        StringBuilder sheet = new StringBuilder();
        sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
             .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
             .append("<sheetData>");
        sheet.append(xmlRow(1, List.of("Общая статистика группы", gName), List.of()));
        sheet.append(xmlRow(2, List.of("Всего студентов"), List.of((double) items.size())));
        sheet.append(xmlRow(3, List.of("Средняя посещаемость группы (%)"), List.of(round1(gAtt))));
        sheet.append(xmlRow(4, List.of("Средний балл группы"), List.of(round2(gGrade))));
        sheet.append(xmlRow(6, List.of("№", "Студент", "Лабы сдано", "Лабы всего", "Практики сдано", "Практики всего", "Успешность (%)", "Посещаемость (%)", "Средний балл"), List.of()));

        int r = startRow;
        int idx = 1;
        for (StudentStatItem st : items) {
            int totalDone = st.labsDone() + st.pracsDone();
            int totalAll = st.labsTotal() + st.pracsTotal();
            double successPct = totalAll > 0 ? totalDone * 100.0 / totalAll : 0.0;
            sheet.append(xmlRowMixed(r++, idx++, st.name(),
                    st.labsDone(), st.labsTotal(), st.pracsDone(), st.pracsTotal(),
                    round1(successPct), round1(st.attPct()), round2(st.avgGrade())));
        }
        if (items.isEmpty()) {
            sheet.append(xmlRowMixed(startRow, 1, "Нет данных", 0, 0, 0, 0, 0.0, 0.0, 0.0));
        }
        sheet.append("</sheetData><drawing r:id=\"rId1\"/></worksheet>");

        String drawing = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <xdr:twoCellAnchor>
                    <xdr:from><xdr:col>10</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>1</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>
                    <xdr:to><xdr:col>24</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>32</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>
                    <xdr:graphicFrame macro="">
                      <xdr:nvGraphicFramePr><xdr:cNvPr id="2" name="График успешности и посещаемости"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr>
                      <xdr:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/></xdr:xfrm>
                      <a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/chart">
                        <c:chart xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" r:id="rId1"/>
                      </a:graphicData></a:graphic>
                    </xdr:graphicFrame>
                    <xdr:clientData/>
                  </xdr:twoCellAnchor>
                </xdr:wsDr>
                """;

        String chart = String.format(Locale.US, """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <c:chart>
                    <c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r><a:t>Успешность и посещаемость студентов (%%)</a:t></a:r></a:p></c:rich></c:tx></c:title>
                    <c:plotArea>
                      <c:layout/>
                      <c:barChart>
                        <c:barDir val="col"/>
                        <c:grouping val="clustered"/>
                        <c:ser>
                          <c:idx val="0"/><c:order val="0"/>
                          <c:tx><c:strRef><c:f>'Статистика'!$G$6</c:f></c:strRef></c:tx>
                          <c:cat><c:strRef><c:f>'Статистика'!$B$%d:$B$%d</c:f></c:strRef></c:cat>
                          <c:val><c:numRef><c:f>'Статистика'!$G$%d:$G$%d</c:f></c:numRef></c:val>
                        </c:ser>
                        <c:ser>
                          <c:idx val="1"/><c:order val="1"/>
                          <c:tx><c:strRef><c:f>'Статистика'!$H$6</c:f></c:strRef></c:tx>
                          <c:cat><c:strRef><c:f>'Статистика'!$B$%d:$B$%d</c:f></c:strRef></c:cat>
                          <c:val><c:numRef><c:f>'Статистика'!$H$%d:$H$%d</c:f></c:numRef></c:val>
                        </c:ser>
                        <c:axId val="1"/><c:axId val="2"/>
                      </c:barChart>
                      <c:catAx><c:axId val="1"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:axPos val="b"/><c:crossAx val="2"/></c:catAx>
                      <c:valAx><c:axId val="2"/><c:scaling><c:orientation val="minMax"/><c:min val="0"/><c:max val="100"/></c:scaling><c:axPos val="l"/><c:crossAx val="1"/></c:valAx>
                    </c:plotArea>
                    <c:legend><c:legendPos val="b"/></c:legend>
                  </c:chart>
                </c:chartSpace>
                """, startRow, endRow, startRow, endRow, startRow, endRow, startRow, endRow);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            addZip(zos, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                      <Override PartName="/xl/drawings/drawing1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/>
                      <Override PartName="/xl/charts/chart1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawingml.chart+xml"/>
                    </Types>
                    """);
            addZip(zos, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            addZip(zos, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets><sheet name="Статистика" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>
                    """);
            addZip(zos, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                    </Relationships>
                    """);
            addZip(zos, "xl/worksheets/sheet1.xml", sheet.toString());
            addZip(zos, "xl/worksheets/_rels/sheet1.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing" Target="../drawings/drawing1.xml"/>
                    </Relationships>
                    """);
            addZip(zos, "xl/drawings/drawing1.xml", drawing);
            addZip(zos, "xl/drawings/_rels/drawing1.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart" Target="../charts/chart1.xml"/>
                    </Relationships>
                    """);
            addZip(zos, "xl/charts/chart1.xml", chart);
        }
        return baos.toByteArray();
    }

    private void addZip(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.trim().getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private String xmlRow(int r, List<String> strings, List<Double> nums) {
        StringBuilder sb = new StringBuilder("<row r=\"" + r + "\">");
        int col = 0;
        for (String s : strings) {
            sb.append("<c r=\"").append(colName(col++)).append(r).append("\" t=\"inlineStr\"><is><t>").append(xmlEsc(s)).append("</t></is></c>");
        }
        for (Double d : nums) {
            sb.append("<c r=\"").append(colName(col++)).append(r).append("\"><v>").append(d).append("</v></c>");
        }
        return sb.append("</row>").toString();
    }

    private String xmlRowMixed(int r, int idx, String name, int ld, int lt, int pd, int pt, double succ, double att, double avg) {
        return "<row r=\"" + r + "\">"
                + "<c r=\"A" + r + "\"><v>" + idx + "</v></c>"
                + "<c r=\"B" + r + "\" t=\"inlineStr\"><is><t>" + xmlEsc(name) + "</t></is></c>"
                + "<c r=\"C" + r + "\"><v>" + ld + "</v></c>"
                + "<c r=\"D" + r + "\"><v>" + lt + "</v></c>"
                + "<c r=\"E" + r + "\"><v>" + pd + "</v></c>"
                + "<c r=\"F" + r + "\"><v>" + pt + "</v></c>"
                + "<c r=\"G" + r + "\"><v>" + succ + "</v></c>"
                + "<c r=\"H" + r + "\"><v>" + att + "</v></c>"
                + "<c r=\"I" + r + "\"><v>" + avg + "</v></c>"
                + "</row>";
    }

    private String colName(int idx) { return String.valueOf((char) ('A' + idx)); }
    private double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private String xmlEsc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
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
                "ALTER TABLE assignments ADD COLUMN enable_grades INTEGER DEFAULT 0",
                "ALTER TABLE assignments ADD COLUMN session_id INTEGER",
                "ALTER TABLE assignments ADD COLUMN session_date TEXT",
                "ALTER TABLE assignments ADD COLUMN attachment_name TEXT",
                "ALTER TABLE assignments ADD COLUMN attachment_base64 TEXT",
                "ALTER TABLE assignment_marks ADD COLUMN attended INTEGER DEFAULT 0",
                "ALTER TABLE assignment_marks ADD COLUMN theory_grade INTEGER",
                "ALTER TABLE assignment_marks ADD COLUMN practice_grade INTEGER",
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
        String needle = "\"" + k + "\"";
        int idx = 0;
        while ((idx = j.indexOf(needle, idx)) >= 0) {
            int pos = idx + needle.length();
            while (pos < j.length() && Character.isWhitespace(j.charAt(pos))) pos++;
            if (pos < j.length() && j.charAt(pos) == ':') {
                pos++;
                while (pos < j.length() && Character.isWhitespace(j.charAt(pos))) pos++;
                if (j.startsWith("null", pos)) return null;
                if (pos < j.length() && j.charAt(pos) == '"') {
                    pos++;
                    StringBuilder out = new StringBuilder();
                    while (pos < j.length()) {
                        char ch = j.charAt(pos++);
                        if (ch == '\\' && pos < j.length()) {
                            char nxt = j.charAt(pos++);
                            out.append(switch (nxt) { case 'n' -> '\n'; case 'r' -> '\r'; case 't' -> '\t'; default -> nxt; });
                        } else if (ch == '"') {
                            return out.toString();
                        } else {
                            out.append(ch);
                        }
                    }
                    return out.toString();
                }
            }
            idx += needle.length();
        }
        return null;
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