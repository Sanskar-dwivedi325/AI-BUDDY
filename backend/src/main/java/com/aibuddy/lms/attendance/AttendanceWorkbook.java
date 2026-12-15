package com.aibuddy.lms.attendance;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class AttendanceWorkbook {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    static final int MAX_ROWS = 2000;
    record Entry(int row, String id, String status, String problem) {}
    record Parsed(boolean email, List<Entry> entries) {}

    static {
        ZipSecureFile.setMaxEntrySize(16L * 1024 * 1024);
        ZipSecureFile.setMaxFileCount(128);
        ZipSecureFile.setMinInflateRatio(0.01);
    }

    private AttendanceWorkbook() {}

    static byte[] template(List<String> emails) {
        if (emails.size() > MAX_ROWS) throw invalid("This roster exceeds the 2,000-row Excel limit. Use online marking.");
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Attendance");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("email");
            header.createCell(1).setCellValue("status");
            for (int i = 0; i < emails.size(); i++) {
                var row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(emails.get(i));
                row.createCell(1).setCellValue("um");
            }
            var helper = sheet.getDataValidationHelper();
            var choices = helper.createExplicitListConstraint(new String[]{"p", "a", "um"});
            var dropdown = helper.createValidation(choices,
                    new CellRangeAddressList(1, Math.max(1, emails.size()), 1, 1));
            dropdown.setSuppressDropDownArrow(false);
            dropdown.setEmptyCellAllowed(false);
            dropdown.setShowPromptBox(true);
            dropdown.createPromptBox("Attendance status", "p = Present, a = Absent, um = Unmarked.");
            dropdown.setShowErrorBox(true);
            dropdown.createErrorBox("Invalid status", "Enter p (Present), a (Absent), or um (Unmarked).");
            sheet.addValidationData(dropdown);
            sheet.createFreezePane(0, 1);
            sheet.setColumnWidth(0, 48 * 256);
            sheet.setColumnWidth(1, 20 * 256);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not create the attendance workbook.");
        }
    }

    static Parsed parse(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw invalid("Use an XLSX file up to 2 MiB.");
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if (workbook.getNumberOfSheets() != 1) throw invalid("Use a single attendance sheet.");
            var sheet = workbook.getSheetAt(0);
            var header = sheet.getRow(0);
            if (header == null || header.getLastCellNum() > 24 || sheet.getLastRowNum() > MAX_ROWS) {
                throw invalid("Use a header row and no more than 2,000 attendance rows.");
            }
            int student = column(header, "student_id");
            int email = column(header, "email");
            int status = column(header, "status");
            if ((student < 0) == (email < 0) || status < 0) {
                throw invalid("Use either student_id or email, and a status column.");
            }
            var rows = new ArrayList<Entry>();
            for (int index = 1; index <= sheet.getLastRowNum(); index++) {
                Row row = sheet.getRow(index);
                if (row == null) continue;
                Cell identity = row.getCell(student >= 0 ? student : email);
                Cell marking = row.getCell(status);
                String identifier = value(identity, student >= 0);
                String proposed = value(marking, false);
                if (identifier == null || proposed == null) {
                    rows.add(new Entry(index + 1, "", "", "Use literal values, not formulas or errors."));
                } else if (!identifier.isBlank() || !proposed.isBlank()) {
                    rows.add(new Entry(index + 1, identifier, normalizeStatus(proposed), null));
                }
            }
            if (rows.isEmpty()) throw invalid("No attendance rows were found.");
            return new Parsed(email >= 0, List.copyOf(rows));
        } catch (ResponseStatusException known) {
            throw known;
        } catch (IOException | RuntimeException invalid) {
            throw invalid("This file is not a supported attendance workbook.");
        }
    }

    private static String normalizeStatus(String value) {
        String upper = value.toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "P" -> "PRESENT";
            case "A" -> "ABSENT";
            case "UM" -> "UNMARKED";
            default -> upper;
        };
    }

    private static int column(Row header, String name) {
        int found = -1;
        for (Cell cell : header) {
            if (cell.getCellType() != CellType.STRING || !cell.getStringCellValue().strip().equalsIgnoreCase(name)) continue;
            if (found >= 0) throw invalid("The worksheet contains duplicate headers.");
            found = cell.getColumnIndex();
        }
        return found;
    }

    private static String value(Cell cell, boolean numeric) {
        if (cell == null || cell.getCellType() == CellType.BLANK) return "";
        if (cell.getCellType() == CellType.STRING) {
            String value = cell.getStringCellValue().strip();
            return value.length() <= 254 ? value : null;
        }
        if (numeric && cell.getCellType() == CellType.NUMERIC) {
            double number = cell.getNumericCellValue();
            if (number > 0 && number <= 9_007_199_254_740_991d && number == Math.rint(number)) return Long.toString((long) number);
        }
        return null;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
