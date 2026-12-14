package com.aibuddy.lms.assessment;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class CertificateArtwork {
    private static final float WIDTH = 792;
    private static final float HEIGHT = 612;
    private static final float CENTER = WIDTH / 2;
    private static final Color BURGUNDY = Color.decode("#81143B");
    private static final Color INK = Color.decode("#341B2A");
    private static final Color MUTED = Color.decode("#694555");
    private static final Color BORDER = Color.decode("#BB7F96");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    private CertificateArtwork() {}

    static byte[] render(String student, String course, String verification, Instant issuedAt, String font, byte[] signature) {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var page = new PDPage(new PDRectangle(WIDTH, HEIGHT));
            document.addPage(page);
            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDFont names = bold;
            if (!font.isBlank()) {
                try (var file = Files.newInputStream(Path.of(font))) {
                    names = PDType0Font.load(document, file);
                }
            }
            try (var stream = new PDPageContentStream(document, page)) {
                background(stream);
                centered(stream, bold, 80, 201, 555, 390, Color.decode("#F1DEE6"), "AI Buddy", false);
                centered(stream, bold, 22, 512, CENTER, 270, BURGUNDY, "AI Buddy", false);
                rule(stream, 352, 490, 440, 490, BURGUNDY, 1.5f);
                centered(stream, bold, 35, 439, CENTER, 650, INK, "Certificate of Completion", false);
                centered(stream, regular, 13, 399, CENTER, 580, MUTED, "Presented to", false);
                centered(stream, names, 45, 339, CENTER, 630, BURGUNDY, student, names != bold);
                centered(stream, regular, 14, 296, CENTER, 600, MUTED, "for successfully completing", false);
                centered(stream, names, 28, 251, CENTER, 630, INK, course, names != bold);

                if (signature != null) {
                    var image = PDImageXObject.createFromByteArray(document, signature, "Teacher signature");
                    float scale = Math.min(204f / image.getWidth(), 69f / image.getHeight());
                    float width = scale * image.getWidth();
                    stream.drawImage(image, 224 - width / 2, 144, width, scale * image.getHeight());
                }
                rule(stream, 116, 139, 332, 139, BURGUNDY, .9f);
                centered(stream, bold, 11, 117, 224, 216, INK, "Teacher signature", false);
                rule(stream, 460, 139, 676, 139, BORDER, .9f);
                centered(stream, bold, 15, 151, 568, 216, INK, DATE.format(issuedAt), false);
                centered(stream, regular, 11, 117, 568, 216, MUTED, "Date issued", false);
                centered(stream, regular, 10, 67, CENTER, 640, MUTED, "Verification ID: " + verification, false);
            }
            document.save(output);
            return output.toByteArray();
        } catch (IOException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The certificate could not be rendered. Check the configured certificate font.");
        }
    }

    private static void background(PDPageContentStream stream) throws IOException {
        stream.setNonStrokingColor(Color.decode("#EED3DF"));
        stream.addRect(0, 0, WIDTH, HEIGHT);
        stream.fill();
        stream.setNonStrokingColor(Color.decode("#FFF7F5"));
        stream.addRect(28, 28, WIDTH - 56, HEIGHT - 56);
        stream.fill();
        stream.setNonStrokingColor(Color.decode("#F8E8EE"));
        stream.moveTo(533, 28);
        stream.lineTo(WIDTH - 28, 28);
        stream.lineTo(WIDTH - 28, HEIGHT - 28);
        stream.lineTo(686, HEIGHT - 28);
        stream.closePath();
        stream.fill();
        stream.setStrokingColor(BURGUNDY);
        stream.setLineWidth(2);
        stream.addRect(26, 26, WIDTH - 52, HEIGHT - 52);
        stream.stroke();
        stream.setStrokingColor(BORDER);
        stream.setLineWidth(.65f);
        stream.addRect(34, 34, WIDTH - 68, HEIGHT - 68);
        stream.stroke();
        rule(stream, 64, 554, 106, 554, BURGUNDY, 2);
        rule(stream, 64, 554, 64, 512, BURGUNDY, 2);
        rule(stream, 686, 58, 728, 58, BURGUNDY, 2);
        rule(stream, 728, 58, 728, 100, BURGUNDY, 2);
    }

    private static void rule(PDPageContentStream stream, float x1, float y1, float x2, float y2,
                             Color color, float weight) throws IOException {
        stream.setStrokingColor(color);
        stream.setLineWidth(weight);
        stream.moveTo(x1, y1);
        stream.lineTo(x2, y2);
        stream.stroke();
    }

    private static void centered(PDPageContentStream stream, PDFont font, float size, float baseline,
                                 float center, float maxWidth, Color color, String value, boolean emphasize)
            throws IOException {
        String text = value.replaceAll("[\\p{Cntrl}]", " ");
        float unitWidth = font.getStringWidth(text) / 1000;
        float actualSize = unitWidth * size > maxWidth ? maxWidth / unitWidth : size;
        stream.saveGraphicsState();
        stream.setNonStrokingColor(color);
        if (emphasize) {
            stream.setStrokingColor(color);
            stream.setLineWidth(.5f);
        }
        stream.beginText();
        if (emphasize) stream.setRenderingMode(RenderingMode.FILL_STROKE);
        stream.setFont(font, actualSize);
        stream.newLineAtOffset(center - unitWidth * actualSize / 2, baseline);
        stream.showText(text);
        stream.endText();
        stream.restoreGraphicsState();
    }
}
