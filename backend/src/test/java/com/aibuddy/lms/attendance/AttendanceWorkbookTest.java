package com.aibuddy.lms.attendance;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AttendanceWorkbookTest {
    @Test
    void generatedTemplateImportsWithOnlyEmailAndDropdownStatus() throws Exception {
        byte[] bytes = AttendanceWorkbook.template(List.of("first@example.invalid", "second@example.invalid",
                "third@example.invalid", "fourth@example.invalid"));
        var parsed = AttendanceWorkbook.parse(bytes);
        assertThat(parsed.email()).isTrue();
        assertThat(parsed.entries()).extracting(AttendanceWorkbook.Entry::status).containsOnly("UNMARKED");
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes)); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheetAt(0);
            assertThat(sheet.getRow(0).getLastCellNum()).isEqualTo((short) 2);
            assertThat(sheet.getDataValidations()).hasSize(1);
            var validation = sheet.getDataValidations().getFirst();
            assertThat(validation.getValidationConstraint().getExplicitListValues()).containsExactly("p", "a", "um");
            assertThat(validation.getRegions().getCellRangeAddress(0).formatAsString()).isEqualTo("B2:B5");
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("um");
            sheet.getRow(1).getCell(1).setCellValue(" p ");
            sheet.getRow(2).getCell(1).setCellValue("A");
            sheet.getRow(4).getCell(1).setCellValue("Present");
            workbook.write(output);
            assertThat(AttendanceWorkbook.parse(output.toByteArray()).entries()).extracting(AttendanceWorkbook.Entry::status)
                    .containsExactly("PRESENT", "ABSENT", "UNMARKED", "PRESENT");
        }
    }
}
