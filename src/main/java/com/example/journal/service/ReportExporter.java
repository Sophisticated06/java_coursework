package com.example.journal.service;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class ReportExporter {

    public record StudentRow(
            int index,
            String fullName,
            String attendanceSummary,
            double attendancePercent,
            int labsCompleted,
            int labsTotal,
            int practicesCompleted,
            int practicesTotal,
            double averageGrade,
            String verdict
    ) {}

    public record GroupSummary(
            String groupName,
            int totalStudents,
            double groupAttendancePercent,
            double groupAverageGrade
    ) {}

    public byte[] exportGroupToCsv(GroupSummary summary, List<StudentRow> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF'); // UTF-8 BOM для корректного открытия в Excel
        sb.append("Группа;").append(escapeCsv(summary.groupName())).append("\n");
        sb.append("Студентов;").append(summary.totalStudents()).append("\n");
        sb.append("Средняя посещаемость (%);").append(String.format("%.1f", summary.groupAttendancePercent())).append("\n");
        sb.append("Средний балл;").append(String.format("%.2f", summary.groupAverageGrade())).append("\n\n");

        sb.append("№;Студент;Посещаемость;Посещаемость %;Лабы сдано;Практики сдано;Средний балл;Итог\n");
        for (StudentRow r : rows) {
            sb.append(r.index()).append(';')
              .append(escapeCsv(r.fullName())).append(';')
              .append(escapeCsv(r.attendanceSummary())).append(';')
              .append(String.format("%.1f", r.attendancePercent())).append(';')
              .append(r.labsCompleted()).append('/').append(r.labsTotal()).append(';')
              .append(r.practicesCompleted()).append('/').append(r.practicesTotal()).append(';')
              .append(String.format("%.2f", r.averageGrade())).append(';')
              .append(escapeCsv(r.verdict())).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] exportGroupToExcel(GroupSummary summary, List<StudentRow> rows) throws IOException {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle headerStyle = workbook.createCellStyle();
            Font headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);
            headerStyle.setFillForegroundColor(IndexedColors.LIGHT_GREEN.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            setBorders(headerStyle);

            CellStyle bodyStyle = workbook.createCellStyle();
            setBorders(bodyStyle);

            // Лист 1: Ведомость
            Sheet sheet = workbook.createSheet("Ведомость");
            String[] headers = {
                    "№", "Студент", "Посещаемость", "Посещаемость %",
                    "Лабы сдано", "Практики сдано", "Средний балл", "Итог"
            };
            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(headers[i]);
                cell.setCellStyle(headerStyle);
            }

            int rowIdx = 1;
            for (StudentRow r : rows) {
                Row row = sheet.createRow(rowIdx++);
                createCell(row, 0, r.index(), bodyStyle);
                createCell(row, 1, r.fullName(), bodyStyle);
                createCell(row, 2, r.attendanceSummary(), bodyStyle);
                createCell(row, 3, round1(r.attendancePercent()), bodyStyle);
                createCell(row, 4, r.labsCompleted() + "/" + r.labsTotal(), bodyStyle);
                createCell(row, 5, r.practicesCompleted() + "/" + r.practicesTotal(), bodyStyle);
                createCell(row, 6, round2(r.averageGrade()), bodyStyle);
                createCell(row, 7, r.verdict(), bodyStyle);
            }

            // Лист 2: Статистика группы
            Sheet statsSheet = workbook.createSheet("Статистика группы");
            Object[][] statsData = {
                    {"Показатель", "Значение"},
                    {"Группа", summary.groupName()},
                    {"Количество студентов", summary.totalStudents()},
                    {"Средняя посещаемость (%)", round1(summary.groupAttendancePercent())},
                    {"Средний балл по группе", round2(summary.groupAverageGrade())}
            };
            for (int i = 0; i < statsData.length; i++) {
                Row row = statsSheet.createRow(i);
                CellStyle style = (i == 0) ? headerStyle : bodyStyle;
                createCell(row, 0, statsData[i][0], style);
                createCell(row, 1, statsData[i][1], style);
            }

            for (int c = 0; c < headers.length; c++) {
                sheet.autoSizeColumn(c);
            }
            statsSheet.autoSizeColumn(0);
            statsSheet.autoSizeColumn(1);

            workbook.write(out);
            return out.toByteArray();
        }
    }

    private void createCell(Row row, int col, Object value, CellStyle style) {
        Cell cell = row.createCell(col);
        if (value instanceof Integer v) {
            cell.setCellValue(v);
        } else if (value instanceof Double v) {
            cell.setCellValue(v);
        } else {
            cell.setCellValue(value != null ? value.toString() : "");
        }
        cell.setCellStyle(style);
    }

    private void setBorders(CellStyle style) {
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
    }

    private String escapeCsv(String value) {
        if (value == null) return "";
        String escaped = value.replace("\"", "\"\"");
        return "\"" + escaped + "\"";
    }

    private double round1(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }
}